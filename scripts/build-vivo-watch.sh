#!/usr/bin/env bash
# Linux/CI build for vivo BlueOS watch .rpk using blueos-pack extracted from BlueOS Studio.
# Env: BLUEOS_PACK_DIR (dir containing bin/index.js), VIVO_SIGN_CERT_PEM, VIVO_SIGN_PRIVATE_PEM (file paths or raw PEM via *_CONTENT)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WATCH="$ROOT/vivo/watch"
PACK="${BLUEOS_PACK_DIR:?set BLUEOS_PACK_DIR}"
node "$ROOT/scripts/sync-wear-session-core.mjs" --check
cd "$WATCH" && node --test test/*.test.mjs
STAGE="$(mktemp -d)"
cp "$WATCH/package.json" "$STAGE/"
cp -r "$WATCH/src" "$STAGE/src"
mkdir -p "$STAGE/sign"
if [ -n "${VIVO_SIGN_CERT_PEM_CONTENT:-}" ]; then printf '%s' "$VIVO_SIGN_CERT_PEM_CONTENT" > "$STAGE/sign/certificate.pem"; else cp "${VIVO_SIGN_CERT_PEM:?}" "$STAGE/sign/certificate.pem"; fi
if [ -n "${VIVO_SIGN_PRIVATE_PEM_CONTENT:-}" ]; then printf '%s' "$VIVO_SIGN_PRIVATE_PEM_CONTENT" > "$STAGE/sign/private.pem"; else cp "${VIVO_SIGN_PRIVATE_PEM:?}" "$STAGE/sign/private.pem"; fi
chmod +x "$PACK"/dist/linux/* 2>/dev/null || true
cd "$STAGE" && node "$PACK/bin/index.js" release --device-type watch -f
RPK="$(find dist -name '*.release.*.rpk' | head -1)"
VERSION="$(node -p "require('$WATCH/src/manifest.json').versionName")"
OUT="$ROOT/artifacts/vivo"; mkdir -p "$OUT"
cp "$RPK" "$OUT/wrist-car-control-vivo-$VERSION.rpk"
cd "$OUT" && sha256sum "wrist-car-control-vivo-$VERSION.rpk" > SHA256SUMS.txt && cat SHA256SUMS.txt
