#!/usr/bin/env bash
# 入口 jar 的资源目录：三态判定 + 产物回读。
#
# 为什么单独成文件：`entry-jar.sh` 以前只搬 `build/classes/java/main`，从不搬 `build/resources/main`。
# 于是 `src/main/resources/**` 里的东西（第一个受害者是 `dev/unimute/host/at/forge-47.4.28.cfg` 那 456 条 AT）
# 在源码树里、在 gradle 的 resources 输出里，但不**在玩家拿到的那个 jar 里**——机制全对、数据没进 jar，
# 日志里看起来像「这个功能没实现」。
#
# 这是「我们以为发了、实际没发」那一族的第三次（前两次是依赖 jar 的胖瘦），所以判定按三态写，
# 而且每一态都带一行自证；打包之后还要**从产物里读回来**，不拿 staging 里的文件当证据：
#
#   1. `build/resources/main` 非空            → 拷进 staging，打 `resources_files=<N>`；
#   2. 两边都没有（这次构建确实没有资源）      → 打 `resources_files=0`，不是错误；
#   3. 源码树有资源、输出为空（gradle 那一步没跑或输出路径变了）→ 带码失败，别打包。
#
# 第三态是关键：这种时候打出来的 jar 一定是坏的，让它失败比让它静默产出强，
# 而「目录存在就带上、不存在就静默跳过」正是这一族事故的成因。

ENTRY_JAR_RESOURCES_UNBUILT=6
ENTRY_JAR_RESOURCES_MISSING=7

# 条目列举不另写一份：用 entry-jar-libs-check.sh 里那一个 `entry_jar_names_file`。
# 它走 python 的 zipfile、按 LF 写文件，正是为了躲开 Git Bash `unzip -Z1` 的行尾/前缀差异——
# 那条路我们已经踩过一次（核对器在一条完全正确的产物上报「10 个坐标全部找不到」）。
ENTRY_JAR_RESOURCES_HERE=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
. "$ENTRY_JAR_RESOURCES_HERE/entry-jar-libs-check.sh"

# 数一棵树下有多少个普通文件；目录不存在就是 0（不是错误，用它区分「没有」与「没读到」）。
entry_jar_count_files() {
    [ -d "$1" ] || { printf '0\n'; return 0; }
    find "$1" -type f | wc -l | tr -d ' \n'
}

# 把构建出来的资源带进 staging（$1 = staging 目录，$2 = 仓库根）。
entry_jar_stage_resources() {
    local stage=$1 repo=$2
    local built=$repo/build/resources/main
    local declared=$repo/src/main/resources
    local built_files declared_files
    built_files=$(entry_jar_count_files "$built")
    declared_files=$(entry_jar_count_files "$declared")
    if [ "$built_files" -gt 0 ]; then
        cp -r "$built"/. "$stage"/
        printf 'ENTRY_JAR_RESOURCES resources_files=%s declared=%s source=build/resources/main\n' \
            "$built_files" "$declared_files"
        return 0
    fi
    if [ "$declared_files" -gt 0 ]; then
        printf 'RESOURCES_UNBUILT: src/main/resources 有 %s 个文件，而 build/resources/main 是空的（或不存在）——这个 jar 一定缺这些资源，拒绝打包\n' \
            "$declared_files" >&2
        return "$ENTRY_JAR_RESOURCES_UNBUILT"
    fi
    printf 'ENTRY_JAR_RESOURCES resources_files=0 declared=0 source=none\n'
    return 0
}

# 从**产物**里读回资源条目（$1 = 落盘后的 jar，$2 = 用于对照的资源目录）。
# staging 里有过、jar 里没有 = 打包把资源漏了，这一条是它唯一能抓住的地方。
#
# 三条不许混：①读不出条目（核对本身失败）、②条目读到了但没有这一条（真的漏打）、
# ③名字形态不同（前缀/尾随空白）——第三种要把产物里同名的条目贴出来，否则日志里
# 「真的没打进去」与「打进去了但名字不一样」长得一模一样。
entry_jar_verify_resources() {
    local jar=$1 built=$2
    local total
    total=$(entry_jar_count_files "$built")
    if [ "$total" -eq 0 ]; then
        printf 'ENTRY_JAR_RESOURCES_IN_JAR resources_in_jar=0 expected=0\n'
        return 0
    fi
    local entries=() missing=() entry base matches jar_count
    mapfile -t entries < <(cd "$built" && find . -type f | sed 's|^\./||' | sort)
    list=$(mktemp)
    if ! entry_jar_names_file "$jar" "$list"; then
        rm -f "$list"
        printf '产物读不出条目（%s）：核对无法进行，这一条不当作「资源漏打」\n' "$jar" >&2
        return "$ENTRY_JAR_RESOURCES_MISSING"
    fi
    jar_count=$(wc -l < "$list" | tr -d ' \n')
    # 自证读数：下次看日志就知道「条目没读到」还是「条目真缺」，不必再猜。
    printf 'ENTRY_JAR_RESOURCES_JAR_LIST jar=%s jar_entries=%s expected=%s\n' \
        "$jar" "${jar_count:-0}" "$total"
    if [ "${jar_count:-0}" -eq 0 ]; then
        rm -f "$list"
        printf '产物里一个条目都没有：%s\n' "$jar" >&2
        return "$ENTRY_JAR_RESOURCES_MISSING"
    fi
    for entry in "${entries[@]}"; do
        grep -Fxq -- "$entry" "$list" || missing+=("$entry")
    done
    if [ "${#missing[@]}" -gt 0 ]; then
        printf '资源没有进产物：%s\n' "${missing[*]}" >&2
        printf '入口 jar 缺 %s 个资源条目（staging 带着 %s 个）：产物与宣称不符\n' "${#missing[@]}" "$total" >&2
        for entry in "${missing[@]}"; do
            base=${entry##*/}
            matches=$(grep -F -- "$base" "$list" | awk 'NR <= 3')
            if [ -n "$matches" ]; then
                printf '产物里同名的条目（形态可能不同）：%s\n' "$matches" >&2
            fi
        done
        rm -f "$list"
        return "$ENTRY_JAR_RESOURCES_MISSING"
    fi
    rm -f "$list"
    printf 'ENTRY_JAR_RESOURCES_IN_JAR resources_in_jar=%s expected=%s\n' "${#entries[@]}" "$total"
    return 0
}
