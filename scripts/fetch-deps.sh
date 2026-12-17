#!/usr/bin/env bash
# 准备构建依赖：Node 运行时 + 聚合服务源码。
#
# 聚合服务一律经 scripts/sync-upstream.sh 落地 —— 它会重放 Android 补丁：
#   · android-compat.py      把 \p{...} 改写成显式字符范围（libnode 无 ICU）
#   · patches/bootstrap.mjs  入口垫片（Intl / TextDecoder）＋抓源进度上报
#
# 这里**不直接下载上游分支**。早年那段逻辑拉的是 akiralereal/iptv 的 main，
# 既没跑 compat 也没放 bootstrap，于是 CI 编出来的 APK 内置服务在真机上必然
# 抛 SyntaxError / Intl is not defined；而本地因为有 [ -f app.js ] 的短路一直
# 走缓存，两边产物不同却从来没被发现。
#
#   bash scripts/fetch-deps.sh               # 用 third_party/UPSTREAM.json 里钉的 tag
#   bash scripts/fetch-deps.sh --tag v5.14.0 # 指定 tag（会回写 UPSTREAM.json）
#   bash scripts/fetch-deps.sh --force       # 已就位也强制重放
#   bash scripts/fetch-deps.sh --dry-run     # 只报告决定，不动任何文件
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
TP="$ROOT/third_party"
DEST="$TP/iptv-project"
RECORD="$TP/UPSTREAM.json"
NODE_VER="18.20.4"
SYNC="$ROOT/scripts/sync-upstream.sh"
PY="$(command -v python3 || command -v python || true)"

TAG=""
FORCE=0
DRY_RUN=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --tag)
      [[ $# -ge 2 ]] || { echo "--tag 后面要跟版本号，例如 --tag v5.14.0"; exit 1; }
      TAG="$2"; shift 2 ;;
    --force)   FORCE=1; shift ;;
    --dry-run) DRY_RUN=1; shift ;;
    --ref)
      echo "--ref 已废弃：上游版本必须钉 tag（分支会漂移，且当时的实现没有补丁步骤）。"
      echo "改用：bash scripts/fetch-deps.sh --tag v5.14.0"
      exit 1 ;;
    *) echo "未知参数: $1"; exit 1 ;;
  esac
done

need() { command -v "$1" >/dev/null 2>&1 || { echo "缺少依赖：$1"; exit 1; }; }
need curl; need tar; need git
[[ -n "$PY" ]] || { echo "缺少依赖：python3"; exit 1; }
[[ -f "$SYNC" ]] || { echo "缺少 $SYNC"; exit 1; }

# 读 UPSTREAM.json 的某个字段；文件不存在或字段缺失时输出空串
record_field() {
  [[ -f "$RECORD" ]] || return 0
  "$PY" - "$RECORD" "$1" <<'PY'
import json, sys
try:
    d = json.load(open(sys.argv[1], encoding='utf-8'))
except Exception:
    sys.exit(0)
print(d.get(sys.argv[2]) or '')
PY
}

mkdir -p "$TP"

# ---------------------------------------------------------------- 1. Node 运行时
if [[ ! -f "$TP/nodejs-mobile/bin/arm64-v8a/libnode.so" ]]; then
  echo "==> 下载 nodejs-mobile v$NODE_VER (MIT)"
  URL="https://github.com/nodejs-mobile/nodejs-mobile/releases/download/v$NODE_VER/nodejs-mobile-v$NODE_VER-android.zip"
  curl -fL --retry 3 -o "$TP/nodejs-mobile.zip" "$URL"
  rm -rf "$TP/nodejs-mobile"
  mkdir -p "$TP/nodejs-mobile"
  unzip -q "$TP/nodejs-mobile.zip" -d "$TP/nodejs-mobile"
  rm -f "$TP/nodejs-mobile.zip"
  echo "    libnode.so: $(du -sh "$TP/nodejs-mobile/bin" | cut -f1)"
else
  echo "==> nodejs-mobile 已存在，跳过"
fi

# ---------------------------------------------------------------- 2. 聚合服务源码
if [[ -z "$TAG" ]]; then
  TAG="$(record_field tag)"
  if [[ -z "$TAG" ]]; then
    echo "third_party/UPSTREAM.json 里没有 tag，先手动同步一次："
    echo "  bash scripts/sync-upstream.sh v5.14.0"
    exit 1
  fi
  echo "==> 聚合服务版本取自 UPSTREAM.json：$TAG"
else
  echo "==> 聚合服务版本由命令行指定：$TAG"
fi

