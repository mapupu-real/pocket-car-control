/**
 * Pocket Car Control — Anti-Abuse Feedback & Sanitized Log Gateway (Cloudflare Worker + D1 + Feishu Bitable)
 *
 * Security & Cost Guardrails:
 * 1. Stateless HMAC-SHA256 challenge + 18-bit SHA-256 Proof-of-Work verified in memory before any D1 query.
 * 2. Strict raw request size cap (192 KB) + bounded streaming Gzip decompression (64 KB diag / 256 KB snapshot).
 * 3. Server-side secondary PII redaction on diagnostic text (VIN, phone, plate, MAC, email).
 * 4. One-time challenge replay prevention + salted IP hash rate limits (3/hr, 8/day) + 200/day D1 circuit breaker.
 * 5. Zero R2 dependency: stores Gzip BLOBs in free 5 GB D1 with 128-bit read-token viewer & Feishu Bitable Kanban sync.
 */

const CLIENT_HEADER = "android-v1";
const MAX_RAW_BODY_BYTES = 192 * 1024;
const MAX_DIAG_PLAIN_BYTES = 64 * 1024;
const MAX_SNAP_PLAIN_BYTES = 256 * 1024;
const MAX_SUMMARY_CHARS = 1000;
const MAX_CONTACT_CHARS = 100;
const TICKET_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";

const CATEGORY_LABELS = {
  control: "控车异常",
  wearable: "穿戴断连",
  ble_key: "蓝牙钥匙",
  brand_adapt: "新品牌适配",
  other: "建议与其他",
};

const WEAR_MODE_LABELS = {
  vela: "小米手环/Vela",
  android_watch: "安卓手表APK",
  blueos: "蓝河手表(vivo)",
  zepp: "华米手表(Zepp)",
  auto: "自动(手环/安卓表)",
  none: "未连接",
};

let cachedFeishuToken = "";
let cachedFeishuTokenExpiresAtMs = 0;

export function resetFeishuTokenCacheForTests() {
  cachedFeishuToken = "";
  cachedFeishuTokenExpiresAtMs = 0;
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);
    const path = url.pathname;

    try {
      if (request.method === "GET" && path === "/healthz") {
        return jsonResponse({ ok: true, service: "pcc-feedback-worker" }, 200);
      }

      if (request.method === "GET" && path === "/v1/challenge") {
        return await handleChallenge(request, env);
      }

      if (request.method === "POST" && path === "/v1/submit") {
        return await handleSubmit(request, env, ctx);
      }

      if (request.method === "GET" && path.startsWith("/v1/view/")) {
        const ticketId = decodeURIComponent(path.slice("/v1/view/".length));
        return await handleView(request, url, env, ticketId);
      }

      return jsonResponse({ ok: false, code: "NOT_FOUND", message: "Not Found" }, 404);
    } catch (err) {
      console.error("Unhandled feedback gateway error:", err);
      return jsonResponse(
        { ok: false, code: "INTERNAL_ERROR", message: "服务暂时繁忙，已为您保留本地脱敏日志" },
        500
      );
    }
  },

  async scheduled(event, env, ctx) {
    const nowSec =
      event && typeof event.scheduledTime === "number"
        ? Math.floor(event.scheduledTime / 1000)
        : Math.floor(Date.now() / 1000);
    ctx.waitUntil(pruneExpiredRecords(env, nowSec));
  },
};

async function handleChallenge(request, env) {
  if (request.headers.get("x-pcc-client") !== CLIENT_HEADER) {
    return jsonResponse({ ok: false, code: "FORBIDDEN_CLIENT", message: "非法客户端请求" }, 403);
  }
  const hmacSecret = String(env.POW_HMAC_SECRET || "");
  if (hmacSecret.length < 16) {
    return jsonResponse({ ok: false, code: "MISCONFIGURED", message: "网关密钥未初始化" }, 503);
  }

  const difficulty = clampInt(env.POW_DIFFICULTY, 18, 12, 22);
  const ttlSec = clampInt(env.CHALLENGE_TTL_SEC, 300, 60, 900);
  const nowSec = Math.floor(Date.now() / 1000);
  const ipPrefixHash = await computeIpPrefixHash(getClientIp(request), env.IP_HASH_SALT || "salt");
  const randHex = randomHex(16);
  const payload = `v1.${nowSec}.${ipPrefixHash}.${difficulty}.${randHex}`;
  const sigHex = await hmacSha256Hex(hmacSecret, payload);

  return jsonResponse(
    {
      ok: true,
      challenge: `${payload}.${sigHex}`,
      difficulty,
      expiresIn: ttlSec,
    },
    200
  );
}

