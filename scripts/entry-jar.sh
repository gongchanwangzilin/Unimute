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
# 打包之前先过「构建成功闸」（scripts/build-gate.sh）：失败构建之后 packaging 会把半编译字节封进
# 发行件，而那个 jar 看起来完全正常（实测 sha 变过一次，见 build-gate.sh 的事故记录）。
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

# 闸门在打包脚本自己里，不依赖调用方（构建脚本即使 gradle 红了也可能返回 0）：
# 没有「构建成功」标记、标记读不出时间、或标记比最新 .class 旧，都拒绝打包。
. "$HERE/build-gate.sh"
require_successful_build "$REPO" || exit 5

. "$HERE/entry-jar-libs-check.sh"
. "$HERE/entry-jar-resources.sh"

STAGE=$(mktemp -d)
trap 'rm -rf "$STAGE"' EXIT
cp -r "$CLASSES"/. "$STAGE"/
# 资源目录（src/main/resources 的构建产物）的搬运放在解库之后：中间的 `rm -rf "$STAGE/META-INF"`
# 只该删库自带的 manifest，资源里的 META-INF/services 是我们要发的东西。

ASM_CORE=
LIBS_FILE=$(mktemp)
ANCHORS_FILE=$(mktemp)
trap 'rm -rf "$STAGE" "$LIBS_FILE" "$ANCHORS_FILE"' EXIT
bash "$HERE/runtime-libs.sh" "$REPO" > "$LIBS_FILE" || {
    echo "运行时 classpath 解析失败：入口 jar 的打包集合不能靠猜（见上面的报错行）" >&2
    exit 1
}

while IFS=$'\t' read -r coordinate jar; do
    [ -n "${jar:-}" ] || continue
    [ -f "$jar" ] || { echo "缺少依赖 $jar" >&2; exit 1; }
    case "$coordinate" in
        org.ow2.asm:asm:*) ASM_CORE=${coordinate##*:} ;;
    esac
    # 每个坐标都在它自己的 jar 里挑一个**只可能由它提供**的锚点条目。核对器只认这条精确路径：
    # 按 group 前缀判会撞上同前缀的别的坐标（实测 net.fabricmc 撞上我们自己的垫片）。
    anchor=$(entry_jar_anchor_of "$jar")
    if [ -z "$anchor" ]; then
        echo "依赖 $coordinate 里挑不出锚点类（纯资源 jar？）：无法证明它被打进产物，不能写进 bundled" >&2
        exit 1
    fi
    printf 'anchor.%s=%s\n' "$coordinate" "$anchor" >> "$ANCHORS_FILE"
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
# 资源目录必须一起进 jar（三态判定见 entry-jar-resources.sh）：源码树有、构建输出为空时直接拒绝打包，
# 那种 jar 一定缺 AT 配置这类数据。放在删 META-INF 之后，资源自带的 services 才不会被一起删掉。
entry_jar_stage_resources "$STAGE" "$REPO" || exit $?

[ -n "${ASM_CORE:-}" ] || { echo "解析不到 asm 核心（org.ow2.asm:asm），入口 jar 的 asm 版本会写成 unknown" >&2; ASM_CORE=unknown; }

# 打包集合的身份：**坐标集合的指纹**，而不是一句「来自构建解析」的空话——后者只有一个取值，
# 读起来像出处却不携带信息。同一个 sha 的两次构建若坐标集合不同，这个指纹就不同。
LIBS_COUNT=$(cut -f1 "$LIBS_FILE" | sort -u | wc -l | tr -d ' ')
HASHER=
for candidate in sha256sum shasum; do
    if command -v "$candidate" >/dev/null 2>&1; then HASHER=$candidate; break; fi
done
[ -n "${HASHER:-}" ] || { echo "找不到 sha256sum 也找不到 shasum：坐标集合指纹算不出来，而戳里那一行不能空着" >&2; exit 1; }
if [ "$HASHER" = "shasum" ]; then HASHER_ARGS="-a 256"; else HASHER_ARGS=""; fi
LIBS_ID=$(cut -f1 "$LIBS_FILE" | sort -u | "$HASHER" $HASHER_ARGS | cut -c1-12)
[ -n "${LIBS_ID:-}" ] || { echo "$HASHER 没有输出指纹：戳里那一行不能空着" >&2; exit 1; }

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
    # 每个坐标的锚点类：核对器按它判「这个坐标真的在」，不按 group 前缀。
    cat "$ANCHORS_FILE"
} > "$STAGE/unimute-boot-libs.properties"

