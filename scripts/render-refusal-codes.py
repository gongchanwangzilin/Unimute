#!/usr/bin/env python
"""把 `refusal-codes.json` 渲染成人读的 `REFUSAL-CODES.md`。

确定性要求（发行物的一部分）：同输入同字节——按码排序、不带时间戳、不带绝对路径。
每行至少 `码 · 类别(gap/refusal) · 条款 · 中文说明`；首屏那一行必须同时给出源 json 的 sha256
与产物的 Implementation-Version，两者取不到就明写「未知」，**不许省略这一行**。
"""
import argparse
import hashlib
import json
import sys

UNKNOWN = "未知"


def sha256_of(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--json", required=True)
    parser.add_argument("--out", required=True)
    parser.add_argument("--version", default="")
    options = parser.parse_args()

    try:
        with open(options.json, "r", encoding="utf-8") as handle:
            payload = json.load(handle)
    except (OSError, ValueError) as broken:
        print("读不了码表 %s（%s）" % (options.json, broken), file=sys.stderr)
        return 3

    entries = payload.get("entries")
    if not isinstance(entries, list) or not entries:
        print("码表里没有 entries：%s" % options.json, file=sys.stderr)
        return 3

    version = options.version.strip() or UNKNOWN
    digest = sha256_of(options.json)

    lines = []
    lines.append("# 拒绝与缺口码表（REFUSAL-CODES）")
    lines.append("")
    lines.append("本表由 `refusal-codes.json` 渲染，同一份输入给出同一份字节（按码排序，无时间戳、无绝对路径）。")
    lines.append("")
    lines.append("- refusal-codes.json sha256: `%s`" % digest)
    lines.append("- Implementation-Version: `%s`" % version)
    lines.append("- 条目数: %d" % len(entries))
    lines.append("")
    lines.append("类别只有两种：`gap` = 我们没做到、游戏可以继续（缺口，是债）；`refusal` = 这件制品这次没有加载。")
    lines.append("")
    for entry in sorted(entries, key=lambda item: str(item.get("code", ""))):
        code = str(entry.get("code", "")).strip() or UNKNOWN
        kind = str(entry.get("kind", "")).strip() or UNKNOWN
        clause = str(entry.get("clause", "")).strip() or UNKNOWN
        hint = str(entry.get("zh_hint", "")).strip() or UNKNOWN
        lines.append("- `%s` · %s · %s · %s" % (code, kind, clause, hint))
    lines.append("")

    try:
        with open(options.out, "w", encoding="utf-8", newline="\n") as handle:
            handle.write("\n".join(lines))
    except OSError as broken:
        print("写不了 %s（%s）" % (options.out, broken), file=sys.stderr)
        return 3

    print("REFUSAL_CODES entries=%d out=%s json.sha256=%s version=%s"
          % (len(entries), options.out, digest, version))
    return 0


if __name__ == "__main__":
    sys.exit(main())
