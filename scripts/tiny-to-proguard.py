#!/usr/bin/env python3
"""tiny v2（official / mojmap / intermediary 三列）→ Mojang ProGuard 文本（mojmap -> official）。

为什么需要它：`LoaderMain --mojmap` 只吃 **ProGuard 文本**（`HostNameMappings.fromProguardText`），
而 CI 里那一份映射数据是 **tiny v2**（`libs/maps/official-mojmap-intermediary-<sha8>.tiny`）。
没有这一步，评测就永远传不了 `--mojmap`，于是目标类名从不做命名空间归位 ——
`MIXIN_TARGET_NAME_NOT_PROJECTED` 那一大批就是这么来的（我方喂法问题，不是模组的）。

口径：
- 类行：`<mojmap 点名> -> <official 点名>:`（ProGuard 的书写方向是「源名 -> 混淆名」）；
- 成员行：`    <mojmap 返回/字段类型> <mojmap 名>(<mojmap 参数>) -> <official 名>`，类型按类表翻成 mojmap 名
  ——`HostNameMappings` 会再翻回 official 组键，两边必须成对；
- 一个成员在 tiny 里没有 mojmap 名（identity 行）照样输出：**同名是 identity，不是 absent**（CREW.md §7）；
- 输出按 official 类名排序、不含时间戳与绝对路径，同样输入两次得到同样字节。

用法：
    python3 scripts/tiny-to-proguard.py --tiny libs/maps/official-mojmap-intermediary-<sha8>.tiny \
        --out build/judge-reports/mojmap-proguard.txt
末行：`TINY_PROGUARD ok classes=N methods=M fields=F tiny=<sha256 前 12> out=<path>`
"""

from __future__ import annotations

import argparse
import hashlib
import os
import sys


def sha256_of(path: str) -> str:
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for block in iter(lambda: handle.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(add_help=True)
    parser.add_argument("--tiny", required=True)
    parser.add_argument("--out", required=True)
    options = parser.parse_args(argv)

    if not os.path.isfile(options.tiny):
        print("TINY_PROGUARD_FAILED kind=tiny-absent path=%s" % options.tiny)
        return 3

    with open(options.tiny, encoding="utf-8") as handle:
        lines = handle.read().splitlines()
    if not lines or not lines[0].startswith("tiny"):
        print("TINY_PROGUARD_FAILED kind=tiny-header detail=首行不是 tiny 头")
        return 3
    header = lines[0].split("\t")
    if len(header) < 6 or header[3] != "official" or header[4] != "mojmap":
        print("TINY_PROGUARD_FAILED kind=tiny-columns detail=表头必须含 official 与 mojmap 两列：%s" % header)
        return 3

    classes: dict[str, str] = {}  # official → mojmap
    members: list[tuple[str, str, str, str, str]] = []  # (kind, official owner, official名, mojmap名, official desc)
    current = ""
    for line in lines[1:]:
        if not line:
            continue
        fields = line.lstrip("\t").split("\t")
        if fields[0] == "c":
            official, mojmap = fields[1], fields[2]
            classes[official] = mojmap
            current = official
        elif fields[0] in ("m", "f") and current:
            # f <desc> <official名> <mojmap名> [<intermediary名>]
            desc, official_name, mojmap_name = fields[1], fields[2], fields[3]
            members.append((fields[0], current, official_name, mojmap_name, desc))

    def translate(descriptor: str) -> str:
        out = []
        index = 0
        while index < len(descriptor):
            char = descriptor[index]
            if char == "L":
                end = descriptor.index(";", index)
                official = descriptor[index + 1:end]
                out.append("L" + classes.get(official, official) + ";")
                index = end + 1
            else:
                out.append(char)
                index += 1
        return "".join(out)

    by_owner: dict[str, list[tuple[str, str, str, str, str]]] = {}
    for member in members:
        by_owner.setdefault(member[1], []).append(member)

    result: list[str] = []
    for official in sorted(classes):
        result.append("%s -> %s:" % (classes[official].replace("/", "."), official.replace("/", ".")))
        for kind, _owner, official_name, mojmap_name, desc in sorted(
                by_owner.get(official, []), key=lambda m: (m[2], m[4])):
            translated = translate(desc)
            if kind == "m":
                end = translated.index(")")
                result.append("    %s %s%s -> %s"
                              % (translated[end + 1:], mojmap_name, translated[:end + 1], official_name))
            else:
                result.append("    %s %s -> %s" % (translated, mojmap_name, official_name))

    target_dir = os.path.dirname(os.path.abspath(options.out))
    os.makedirs(target_dir, exist_ok=True)
    with open(options.out, "w", encoding="utf-8", newline="\n") as handle:
        handle.write("\n".join(result) + "\n")

    methods = sum(1 for m in members if m[0] == "m")
    fields = sum(1 for m in members if m[0] == "f")
    print("TINY_PROGUARD ok classes=%d methods=%d fields=%d tiny=%s out=%s"
          % (len(classes), methods, fields, sha256_of(options.tiny)[:12], options.out))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
