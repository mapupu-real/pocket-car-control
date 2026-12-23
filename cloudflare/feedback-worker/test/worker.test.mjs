import { webcrypto } from "node:crypto";
if (!globalThis.crypto) globalThis.crypto = webcrypto;
import test from "node:test";
import assert from "node:assert/strict";
import worker, {
  hasLeadingZeroBits,
  pruneExpiredRecords,
  redactDiagnosticPii,
  resetFeishuTokenCacheForTests,
} from "../src/index.mjs";

class FakeD1 {
  constructor() {
    this.items = new Map();
    this.dailyQuota = new Map();
    this.usedChallenges = new Map();
  }

  prepare(sql) {
    const db = this;
    return {
      _args: [],
      bind(...args) {
        this._args = args;
        return this;
      },
      async run() {
        const s = sql.trim();
        if (s.startsWith("DELETE FROM used_challenges")) {
          const cutoff = this._args[0];
          let changes = 0;
          for (const [k, v] of db.usedChallenges.entries()) {
            if (v < cutoff) {
              db.usedChallenges.delete(k);
              changes++;
            }
          }
          return { success: true, meta: { changes } };
        }
        if (s.startsWith("INSERT INTO used_challenges")) {
          const [id, exp] = this._args;
          if (db.usedChallenges.has(id)) throw new Error("UNIQUE constraint failed");
          db.usedChallenges.set(id, exp);
          return { success: true };
        }
        if (s.startsWith("INSERT INTO daily_quota")) {
          const [day] = this._args;
          db.dailyQuota.set(day, (db.dailyQuota.get(day) || 0) + 1);
          return { success: true };
        }
        if (s.startsWith("INSERT INTO feedback_items")) {
          const [
            id,
            created_at,
            day_utc,
            category,
            brand_id,
            brand_name,
            wear_mode,
            app_version,
            wear_version,
            device_model,
            summary,
            contact,
            ip_day_hash,
            read_token_hash,
            diag_txt_gzip,
            diag_txt_bytes,
            snap_json_gzip,
            snap_json_bytes,
          ] = this._args;
          db.items.set(id, {
            id,
            created_at,
            day_utc,
            category,
            brand_id,
            brand_name,
            wear_mode,
            app_version,
            wear_version,
            device_model,
            summary,
            contact,
            ip_day_hash,
            read_token_hash,
            diag_txt_gzip,
            diag_txt_bytes,
            snap_json_gzip,
            snap_json_bytes,
            blobs_purged_at: null,
            sync_status: "pending",
            sync_error: "",
          });
          return { success: true };
        }
        if (s.startsWith("UPDATE feedback_items SET sync_status")) {
          const [status, err, id] = this._args;
          const row = db.items.get(id);
          if (row) {
            row.sync_status = status;
            row.sync_error = err;
          }
          return { success: true, meta: { changes: row ? 1 : 0 } };
        }
        if (s.startsWith("UPDATE feedback_items SET diag_txt_gzip = NULL")) {
          const [cutoffSec, purgedAtSec] = this._args;
          let changes = 0;
          for (const row of db.items.values()) {
            if (
              row.created_at < cutoffSec &&
              (row.diag_txt_gzip !== null || row.snap_json_gzip !== null)
            ) {
              row.diag_txt_gzip = null;
              row.snap_json_gzip = null;
              row.blobs_purged_at = purgedAtSec;
              changes++;
            }
          }
          return { success: true, meta: { changes } };
        }
        return { success: true };
      },
      async first() {
        const s = sql.trim();
        if (s.startsWith("SELECT accepted_count FROM daily_quota")) {
          const [day] = this._args;
          if (!db.dailyQuota.has(day)) return null;
          return { accepted_count: db.dailyQuota.get(day) };
        }
        if (s.startsWith("SELECT COUNT(*) AS day_total")) {
          const [day, ipHash, hourCutoff] = this._args;
          let dayTotal = 0;
          let hourTotal = 0;
          for (const item of db.items.values()) {
            if (item.day_utc === day && item.ip_day_hash === ipHash) {
              dayTotal++;
              if (item.created_at >= hourCutoff) hourTotal++;
            }
          }
          return { day_total: dayTotal, hour_total: hourTotal };
        }
        if (s.includes("FROM feedback_items WHERE id = ?1")) {
          return db.items.get(this._args[0]) || null;
        }
        return null;
      },
    };
  }
}