async function handleSubmit(request, env, ctx) {
  if (request.headers.get("x-pcc-client") !== CLIENT_HEADER) {
    return jsonResponse({ ok: false, code: "FORBIDDEN_CLIENT", message: "非法客户端请求" }, 403);
  }
  const contentType = (request.headers.get("content-type") || "").toLowerCase();
  if (!contentType.includes("application/json")) {
    return jsonResponse({ ok: false, code: "INVALID_CONTENT_TYPE", message: "请求格式错误" }, 415);
  }

  const declaredLength = Number(request.headers.get("content-length") || "0");
  if (declaredLength > MAX_RAW_BODY_BYTES) {
    return jsonResponse({ ok: false, code: "PAYLOAD_TOO_LARGE", message: "反馈数据包超过体积上限" }, 413);
  }

  const rawBytes = await readStreamBounded(request.body, MAX_RAW_BODY_BYTES);
  if (!rawBytes) {
    return jsonResponse({ ok: false, code: "PAYLOAD_TOO_LARGE", message: "反馈数据包超过 192 KB 上限" }, 413);
  }

  let body;
  try {
    body = JSON.parse(new TextDecoder().decode(rawBytes));
  } catch {
    return jsonResponse({ ok: false, code: "INVALID_JSON", message: "JSON 解析失败" }, 400);
  }

  const hmacSecret = String(env.POW_HMAC_SECRET || "");
  if (hmacSecret.length < 16) {
    return jsonResponse({ ok: false, code: "MISCONFIGURED", message: "网关密钥未初始化" }, 503);
  }

  // Step 1: Pure-memory stateless challenge + PoW check (0 D1 cost on invalid spam)
  const challenge = String(body.challenge || "").trim();
  const nonce = String(body.nonce || "").trim();
  const ttlSec = clampInt(env.CHALLENGE_TTL_SEC, 300, 60, 900);
  const minDifficulty = clampInt(env.POW_DIFFICULTY, 18, 12, 22);
  const nowMs = Date.now();
  const nowSec = Math.floor(nowMs / 1000);
  const clientIp = getClientIp(request);
  const ipPrefixHash = await computeIpPrefixHash(clientIp, env.IP_HASH_SALT || "salt");

  const powCheck = await verifyChallengeAndPow({
    challenge,
    nonce,
    hmacSecret,
    expectedIpPrefixHash: ipPrefixHash,
    nowSec,
    ttlSec,
    minDifficulty,
  });
  if (!powCheck.ok) {
    return jsonResponse({ ok: false, code: powCheck.code, message: powCheck.message }, 403);
  }

  // Step 2: Validate text fields & bounded Gzip payloads
  const summaryRaw = sanitizeControlChars(String(body.summary || "")).trim();
  if (codePointLength(summaryRaw) < 4 || codePointLength(summaryRaw) > MAX_SUMMARY_CHARS) {
    return jsonResponse(
      { ok: false, code: "INVALID_SUMMARY", message: "问题描述需在 4 到 1000 字之间" },
      400
    );
  }
  const summary = redactDiagnosticPii(summaryRaw);
  const contact = sanitizeControlChars(String(body.contact || "")).trim().slice(0, MAX_CONTACT_CHARS);
  const categoryKey = Object.prototype.hasOwnProperty.call(CATEGORY_LABELS, body.category)
    ? body.category
    : "other";
  const wearModeKey = Object.prototype.hasOwnProperty.call(WEAR_MODE_LABELS, body.wearMode)
    ? body.wearMode
    : "none";
  const brandId = sanitizeIdentifier(body.brandId, "UNKNOWN", 40);
  const brandName = sanitizeControlChars(String(body.brandName || brandId)).trim().slice(0, 48);
  const appVersion = sanitizeControlChars(String(body.appVersion || "unknown")).trim().slice(0, 48);
  const wearVersion = sanitizeControlChars(String(body.wearVersion || "")).trim().slice(0, 32);
  const deviceModel = sanitizeControlChars(String(body.deviceModel || "Android")).trim().slice(0, 80);

  let diagGzipBytes = null;
  let diagPlainBytesLen = 0;
  if (body.diagnosticsGzipBase64) {
    const decoded = decodeBase64Bounded(String(body.diagnosticsGzipBase64), 64 * 1024);
    if (!decoded) {
      return jsonResponse({ ok: false, code: "DIAG_TOO_LARGE", message: "运行诊断包超出大小限制" }, 413);
    }
    const inflated = await gunzipBounded(decoded, MAX_DIAG_PLAIN_BYTES);
    if (!inflated) {
      return jsonResponse({ ok: false, code: "DIAG_INVALID_GZIP", message: "运行诊断包解压校验失败或超限" }, 400);
    }
    const cleanedDiagText = redactDiagnosticPii(new TextDecoder().decode(inflated));
    const reencoded = new TextEncoder().encode(cleanedDiagText);
    diagPlainBytesLen = reencoded.byteLength;
    diagGzipBytes = await gzipBytes(reencoded);
  }

  let snapGzipBytes = null;
  let snapPlainBytesLen = 0;
  if (body.snapshotGzipBase64) {
    const decoded = decodeBase64Bounded(String(body.snapshotGzipBase64), 160 * 1024);
    if (!decoded) {
      return jsonResponse({ ok: false, code: "SNAP_TOO_LARGE", message: "组件快照包超出大小限制" }, 413);
    }
    const inflated = await gunzipBounded(decoded, MAX_SNAP_PLAIN_BYTES);
    if (!inflated) {
      return jsonResponse({ ok: false, code: "SNAP_INVALID_GZIP", message: "组件快照解压校验失败或超限" }, 400);
    }
    let parsedSnap;
    try {
      parsedSnap = JSON.parse(new TextDecoder().decode(inflated));
    } catch {
      return jsonResponse({ ok: false, code: "SNAP_INVALID_JSON", message: "组件快照 JSON 结构无效" }, 400);
    }
    if (!parsedSnap || typeof parsedSnap !== "object" || parsedSnap.schema !== "pcc-widget-snapshot/v1") {
      return jsonResponse({ ok: false, code: "SNAP_INVALID_SCHEMA", message: "组件快照版本不匹配" }, 400);
    }
    snapPlainBytesLen = inflated.byteLength;
    snapGzipBytes = decoded;
  }

  // Step 3: D1 Replay Guard, Per-IP Cap & Global Daily Circuit Breaker
  const dayUtc = formatDayUtc(nowMs);
  const ipDayHash = (await sha256Hex(`${clientIp}|${dayUtc}|${env.IP_HASH_SALT || "salt"}`)).slice(0, 16);
  const dailyGlobalCap = clampInt(env.DAILY_GLOBAL_CAP, 200, 1, 5000);
  const perIpHourlyCap = clampInt(env.PER_IP_HOURLY_CAP, 3, 1, 100);
  const perIpDailyCap = clampInt(env.PER_IP_DAILY_CAP, 8, 1, 200);

  // Opportunistically clean expired challenges
  await env.DB.prepare("DELETE FROM used_challenges WHERE expires_at < ?1").bind(nowSec).run();

  try {
    await env.DB.prepare("INSERT INTO used_challenges (challenge_id, expires_at) VALUES (?1, ?2)")
      .bind(powCheck.challengeId, powCheck.issuedAtSec + ttlSec + 60)
      .run();
  } catch {
    return jsonResponse({ ok: false, code: "CHALLENGE_REPLAYED", message: "请勿重复提交同一校验凭证" }, 409);
  }

  const quotaRow = await env.DB.prepare("SELECT accepted_count FROM daily_quota WHERE day_utc = ?1")
    .bind(dayUtc)
    .first();
  const currentDailyCount = quotaRow ? Number(quotaRow.accepted_count || 0) : 0;
  if (currentDailyCount >= dailyGlobalCap) {
    return jsonResponse(
      {
        ok: false,
        code: "DAILY_CAP_REACHED",
        message: "今日在线反馈通道已满，已自动复制脱敏诊断包，欢迎直接在交流群粘贴反馈",
      },
      429
    );
  }

  const ipCounts = await env.DB.prepare(
    "SELECT COUNT(*) AS day_total, SUM(CASE WHEN created_at >= ?3 THEN 1 ELSE 0 END) AS hour_total FROM feedback_items WHERE day_utc = ?1 AND ip_day_hash = ?2"
  )
    .bind(dayUtc, ipDayHash, nowSec - 3600)
    .first();

  if (Number(ipCounts?.hour_total || 0) >= perIpHourlyCap || Number(ipCounts?.day_total || 0) >= perIpDailyCap) {
    return jsonResponse(
      {
        ok: false,
        code: "IP_RATE_LIMITED",
        message: "提交过于频繁，请稍后再试或直接将已复制的诊断包发至交流群",
      },
      429
    );
  }

  await env.DB.prepare(
    "INSERT INTO daily_quota (day_utc, accepted_count) VALUES (?1, 1) ON CONFLICT(day_utc) DO UPDATE SET accepted_count = accepted_count + 1"
  )
    .bind(dayUtc)
    .run();

  const feedbackId = generateTicketId(nowMs);
  const readToken = randomHex(16);
  const readTokenHash = await sha256Hex(readToken);

  await env.DB.prepare(
    `INSERT INTO feedback_items (
      id, created_at, day_utc, category, brand_id, brand_name, wear_mode,
      app_version, wear_version, device_model, summary, contact,
      ip_day_hash, read_token_hash, diag_txt_gzip, diag_txt_bytes,
      snap_json_gzip, snap_json_bytes, sync_status
    ) VALUES (?1, ?2, ?3, ?4, ?5, ?6, ?7, ?8, ?9, ?10, ?11, ?12, ?13, ?14, ?15, ?16, ?17, ?18, 'pending')`
  )
    .bind(
      feedbackId,
      nowSec,
      dayUtc,
      categoryKey,
      brandId,
      brandName,
      wearModeKey,
      appVersion,
      wearVersion,
      deviceModel,
      summary,
      contact,
      ipDayHash,
      readTokenHash,
      diagGzipBytes,
      diagPlainBytesLen,
      snapGzipBytes,
      snapPlainBytesLen
    )
    .run();

  const baseUrl = String(env.PUBLIC_BASE_URL || new URL(request.url).origin).replace(/\/+$/, "");
  const viewUrl = `${baseUrl}/v1/view/${encodeURIComponent(feedbackId)}?t=${readToken}`;

  const syncTask = syncToFeishuKanbanAndBot(env, {
    feedbackId,
    createdAtMs: nowMs,
    categoryLabel: CATEGORY_LABELS[categoryKey],
    brandDisplay: brandName && brandName !== brandId ? `${brandName} (${brandId})` : brandId,
    wearModeLabel: WEAR_MODE_LABELS[wearModeKey],
    versionDisplay: wearVersion ? `Phone ${appVersion} / Wear ${wearVersion}` : `Phone ${appVersion}`,
    deviceModel,
    summary,
    contact,
    viewUrl,
    hasDiag: diagPlainBytesLen > 0,
    diagBytes: diagPlainBytesLen,
    hasSnapshot: snapPlainBytesLen > 0,
    snapBytes: snapPlainBytesLen,
  });

  if (ctx && typeof ctx.waitUntil === "function") {
    ctx.waitUntil(syncTask);
  } else {
    await syncTask;
  }

  return jsonResponse(
    {
      ok: true,
      feedbackId,
      message: `提交成功！如需在群内跟进，请发送反馈单号 ${feedbackId}`,
    },
    200
  );
}

