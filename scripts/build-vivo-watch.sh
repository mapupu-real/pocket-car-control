#!/usr/bin/env bash
# Linux/CI build for vivo BlueOS watch Standard & Lite .rpk packages using blueos-pack extracted from BlueOS Studio.
# Env: BLUEOS_PACK_DIR (dir containing bin/index.js), VIVO_SIGN_CERT_PEM, VIVO_SIGN_PRIVATE_PEM (file paths or raw PEM via *_CONTENT)
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
WATCH="$ROOT/vivo/watch"
PACK="${BLUEOS_PACK_DIR:?set BLUEOS_PACK_DIR}"

node "$ROOT/scripts/sync-wear-session-core.mjs" --check
cd "$WATCH" && node --test test/*.test.mjs

chmod +x "$PACK"/dist/linux/* 2>/dev/null || true
VERSION="$(node -p "require('$WATCH/src/manifest.json').versionName")"
OUT="$ROOT/artifacts/vivo"
mkdir -p "$OUT"

prepare_sign() {
  local target_dir="$1"
  mkdir -p "$target_dir/sign"
  if [ -n "${VIVO_SIGN_CERT_PEM_CONTENT:-}" ]; then
    printf '%s' "$VIVO_SIGN_CERT_PEM_CONTENT" > "$target_dir/sign/certificate.pem"
  else
    cp "${VIVO_SIGN_CERT_PEM:?}" "$target_dir/sign/certificate.pem"
  fi
  if [ -n "${VIVO_SIGN_PRIVATE_PEM_CONTENT:-}" ]; then
    printf '%s' "$VIVO_SIGN_PRIVATE_PEM_CONTENT" > "$target_dir/sign/private.pem"
  else
    cp "${VIVO_SIGN_PRIVATE_PEM:?}" "$target_dir/sign/private.pem"
  fi
}

# 1. Standard edition (wrist-car-control-vivo-<ver>.rpk)
STAGE_STD="$(mktemp -d)"
trap 'rm -rf "$STAGE_STD" "${STAGE_LITE:-}"' EXIT
cp "$WATCH/package.json" "$STAGE_STD/"
cp -r "$WATCH/src" "$STAGE_STD/src"
prepare_sign "$STAGE_STD"
(cd "$STAGE_STD" && node "$PACK/bin/index.js" release --device-type watch -f)
RPK_STD="$(find "$STAGE_STD/dist" -name '*.release.*.rpk' | head -1)"
test -n "$RPK_STD"
cp "$RPK_STD" "$OUT/wrist-car-control-vivo-$VERSION.rpk"

# 2. Lite edition (wrist-car-control-vivo-lite-<ver>.rpk)
STAGE_LITE="$(mktemp -d)"
node "$WATCH/scripts/stage-lite.mjs" --dest "$STAGE_LITE"
prepare_sign "$STAGE_LITE"
(cd "$STAGE_LITE" && node "$PACK/bin/index.js" release --device-type watch -f)
RPK_LITE="$(find "$STAGE_LITE/dist" -name '*.release.*.rpk' | head -1)"
test -n "$RPK_LITE"
cp "$RPK_LITE" "$OUT/wrist-car-control-vivo-lite-$VERSION.rpk"

cd "$OUT"
sha256sum "wrist-car-control-vivo-$VERSION.rpk" "wrist-car-control-vivo-lite-$VERSION.rpk" > SHA256SUMS.txt
ls -lh "wrist-car-control-vivo-$VERSION.rpk" "wrist-car-control-vivo-lite-$VERSION.rpk"
cat SHA256SUMS.txt
