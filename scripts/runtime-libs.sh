#!/usr/bin/env bash
# 打印运行时真正会用到的**全部**库 jar（坐标 + 绝对路径），来源是仓里已有的那条 Gradle 任务：
#
#     ./gradlew -q printRuntimeClasspath
#
# 为什么不自己再加一个任务：`build.gradle` 里本来就有 `printRuntimeClasspath`，用 `-I` 再挂一个同名任务
# 会让 Gradle 在评估根项目时就失败（实测 `Cannot add task … as a task with that name already exists`），
# 于是这条链在第一步就断。**能用已有的就用已有的。**
#
# 为什么是「全部」而不是白名单：这里是**入口 jar 的打包集合**。以前这份清单只要 jackson 与 asm，
# 于是 `net.fabricmc:tiny-remapper` 与 `net.fabricmc:mapping-io` 从来没被打进去——发行件在
# `GameClassRemap.apply` 上 `NoClassDefFoundError: net/fabricmc/tinyremapper/TinyRemapper`。
# 白名单的形态决定了「新加一个依赖」必然漏，而漏了要到玩家机器上才暴露。
#
# 坐标怎么来：jar 路径就是 Gradle 缓存的布局
#   …/caches/modules-2/files-2.1/<group>/<artifact>/<version>/<hash>/<artifact>-<version>.jar
# 从路径里直接读出 group/artifact/version，**不靠文件名拆**（`jackson-core-2.23.0` 这类名字一拆就错）。
#
# 另外补一条**Forge 随包的第三方库**：`com.electronwill.night-config`。按唯一主导原则 Forge 的 jar 不进运行期，
# 但 Forge 模组的 API 面（`ModLoadingContext#registerConfig`）签名里就带着 `com.electronwill.nightconfig.*`，
# 运行期没有它就是一个 `NoClassDefFoundError`。版本**从 Forge 版本 json 的 libraries 清单里抄**，不自己挑：
# 抄出来的坐标与 jar 路径都打印出来，可复算。
#
# 用法：bash scripts/runtime-libs.sh [worktree 目录]
# 输出：每行 `group:artifact:version<TAB>jar 绝对路径`
set -uo pipefail

TREE=${1:-$(cd "$(dirname "$0")/.." && pwd)}
JAVA_HOME=${JAVA_HOME:-/d/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d}

# 用例与调试可以直接喂一条现成的 classpath 串，不必真的跑 Gradle。
if [ -n "${UNIMUTE_RUNTIME_CLASSPATH:-}" ]; then
    resolved=$UNIMUTE_RUNTIME_CLASSPATH
else
    resolved=$(cd "$TREE" && JAVA_HOME="$JAVA_HOME" GRADLE_OPTS="-Xmx1200m" \
        ./gradlew -q printRuntimeClasspath 2>/dev/null)
    status=$?
    if [ "$status" -ne 0 ] || [ -z "${resolved// /}" ]; then
        echo "解析运行时 classpath 失败（gradlew 退出 $status，没有输出）。入口 jar 的打包集合不能靠猜。" >&2
        exit 1
    fi
fi

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
# 分隔符跟着**串里实际出现的那个**走：Gradle 在 Windows 上写 ';'、在 POSIX 上写 ':'。
# 硬编码 ';' 的后果是 Linux runner 上整条 classpath 被当成一条不存在的 jar（CI 实跑就停在这一条）。
case "$resolved" in
    *";"*) CP_SEPARATOR=';' ;;
    *) CP_SEPARATOR=':' ;;
esac
printf '%s\n' "$resolved" | tr "$CP_SEPARATOR" '\n' > "$WORK/entries"

# 路径 → 坐标。缓存布局里的三段之后就是 group/artifact/version；不在缓存布局里的（我们自己产出的目录、
# 别人塞进来的 jar）一律报错，不猜——猜出来的坐标会写进 bundled=，那正是缺 tiny-remapper 的成因。
coordinate_of() {
    local path=$1 unix rest group artifact version
    unix=$(printf '%s' "$path" | tr -d '\r' | sed 's|\\|/|g')
    case "$unix" in
        */files-2.1/*) ;;
        *) return 1 ;;
    esac
    rest=${unix#*/files-2.1/}
    group=${rest%%/*}
    rest=${rest#*/}
    artifact=${rest%%/*}
    rest=${rest#*/}
    version=${rest%%/*}
    if [ -z "$group" ] || [ -z "$artifact" ] || [ -z "$version" ]; then
        return 1
    fi
    printf '%s:%s:%s' "$group" "$artifact" "$version"
}

: > "$WORK/pairs"
while IFS= read -r entry; do
    entry=$(printf '%s' "$entry" | tr -d '\r' | sed 's/^[[:space:]]*//; s/[[:space:]]*$//')
    [ -n "$entry" ] || continue
    case "$entry" in
        # 我们自己的编译产物目录不是依赖，直接丢掉（不是错误）。
        *classes\\java\\main|*classes/java/main|*resources\\main|*resources/main) continue ;;
        *.jar) : ;;
        *) echo "classpath 里有一条认不出的条目：$entry" >&2; exit 1 ;;
    esac
    if [ ! -f "$entry" ]; then
        echo "classpath 里的 jar 不存在：$entry" >&2
        exit 1
    fi
    coordinate=$(coordinate_of "$entry") || {
        echo "无法从缓存路径读出坐标：$entry（打包集合必须能逐个坐标核对，读不出来就不打包）" >&2
        exit 1
    }
    printf '%s\t%s\n' "$coordinate" "$entry" >> "$WORK/pairs"
done < "$WORK/entries"

# night-config（Forge 模组 API 面要用的那一个）不许从本机的 meta 树上抄版本：那条路径在 CI 上根本不存在，等于把开发机的盘符
# 写进了打包步骤。它和其它依赖一样由**构建解析**（build.gradle 里声明坐标，Gradle 定版本），
# 这里只核对它是否真的在解析结果里——不在就带坐标拒绝，绝不静默少打一个库。

sort -u -t$'\t' -k1,1 "$WORK/pairs" > "$WORK/sorted"
count=$(wc -l < "$WORK/sorted" | tr -d ' ')
if [ "${count:-0}" -eq 0 ]; then
    echo "运行时 classpath 解析出 0 个 jar：这不是「没有依赖」，是我们没解析到（不许据此打一个空壳）" >&2
    exit 1
fi

# 这几件是发行件的硬要求，缺一件就在游戏里变成 NoClassDefFoundError。缺了明说，别等到玩家那里。
for required in net.fabricmc:tiny-remapper net.fabricmc:mapping-io org.ow2.asm:asm; do
    if ! cut -f1 "$WORK/sorted" | grep -q "^${required}:"; then
        echo "运行时 classpath 里没有 $required（发行件会在启动时 NoClassDefFoundError）；在 build.gradle 里声明这个坐标，版本由依赖图决定，别从本机路径抄。" >&2
        exit 1
    fi
done

# night-config **不许**出现在打包集合里：我们的垫片 IConfigSpec 编译期继承真库的 UnmodifiableConfig，
# 而真库由 MC 侧运行期提供（版本 json 的 libraries 里就有）。打进来的后果是同一个 FQN 两份定义——
# 与 IEventBus 那次父子加载器各一份是同一种错。build.gradle:93-97 为此特意写成 compileOnly。
if cut -f1 "$WORK/sorted" | grep -q "^com.electronwill.night-config:"; then
    echo "运行时 classpath 里出现了 com.electronwill.night-config：它必须由 MC 侧运行期提供，不许打进入口 jar（同一个 FQN 两份定义）。" >&2
    exit 1
fi

cat "$WORK/sorted"