# 判断已就位的目录是否真的「带补丁且版本对得上」。
# 只要有一条不满足就必须重放 —— 这几个条件正是当年本地与 CI 产物分叉的原因。
# 输出为空表示可复用；否则输出一行原因。
replay_reason() {
  if [[ ! -f "$DEST/app.js" ]]; then
    echo "目录不存在"; return
  fi
  if [[ ! -f "$DEST/bootstrap.mjs" ]]; then
    echo "缺 bootstrap.mjs（垫片没放进来）"; return
  fi

  local want="${TAG#v}" have=""
  have="$("$PY" -c 'import json,sys;print(json.load(open(sys.argv[1],encoding="utf-8")).get("version",""))' \
          "$DEST/package.json" 2>/dev/null || true)"
  if [[ "$have" != "$want" ]]; then
    echo "版本不符：目录 v${have:-?} / 期望 $TAG"; return
  fi

  # 补丁漏跑会剩 \p{...}；bootstrap.mjs 的自检日志本身含这个片段，要排除。
  # 不排除 node_modules：依赖树残留也要触发重放（sync 会对其单独改写）
  local leak="" kept=""
  leak="$(grep -rlE '\\p\{[A-Za-z]' "$DEST" --include='*.js' --include='*.mjs' \
            2>/dev/null || true)"
  if [[ -n "$leak" ]]; then
    kept="$(printf '%s\n' "$leak" | grep -v '/bootstrap\.mjs$' | tr '\n' ' ' || true)"
    if [[ -n "$kept" ]]; then
      echo "仍有未改写的 \\p{...}：$kept"; return
    fi
  fi

  if [[ ! -d "$DEST/node_modules" ]]; then
    echo "缺 node_modules"; return
  fi
  # 走到这里不输出 → 可复用
}

REASON="$(replay_reason)"

if [[ $FORCE -eq 1 ]]; then
  echo "==> --force：强制重放 $TAG"
elif [[ -z "$REASON" ]]; then
  echo "==> 聚合服务已就位且带补丁（${TAG}），跳过同步"
  if [[ $DRY_RUN -eq 1 ]]; then
    echo "    --dry-run：不做任何改动"
    exit 0
  fi
else
  echo "==> 需要同步：$REASON"
fi

if [[ $DRY_RUN -eq 1 ]]; then
  echo "    --dry-run：将执行 bash scripts/sync-upstream.sh $TAG（依赖有变化时会 npm install）"
  exit 0
fi

# 下载 / 白名单 / 补丁 / 依赖对账 / 备份 / 版本记录都在同步脚本里
bash "$SYNC" "$TAG"

# ---------------------------------------------------------------- 3. 落地自检
# 同步脚本跑完不等于产物对。这四条是「压进 APK 之前」的最后一道确认。
echo
echo "==> 产物自检"
fail=0
[[ -f "$DEST/app.js" ]]        || { echo "  x 缺 app.js"; fail=1; }
[[ -f "$DEST/bootstrap.mjs" ]] || { echo "  x 缺 bootstrap.mjs（垫片必须作为 node 入口存在）"; fail=1; }
[[ -d "$DEST/node_modules" ]]  || { echo "  x 缺 node_modules（运行时没有 npm）"; fail=1; }

LEAK="$(grep -rlE '\\p\{[A-Za-z]' "$DEST" --include='*.js' --include='*.mjs' \
          2>/dev/null || true)"
LEAK="$(printf '%s\n' "$LEAK" | grep -v '/bootstrap\.mjs$' | tr '\n' ' ' || true)"
[[ -z "${LEAK// /}" ]] || { echo "  x 仍有 \\p{...}：$LEAK"; fail=1; }

REC_TAG="$(record_field tag)"
[[ "$REC_TAG" == "$TAG" ]] || { echo "  x UPSTREAM.json 记录 ${REC_TAG:-空}，与本次 $TAG 不符"; fail=1; }

if [[ $fail -ne 0 ]]; then
  echo
  echo "自检未通过：别拿去编译。修好后重跑 --force。"
  exit 1
fi
echo "  ok 补丁已重放、依赖就位、版本记录一致"

# ---------------------------------------------------------------- 4. 摘要
echo
echo "完成："
echo "  runtime : $TP/nodejs-mobile/bin/{arm64-v8a,armeabi-v7a}/libnode.so"
echo "  service : $DEST ($(find "$DEST" -name '*.js' -not -path '*/node_modules/*' | wc -l | tr -d ' ') js files)"
echo "  upstream: $TAG / $(record_field version)  commit $(record_field commit)"
