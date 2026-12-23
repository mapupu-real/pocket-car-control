# Mosquitto（QNAP + Portainer）

只交付配置，不修改 NAS。以下操作由部署者手动在 QNAP 上执行。

## 1. 准备目录（SSH / Container Station 终端）

```sh
mkdir -p /share/Container/mosquitto/config /share/Container/mosquitto/data /share/Container/mosquitto/log
# mosquitto 镜像内进程通常以 uid 1883 运行
chown -R 1883:1883 /share/Container/mosquitto
```

把本目录的 `mosquitto.conf` 放到 `/share/Container/mosquitto/config/mosquitto.conf`（注意不要带 Windows 换行）。

## 2. 创建用户名密码

```sh
docker run --rm -it -v /share/Container/mosquitto/config:/mosquitto/config eclipse-mosquitto:2.0 \
  mosquitto_passwd -c -b /mosquitto/config/passwd galaxy_phone '换成你的强密码'
# 需要再给其他客户端（比如网页调试工具）建账号时去掉 -c：
docker run --rm -it -v /share/Container/mosquitto/config:/mosquitto/config eclipse-mosquitto:2.0 \
  mosquitto_passwd -b /mosquitto/config/passwd galaxy_debug '另一个强密码'
chown 1883:1883 /share/Container/mosquitto/config/passwd
chmod 600 /share/Container/mosquitto/config/passwd
```

## 3. 在 Portainer 创建 Stack

Stacks → Add stack → 粘贴本目录 `docker-compose.yml` → Deploy。

- 仅映射 `192.168.1.228:1883:1883`，没有新增公网端口；**不要**在路由器上做 1883 端口转发。
- 数据持久化在 `/share/Container/mosquitto/data`（`persistence true`）。
- 镜像首次启动若报权限错误，复查 `/share/Container/mosquitto` 的属主为 `1883:1883`。

## 4. 验证

在局域网内任意电脑（能访问 192.168.1.228）执行：

```sh
# 订阅所有主题
docker run --rm -it eclipse-mosquitto:2.0 \
  mosquitto_sub -h 192.168.1.228 -p 1883 -u galaxy_debug -P '密码' -v -t 'galaxy_e5/#'

# 手机端启用并在设置页看到“已连接”后，应看到：
# galaxy_e5/availability online
# galaxy_e5/state {...}

# 订阅手机回执
docker run --rm -it eclipse-mosquitto:2.0 \
  mosquitto_sub -h 192.168.1.228 -p 1883 -u galaxy_debug -P '密码' -v -t 'galaxy_e5/result'
```

## 5. 发送带签名的 TEST 指令

签名规范串：`id + "\n" + action + "\n" + timestamp + "\n" + nonce`，HMAC-SHA256（key = 共享密钥）小写十六进制。
`timestamp` 用 Unix 毫秒。下面的脚本生成指令并通过 `mosquitto_pub` 发送：

```sh
SECRET='与手机设置页相同的共享密钥'
ID="test-$(date +%s)"
NONCE="$(openssl rand -hex 8)"
TS="$(python3 -c 'import time; print(int(time.time()*1000))')"
SIGN="$(printf '%s\n%s\n%s\n%s' "$ID" "TEST" "$TS" "$NONCE" | openssl dgst -sha256 -hmac "$SECRET" | awk '{print $NF}')"
PAYLOAD="$(printf '{"id":"%s","action":"TEST","timestamp":%s,"nonce":"%s","hmac":"%s"}' "$ID" "$TS" "$NONCE" "$SIGN")"
docker run --rm eclipse-mosquitto:2.0 \
  mosquitto_pub -h 192.168.1.228 -p 1883 -u galaxy_debug -P '密码' -t 'galaxy_e5/cmd' -q 1 -m "$PAYLOAD"
```

预期：`galaxy_e5/result` 收到 `{"id":"...","status":"dispatched","reason":"TEST 已收到"}`，`galaxy_e5/state` 更新（retain），
手机日志增加一条“MQTT 指令”记录，且没有任何车控点击。把 `action` 换成 `CLIMATE` / `FIND` / `LOCK` / `WINDOW_CLOSE`
可测试真实派发（每次都用新的 `id` 与 `nonce`；重复发送同一 `id` 或 `nonce` 会被拒绝）。