async function gzipToBase64(text) {
  const bytes = new TextEncoder().encode(text);
  const cs = new CompressionStream("gzip");
  const stream = new Blob([bytes]).stream().pipeThrough(cs);
  const buf = new Uint8Array(await new Response(stream).arrayBuffer());
  return Buffer.from(buf).toString("base64");
}

async function solvePow(challenge, difficulty) {
  for (let i = 0; i < 2_000_000; i++) {
    const nonce = String(i);
    const digest = await crypto.subtle.digest(
      "SHA-256",
      new TextEncoder().encode(`${challenge}:${nonce}`)
    );
    if (hasLeadingZeroBits(new Uint8Array(digest), difficulty)) {
      return nonce;
    }
  }
  throw new Error("PoW failed to converge");
}

function baseEnv(db, extra = {}) {
  return {
    DB: db,
    PUBLIC_BASE_URL: "https://feedback.otrong.com",
    POW_HMAC_SECRET: "unit-test-hmac-secret-0123456789abcdef",
    IP_HASH_SALT: "unit-test-ip-salt-0123456789abcdef",
    POW_DIFFICULTY: "12", // fast 12-bit (~4096 hashes) for unit tests
    CHALLENGE_TTL_SEC: "300",
    DAILY_GLOBAL_CAP: "2",
    PER_IP_HOURLY_CAP: "3",
    PER_IP_DAILY_CAP: "8",
    ...extra,
  };
}

test("redactDiagnosticPii strips VIN, MAC, mainland mobile phone, and license plate", () => {
  const dirty =
    "VIN=LNBSCU3H9PD123456 MAC=AA:BB:CC:11:22:33 phone=13812345678 plate=粤B12345D ok";
  const cleaned = redactDiagnosticPii(dirty);
  assert.equal(cleaned, "VIN=<VIN> MAC=<MAC> phone=<PHONE> plate=<PLATE> ok");
});

