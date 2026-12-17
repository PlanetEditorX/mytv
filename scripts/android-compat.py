#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""把上游 iptv 源码里依赖 ICU 的 Unicode 属性正则改写成显式字符范围。

为什么需要：内置运行时是 nodejs-mobile 18.20.4 的预编译 libnode，编译时没带 ICU。
V8 在「无 ICU」构建里编译 ``\\p{...}`` 会直接抛 SyntaxError，而 iptv 的
youtube-live / radio / migu 几个抓取模块都用了它——不处理就是整模块抓取失败，
甚至在模块求值阶段就把进程带崩。

替换表取自 cqshushu/iptv-player 作者在 18.20.4 上验证过的写法（同一运行时），
语义按「中日韩 + 拉丁 + 韩文 + 阿拉伯数字 + 全角数字」的实用范围近似。

用法：
    python3 scripts/android-compat.py <目录>            # 就地改写
    python3 scripts/android-compat.py <目录> --check    # 只报告，不改
    python3 scripts/android-compat.py <node_modules 目录>   # 单独改写依赖树
退出码：0 = 干净；1 = 仍有无法自动处理的属性；2 = 改写后自检失败
"""

import os
import re
import sys

# 属性 → 字符类内容（不含方括号）
RANGES = {
    r"\p{L}": r"A-Za-z\u00AA-\u02AF\u0370-\u052F\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF",
    r"\p{N}": r"0-9\u0660-\u0669\uFF10-\uFF19",
    r"\p{M}": r"\u0300-\u036F\u1AB0-\u1AFF\u1DC0-\u1DFF\u20D0-\u20FF\uFE20-\uFE2F",
    r"\p{P}": r"!-\/:-@\[`{-~\u3000-\u303F\uFF00-\uFFEF",
    # JS 标识符规则（puppeteer-core/util/Function.js 等在用）：
    # ID_Start ≈ 字母 + Nl（罗马数字等）；ID_Continue ≈ ID_Start + 数字 + 组合记号 + 连接标点（下划线）。
    r"\p{ID_Start}": r"A-Za-z\u00AA-\u02AF\u0370-\u052F\u2160-\u2182\u3007\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF",
    r"\p{ID_Continue}": (
        r"A-Za-z0-9_\u00AA-\u02AF\u0370-\u052F\u2160-\u2182\u3007"
        r"\u0300-\u036F\u1AB0-\u1AFF\u1DC0-\u1DFF\u20D0-\u20FF"
        r"\u3040-\u30FF\u4E00-\u9FFF\uAC00-\uD7AF"
    ),
    # 非 ASCII（puppeteer parel-js / PQuerySelector 的选择器解析在用）。
    # BMP 近似：>0x7F 的码点；星体面（>U+FFFF）匹配不到，选择器场景够用。
    r"\P{ASCII}": r"\u0080-\uFFFF",
    # Emoji 组成字符（zod / chromium-bidi 的 emoji 校验串在用，对本服务无实际功能影响）。
    # BMP 近似：不写 \u{...}（无 u 标志会炸）也不写裸码位，星体面字符匹配不到就匹配不到。
    r"\p{Emoji_Component}": (
        r"#*0-9\u00A9\u00AE\u203C\u2049\u2122\u2139\u2194-\u2199\u21A9\u21AA"
        r"\u231A\u231B\u2328\u23CF\u23E9-\u23FA\u24C2"
        r"\u25AA\u25AB\u25B6\u25C0\u25FB-\u25FE\u2600-\u27BF"
        r"\u2934\u2935\u2B05-\u2B07\u2B1B\u2B1C\u2B50\u2B55"
        r"\u3030\u303D\u3297\u3299"
    ),
    # Extended_Pictographic 的完整枚举太长，这里给 emoji 大区块，够 bump-version 去尾缀用。
    # 只保留 BMP：\u 转义只吃 4 位十六进制，写成 \u1F000 是非法转义（会被当成 \u1F00 + 字面量 0，
    # 落进字符类就是 Range out of order）。
    r"\p{Extended_Pictographic}": (
        r"\u00A9\u00AE\u203C\u2049\u2122\u2139\u2194-\u2199\u21A9\u21AA"
        r"\u231A\u231B\u2328\u23CF\u23E9-\u23F3\u23F8-\u23FA\u24C2"
        r"\u25AA\u25AB\u25B6\u25C0\u25FB-\u25FE\u2600-\u27BF"
        r"\u2934\u2935\u2B05-\u2B07\u2B1B\u2B1C\u2B50\u2B55"
        r"\u3030\u303D\u3297\u3299"
    ),
    r"\p{Script=Han}": r"\u3400-\u4DBF\u4E00-\u9FFF\uF900-\uFAFF",
}

PAT = re.compile(r"\\[pP]\{[^}]*\}")
SKIP_DIRS = {"node_modules", ".git", "logo-pack", "logo-remote", "resources"}
EXTS = (".js", ".mjs")


def effective_skip(argv):
    """--include-node-modules：把 node_modules 也纳入改写/检查范围。

    上游源码树的 node_modules 是 npm install 的产物，走单独一轮
    （sync-upstream.sh 在装完依赖后对它显式调用本脚本）；直接扫上游源码时
    仍然跳过，避免把整个依赖树拖进每轮检查。
    """
    skip = set(SKIP_DIRS)
    if "--include-node-modules" in argv:
        skip.discard("node_modules")
    return skip


def in_char_class(line, pos):
    """判断 pos 是否落在同一行的正则字符类 [...] 里（启发式，够用）。"""
    i = pos - 1
    depth_closed = False
    while i >= 0:
        ch = line[i]
        escaped = i > 0 and line[i - 1] == "\\"
        if not escaped:
            if ch == "]":
                depth_closed = True
            elif ch == "[":
                return not depth_closed
            elif ch == "/" and not depth_closed:
                # 遇到正则的起始斜杠，说明后面没有未闭合的 [
                return False
        i -= 1
    return False


def rewrite_line(line, missing):
    out = []
    last = 0
    for m in PAT.finditer(line):
        token = m.group(0)
        if token not in RANGES:
            missing.setdefault(token, 0)
            missing[token] += 1
            continue
        body = RANGES[token]
        repl = body if in_char_class(line, m.start()) else "[" + body + "]"
        out.append(line[last:m.start()])
        out.append(repl)
        last = m.end()
    out.append(line[last:])
    return "".join(out)


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    root = sys.argv[1]
    check_only = "--check" in sys.argv[2:]
    skip = effective_skip(sys.argv[2:])

    changed_files = 0
    changed_lines = 0
    missing = {}

    for dp, dn, fn in os.walk(root):
        dn[:] = [d for d in dn if d not in skip]
        for name in fn:
            if not name.endswith(EXTS):
                continue
            path = os.path.join(dp, name)
            with open(path, encoding="utf-8", errors="surrogateescape") as f:
                text = f.read()
            if not PAT.search(text):
                continue
            lines = text.split("\n")
            new_lines = [rewrite_line(l, missing) for l in lines]
            new_text = "\n".join(new_lines)
            if new_text == text:
                continue
            diff_n = sum(1 for a, b in zip(lines, new_lines) if a != b)
            changed_files += 1
            changed_lines += diff_n
            rel = os.path.relpath(path, root).replace("\\", "/")
            print("%s%s  (%d 行)" % ("[check] " if check_only else "", rel, diff_n))
            if not check_only:
                with open(path, "w", encoding="utf-8", errors="surrogateescape") as f:
                    f.write(new_text)

    print("\n合计：%d 个文件 / %d 行" % (changed_files, changed_lines))

    if missing:
        print("\n!! 以下属性没有映射，需要人工处理（否则无 ICU 运行时会抛 SyntaxError）：")
        for token, n in sorted(missing.items()):
            print("   %s  ×%d" % (token, n))
        return 1

    # 自检：改写后不应再有 \p{ / \P{ 残留
    residue = []
    for dp, dn, fn in os.walk(root):
        dn[:] = [d for d in dn if d not in skip]
        for name in fn:
            if not name.endswith(EXTS):
                continue
            path = os.path.join(dp, name)
            with open(path, encoding="utf-8", errors="surrogateescape") as f:
                if PAT.search(f.read()):
                    residue.append(os.path.relpath(path, root).replace("\\", "/"))
    if residue:
        print("\n!! 改写后仍有残留：%s" % ", ".join(residue))
        return 2

    if not check_only:
        print("自检通过：目标目录已无 \\p{...} 依赖")
    return 0


if __name__ == "__main__":
    sys.exit(main())
