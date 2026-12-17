#!/usr/bin/env bash
# 在构建机（190）仓库根目录执行：重打包全部内置插件 → 校验并刷新 market/（index.json + packages/）。
# 用法：bash tools/market/publish.sh
# 默认签名私钥 ~/.mytv/plugin-signing.pem；之后把 market/ 拉回本地仓库 commit + push 即可。
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
KEY="${MYTV_MARKET_KEY:-$HOME/.mytv/plugin-signing.pem}"
OUT="${MYTV_MARKET_OUT:-$ROOT/market}"
CLI="$ROOT/sdk/plugin-cli/bin/mytv-plugin.js"

[ -f "$KEY" ] || { echo "[market] 找不到签名私钥：$KEY" >&2; exit 1; }
[ -d "$ROOT/sdk/plugin-cli/node_modules" ] || {
  echo "[market] 请先在 sdk/plugin-cli 执行 npm ci（pack 需要 ajv）" >&2
  exit 1
}

STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
shopt -s nullglob
count=0
for dir in "$ROOT"/plugins/*/; do
  [ -f "$dir/manifest.json" ] || continue
  node "$CLI" pack "${dir%/}" --key "$KEY" --out "$STAGE/dist" >/dev/null
  count=$((count + 1))
done
echo "[market] 已打包 $count 个插件"
node "$ROOT/tools/market/build.mjs" --key "$KEY" --from "$STAGE/dist" --out "$OUT"