async function handleView(_request, url, env, ticketId) {
  const token = String(url.searchParams.get("t") || "").trim();
  if (!ticketId || !/^[0-9a-f]{32}$/i.test(token)) {
    return new Response("Not Found", { status: 404 });
  }
  const row = await env.DB.prepare(
    `SELECT id, created_at, category, brand_id, brand_name, wear_mode, app_version, wear_version,
            device_model, summary, contact, read_token_hash, diag_txt_gzip, diag_txt_bytes,
            snap_json_gzip, snap_json_bytes, blobs_purged_at
     FROM feedback_items WHERE id = ?1`
  )
    .bind(ticketId)
    .first();

  if (!row) {
    return new Response("Not Found", { status: 404 });
  }

  const candidateHash = await sha256Hex(token.toLowerCase());
  if (!timingSafeEqualAscii(candidateHash, String(row.read_token_hash || ""))) {
    return new Response("Not Found", { status: 404 });
  }

  const rawMode = url.searchParams.get("raw");
  const secHeaders = {
    "Cache-Control": "private, no-store",
    "X-Robots-Tag": "noindex, nofollow",
    "X-Content-Type-Options": "nosniff",
  };
  const retentionDays = clampInt(env.BLOB_RETENTION_DAYS, 90, 7, 365);
  const isPurged = row.blobs_purged_at != null;
  const purgedIso = isPurged ? formatUtcTimestamp(Number(row.blobs_purged_at)) : "";
  const diagExpired = !row.diag_txt_gzip && Number(row.diag_txt_bytes || 0) > 0;
  const snapExpired = !row.snap_json_gzip && Number(row.snap_json_bytes || 0) > 0;

  if (rawMode === "diag") {
    if (!row.diag_txt_gzip) {
      if (diagExpired) {
        const suffix = purgedIso ? `（清理时间：${purgedIso}）` : "";
        return new Response(
          `运行诊断包已超过 ${retentionDays} 天保留期并自动清理（已过期），工单摘要已保留${suffix}。`,
          {
            status: 410,
            headers: {
              ...secHeaders,
              "Content-Type": "text/plain; charset=utf-8",
            },
          }
        );
      }
      return new Response("No diagnostics bundle attached", {
        status: 404,
        headers: {
          ...secHeaders,
          "Content-Type": "text/plain; charset=utf-8",
        },
      });
    }
    const plain = await gunzipBounded(toUint8Array(row.diag_txt_gzip), MAX_DIAG_PLAIN_BYTES + 4096);
    return new Response(plain || new Uint8Array(), {
      status: 200,
      headers: {
        ...secHeaders,
        "Content-Type": "text/plain; charset=utf-8",
        "Content-Disposition": `attachment; filename="pcc-${row.id}-diagnostics.txt"`,
      },
    });
  }

  if (rawMode === "snap") {
    if (!row.snap_json_gzip) {
      if (snapExpired) {
        const suffix = purgedIso ? `（清理时间：${purgedIso}）` : "";
        return new Response(
          `组件快照已超过 ${retentionDays} 天保留期并自动清理（已过期），工单摘要已保留${suffix}。`,
          {
            status: 410,
            headers: {
              ...secHeaders,
              "Content-Type": "text/plain; charset=utf-8",
            },
          }
        );
      }
      return new Response("No widget snapshot attached", {
        status: 404,
        headers: {
          ...secHeaders,
          "Content-Type": "text/plain; charset=utf-8",
        },
      });
    }
    const plain = await gunzipBounded(toUint8Array(row.snap_json_gzip), MAX_SNAP_PLAIN_BYTES + 4096);
    return new Response(plain || new Uint8Array(), {
      status: 200,
      headers: {
        ...secHeaders,
        "Content-Type": "application/json; charset=utf-8",
        "Content-Disposition": `attachment; filename="pcc-snapshot-${row.brand_id.toLowerCase()}-${row.id}.pccsnap.json"`,
      },
    });
  }

  let diagText = "（车主未勾选运行诊断包）";
  if (row.diag_txt_gzip) {
    const plain = await gunzipBounded(toUint8Array(row.diag_txt_gzip), MAX_DIAG_PLAIN_BYTES + 4096);
    if (plain) diagText = new TextDecoder().decode(plain);
  } else if (diagExpired) {
    const suffix = purgedIso ? `（清理时间：${purgedIso}）` : "";
    diagText = `（运行诊断包已超过 ${retentionDays} 天保留期并自动清理，已过期${suffix}；工单摘要元数据仍保留）`;
  }

  const createdIso = formatUtcTimestamp(Number(row.created_at));
  const diagUrl = `${url.pathname}?t=${encodeURIComponent(token)}&raw=diag`;
  const snapUrl = `${url.pathname}?t=${encodeURIComponent(token)}&raw=snap`;
  const html = renderDiagnosticViewerHtml({
    row,
    createdIso,
    diagText,
    diagUrl: row.diag_txt_gzip ? diagUrl : "",
    snapUrl: row.snap_json_gzip ? snapUrl : "",
    retentionDays,
    isPurged,
    purgedIso,
    diagExpired,
    snapExpired,
  });

  return new Response(html, {
    status: 200,
    headers: {
      ...secHeaders,
      "Content-Type": "text/html; charset=utf-8",
      "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'",
    },
  });
}