test("end-to-end challenge, PoW, Feishu Bitable Kanban sync, read-only viewer & replay/breaker guards", async () => {
  resetFeishuTokenCacheForTests();
  const db = new FakeD1();
  const feishuCalls = [];
  const originalFetch = globalThis.fetch;

  globalThis.fetch = async (url, init) => {
    const u = String(url);
    feishuCalls.push({ url: u, body: init?.body ? JSON.parse(init.body) : null });
    if (u.includes("/auth/v3/tenant_access_token/internal")) {
      return new Response(
        JSON.stringify({ code: 0, tenant_access_token: "t-mock-feishu-token", expire: 7200 }),
        { status: 200 }
      );
    }
    if (u.includes("/bitable/v1/apps/")) {
      return new Response(
        JSON.stringify({ code: 0, data: { record: { record_id: "rec_123" } } }),
        { status: 200 }
      );
    }
    if (u.includes("open.feishu.cn/open-apis/bot/v2/hook/")) {
      return new Response(JSON.stringify({ code: 0 }), { status: 200 });
    }
    return originalFetch(url, init);
  };

  try {
    const env = baseEnv(db, {
      FEISHU_APP_ID: "cli_test123",
      FEISHU_APP_SECRET: "sec_test456",
      FEISHU_BITABLE_APP_TOKEN: "bascnTestApp",
      FEISHU_BITABLE_TABLE_ID: "tblTestKanban",
      FEISHU_BOT_WEBHOOK_URL: "https://open.feishu.cn/open-apis/bot/v2/hook/mock",
    });

    // 1. Missing X-PCC-Client header is rejected with 403
    const badHeaderResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/challenge"),
      env,
      {}
    );
    assert.equal(badHeaderResp.status, 403);

    // 2. Valid challenge request
    const chResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/challenge", {
        headers: {
          "x-pcc-client": "android-v1",
          "cf-connecting-ip": "113.88.12.45",
        },
      }),
      env,
      {}
    );
    assert.equal(chResp.status, 200);
    const chJson = await chResp.json();
    assert.equal(chJson.difficulty, 12);
    const nonce = await solvePow(chJson.challenge, chJson.difficulty);

    // 3. Submit valid feedback + diagnostics + widget snapshot
    const diagB64 = await gzipToBase64("version=0.7.9\nphone=13987654321\nstatus=armed");
    const snapB64 = await gzipToBase64(
      JSON.stringify({ schema: "pcc-widget-snapshot/v1", frames: [] })
    );

    const pendingTasks = [];
    const ctx = { waitUntil: (p) => pendingTasks.push(p) };

    const subResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "113.88.12.45",
        },
        body: JSON.stringify({
          challenge: chJson.challenge,
          nonce,
          category: "brand_adapt",
          brandId: "MERCEDES",
          brandName: "梅赛德斯-奔驰",
          wearMode: "vela",
          appVersion: "0.7.9 (209)",
          wearVersion: "0.7.6",
          deviceModel: "Xiaomi 15 (SDK 35)",
          summary: "奔驰小组件点击空调拉起前台后状态回刷偏慢",
          contact: "wx: test_owner",
          diagnosticsGzipBase64: diagB64,
          snapshotGzipBase64: snapB64,
        }),
      }),
      env,
      ctx
    );
    assert.equal(subResp.status, 200);
    const subJson = await subResp.json();
    assert.equal(subJson.ok, true);
    assert.match(subJson.feedbackId, /^FB-\d{6}-[2-9A-Z]{4}$/);

    await Promise.all(pendingTasks);

    // Verify Feishu Bitable record payload & status synced
    const bitableCall = feishuCalls.find((c) => c.url.includes("/bitable/v1/apps/"));
    assert.ok(bitableCall, "Expected Feishu Bitable record creation call");
    assert.equal(bitableCall.body.fields["反馈单号"], subJson.feedbackId);
    assert.equal(bitableCall.body.fields["问题分类"], "新品牌适配");
    assert.equal(bitableCall.body.fields["穿戴通道"], "小米手环/Vela");
    assert.equal(bitableCall.body.fields["包含组件快照"], "是");
    assert.equal(bitableCall.body.fields["处理状态"], "待排查");
    const viewLink = bitableCall.body.fields["诊断与快照详情"].link;
    assert.ok(viewLink.startsWith(`https://feedback.otrong.com/v1/view/${subJson.feedbackId}?t=`));

    const storedRow = db.items.get(subJson.feedbackId);
    assert.equal(storedRow.sync_status, "synced");

    // 4. Verify read-only viewer rejects wrong token & serves redacted diagnostics on valid token
    const badView = await worker.fetch(
      new Request(`https://feedback.otrong.com/v1/view/${subJson.feedbackId}?t=${"0".repeat(32)}`),
      env,
      {}
    );
    assert.equal(badView.status, 404);

    const okView = await worker.fetch(new Request(viewLink), env, {});
    assert.equal(okView.status, 200);
    const html = await okView.text();
    assert.ok(html.includes("&lt;PHONE&gt;"), "Viewer should contain server-redacted <PHONE>");
    assert.ok(!html.includes("13987654321"), "Raw phone number in log must be stripped");

    // 5. Replaying exact same challenge + nonce must return 409
    const replayResp = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "113.88.12.45",
        },
        body: JSON.stringify({
          challenge: chJson.challenge,
          nonce,
          category: "other",
          summary: "尝试重放同一个挑战令牌",
        }),
      }),
      env,
      {}
    );
    assert.equal(replayResp.status, 409);

    // 6. Global daily cap (DAILY_GLOBAL_CAP = 2 in test env): 2nd succeeds, 3rd returns 429 DAILY_CAP_REACHED
    const ch2 = await (
      await worker.fetch(
        new Request("https://feedback.otrong.com/v1/challenge", {
          headers: { "x-pcc-client": "android-v1", "cf-connecting-ip": "113.88.12.45" },
        }),
        env,
        {}
      )
    ).json();
    const n2 = await solvePow(ch2.challenge, ch2.difficulty);
    const sub2 = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "113.88.12.45",
        },
        body: JSON.stringify({ challenge: ch2.challenge, nonce: n2, summary: "第二条正常反馈单测试" }),
      }),
      env,
      {}
    );
    assert.equal(sub2.status, 200);

    const ch3 = await (
      await worker.fetch(
        new Request("https://feedback.otrong.com/v1/challenge", {
          headers: { "x-pcc-client": "android-v1", "cf-connecting-ip": "120.10.20.30" },
        }),
        env,
        {}
      )
    ).json();
    const n3 = await solvePow(ch3.challenge, ch3.difficulty);
    const sub3 = await worker.fetch(
      new Request("https://feedback.otrong.com/v1/submit", {
        method: "POST",
        headers: {
          "x-pcc-client": "android-v1",
          "content-type": "application/json",
          "cf-connecting-ip": "120.10.20.30",
        },
        body: JSON.stringify({ challenge: ch3.challenge, nonce: n3, summary: "第三条应当触发当日全局硬熔断" }),
      }),
      env,
      {}
    );
    assert.equal(sub3.status, 429);
    const sub3Json = await sub3.json();
    assert.equal(sub3Json.code, "DAILY_CAP_REACHED");
  } finally {
    globalThis.fetch = originalFetch;
  }
});

