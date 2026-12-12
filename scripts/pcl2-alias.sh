#!/usr/bin/env bash
# 产出 PCL2（继承式启动器）用的别名 json：`<版本目录>/<id>/<id>.json`。
#
# 为什么要有产出器而不是手搓一份放进沙箱：手搓的那份既 review 不了也回归不了，而它决定的是
# **mainClass 与启动参数**——「门面一律是我们的」这条规矩在外部启动器上的落点就在这两个字段上。
#
# PCL2 读这份文件时做的事（`scripts/pcl2-launch.sh` 里按同一套语义真跑过一次）：
#   1. 读 `inheritsFrom` 找到父版本 json，把父的 `libraries` 与 `arguments` **放在前、本文件的放在后**；
#   2. `mainClass` 由**子覆盖父**——所以这里写的必须是我们的入口，不是 `net.minecraft.client.main.Main`；
#   3. `arguments.game` 里 `--gameDir/--assetsDir/--version/--username/…` 由启动器按占位符代入，
#      `arguments.jvm` 里的库路径同样代入；父版本已有的 jvm 参数不重抄；
#   4. `libraries` 只写父版本没有的（我们自己的入口 jar），父的库里已有的不重写；
#   5. `rules` 按 `os.name/arch` 与 `features` 过滤，所以平台相关的项才需要它，别给每条都加。
#
# 用法：bash scripts/pcl2-alias.sh --parent <1.20.1.json> --entry-jar <unimute-entry.jar> [--out-dir <dir>] [--id <id>]
#   产出：<out-dir>/<id>/<id>.json（out-dir 缺省为当前目录下的 pcl2/versions）
# 自验：脚本最后把产出的 json 原样打印出来（`PCL2_ALIAS_FILE` 之后），不做「看起来成功了」的静默写入。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
PARENT=""
ENTRY=""
OUT=""
ID=1.20.1-unimute

fail() { echo "PCL2_ALIAS_FAILED kind=$1 $2" >&2; exit 2; }

while [ "$#" -gt 0 ]; do
    case "$1" in
        --parent) PARENT=${2:-}; shift 2 ;;
        --entry-jar) ENTRY=${2:-}; shift 2 ;;
        --out-dir) OUT=${2:-}; shift 2 ;;
        --id) ID=${2:-}; shift 2 ;;
        -h | --help) sed -n '2,20p' "$0"; exit 0 ;;
        *) fail "usage" "不认识的参数：$1" ;;
    esac
done

[ -n "$PARENT" ] || fail "usage" "缺 --parent <原版 1.20.1 的 version json>"
[ -n "$ENTRY" ] || fail "usage" "缺 --entry-jar <我们自己的入口 jar>"
[ -f "$PARENT" ] || fail "parent-missing" "$PARENT 不存在"
[ -f "$ENTRY" ] || fail "entry-missing" "$ENTRY 不存在"
[ -n "$OUT" ] || OUT=$PWD/pcl2/versions
mkdir -p "$OUT/$ID" || fail "out-dir" "建不出 $OUT/$ID"

# python 是原生进程，Git Bash 的 /c/… 它不认；判据在 scripts/lib/platform.sh（其它平台上是恒等）。
. "$HERE/lib/platform.sh"
unimute_native_path "$PARENT" >/dev/null 2>&1 || fail "platform" "platform.sh 没给出 native path 的能力"

PARENT_N=$(unimute_native_path "$PARENT") ENTRY_N=$(unimute_native_path "$ENTRY") \
OUT_N=$(unimute_native_path "$OUT") ID="$ID" ENTRY_BASENAME=$(basename "$ENTRY") \
python - <<'PYEOF'
import json, os, sys

parent_path = os.environ["PARENT_N"]
entry = os.environ["ENTRY_N"]
out_dir = os.environ["OUT_N"]
vid = os.environ["ID"]
entry_name = os.environ["ENTRY_BASENAME"]

with open(parent_path, encoding="utf-8") as handle:
    parent = json.load(handle)

version = {
    "id": vid,
    # 父版本给 libraries / assets / 原版 mainClass，本文件只覆盖与追加——这是继承式启动器的全部语义。
    "inheritsFrom": parent["id"],
    # 入口必须是我们的：选中 Forge BootstrapLauncher / Fabric KnotClient 一律算缺陷（唯一主导原则）。
    "mainClass": "dev.unimute.boot.UnimuteEntry",
    "type": "release",
    # 我们只加自己这一件；父版本的库不重抄（重抄等于两份真相，版本一升就分叉）。
    "libraries": [
        {"name": "dev.unimute:unimute-loader:1.20.1",
         "downloads": {"artifact": {"path": entry_name, "url": "", "size": os.path.getsize(entry)}}}
    ],
    # 参数分两栏：启动器把 .jvm 拼到 java 之后、.game 拼到 mainClass 之后。
    # 这里一个字节都不重写父版本已有的（--gameDir/--assetsDir/--version 等由启动器代入）。
    "arguments": {
        "game": [],
        "jvm": []
    },
    "logging": parent.get("logging", {}),
}

target = os.path.join(out_dir, vid, vid + ".json")
with open(target, "w", encoding="utf-8", newline="\n") as handle:
    json.dump(version, handle, ensure_ascii=False, indent=2, sort_keys=True)
    handle.write("\n")

print("PCL2_ALIAS parent=%s parent_id=%s" % (parent_path, parent["id"]))
print("PCL2_ALIAS mainClass=%s inheritsFrom=%s" % (version["mainClass"], version["inheritsFrom"]))
print("PCL2_ALIAS libraries=%d（只加我们那一件，父版本的不重抄） arguments.game=%d arguments.jvm=%d"
      % (len(version["libraries"]), len(version["arguments"]["game"]), len(version["arguments"]["jvm"])))
print("PCL2_ALIAS_FILE " + target)
PYEOF

STATUS=$?
[ "$STATUS" -eq 0 ] || fail "generate" "生成 json 失败（见上）"
TARGET="$OUT/$ID/$ID.json"
[ -f "$TARGET" ] || fail "no-output" "$TARGET 没生成"
echo "PCL2_ALIAS_FILE_BEGIN $TARGET"
cat "$TARGET"
echo "PCL2_ALIAS_FILE_END bytes=$(wc -c <"$TARGET")"