async function syncToFeishuKanbanAndBot(env, item) {
  let status = "skipped";
  let syncError = "";

  const hasBitableConfig =
    env.FEISHU_APP_ID &&
    env.FEISHU_APP_SECRET &&
    env.FEISHU_BITABLE_APP_TOKEN &&
    env.FEISHU_BITABLE_TABLE_ID;

  if (hasBitableConfig) {
    try {
      const token = await getFeishuTenantAccessToken(env);
      const recordFields = {
        反馈单号: item.feedbackId,
        提交时间: item.createdAtMs,
        问题分类: item.categoryLabel,
        车辆品牌: item.brandDisplay,
        穿戴通道: item.wearModeLabel,
        App与表端版本: item.versionDisplay,
        手机机型与系统: item.deviceModel,
        问题描述: item.summary,
        联系方式: item.contact || "未留",
        诊断与快照详情: {
          text: item.hasSnapshot ? "查看诊断日志与组件快照" : "查看完整脱敏日志",
          link: item.viewUrl,
        },
        包含组件快照: item.hasSnapshot ? "是" : "否",
        处理状态: "待排查",
      };

      const bitableUrl = `https://open.feishu.cn/open-apis/bitable/v1/apps/${encodeURIComponent(
        env.FEISHU_BITABLE_APP_TOKEN
      )}/tables/${encodeURIComponent(env.FEISHU_BITABLE_TABLE_ID)}/records`;

      const resp = await fetch(bitableUrl, {
        method: "POST",
        headers: {
          Authorization: `Bearer ${token}`,
          "Content-Type": "application/json; charset=utf-8",
        },
        body: JSON.stringify({ fields: recordFields }),
      });
      const data = await resp.json();
      if (!resp.ok || data.code !== 0) {
        throw new Error(`Feishu Bitable error ${data.code || resp.status}: ${data.msg || "unknown"}`);
      }
      status = "synced";
    } catch (err) {
      status = "failed";
      syncError = String(err?.message || err).slice(0, 240);
      console.error("Feishu Bitable sync failed:", syncError);
    }
  }

  if (env.FEISHU_BOT_WEBHOOK_URL) {
    try {
      await pushFeishuBotCard(env, item);
    } catch (err) {
      console.error("Feishu bot card push failed:", err);
    }
  }

  try {
    await env.DB.prepare("UPDATE feedback_items SET sync_status = ?1, sync_error = ?2 WHERE id = ?3")
      .bind(status, syncError, item.feedbackId)
      .run();
  } catch (err) {
    console.error("Failed to update D1 sync_status:", err);
  }
}