async function gzipBytesRaw(text) {
  const bytes = new TextEncoder().encode(text);
  const cs = new CompressionStream("gzip");
  const stream = new Blob([bytes]).stream().pipeThrough(cs);
  return new Uint8Array(await new Response(stream).arrayBuffer());
}

async function sha256HexNode(input) {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(input));
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

test("90-day snapshot purge clears only old blobs, sets blobs_purged_at, stays idempotent & handles expired exports gracefully", async () => {
  const db = new FakeD1();
  const env = baseEnv(db, { BLOB_RETENTION_DAYS: "90" });
  const nowSec = Math.floor(Date.UTC(2026, 11, 23, 19, 0, 0) / 1000); // 2026-12-23 19:00 UTC (2026-12-24 03:00 CST)
  const day = 86400;

  const oldToken = "a".repeat(32);
  const freshToken = "b".repeat(32);
  const noBlobToken = "c".repeat(32);

  const diagBytes = await gzipBytesRaw("old diagnostic payload");
  const snapBytes = await gzipBytesRaw(JSON.stringify({ schema: "pcc-widget-snapshot/v1", frames: [] }));

  // 1. 91 days old with diag + snap -> MUST purge blobs, keep summary metadata
  db.items.set("FB-260923-OLD1", {
    id: "FB-260923-OLD1",
    created_at: nowSec - 91 * day,
    day_utc: "2026-09-23",
    category: "brand_adapt",
    brand_id: "BMW",
    brand_name: "宝马",
    wear_mode: "vela",
    app_version: "0.7.0 (190)",
    wear_version: "0.6.8",
    device_model: "Xiaomi 14",
    summary: "超过 90 天的测试反馈摘要",
    contact: "wx: old_user",
    ip_day_hash: "1111111111111111",
    read_token_hash: await sha256HexNode(oldToken),
    diag_txt_gzip: diagBytes,
    diag_txt_bytes: 22,
    snap_json_gzip: snapBytes,
    snap_json_bytes: 49,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  // 2. 89 days old with diag + snap -> MUST NOT be purged
  db.items.set("FB-260925-NEW1", {
    id: "FB-260925-NEW1",
    created_at: nowSec - 89 * day,
    day_utc: "2026-09-25",
    category: "control",
    brand_id: "GALAXY",
    brand_name: "吉利银河",
    wear_mode: "android_watch",
    app_version: "0.7.1 (191)",
    wear_version: "0.6.9",
    device_model: "OPPO Find X8",
    summary: "未超过 90 天的测试反馈摘要",
    contact: "",
    ip_day_hash: "2222222222222222",
    read_token_hash: await sha256HexNode(freshToken),
    diag_txt_gzip: diagBytes,
    diag_txt_bytes: 22,
    snap_json_gzip: null,
    snap_json_bytes: 0,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  // 3. 95 days old without any blobs -> MUST stay untouched (blobs_purged_at remains null)
  db.items.set("FB-260919-NOBL", {
    id: "FB-260919-NOBL",
    created_at: nowSec - 95 * day,
    day_utc: "2026-09-19",
    category: "other",
    brand_id: "UNSELECTED",
    brand_name: "",
    wear_mode: "none",
    app_version: "0.6.9",
    wear_version: "",
    device_model: "Pixel 8",
    summary: "纯文字建议工单无附件",
    contact: "",
    ip_day_hash: "3333333333333333",
    read_token_hash: await sha256HexNode(noBlobToken),
    diag_txt_gzip: null,
    diag_txt_bytes: 0,
    snap_json_gzip: null,
    snap_json_bytes: 0,
    blobs_purged_at: null,
    sync_status: "synced",
    sync_error: "",
  });

  // Expired & unexpired challenge entries
  db.usedChallenges.set("expired.ch", nowSec - 60);
  db.usedChallenges.set("active.ch", nowSec + 300);

  // Trigger via scheduled() handler
  const pending = [];
  await worker.scheduled({ scheduledTime: nowSec * 1000 }, env, {
    waitUntil: (p) => pending.push(p),
  });
  await Promise.all(pending);

  const oldRow = db.items.get("FB-260923-OLD1");
  assert.equal(oldRow.diag_txt_gzip, null);
  assert.equal(oldRow.snap_json_gzip, null);
  assert.equal(oldRow.blobs_purged_at, nowSec);
  assert.equal(oldRow.summary, "超过 90 天的测试反馈摘要");
  assert.equal(oldRow.contact, "wx: old_user");
  assert.equal(oldRow.brand_id, "BMW");
  assert.equal(oldRow.diag_txt_bytes, 22);
  assert.equal(oldRow.snap_json_bytes, 49);

  const freshRow = db.items.get("FB-260925-NEW1");
  assert.ok(freshRow.diag_txt_gzip !== null);
  assert.equal(freshRow.blobs_purged_at, null);

  const noBlobRow = db.items.get("FB-260919-NOBL");
  assert.equal(noBlobRow.blobs_purged_at, null);

  assert.equal(db.usedChallenges.has("expired.ch"), false);
  assert.equal(db.usedChallenges.has("active.ch"), true);

  // Idempotency check: second run 1 hour later must not change blobs_purged_at
  const rerun = await pruneExpiredRecords(env, nowSec + 3600);
  assert.equal(rerun.purgedCount, 0);
  assert.equal(oldRow.blobs_purged_at, nowSec);

  // Export endpoints on purged row return 410 with clear expiry message (never 500)
  const expDiag = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260923-OLD1?t=${oldToken}&raw=diag`),
    env,
    {}
  );
  assert.equal(expDiag.status, 410);
  assert.match(await expDiag.text(), /已过期/);

  const expSnap = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260923-OLD1?t=${oldToken}&raw=snap`),
    env,
    {}
  );
  assert.equal(expSnap.status, 410);
  assert.match(await expSnap.text(), /已过期/);

  // HTML viewer on purged row returns 200 with summary preserved and expiry notice (no broken download buttons)
  const expHtmlResp = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260923-OLD1?t=${oldToken}`),
    env,
    {}
  );
  assert.equal(expHtmlResp.status, 200);
  const expHtml = await expHtmlResp.text();
  assert.ok(expHtml.includes("超过 90 天的测试反馈摘要"));
  assert.ok(expHtml.includes("已过期清理"));
  assert.ok(expHtml.includes("2026-12-23 19:00:00 UTC"));
  assert.ok(!expHtml.includes("raw=diag"));
  assert.ok(!expHtml.includes("raw=snap"));

  // Fresh row still exports diag with 200; missing snap returns 404 (not 410)
  const freshDiag = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260925-NEW1?t=${freshToken}&raw=diag`),
    env,
    {}
  );
  assert.equal(freshDiag.status, 200);
  assert.equal(await freshDiag.text(), "old diagnostic payload");

  const missingSnap = await worker.fetch(
    new Request(`https://feedback.otrong.com/v1/view/FB-260925-NEW1?t=${freshToken}&raw=snap`),
    env,
    {}
  );
  assert.equal(missingSnap.status, 404);
});
