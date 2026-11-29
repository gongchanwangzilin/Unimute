#!/usr/bin/env bash
# 打「启动器只给一个 jar」的那种入口 jar：我们的类 + 运行时依赖全部塞进去。
#
# 为什么必须自带依赖：PCL2/官方启动器按版本 json 的 libraries 原样拼 -cp，
# 除这一条以外不会再给任何人开后门。boot 读版本清单要用 jackson，
# 少了它游戏在 UnimuteEntry 里就 NoClassDefFoundError——那时玩家看到的只是闪退。
#
# 合并进来的库会丢掉各自的 manifest，于是 Class#getPackage().getImplementationVersion()
# 对它们返回 null，启动日志只能写 unknown。所以解析出来的版本在这里落成包内资源
# `unimute-boot-libs.properties`（每个 asm 构件一条），启动侧读它，日志里就有确切版本可查。
#
# asm 构件不写清单：注入路径用到的 asm 构件的集合由 Gradle 的 runtimeClasspath 决定
# （核心 + tree + analysis，将来还可能多）。写死就一定会漏，而漏了的表现是启动时
# NoClassDefFoundError，看起来像「注入坏了」。**同一族版本必须一致**——tree/analysis 直接构造
# 核心的类型，混版本出的是难查的错，所以版本不一致在这里直接失败。
set -euo pipefail

REPO=$(cd "$(dirname "$0")/.." && pwd)
OUT=${1:-$REPO/dist/unimute-boot-0.1.0.jar}
CLASSES=$REPO/build/classes/java/main
HERE=$(dirname "$0")

[ -d "$CLASSES/dev/unimute" ] || { echo "先编译：./gradlew compileJava" >&2; exit 1; }

. "$HERE/entry-jar-libs-check.sh"

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
cp -r "$CLASSES"/. "$STAGE"/

ASM_CORE=
LIBS_FILE=$(mktemp)
trap 'rm -rf "$STAGE" "$LIBS_FILE"' EXIT
bash "$HERE/runtime-libs.sh" "$REPO" > "$LIBS_FILE"

while IFS=$'\t' read -r coordinate jar; do
    [ -n "${jar:-}" ] || continue
    [ -f "$jar" ] || { echo "缺少依赖 $jar" >&2; exit 1; }
    case "$coordinate" in
        org.ow2.asm:asm:*) ASM_CORE=${coordinate##*:} ;;
    esac
    # 整个解包再删 META-INF：Git Bash 的 unzip 对星号模式匹配不到 org/ 下的条目
    # （实测 `unzip ... 'org/*'` 退出码 0 却一个文件都不出），那就不要依赖模式。
    # 但**失败不许吞**：吞掉之后清单照旧写坐标，产物就会「宣称带 jackson、实际一个类都没有」，
    # 玩家那边才 NoClassDefFoundError。打包后的核对在最后一步，这条是它的第一道闸。
    if ! unzip -o -q "$jar" -d "$STAGE"; then
        echo "解包失败：$jar（入口 jar 会缺它的类，而 bundled= 仍会写它——不静默跳过）" >&2
        exit 1
    fi
done < "$LIBS_FILE"
rm -rf "$STAGE/META-INF"

[ -n "${ASM_CORE:-}" ] || { echo "解析不到 asm 核心（org.ow2.asm:asm），入口 jar 的 asm 版本会写成 unknown" >&2; ASM_CORE=unknown; }

{
    printf 'asm.core=%s\n' "$ASM_CORE"
    while IFS=$'\t' read -r coordinate jar; do
        case "$coordinate" in
            org.ow2.asm:asm-*) ;;
            *) continue ;;
        esac
        rest=${coordinate#org.ow2.asm:}
        artifact=${rest%%:*}
        version=${rest##*:}
        if [ "$ASM_CORE" != "unknown" ] && [ "$version" != "$ASM_CORE" ]; then
            echo "asm 构件版本不一致：$artifact=$version，核心=$ASM_CORE。tree/analysis 直接构造核心的类型，混版本必须停。" >&2
            exit 1
        fi
        printf 'asm.%s=%s\n' "${artifact#asm-}" "$version"
    done < "$LIBS_FILE"
    # 这一行是别名 json 的排除依据：入口 jar 已经带着的库，别名里一律不再列同坐标。
    # 少了它，`Pcl2VersionJson` 只能按 asm 三个键还原，别的库就会在 classpath 上出现两份。
    printf 'bundled=%s\n' "$(cut -f1 "$LIBS_FILE" | paste -sd, -)"
} > "$STAGE/unimute-boot-libs.properties"

echo "入口 jar 依赖清单：$(tr '\n' ' ' < "$STAGE/unimute-boot-libs.properties")"

mkdir -p "$(dirname "$OUT")"
# 核对要读的两样都在转成 Windows 路径之前留住：unzip 与 properties 都按 Git Bash 路径用。
PROPS="$STAGE/unimute-boot-libs.properties"
OUT_UNIX="$OUT"
STAGE="$(cygpath -w "$STAGE")" OUT="$(cygpath -w "$OUT")" python - <<'PY'
import os, zipfile

stage, out = os.environ["STAGE"], os.environ["OUT"]
manifest = "Manifest-Version: 1.0\r\nMain-Class: dev.unimute.boot.UnimuteEntry\r\n\r\n"
entries = sorted(os.path.relpath(os.path.join(root, name), stage).replace(os.sep, "/")
                 for root, _, names in os.walk(stage) for name in names)
with zipfile.ZipFile(out + ".tmp", "w", zipfile.ZIP_DEFLATED) as jar:
    jar.writestr("META-INF/MANIFEST.MF", manifest)
    for entry in entries:
        jar.write(os.path.join(stage, entry), entry)
os.replace(out + ".tmp", out)
print("entry jar: %s (%d 字节, %d 个条目)" % (out, os.path.getsize(out), len(entries) + 1))
PY

# 「宣称打包了」必须由产物自己回答：bundled= 里每个坐标都要在 jar 里找得到类。
# 这一步是发行件的闸门——缺一个就失败退出，绝不产出一个看着正常、跑起来 NoClassDefFoundError 的 jar。
entry_jar_verify_bundled "$OUT_UNIX" "$PROPS"