async function getFeishuTenantAccessToken(env) {
  const nowMs = Date.now();
  if (cachedFeishuToken && nowMs + 60_000 < cachedFeishuTokenExpiresAtMs) {
    return cachedFeishuToken;
  }
  const resp = await fetch("https://open.feishu.cn/open-apis/auth/v3/tenant_access_token/internal", {
    method: "POST",
    headers: { "Content-Type": "application/json; charset=utf-8" },
    body: JSON.stringify({
      app_id: env.FEISHU_APP_ID,
      app_secret: env.FEISHU_APP_SECRET,
    }),
  });
  const data = await resp.json();
  if (!resp.ok || data.code !== 0 || !data.tenant_access_token) {
    throw new Error(`Feishu auth failed ${data.code || resp.status}: ${data.msg || "no token"}`);
  }
  cachedFeishuToken = data.tenant_access_token;
  const expireSec = Math.max(300, Number(data.expire || 7200) - 600);
  cachedFeishuTokenExpiresAtMs = nowMs + expireSec * 1000;
  return cachedFeishuToken;
}

async function pushFeishuBotCard(env, item) {
  const payload = {
    msg_type: "interactive",
    card: {
      header: {
        template: item.categoryLabel === "新品牌适配" ? "wathet" : "turquoise",
        title: {
          tag: "plain_text",
          content: `[${item.categoryLabel}] ${item.feedbackId} · ${item.brandDisplay}`,
        },
      },
      elements: [
        {
          tag: "div",
          text: {
            tag: "lark_md",
            content:
              `**问题描述**：${escapeLarkMd(item.summary)}\n` +
              `**环境版本**：${escapeLarkMd(item.versionDisplay)} ｜ ${escapeLarkMd(item.wearModeLabel)}\n` +
              `**手机机型**：${escapeLarkMd(item.deviceModel)}\n` +
              `**附带产物**：诊断包 ${item.hasDiag ? `${Math.ceil(item.diagBytes / 1024)} KB` : "无"} ｜ 组件快照 ${
                item.hasSnapshot ? `${Math.ceil(item.snapBytes / 1024)} KB` : "无"
              }` +
              (item.contact ? `\n**联系方式**：${escapeLarkMd(item.contact)}` : ""),
          },
        },
        {
          tag: "action",
          actions: [
            {
              tag: "button",
              text: {
                tag: "plain_text",
                content: item.hasSnapshot ? "查看脱敏日志 & 下载组件快照" : "查看完整脱敏日志",
              },
              type: "primary",
              url: item.viewUrl,
            },
          ],
        },
      ],
    },
  };

  if (env.FEISHU_BOT_SIGN_SECRET) {
    const timestamp = String(Math.floor(Date.now() / 1000));
    const stringToSign = `${timestamp}\n${env.FEISHU_BOT_SIGN_SECRET}`;
    const key = await crypto.subtle.importKey(
      "raw",
      new TextEncoder().encode(stringToSign),
      { name: "HMAC", hash: "SHA-256" },
      false,
      ["sign"]
    );
    const sigBuf = await crypto.subtle.sign("HMAC", key, new Uint8Array(0));
    payload.timestamp = timestamp;
    payload.sign = uint8ToBase64(new Uint8Array(sigBuf));
  }

  await fetch(env.FEISHU_BOT_WEBHOOK_URL, {
    method: "POST",
    headers: { "Content-Type": "application/json; charset=utf-8" },
    body: JSON.stringify(payload),
  });
}