echo "入口 jar 依赖清单：$(tr '\n' ' ' < "$STAGE/unimute-boot-libs.properties")"

# 构建戳：写进 jar 根目录，启动侧（dev.unimute.boot.BuildStamp）读它回答「这是哪一版」。
# 没有它，两个相隔几十个提交的 jar 在屏幕上一模一样——用户说「东西根本没变」时谁也证实不了。
# 三个字段必须齐全：启动侧缺一个就整条作废并报 unknown，只写一半的戳会让人以为另一半是可选的。
#
# 取法用子 shell 里的 `cd`，不用 `git -C "$REPO"`：REPO 是 Git Bash 的 /c/... 形态，
# 而 Windows 版 git 接到 `-C /c/...` 会直接 "cannot change to ..." 退出（实测：戳变成 unknown），
# 于是产物看起来打好了、标题上却是 unknown——这类静默失配正是构建戳要消灭的东西。
git_field() { ( cd "$REPO" && git "$@" 2>/dev/null ); }
BUILD_SHA=$(git_field rev-parse --short=8 HEAD || true)
BUILD_TIME=$(date -u +%Y-%m-%dT%H:%M:%SZ)
BUILD_TREE=$(git_field symbolic-ref --short -q HEAD || true)
[ -n "${BUILD_SHA:-}" ] || BUILD_SHA=unknown
[ -n "${BUILD_TREE:-}" ] || BUILD_TREE=detached
{
    printf 'sha=%s\n' "$BUILD_SHA"
    printf 'time=%s\n' "$BUILD_TIME"
    printf 'tree=%s\n' "$BUILD_TREE"
    # 打包集合的身份跟着戳一起走：同一个 sha 的两次构建，坐标集合不同就说明内容不同，
    # 这一行让「发行件里的库和清单对不上」有东西可查，而不是一句「来自构建解析」的空话。
    printf 'libs=%s id=%s\n' "$LIBS_COUNT" "$LIBS_ID"
} > "$STAGE/unimute-build.properties"
echo "入口 jar 构建戳：build=$BUILD_SHA time=$BUILD_TIME tree=$BUILD_TREE"
if [ "$BUILD_SHA" = "unknown" ]; then
    echo "[BUILD_STAMP_MISSING] 构建戳取不到 sha（$REPO 不是 git 工作树？）：这份产物在标题上会显示 unknown，无法与旧版区分。" >&2
fi

mkdir -p "$(dirname "$OUT")"
# 核对要读的两样都在转成 Windows 路径之前留住：unzip 与 properties 都按 Git Bash 路径用。
PROPS="$STAGE/unimute-boot-libs.properties"
OUT_UNIX="$OUT"
# 调用方偶尔会给一个 Windows 路径（`C:\…`）：sha256sum 认不出它，回读 sha 就空，
# 于是产物明明打好了却按「落盘与打包字节不一致」退出 4。这里统一折成 Git Bash 路径。
case "$OUT" in
    [A-Za-z]:*) OUT_UNIX=$(cygpath -u "$OUT" 2>/dev/null || printf '%s' "$OUT") ;;
