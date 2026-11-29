#!/usr/bin/env bash
# 打「最小入口点探针」模组：只链 net.fabricmc.api.ModInitializer（我们自己的垫片），onInitialize 打一行 token。
#
# 为什么单独一件：判据是「模组入口点真的被执行」——那是能不能跑真实模组的电路本身。探针里刻意只有一个变量
# （入口点调用链）：没有 Forge 类型、没有 mixin、没有配置项。它一旦跑起来，别的模组报错时分得清是
# 「我们的入口点没跑」还是「模组自己炸了」。
#
# 编译期 classpath 必须是**我们自己的垫片**：优先用入口 jar（dist 产物，自带 net/fabricmc/api/*），
# 其次用 build/classes。两处都没有就失败——拿别人家的 ModInitializer 编出来的探针证明不了我们这条链。
#
# 用法：bash scripts/probe-mod.sh [--classpath <jar|目录>] [--out <目录>]
#   默认输出：~/.capy/work/mc-sandbox/probe-mods/unimute-entry-probe.jar（启动脚本按「一组模组」装它）
# 输出：PROBE_MOD path=… sha256=… modid=… entrypoint=… token=…
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/.." && pwd)
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}
CLASSES=""
OUT_DIR="${HOME}/.capy/work/mc-sandbox/probe-mods"
MODID=unimute-entry-probe
ENTRY=dev.unimute.probe.EntryProbe
TOKEN="UNIMUTE_ENTRYPOINT_PROBE OK ${MODID}"

while [ $# -gt 0 ]; do
    case "$1" in
        --classpath) CLASSES=$2; shift 2 ;;
        --out) OUT_DIR=$2; shift 2 ;;
        -h|--help) sed -n '2,20p' "$0"; exit 0 ;;
        *) echo "未知参数：$1" >&2; exit 2 ;;
    esac
done

[ -x "$JAVA_HOME/bin/javac" ] || { echo "没有 javac：$JAVA_HOME/bin/javac" >&2; exit 1; }
[ -x "$JAVA_HOME/bin/jar" ] || { echo "没有 jar：$JAVA_HOME/bin/jar" >&2; exit 1; }

# 找一份**我们自己**的垫片：入口 jar 优先（自带 net/fabricmc/api/*），其次 build/classes。
shim_in() {
    local path=$1
    case "$path" in
        # unzip -Z1 在这台机器的 Git Bash 下按 CRLF 出行，行尾留着 \r：精确匹配前必须先剥掉，
        # 否则「垫片明明在 jar 里」也会被判成找不到（同族缺陷今天已踩过一次）。
        *.jar) unzip -Z1 "$path" 2>/dev/null | tr -d '\r' | grep -qx 'net/fabricmc/api/ModInitializer.class' ;;
        *) [ -f "$path/net/fabricmc/api/ModInitializer.class" ] ;;
    esac
}

if [ -z "$CLASSES" ]; then
    for candidate in \
        "$REPO/dist/unimute-boot-0.1.0.jar" \
        "$REPO/build/classes/java/main" \
        "${HOME}/.capy/work/unimute-verify/dist/unimute-boot-0.1.0.jar" \
        "${HOME}/.capy/work/release-e77400e1/dist/unimute-boot-0.1.0.jar"; do
        if [ -e "$candidate" ] && shim_in "$candidate"; then
            CLASSES=$candidate
            break
        fi
    done
fi

[ -n "$CLASSES" ] || {
    echo "找不到带 net/fabricmc/api/ModInitializer.class 的垫片（入口 jar 或 build/classes）——" >&2
    echo "拿不到我们自己的垫片就不打探针：用别人家的 ModInitializer 编出来的东西证明不了我们这条链。" >&2
    exit 1
}
shim_in "$CLASSES" || { echo "指定的 classpath 里没有 net/fabricmc/api/ModInitializer.class：$CLASSES" >&2; exit 1; }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes"
# javac / jar 都是 Windows 进程：-d 与源码路径都得转成 Windows 形式，否则类会写到一个不存在的位置，
# 产物只剩描述符——而那份 jar 装进游戏后入口点当然不会有任何输出（失败会伪装成「入口点没跑」）。
"$JAVA_HOME/bin/javac" -nowarn -d "$(cygpath -w "$WORK/classes")" -cp "$(cygpath -w "$CLASSES")" \
    "$(cygpath -w "$HERE/probe-mod/EntryProbe.java")" || {
    echo "探针编译失败（classpath=$CLASSES）——javac 是 Windows 进程，源码路径也必须给 Windows 形式" >&2
    exit 1
}
cp "$HERE/probe-mod/fabric.mod.json" "$WORK/classes/fabric.mod.json"

mkdir -p "$OUT_DIR"
OUT="$OUT_DIR/${MODID}.jar"
rm -f "$OUT"
( cd "$WORK/classes" && "$JAVA_HOME/bin/jar" --create --file "$(cygpath -w "$OUT")" \
    --date=2026-01-01T00:00:00Z . >/dev/null ) || { echo "打 jar 失败：$OUT" >&2; exit 1; }

# 产物自证：描述符、入口类、token 三者都在，才谈得上「装进去能验」。
unzip -Z1 "$OUT" | tr -d '\r' | grep -qx 'fabric.mod.json' || { echo "产物里没有 fabric.mod.json：$OUT" >&2; exit 1; }
unzip -Z1 "$OUT" | tr -d '\r' | grep -qx 'dev/unimute/probe/EntryProbe.class' || {
    echo "产物里没有入口类 dev/unimute/probe/EntryProbe.class：$OUT" >&2
    exit 1
}

echo "PROBE_MOD path=$OUT bytes=$(stat -c %s "$OUT") sha256=$(sha256sum "$OUT" | cut -d' ' -f1)" \
     "modid=$MODID entrypoint=$ENTRY token=$TOKEN classpath=$CLASSES"
