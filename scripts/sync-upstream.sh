#!/usr/bin/env bash
# 从 akiralereal/iptv 同步指定版本，并自动重放 Android 适配补丁。
#
#   bash scripts/sync-upstream.sh v5.14.0            # 同步到该版本
#   bash scripts/sync-upstream.sh v5.14.0 --check    # 只下载并报告差异，不动现有目录
#
# 做的事：
#   1. 下载上游源码（GitHub tarball）
#   2. 用 tar 白名单筛选出 App 需要的内容（不删除任何文件，未来上游新增目录也会自动带上）
#   3. 重放 Android 补丁：Unicode 属性正则（libnode 无 ICU）+ bootstrap 入口垫片
#   4. 对比依赖清单，依赖没变就沿用现有 node_modules（省一次 npm install）
#   5. 旧版整目录改名备份到 third_party/.iptv-prev-<版本>，新版就位
#   6. 记录版本、commit、补丁清单到 third_party/UPSTREAM.json
#
# 同步完必须重编 APK（node-service 会把该目录压成 assets/nodejs-project.zip）。
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TP="$ROOT/third_party"
DEST="$TP/iptv-project"
RECORD="$TP/UPSTREAM.json"
REPO="akiralereal/iptv"
PATCHES="$ROOT/patches"
PY="$(command -v python3 || command -v python)"

TAG=""
CHECK_ONLY=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --check) CHECK_ONLY=1; shift ;;
    -*) echo "未知参数: $1"; exit 1 ;;
    *) TAG="$1"; shift ;;
  esac
done
if [[ -z "$TAG" ]]; then
  echo "用法: bash scripts/sync-upstream.sh <tag> [--check]"
  echo "当前记录：$( [[ -f $RECORD ]] && tr -d '\n' < "$RECORD" | sed 's/  */ /g' || echo 无 )"
  exit 1
fi

need() { command -v "$1" >/dev/null 2>&1 || { echo "缺少依赖：$1"; exit 1; }; }
need curl; need tar; need git; need "$PY"

# 不用 mktemp：Git-bash 的 mktemp 会返回 C:/… 盘符路径，MSYS 版 tar 会把它当成远程主机
# （报 "Cannot connect to C: resolve failed"）。放在工程内最稳。
WORK="$ROOT/.sync-tmp"
mkdir -p "$WORK"

echo "==> [1/6] 下载 $REPO @ $TAG"
# 不要用 api.github.com/repos/<repo>/tarball/<tag>：那个端点计入 API 限流
# （未认证 60 次/小时/IP），CI 与 Actions 的共享出口 IP 很容易被打成 403。
# codeload 是同一份内容、不限流；第二个地址是常规 archive 跳转。
GOT=0
for u in \
  "https://codeload.github.com/$REPO/tar.gz/refs/tags/$TAG" \
  "https://github.com/$REPO/archive/refs/tags/$TAG.tar.gz"
do
  rm -f "$WORK/src.tar.gz"
  if curl -fsSL --retry 3 -m 300 "$u" -o "$WORK/src.tar.gz" \
     && tar -tzf "$WORK/src.tar.gz" >/dev/null 2>&1; then
    GOT=1
    break
  fi
  echo "    该地址下载失败，换下一个"
done
[[ $GOT -eq 1 ]] || { echo "下载 $TAG 失败：tag 不存在或网络不通"; exit 1; }

SRC="$WORK/src"
mkdir -p "$SRC"
tar -xzf "$WORK/src.tar.gz" -C "$SRC" --strip-components=1

UP_VER="$("$PY" -c "import json,sys;print(json.load(open(sys.argv[1],encoding='utf-8'))['version'])" "$SRC/package.json")"
# commit 走 ls-remote 而不是 GitHub API：同样能钉死，且不消耗 API 配额
COMMIT="$(git ls-remote "https://github.com/$REPO" "refs/tags/$TAG^{}" 2>/dev/null | cut -c1-12 || true)"
[[ -n "$COMMIT" ]] || COMMIT="$(git ls-remote "https://github.com/$REPO" "refs/tags/$TAG" 2>/dev/null | cut -c1-12 || true)"
echo "    上游版本 $UP_VER  commit ${COMMIT:-未知}"

