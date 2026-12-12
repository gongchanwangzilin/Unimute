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
# Windows 上的 javac/jar 是原生程序，不认 /c/... 形式的路径：统一转成 C:/...
command -v cygpath >/dev/null && { DIST=$(cygpath -m "$DIST"); OUT=$(cygpath -m "$OUT"); }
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
    # 最小合法形态：只写 required / package / mixins。为跑通**去掉了两个键**（写在报告里，不许当成
    # 加载器已支持它们）：`client`（我们按缺口判，未承载）与 `injectors.defaultRequire`（同上）。
    cat > "$CLS/$MOD.mixins.json" <<JSON
{"required": true, "package": "dev.unimute.probe$SIDE", "mixins": ["MixinProbe"]}
JSON
    cat > "$CLS/fabric.mod.json" <<JSON
{"schemaVersion": 1, "id": "$MOD", "version": "1.0.0", "name": "$MOD probe",
 "mixins": ["$MOD.mixins.json"], "entrypoints": {}}
JSON
    ( cd "$CLS" && "$JAR" cf "$OUT/$MOD.jar" . ) || exit 3
    echo "PROBE jar=$OUT/$MOD.jar sha256=$(sha256sum "$OUT/$MOD.jar" | cut -d' ' -f1) keys-removed=client,injectors.defaultRequire"
done

if [ "$FAULTY" = "1" ]; then
    # 反例（尚未实现）：不能靠「源码里把字段改名、处理器仍写旧名」造——javac 直接编译不过
    # （`this.probe` 找不到符号）。真实的「引用没跟着重定向」只能由字节码侧把**字段声明**改名、
    # 处理器里的引用保持旧名来造，即用 dist 自带的 ASM 做一次字段改名重写。未实现前显式报错，不产假反例。
    echo "FAULTY_NOT_IMPLEMENTED: 反例需字节码侧字段改名（ASM），源码层造不出来" >&2
    exit 4
fi
