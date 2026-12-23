import { webcrypto } from "node:crypto";
if (!globalThis.crypto) globalThis.crypto = webcrypto;
import test from "node:test";
import assert from "node:assert/strict";
import worker, {
  hasLeadingZeroBits,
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
          for (const [k, v] of db.usedChallenges.entries()) {
            if (v < cutoff) db.usedChallenges.delete(k);
          }
          return { success: true };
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
          return { success: true };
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