export async function pruneExpiredRecords(env, nowSec = Math.floor(Date.now() / 1000)) {
  const retentionDays = clampInt(env.BLOB_RETENTION_DAYS, 90, 7, 365);
  const cutoffSec = nowSec - retentionDays * 86400;
  const purgeResult = await env.DB.prepare(
    "UPDATE feedback_items SET diag_txt_gzip = NULL, snap_json_gzip = NULL, blobs_purged_at = ?2 WHERE created_at < ?1 AND (diag_txt_gzip IS NOT NULL OR snap_json_gzip IS NOT NULL)"
  )
    .bind(cutoffSec, nowSec)
    .run();
  const challengeResult = await env.DB.prepare("DELETE FROM used_challenges WHERE expires_at < ?1")
    .bind(nowSec)
    .run();
  const purgedCount = Number(purgeResult?.meta?.changes || 0);
  const deletedChallenges = Number(challengeResult?.meta?.changes || 0);
  console.log(
    `[pruneExpiredRecords] retentionDays=${retentionDays} purgedRows=${purgedCount} deletedChallenges=${deletedChallenges}`
  );
  return { retentionDays, cutoffSec, purgedCount, deletedChallenges };
}

export async function verifyChallengeAndPow({
  challenge,
  nonce,
  hmacSecret,
  expectedIpPrefixHash,
  nowSec,
  ttlSec,
  minDifficulty,
}) {
  if (!challenge || !nonce || nonce.length > 32 || !/^[0-9A-Za-z_-]+$/.test(nonce)) {
    return { ok: false, code: "INVALID_POW_INPUT", message: "算力校验参数缺失" };
  }
  const parts = challenge.split(".");
  if (parts.length !== 6 || parts[0] !== "v1") {
    return { ok: false, code: "MALFORMED_CHALLENGE", message: "校验令牌格式错误" };
  }
  const [ver, tsStr, ipHash, diffStr, randHex, sigHex] = parts;
  const issuedAtSec = Number(tsStr);
  const difficulty = Number(diffStr);
  if (!Number.isInteger(issuedAtSec) || !Number.isInteger(difficulty) || difficulty < minDifficulty) {
    return { ok: false, code: "INVALID_CHALLENGE_META", message: "校验令牌难度不满足要求" };
  }
  if (nowSec < issuedAtSec - 30 || nowSec - issuedAtSec > ttlSec) {
    return { ok: false, code: "CHALLENGE_EXPIRED", message: "校验令牌已过期，请重新点击提交" };
  }
  if (ipHash !== expectedIpPrefixHash) {
    return { ok: false, code: "CHALLENGE_IP_MISMATCH", message: "网络切换导致令牌失效，请重试" };
  }

  const unsigned = `${ver}.${tsStr}.${ipHash}.${diffStr}.${randHex}`;
  const expectedSig = await hmacSha256Hex(hmacSecret, unsigned);
  if (!timingSafeEqualAscii(sigHex.toLowerCase(), expectedSig)) {
    return { ok: false, code: "CHALLENGE_BAD_SIGNATURE", message: "校验令牌签名无效" };
  }

  const hashBuf = await crypto.subtle.digest(
    "SHA-256",
    new TextEncoder().encode(`${challenge}:${nonce}`)
  );
  if (!hasLeadingZeroBits(new Uint8Array(hashBuf), difficulty)) {
    return { ok: false, code: "POW_INSUFFICIENT", message: "算力校验未通过" };
  }

  return {
    ok: true,
    challengeId: `${tsStr}.${randHex}`,
    issuedAtSec,
  };
}

