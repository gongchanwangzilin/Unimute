#!/usr/bin/env python3
"""tiny v2（official / mojmap / intermediary 三列）→ Mojang ProGuard 文本（mojmap -> official）。

为什么需要它：`LoaderMain --mojmap` 只吃 **ProGuard 文本**（`HostNameMappings.fromProguardText`），
而 CI 里那一份映射数据是 **tiny v2**（`libs/maps/official-mojmap-intermediary-<sha8>.tiny`）。
没有这一步，评测就永远传不了 `--mojmap`，于是目标类名从不做命名空间归位 ——
`MIXIN_TARGET_NAME_NOT_PROJECTED` 那一大批就是这么来的（我方喂法问题，不是模组的）。

口径：
- 类行：`<mojmap 点名> -> <official 点名>:`（ProGuard 的书写方向是「源名 -> 混淆名」）；
- 成员行：`    <mojmap 返回类型> <mojmap 名>(<mojmap 参数>) -> <official 名>`，**类型写成 Java 源写法**
  （`org.joml.Vector3f`、`int`、`com.foo.Bar[]`），不是描述符：`HostNameMappings#descriptorOf`
  按源写法把类型翻回描述符再与 official 组键配对。写成描述符会被它包第二层 `L…;`
  （`Invalid descriptor: (LLorg/joml/Vector3f;F;)LLorg/joml/Quaternionf;;`），加载器在制品内部
  `EXIT=3`——整批零判决行，看起来像「全部被拒」，实际是喂表形态错；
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

PRIMITIVES = {
    "V": "void", "Z": "boolean", "B": "byte", "C": "char", "S": "short",
    "I": "int", "J": "long", "F": "float", "D": "double",
}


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

    # ProGuard 文本里的类型是**Java 源写法**（`org.joml.Vector3f`、`int`、`com.foo.Bar[]`），
    # 不是描述符（`Lorg/joml/Vector3f;`）。`HostNameMappings#descriptorOf` 按源写法把类型翻回描述符，
    # 写描述符进去会被它再包一层 `L…;`，结果 `(LLorg/joml/Vector3f;F;)LLorg/joml/Quaternionf;;`
    # ——`Invalid descriptor`，加载器 EXIT=3（那条路是「我方制品内崩溃」，不是判决）。
    def split_types(descriptor: str) -> list[str]:
        out: list[str] = []
        index = 0
        while index < len(descriptor):
            dimensions = 0
            while index < len(descriptor) and descriptor[index] == "[":
                dimensions += 1
                index += 1
            char = descriptor[index]
            if char == "L":
                end = descriptor.index(";", index)
                official = descriptor[index + 1:end]
                name = classes.get(official, official).replace("/", ".")
                index = end + 1
            else:
                name = PRIMITIVES[char]
                index += 1
            out.append(name + "[]" * dimensions)
        return out

    by_owner: dict[str, list[tuple[str, str, str, str, str]]] = {}
    for member in members:
        by_owner.setdefault(member[1], []).append(member)

    result: list[str] = []
    for official in sorted(classes):
        result.append("%s -> %s:" % (classes[official].replace("/", "."), official.replace("/", ".")))
        for kind, _owner, official_name, mojmap_name, desc in sorted(
                by_owner.get(official, []), key=lambda m: (m[2], m[4])):
            if kind == "m":
                closing = desc.index(")")
                returns = split_types(desc[closing + 1:])[0]
                parameters = ", ".join(split_types(desc[1:closing]))
                result.append("    %s %s(%s) -> %s" % (returns, mojmap_name, parameters, official_name))
            else:
                result.append("    %s %s -> %s" % (split_types(desc)[0], mojmap_name, official_name))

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
