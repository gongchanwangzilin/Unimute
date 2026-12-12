#!/usr/bin/env bash
# 造「成员命名空间冲突」探针：两件 mixin 各往同一个 owner 的同一个成员（同名 + 同描述符）新加字段，
# 并在处理器里**写一次、读一次**该字段（否则「引用重定向」没有任何可观察证据）。
#
# 产物不进仓库（只有本脚本进）：报告里贴 sha256 + 本脚本命令即可复现。
#
# 用法：bash scripts/dev/make-member-conflict-probes.sh --dist <dist 目录（含 unimute-loader.jar）> --out <产物目录>
#       加 --faulty 额外产一件「只改一处引用」的变体（保留旧名），用来验证 MEMBER_NAMESPACE_REFERENCE_STALE 真的会拒。
set -uo pipefail

JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
JAVAC="$JAVA_HOME/bin/javac"
JAR="$JAVA_HOME/bin/jar"
RELEASE=${UNIMUTE_PROBE_RELEASE:-21}
DIST=""
OUT=""
FAULTY=0
while [ $# -gt 0 ]; do
    case "$1" in
        --dist) DIST=$2; shift 2 ;;
        --out) OUT=$2; shift 2 ;;
        --faulty) FAULTY=1; shift ;;
        *) echo "unknown arg: $1" >&2; exit 2 ;;
    esac
done
[ -n "$DIST" ] && [ -n "$OUT" ] || { echo "usage: $0 --dist <dir> --out <dir> [--faulty]" >&2; exit 2; }
CP="$DIST/unimute-loader.jar"
[ -f "$CP" ] || { echo "missing $CP" >&2; exit 2; }

TARGET=${UNIMUTE_PROBE_TARGET:-net.minecraft.client.Minecraft}
# 两个变体：A 是「被保留原名」的一方，B 是「排序靠后、会被加前缀」的一方（文件名 z- 前缀保证靠后）。
for SIDE in a z; do
    MOD="mixinprob$SIDE"
    SRC="$OUT/src/$MOD"
    CLS="$OUT/classes/$MOD"
    rm -rf "$SRC" "$CLS"
    mkdir -p "$SRC/dev/unimute/probe$SIDE" "$CLS"
    cat > "$SRC/dev/unimute/probe$SIDE/MixinProbe.java" <<JAVA
package dev.unimute.probe$SIDE;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 构造冲突探针：@Unique 字段 + 写一次读一次（引用重定向的可观察证据）。 */
@Mixin(targets = "$TARGET")
public class MixinProbe {

    @Unique
    private int probe;

    @Inject(method = "tick", at = @At("HEAD"))
    private void unimuteProbeWriteRead(CallbackInfo info) {
        this.probe = this.probe + 1;
        System.out.println("UNIMUTE_MEMBER_PROBE ok side=$SIDE value=" + this.probe);
    }
}
JAVA
    "$JAVAC" --release "$RELEASE" -cp "$CP" -d "$CLS" "$SRC/dev/unimute/probe$SIDE/MixinProbe.java" || exit 3
    cat > "$CLS/$MOD.mixins.json" <<JSON
{"required": true, "package": "dev.unimute.probe$SIDE", "compatibilityLevel": "JAVA_21",
 "client": ["MixinProbe"], "injectors": {"defaultRequire": 0}}
JSON
    cat > "$CLS/fabric.mod.json" <<JSON
{"schemaVersion": 1, "id": "$MOD", "version": "1.0.0", "name": "$MOD probe",
 "mixins": ["$MOD.mixins.json"], "entrypoints": {}}
JSON
    ( cd "$CLS" && "$JAR" cf "$OUT/$MOD.jar" . ) || exit 3
    echo "PROBE jar=$OUT/$MOD.jar sha256=$(sha256sum "$OUT/$MOD.jar" | cut -d' ' -f1)"
done

if [ "$FAULTY" = "1" ]; then
    # 反例：B 里把字段名写成**另一个名字**（probeRenamed），处理器仍引用 probe——若引用重定向真的生效，
    # 载入期就该被 MEMBER_NAMESPACE_REFERENCE_STALE 拒；这条用来证明闸门不是摆设。
    MOD=mixinprobfaulty
    SRC="$OUT/src/$MOD"; CLS="$OUT/classes/$MOD"
    rm -rf "$SRC" "$CLS"; mkdir -p "$SRC/dev/unimute/probefaulty" "$CLS"
    sed -e 's/private int probe;/private int probeRenamed;/' \
        -e "s#package dev.unimute.probez;#package dev.unimute.probefaulty;#" \
        "$OUT/src/mixinprobez/dev/unimute/probez/MixinProbe.java" \
        > "$SRC/dev/unimute/probefaulty/MixinProbe.java"
    "$JAVAC" --release "$RELEASE" -cp "$CP" -d "$CLS" "$SRC/dev/unimute/probefaulty/MixinProbe.java" || exit 3
    cat > "$CLS/$MOD.mixins.json" <<JSON
{"required": true, "package": "dev.unimute.probefaulty", "compatibilityLevel": "JAVA_21",
 "client": ["MixinProbe"], "injectors": {"defaultRequire": 0}}
JSON
    cp "$CLS/../mixinprobez/fabric.mod.json" "$CLS/fabric.mod.json" 2>/dev/null || \
      cat > "$CLS/fabric.mod.json" <<JSON
{"schemaVersion": 1, "id": "$MOD", "version": "1.0.0", "name": "$MOD probe",
 "mixins": ["$MOD.mixins.json"], "entrypoints": {}}
JSON
    ( cd "$CLS" && "$JAR" cf "$OUT/$MOD.jar" . ) || exit 3
    echo "PROBE faulty jar=$OUT/$MOD.jar sha256=$(sha256sum "$OUT/$MOD.jar" | cut -d' ' -f1)"
fi
