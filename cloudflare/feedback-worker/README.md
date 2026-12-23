# 口袋车控 · 意见反馈与脱敏日志防刷网关（Cloudflare Worker + D1 + 飞书多维表格看板）

本目录包含 `feedback.otrong.com` 独立防刷反馈网关的完整服务端源码、D1 表结构、飞书多维表格 12 列看板一键建表脚本及 Node 自动化测试。

## 1. 飞书多维表格看板准备（3 分钟）

1. 打开[飞书开放平台](https://open.feishu.cn/app)创建**企业自建应用**（个人免费租户即可），记录 `App ID`（`FEISHU_APP_ID`）与 `App Secret`（`FEISHU_APP_SECRET`）。
2. 在应用的「权限管理」中开通多维表格权限：`bitable:app`（查看、评论、编辑和管理多维表格），并在「版本管理与发布」创建一个应用版本立即生效。
3. 在飞书云文档新建一个空白多维表格，点击右上角「`...` → 更多 → 添加文档应用」，搜索刚才创建的自建应用并授予**可编辑**权限；从浏览器地址栏复制 `app_token`（形如 `https://xxx.feishu.cn/base/<FEISHU_BITABLE_APP_TOKEN>?table=...`）。
4. 在本地运行一键初始化脚本，自动生成 12 列标准字段与**处理进度看板**视图：
   ```bash
   FEISHU_APP_ID=cli_xxx \
   FEISHU_APP_SECRET=xxx \
   FEISHU_BITABLE_APP_TOKEN=bascnxxx \
   node cloudflare/feedback-worker/scripts/init-feishu-bitable.mjs
   ```
   终端会输出生成的 `FEISHU_BITABLE_TABLE_ID=tblxxx`。
5. （可选）在你的飞书排查群添加一个**自定义机器人**，复制其 Webhook 地址（`FEISHU_BOT_WEBHOOK_URL`）和可选签名密钥（`FEISHU_BOT_SIGN_SECRET`），每收到新反馈即秒级推送带「一键查看脱敏日志 & 下载组件快照」按钮的交互卡片。

## 2. Cloudflare D1 与 Worker 部署（复用现有 `otrong.com` 账号）

```bash
cd cloudflare/feedback-worker

# 1. 创建免费 5 GB D1 数据库（将输出的 database_id 填入 wrangler.toml）
npx wrangler d1 create pcc-feedback-db
npx wrangler d1 execute pcc-feedback-db --remote --file=./schema.sql

# 2. 注入服务端密钥（APK 内零密钥）
npx wrangler secret put POW_HMAC_SECRET
npx wrangler secret put IP_HASH_SALT
npx wrangler secret put FEISHU_APP_ID
npx wrangler secret put FEISHU_APP_SECRET
npx wrangler secret put FEISHU_BITABLE_APP_TOKEN
npx wrangler secret put FEISHU_BITABLE_TABLE_ID
# 可选飞书群机器人卡片通知：
npx wrangler secret put FEISHU_BOT_WEBHOOK_URL

# 3. 部署至 feedback.otrong.com
npx wrangler deploy
```

## 3. Cloudflare WAF 边缘防刷规则（拦截流量 $0 且不扣 10 万次 Worker 日配额）

1. **Custom Rule**（`Security → WAF → Custom rules`，动作设为 `Block`）：
   ```text
   (http.host eq "feedback.otrong.com") and not (
     (http.request.method eq "GET" and starts_with(http.request.uri.path, "/v1/view/")) or
     (
       (ip.src.country eq "CN") and (
         (http.request.method eq "GET" and http.request.uri.path eq "/v1/challenge" and any(http.request.headers["x-pcc-client"][*] eq "android-v1")) or
         (http.request.method eq "POST" and http.request.uri.path eq "/v1/submit" and any(http.request.headers["x-pcc-client"][*] eq "android-v1"))
       )
     )
   )
   ```
   *10 秒紧急总闸*：极端代理池攻击时，在控制台将条件临时改为 `http.host eq "feedback.otrong.com"` -> `Block`，即可在边缘零成本切断所有流量，100% 保护同账号主站。
2. **Rate Limiting Rule**（`Security → WAF → Rate limiting rules`，免费 1 条）：
   - 条件：`http.request.uri.path contains "/v1/"`
   - 统计维度：`IP`，周期 `10 秒` 阈值 `3 次`，处置动作 `Block (429)` 持续 `10 秒`。

## 4. 快照与诊断包 90 天自动清理 & 存量库迁移

- **定时任务**：`wrangler.toml` 配置 `crons = ["0 19 * * *"]`（每日 UTC `19:00`，即北京时间 `03:00`）。
- **清理策略**：仅将 `created_at` 超过 `BLOB_RETENTION_DAYS`（默认 `90` 天）记录的 `diag_txt_gzip` / `snap_json_gzip` 置为 `NULL`，并写入 `blobs_purged_at`（秒级 Unix 时间戳），**保留全部工单摘要与元数据**；同时顺带清理过期的 `used_challenges`。任务幂等，不会覆盖已有 `blobs_purged_at` 或误标从未附带附件的记录。
- **过期导出提示**：
  - `GET /v1/view/<id>?t=<token>&raw=diag` 或 `raw=snap` 遇到已清理附件时返回 **HTTP `410`**（`已过期` 明文提示，不报 `500`）；从未附带附件的条目仍返回 `404`。
  - `GET /v1/view/<id>?t=<token>` 详情页仍返回 `200`，展示保留的工单摘要、`blobs_purged_at` 归档状态与过期说明（不渲染失效下载链接）。
- **存量数据库部署顺序（务必先迁移再部署）**：
  ```bash
  cd cloudflare/feedback-worker
  # 1. 仅针对已部署的旧库执行一次（新库执行 schema.sql 已内置该列）
  npx wrangler d1 execute pcc-feedback-db --remote --file=./migrations/0001_add_blobs_purged_at.sql
  # 2. 再部署新版 Worker 代码
  npx wrangler deploy
  ```

## 5. 本地运行自动化测试

```bash
node --test cloudflare/feedback-worker/test/worker.test.mjs
```