esac
# 打包交给 entry-jar-pack.py：它会让落盘失败抛出去，并打印落盘产物的 sha256。
# Windows 上 python 是原生进程，读不了 Git Bash 的 /c/… 路径；POSIX 上根本没有 cygpath，路径本来就是对的。
# 之前这里无条件调 cygpath，Linux runner 上把它折成空串，于是 python 收到一个空脚本名——
# 首次在 runner 上打包就死在这一行（ENTRY_JAR_PACK 之前的一切都已经通过了）。
to_native() {
    if command -v cygpath >/dev/null 2>&1; then cygpath -w "$1"; else printf '%s' "$1"; fi
}
# 空串才是真正的危险：少一个工具只挡住这一条路，而**静默变成空**的路径会被 python 解释成别的东西，
# 报出来的错与真因隔着两行（今天那一发就是 `can't find '__main__' module in <cwd>`）。
# 所以转换结果逐个核对，空就停在这里并点名是哪一个。
require_path() {
    [ -n "$2" ] || {
        echo "路径转换后是空串（$1）：空路径交给打包器只会得到一个误导性的报错，停在这里。" >&2
        exit 1
    }
}
pick_python() {
    local candidate
    for candidate in python3 python; do
        # 只 `command -v` 不够：Windows 上 python3 常是 Microsoft Store 的 App Execution Alias 桩，
        # 名字在、跑起来什么都不做。探一次 `-c pass` 才算数。
        if command -v "$candidate" >/dev/null 2>&1 && "$candidate" -c 'pass' >/dev/null 2>&1; then
            printf '%s' "$candidate"
            return 0
        fi
    done
    return 1
}
PYTHON=${PYTHON:-$(pick_python || true)}
[ -n "${PYTHON:-}" ] || { echo "找不到能跑的 python（python3 与 python 都各探了一次 -c pass）" >&2; exit 1; }
PACK_SCRIPT=$(to_native "$HERE/entry-jar-pack.py")
require_path script "$PACK_SCRIPT"
# 版本串只有一个来源：`build.gradle` 的 `version = '…'`。这里解析它，写进 manifest 与 jar 内的
# `META-INF/unimute-shim.json`——玩家拿到的 jar 要能自己说出「我是哪一版、给哪个 MC」。
JAR_VERSION=$(sed -n "s/^version = '\(.*\)'\s*$/\1/p" "$REPO/build.gradle" | head -n1)
[ -n "${JAR_VERSION:-}" ] || { echo "build.gradle 里取不到 version = '…' 那一行：版本串没有来源，打包停止（不许猜一个写进去）" >&2; exit 3; }
JAR_MC_VERSION=1.20.1
PACK_STAGE=$(to_native "$STAGE")
require_path stage "$PACK_STAGE"
PACK_OUT=$(to_native "$OUT")
require_path out "$PACK_OUT"
PACK_LOG=$("$PYTHON" "$PACK_SCRIPT" --stage "$PACK_STAGE" --out "$PACK_OUT" \
  --version "$JAR_VERSION" --mc-version "$JAR_MC_VERSION" 2>&1) || {
    printf '%s\n' "$PACK_LOG" >&2
    echo "入口 jar 打包失败：$OUT_UNIX 没有更新（盘上可能还是上一次的旧产物）" >&2
    exit 3
}
printf '%s\n' "$PACK_LOG"
PACKED_SHA=$(printf '%s' "$PACK_LOG" | sed -n 's/^ENTRY_JAR_SHA256=//p' | sed -n '1p')
[ -n "${PACKED_SHA:-}" ] || { echo "打包器没有打印产物 sha256：核对的输入无法与刚打出来的字节对齐" >&2; exit 3; }

# 核对的对象只能是**落盘后的最终路径**：先证明盘上这份就是刚打出来的那一份。
ON_DISK_SHA=$(sha256sum "$OUT_UNIX" | cut -d' ' -f1)
if [ "$ON_DISK_SHA" != "$PACKED_SHA" ]; then
    echo "落盘产物与打包器写出的字节不一致：盘上 $ON_DISK_SHA ≠ 打包器 $PACKED_SHA" >&2
    echo "（目标 jar 被占用时 os.replace 可能整段没生效——这时盘上是旧产物，核对它会给出假的通过）" >&2
    exit 4
fi

# 「宣称打包了」必须由产物自己回答：bundled= 里每个坐标都要在 jar 里找得到类。
# 这一步是发行件的闸门——缺一个就失败退出，绝不产出一个看着正常、跑起来 NoClassDefFoundError 的 jar。
entry_jar_verify_bundled "$OUT_UNIX" "$PROPS"

# 资源同理：staging 里带着的每一个资源条目都要在产物里读回来。
# 少了 AT 配置这类数据，jar 照样能启动，症状是「access-transformers 一条都没生效」——
# 那看起来像功能没做，实际是没发出去。
entry_jar_verify_resources "$OUT_UNIX" "$REPO/build/resources/main" || exit $?