export function hasLeadingZeroBits(bytes, zeroBits) {
  const fullBytes = Math.floor(zeroBits / 8);
  const remBits = zeroBits % 8;
  for (let i = 0; i < fullBytes; i++) {
    if (bytes[i] !== 0) return false;
  }
  if (remBits > 0) {
    const mask = 0xff << (8 - remBits);
    if ((bytes[fullBytes] & mask) !== 0) return false;
  }
  return true;
}

export function redactDiagnosticPii(text) {
  if (!text) return "";
  return text
    .replace(
      /(?<![A-Za-z0-9])(?=[A-HJ-NPR-Z0-9]*[A-HJ-NPR-Z])(?=[A-HJ-NPR-Z0-9]*[0-9])[A-HJ-NPR-Z0-9]{17}(?![A-Za-z0-9])/gi,
      "<VIN>"
    )
    .replace(/(?<![A-Za-z0-9])(?:[0-9a-f]{2}[:-]){5}[0-9a-f]{2}(?![A-Za-z0-9])/gi, "<MAC>")
    .replace(/(?<!\d)(?:\+?86[-\s]?)?1[3-9]\d[-\s]?\d{4}[-\s]?\d{4}(?!\d)/g, "<PHONE>")
    .replace(
      /[京津沪渝冀豫云辽黑湘皖鲁新苏浙赣鄂桂甘晋蒙陕吉闽贵粤青藏川宁琼使领][A-HJ-NP-Z](?:[·•\-\s])?[A-HJ-NP-Z0-9]{4,5}[A-HJ-NP-Z0-9挂学警港澳DF]/g,
      "<PLATE>"
    );
}

function renderDiagnosticViewerHtml({
  row,
  createdIso,
  diagText,
  diagUrl,
  snapUrl,
  retentionDays = 90,
  isPurged = false,
  purgedIso = "",
  diagExpired = false,
  snapExpired = false,
}) {
  const esc = escapeHtml;
  const catLabel = CATEGORY_LABELS[row.category] || row.category;
  const wearLabel = WEAR_MODE_LABELS[row.wear_mode] || row.wear_mode;
  return `<!DOCTYPE html>
<html lang="zh-CN">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="robots" content="noindex, nofollow">
<title>${esc(row.id)} · 口袋车控脱敏诊断详情</title>
<style>
  body { margin: 0; padding: 28px 20px 56px; background: #0f172a; color: #e2e8f0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; line-height: 1.58; }
  .wrap { max-width: 940px; margin: 0 auto; }
  h1 { margin: 0 0 8px; font-size: 22px; color: #f8fafc; }
  .meta { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 10px 18px; padding: 14px 16px; background: #1e293b; border-radius: 10px; font-size: 13.5px; margin-top: 14px; }
  .meta b { color: #94a3b8; font-weight: 500; }
  .summary { margin-top: 16px; padding: 14px 16px; background: #172554; border-left: 3px solid #38bdf8; border-radius: 8px; white-space: pre-wrap; font-size: 14.5px; }
  .actions { display: flex; flex-wrap: wrap; gap: 10px; margin-top: 16px; }
  a.btn { display: inline-block; padding: 8px 14px; border-radius: 8px; background: #0284c7; color: #fff; text-decoration: none; font-size: 13.5px; font-weight: 600; }
  a.btn.secondary { background: #334155; }
  .expired-badge { display: inline-block; padding: 8px 14px; border-radius: 8px; background: #1e293b; border: 1px solid #475569; color: #cbd5e1; font-size: 13.5px; }
  pre { margin-top: 18px; padding: 16px; background: #020617; border: 1px solid #1e293b; border-radius: 10px; overflow-x: auto; font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace; font-size: 12.5px; line-height: 1.52; color: #cbd5e1; white-space: pre-wrap; word-break: break-word; }
</style>
</head>
<body>
<div class="wrap">
  <h1>${esc(row.id)} · ${esc(catLabel)}</h1>
  <div class="meta">
    <div><b>提交时间：</b>${esc(createdIso)}</div>
    <div><b>车辆品牌：</b>${esc(row.brand_name || row.brand_id)} (${esc(row.brand_id)})</div>
    <div><b>穿戴通道：</b>${esc(wearLabel)}</div>
    <div><b>软件版本：</b>Phone ${esc(row.app_version)}${row.wear_version ? ` / Wear ${esc(row.wear_version)}` : ""}</div>
    <div><b>手机机型：</b>${esc(row.device_model)}</div>
    <div><b>联系方式：</b>${esc(row.contact || "未填写")}</div>
    ${isPurged || diagExpired || snapExpired ? `<div><b>归档状态：</b>已过期清理${purgedIso ? `（${esc(purgedIso)}）` : `（超过 ${esc(retentionDays)} 天）`}</div>` : ""}
  </div>
  <div class="summary">${esc(row.summary)}</div>
  <div class="actions">
    ${diagUrl ? `<a class="btn" href="${esc(diagUrl)}">下载运行诊断包 (.txt, ${Math.ceil(Number(row.diag_txt_bytes) / 1024)} KB)</a>` : diagExpired ? `<span class="expired-badge">运行诊断包已过期清理（原 ${Math.ceil(Number(row.diag_txt_bytes) / 1024)} KB）</span>` : ""}
    ${snapUrl ? `<a class="btn secondary" href="${esc(snapUrl)}">下载组件适配快照 (.pccsnap.json, ${Math.ceil(Number(row.snap_json_bytes) / 1024)} KB)</a>` : snapExpired ? `<span class="expired-badge">组件适配快照已过期清理（原 ${Math.ceil(Number(row.snap_json_bytes) / 1024)} KB）</span>` : ""}
  </div>
  <pre>${esc(diagText)}</pre>
</div>
</body>
</html>`;
}

