#!/usr/bin/env bash
# 打包聚合服务热更包：third_party/iptv-project（排除 node_modules）→ market/node-project-<tag>.zip
# 并生成 market/node-project.json（tag/version/depsHash/sha256/size/url）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
SRC="$ROOT/third_party/iptv-project"
OUT="$ROOT/market"
TAG="$(python3 -c "import json,sys;print(json.load(open(sys.argv[1]))['tag'])" "$ROOT/third_party/UPSTREAM.json")"
VER="${TAG#v}"
ZIP_NAME="node-project-${TAG}.zip"
BASE_URL="${BASE_URL:-https://raw.githubusercontent.com/PlanetEditorX/mytv/main/market}"

[[ -f "$SRC/app.js" ]] || { echo "缺少 $SRC/app.js，先跑 scripts/fetch-deps.sh --tag $TAG"; exit 1; }
mkdir -p "$OUT"
rm -f "$OUT/$ZIP_NAME"

( cd "$SRC" && zip -qr "$OUT/$ZIP_NAME" . \
  -x 'node_modules/*' \
  -x '.git/*' \
  -x 'resources/*' \
  -x '*.map' \
  -x 'Dockerfile' \
  -x 'docker-compose.yml' \
  -x '.dockerignore' )

SIZE="$(stat -c%s "$OUT/$ZIP_NAME")"
SHA="$(sha256sum "$OUT/$ZIP_NAME" | cut -d' ' -f1)"
DEPS="$(python3 - "$SRC/package.json" <<'PY'
import hashlib, json, sys
pkg = json.load(open(sys.argv[1], encoding='utf-8'))
deps = pkg.get('dependencies') or {}
opt = pkg.get('optionalDependencies') or {}
keys = sorted(set(deps) | set(opt))
canonical = ';'.join(f"{k}={deps.get(k) or opt.get(k) or ''}" for k in keys)
print(hashlib.sha256(canonical.encode()).hexdigest())
PY
)"

python3 - "$OUT/node-project.json" "$TAG" "$VER" "$DEPS" "$SHA" "$SIZE" "$BASE_URL/$ZIP_NAME" <<'PY'
import json, sys
path, tag, ver, deps, sha, size, url = sys.argv[1:]
data = {
    "schemaVersion": 1,
    "tag": tag,
    "version": ver,
    "depsHash": deps,
    "sha256": sha,
    "size": int(size),
    "url": url,
}
open(path, "w", encoding="utf-8").write(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
PY

echo "打包完成：$OUT/$ZIP_NAME"
echo "  tag=$TAG version=$VER size=$SIZE sha=$SHA"
echo "  manifest=$OUT/node-project.json"
