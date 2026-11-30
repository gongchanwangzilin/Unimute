#!/usr/bin/env bash
# 生成 libs/minecraft-1.20.1-intermediary.jar —— 唯一产出方，唯一一条管道。
#
# 为什么必须全量重映射：成员改名要**沿继承链传播**。接口上的抽象方法叫 method_25394，
# 实现类 class_437 里同一条若还叫 a(class_332,int,int,float)，任何 extends class_437 的类都编不过
# （补上 25395 又缺 25399，一路撞到 class_362 里这些方法是 final，两头不可能同时满足）。
#
# 旧桩的实测缺陷：与全量重映射的结果逐类比对（同描述符、不同名字），
# 7436 个类里 **3568 个**有至少一处陈旧成员名，合计 **11293 个成员** —— 不是「某个屏幕编不过」，
# 是整张桩的继承成员名都没传播。
#
# 唯一性：这个文件只许由本脚本写。同一个中间产物被多个线程重写，本轮已经吃过一次
# （索引 jar 被换回旧版，导致整轮假缺口）。
set -euo pipefail

INPUT="${1:-$HOME/.capy/work/mc-sandbox/client-1.20.1-merged.jar}"
TINY="${2:-$HOME/.capy/work/host-jar/maps/intermediary/mappings/mappings.tiny}"
OUTPUT="${3:-libs/minecraft-1.20.1-intermediary.jar}"

# 输入必须是我们核对过的那一份：混淆名客户端合并 jar，sha256 见下。
EXPECTED_INPUT_SHA256="a4f2db4cbe2fa14302e160d9c5de4fae1d48d5abf8b2790fe3ca60217b0c0fc6"
actual="$(sha256sum "$INPUT" | cut -d' ' -f1)"
if [ "$actual" != "$EXPECTED_INPUT_SHA256" ]; then
  echo "输入 jar 的 sha256 不是核对过的那一份：$actual" >&2
  echo "确认过再改这一行，不要拿未知来源的 jar 生成编译桩。" >&2
  exit 2
fi

echo "input=$INPUT sha256=$actual"
echo "sha256 before: $(sha256sum "$OUTPUT" 2>/dev/null || echo '<不存在>')"

java_bin="D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java"
javac_bin="D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/javac"
TR_DIR="$HOME/.capy/work/l3probe/tr"
ASM_JARS="$(find "$HOME/.gradle/caches/modules-2/files-2.1/org.ow2.asm" -name '*-9.11.1.jar' | paste -sd';' | sed "s|$HOME|C:/Users/Administrator|g")"
CP="$TR_DIR/tiny-remapper-0.15.0.jar;$TR_DIR/mapping-io-0.7.1.jar;$TR_DIR/asm-commons-9.11.1.jar;$TR_DIR/asm-util-9.11.1.jar;$ASM_JARS"

build_dir="$HOME/.capy/work/host-stub-build"
rm -rf "$build_dir"
mkdir -p "$build_dir"
"$javac_bin" -encoding UTF-8 -proc:none -nowarn -d "$build_dir" -cp "$CP" \
  "$(dirname "$0")/RemapHostStub.java"
"$java_bin" -Xmx3G -cp "$build_dir;$CP" RemapHostStub "$INPUT" "$TINY" "$OUTPUT"

echo "sha256 after:  $(sha256sum "$OUTPUT" | cut -d' ' -f1)"
echo "校验（三个被实测拒过的类必须真有这些成员）:"
for probe in "net.minecraft.class_437:method_25394" "net.minecraft.class_339:method_25394" "net.minecraft.class_4185:method_25306"; do
  cls="${probe%%:*}"
  member="${probe##*:}"
  if "D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/javap" -p -cp "$OUTPUT" "$cls" | grep -q "$member"; then
    echo "  OK   $cls#$member"
  else
    echo "  MISS $cls#$member" >&2
    exit 3
  fi
done