function getClientIp(request) {
  return request.headers.get("cf-connecting-ip") || "0.0.0.0";
}

async function computeIpPrefixHash(ip, salt) {
  let prefix = ip;
  if (ip.includes(".")) {
    prefix = ip.split(".").slice(0, 3).join(".");
  } else if (ip.includes(":")) {
    prefix = ip.split(":").slice(0, 4).join(":");
  }
  return (await sha256Hex(`${prefix}|${salt}`)).slice(0, 8);
}

function generateTicketId(nowMs) {
  const d = new Date(nowMs);
  const yy = String(d.getUTCFullYear()).slice(-2);
  const mm = String(d.getUTCMonth() + 1).padStart(2, "0");
  const dd = String(d.getUTCDate()).padStart(2, "0");
  const rnd = new Uint8Array(4);
  crypto.getRandomValues(rnd);
  let suffix = "";
  for (let i = 0; i < 4; i++) {
    suffix += TICKET_ALPHABET[rnd[i] % TICKET_ALPHABET.length];
  }
  return `FB-${yy}${mm}${dd}-${suffix}`;
}

function formatDayUtc(nowMs) {
  return new Date(nowMs).toISOString().slice(0, 10);
}

function formatUtcTimestamp(sec) {
  return new Date(sec * 1000).toISOString().replace("T", " ").slice(0, 19) + " UTC";
}

function randomHex(byteCount) {
  const buf = new Uint8Array(byteCount);
  crypto.getRandomValues(buf);
  return uint8ToHex(buf);
}

async function sha256Hex(input) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
  return uint8ToHex(new Uint8Array(digest));
}

async function hmacSha256Hex(secret, message) {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"]
  );
  const sig = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(message));
  return uint8ToHex(new Uint8Array(sig));
}

function uint8ToHex(bytes) {
  let out = "";
  for (let i = 0; i < bytes.length; i++) {
    out += bytes[i].toString(16).padStart(2, "0");
  }
  return out;
}

function uint8ToBase64(bytes) {
  let bin = "";
  for (let i = 0; i < bytes.length; i++) {
    bin += String.fromCharCode(bytes[i]);
  }
  return btoa(bin);
}

function decodeBase64Bounded(b64, maxBytes) {
  const trimmed = b64.trim();
  if (!trimmed || trimmed.length > Math.ceil(maxBytes * 1.4) + 16) return null;
  try {
    const bin = atob(trimmed);
    if (bin.length > maxBytes) return null;
    const out = new Uint8Array(bin.length);
    for (let i = 0; i < bin.length; i++) out[i] = bin.charCodeAt(i);
    return out;
  } catch {
    return null;
  }
}

async function readStreamBounded(stream, maxBytes) {
  if (!stream) return new Uint8Array(0);
  const reader = stream.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      total += value.byteLength;
      if (total > maxBytes) {
        await reader.cancel();
        return null;
      }
      chunks.push(value);
    }
  } finally {
    reader.releaseLock();
  }
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const c of chunks) {
    merged.set(c, offset);
    offset += c.byteLength;
  }
  return merged;
}

async function gunzipBounded(compressedBytes, maxPlainBytes) {
  try {
    const ds = new DecompressionStream("gzip");
    const blobStream = new Blob([compressedBytes]).stream().pipeThrough(ds);
    return await readStreamBounded(blobStream, maxPlainBytes);
  } catch {
    return null;
  }
}

async function gzipBytes(plainBytes) {
  const cs = new CompressionStream("gzip");
  const stream = new Blob([plainBytes]).stream().pipeThrough(cs);
  const buf = await new Response(stream).arrayBuffer();
  return new Uint8Array(buf);
}

function toUint8Array(val) {
  if (val instanceof Uint8Array) return val;
  if (val instanceof ArrayBuffer) return new Uint8Array(val);
  if (Array.isArray(val)) return new Uint8Array(val);
  return new Uint8Array(0);
}

function timingSafeEqualAscii(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) {
    diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  }
  return diff === 0;
}

function clampInt(raw, fallback, min, max) {
  const n = Number.parseInt(String(raw ?? ""), 10);
  if (Number.isNaN(n)) return fallback;
  return Math.max(min, Math.min(max, n));
}

function sanitizeControlChars(str) {
  return str.replace(/[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]/g, "");
}

function sanitizeIdentifier(raw, fallback, maxLen) {
  const cleaned = String(raw || "")
    .trim()
    .replace(/[^A-Za-z0-9_.-]/g, "")
    .slice(0, maxLen);
  return cleaned || fallback;
}

function codePointLength(str) {
  return Array.from(str).length;
}

function escapeHtml(str) {
  return String(str ?? "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");
}

function escapeLarkMd(str) {
  return String(str ?? "").replace(/[<>*~`]/g, "\\$&");
}

function jsonResponse(payload, status) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}