echo "==> [2/6] 筛出 App 需要的内容（Docker / 台标仓库 / 测试脚本 / 文档都不带）"
PKG="$WORK/pkg"
mkdir -p "$PKG"
tar -cf - -C "$SRC" \
    --exclude='./.github' \
    --exclude='./logo-pack' \
    --exclude='./logo-remote' \
    --exclude='./scripts' \
    --exclude='./node_modules' \
    --exclude='./*.md' \
    --exclude='./Dockerfile' \
    --exclude='./docker-compose.yml' \
    --exclude='./.dockerignore' \
    --exclude='./.gitattributes' \
    --exclude='./.gitignore' \
    --exclude='./package-lock.json' \
    --exclude='./bump-version.js' \
    --exclude='./fetchURLByAndroid720p.js' \
    --exclude='*.map' \
    . | tar -xf - -C "$PKG"

echo "==> [3/6] 重放 Android 补丁"
# 3a. libnode 没有 ICU，\p{...} 在编译期就抛 SyntaxError
"$PY" "$ROOT/scripts/android-compat.py" "$PKG"
# 3b. 启动垫片：补 Intl / TextDecoder，末尾 await import 上游入口
cp "$PATCHES/bootstrap.mjs" "$PKG/bootstrap.mjs" || { echo "缺少 patches/bootstrap.mjs"; exit 1; }
echo "    bootstrap.mjs 已就位"

echo "==> [4/6] 依赖对账"
read_deps() { "$PY" -c "import json,sys;print(json.dumps(json.load(open(sys.argv[1],encoding='utf-8')).get('dependencies',{}),sort_keys=True))" "$1"; }
DEPS_NEW="$(read_deps "$PKG/package.json")"
DEPS_OLD="{}"
[[ -f "$DEST/package.json" ]] && DEPS_OLD="$(read_deps "$DEST/package.json")"
if [[ "$DEPS_NEW" == "$DEPS_OLD" && -d "$DEST/node_modules" ]]; then
  REUSE_NM=1
  echo "    依赖未变，沿用现有 node_modules"
else
  REUSE_NM=0
  echo "    依赖有变化，需要重新 npm install"
  "$PY" - "$DEPS_OLD" "$DEPS_NEW" <<'PY'
import json, sys
old, new = json.loads(sys.argv[1]), json.loads(sys.argv[2])
for k in sorted(set(old) | set(new)):
    if old.get(k) != new.get(k):
        print('      %-14s %s -> %s' % (k, old.get(k, '（无）'), new.get(k, '（无）')))
PY
fi

echo "==> [5/6] 就位（旧版改名备份，不删除）"
# package.json 只留运行时需要的字段：上游那堆 test 脚本命令对 App 无意义
"$PY" - "$PKG/package.json" <<'PY'
import json, sys, io
p = sys.argv[1]
d = json.load(io.open(p, encoding='utf-8'))
out = {
    'name': 'iptv-local',
    'version': d['version'],
    'private': True,
    'type': d.get('type', 'module'),
    'dependencies': d.get('dependencies', {}),
}
io.open(p, 'w', encoding='utf-8', newline='\n').write(json.dumps(out, indent=2, ensure_ascii=False) + '\n')
PY

if [[ $CHECK_ONLY -eq 1 ]]; then
  echo "    --check：以下文件与现有版本不同（忽略行尾符差异）"
  diff -rq --strip-trailing-cr --exclude=node_modules "$DEST" "$PKG" 2>/dev/null | head -40 || true
  echo "    未改动 third_party/iptv-project"
  exit 0
fi

if [[ -d "$DEST" ]]; then
  if [[ $REUSE_NM -eq 1 && -d "$DEST/node_modules" ]]; then
    mv "$DEST/node_modules" "$WORK/nm"
  fi
  OLD_VER="$("$PY" -c "import json,sys;print(json.load(open(sys.argv[1],encoding='utf-8')).get('version','0'))" "$DEST/package.json" 2>/dev/null || echo 0)"
  BK="$TP/.iptv-prev-$OLD_VER"
  [[ -e "$BK" ]] && BK="$BK-$(date +%H%M%S)"
  mv "$DEST" "$BK"
  echo "    旧版 v$OLD_VER → $(basename "$BK")"
fi
mv "$PKG" "$DEST"
if [[ -d "$WORK/nm" ]]; then
  mv "$WORK/nm" "$DEST/node_modules"
elif [[ $REUSE_NM -eq 0 ]]; then
  echo "    正在 npm install（跳过 puppeteer 的 Chromium）"
  # 不要把 npm 输出丢进 /dev/null：v1.0.16 的 CI 就是被这行静默的 `|| echo` 坑的——
  # 构建日志里只剩「npm install 失败，请在构建机上重跑」，真实原因（缺 npm？registry
  # 拉不动？node 版本不符？）全被吞掉，只能靠人肉猜。现在失败即打诊断并中止，
  # 因为少了 node_modules 的产物压进 APK 后内置服务必崩，不能让它带着错往下走。
  NPM_LOG="$WORK/npm-install.log"
  if ! ( cd "$DEST" && PUPPETEER_SKIP_DOWNLOAD=1 PUPPETEER_SKIP_CHROMIUM_DOWNLOAD=1 \
          npm install --omit=dev --no-audit --no-fund >"$NPM_LOG" 2>&1 ); then
    echo "    !! npm install 失败"
    echo "       node : $(command -v node || echo '<未安装>') $(node -v 2>/dev/null)"
    echo "       npm  : $(command -v npm || echo '<未安装>') $(npm -v 2>/dev/null)"
    echo "       registry: $( ( cd "$DEST" && npm config get registry ) 2>/dev/null || echo '<读取失败>')"
    echo "       ---- npm 输出最后 40 行 ----"
    tail -n 40 "$NPM_LOG" 2>/dev/null | sed 's/^/       /' || echo "       <无输出>"
    echo "       ---- 完整日志：$NPM_LOG ----"
    exit 1
  fi
fi

# node_modules 是 npm install 的产物，源码补丁轮不到它；必须在装完后单独改写，
# 否则第三方依赖里的 \p{...}（如 puppeteer-core Function.js 的 \p{ID_Start}）
# 在无 ICU 的 libnode 上求值即崩——v1.0.0 CI 产物就是这么坏掉的。
# 改写幂等：依赖复用（REUSE_NM=1）的旧 node_modules 也过一遍，兜住历史残留。
if [[ -d "$DEST/node_modules" ]]; then
  echo "    改写 node_modules 兼容（\\p{...} → 显式范围）"
  "$PY" "$ROOT/scripts/android-compat.py" "$DEST/node_modules" \
    || echo "    !! node_modules 存在无法自动处理的 Unicode 属性（见上方清单）"
fi

echo "==> [6/6] 记录版本"
"$PY" - "$RECORD" "$UP_VER" "$TAG" "${COMMIT:-}" "$DEST" <<'PY'
import io, json, os, sys, datetime
record, ver, tag, commit, dest = sys.argv[1:6]
js = sum(1 for dp, dn, fn in os.walk(dest) if 'node_modules' not in dp for f in fn if f.endswith(('.js', '.mjs')))
data = {
    'repo': 'https://github.com/akiralereal/iptv',
    'tag': tag,
    'version': ver,
    'commit': commit or None,
    'syncedAt': datetime.datetime.now().astimezone().isoformat(timespec='seconds'),
    'jsFiles': js,
    'patches': [
        'scripts/android-compat.py：Unicode 属性正则改为显式范围（libnode 无 ICU）',
        'patches/bootstrap.mjs：Intl / TextDecoder 垫片 + 抓源进度上报（hook stdout → node-progress.txt），作为 node 入口再 import app.js',
        'package.json：裁掉 scripts 段，name 改 iptv-local',
    ],
    'note': 'node 入口必须是 bootstrap.mjs；NodeServerService.nativeStart 的 args 别写回 app.js',
}
io.open(record, 'w', encoding='utf-8').write(json.dumps(data, indent=2, ensure_ascii=False) + '\n')
print('    已写入 third_party/UPSTREAM.json')
PY

echo
echo "完成：$TAG (v$UP_VER)"
echo "下一步：重新编译并装机"
echo "  ssh root@<构建机> 'cd <构建目录> && KEYSTORE=keystore.jks KEYSTORE_PASSWORD=\$KEYSTORE_PASSWORD KEY_ALIAS=\$KEY_ALIAS KEY_PASSWORD=\$KEY_PASSWORD taskset -c 0-3 nice -n 19 ./gradlew :tv:assembleOriginalRelease'"
echo "回滚： 把 third_party/.iptv-prev-* 改回 third_party/iptv-project 即可（旧备份不自动删除）"
