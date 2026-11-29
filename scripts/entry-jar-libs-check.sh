#!/usr/bin/env bash
# 入口 jar 的「宣称打包了什么」与「真的打包进去了什么」之间的判据。
#
# 为什么要有这个文件：`entry-jar.sh` 用 `unzip ... || true` 解包依赖，解包失败被吞掉，
# 而写 `bundled=` 那一步照旧把坐标写进去——于是产物**宣称带着 jackson、实际一个类都没有**，
# 直到玩家那边 `NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper` 才暴露。
# 「宣称」与「实际」之间没有任何判据，是发行件里最贵的一类洞。
#
# 用法（被 entry-jar.sh 与测试共同调用）：
#   . scripts/entry-jar-libs-check.sh
#   entry_jar_verify_bundled <入口 jar> <unimute-boot-libs.properties>
#
# 判据：`bundled=` 里的每个坐标，在 jar 里至少要有 1 个类落在它的包名前缀下。
# 少任何一个 → 非零退出，并把缺的坐标与查过的前缀原样打出来（不静默、不降级）。

# 坐标 → jar 里应有的包名前缀（带尾斜杠）。未列出的坐标按「group 的点换成斜杠」推。
entry_jar_package_prefix() {
    local group=${1%%:*}
    case "$group" in
        com.fasterxml.jackson.core) printf 'com/fasterxml/jackson/' ;;
        org.ow2.asm) printf 'org/objectweb/asm/' ;;
        *) printf '%s/' "$(printf '%s' "$group" | tr '.' '/')" ;;
    esac
}

# 统计 jar 里以给定前缀开头的条目数（-Z1 只列名字，不依赖 unzip -l 的排版）。
entry_jar_entries_under() {
    local jar=$1 prefix=$2 count
    count=$(unzip -Z1 "$jar" 2>/dev/null | grep -c "^${prefix}" || true)
    printf '%s' "${count:-0}"
}

entry_jar_verify_bundled() {
    local jar=$1 properties=$2
    [ -f "$jar" ] || { echo "入口 jar 不存在，无从核对：$jar" >&2; return 1; }
    [ -f "$properties" ] || { echo "没有 $properties：拿不到「宣称打包了哪些库」" >&2; return 1; }

    local declared
    declared=$(grep -a '^bundled=' "$properties" | head -1 | cut -d= -f2-)
    [ -n "${declared// /}" ] || { echo "$properties 里没有 bundled=：无法核对宣称与实际" >&2; return 1; }

    local missing=0 total=0 coordinate prefix count
    local old_ifs=$IFS
    IFS=','
    for coordinate in $declared; do
        [ -n "${coordinate// /}" ] || continue
        total=$((total + 1))
        prefix=$(entry_jar_package_prefix "$coordinate")
        count=$(entry_jar_entries_under "$jar" "$prefix")
        if [ "$count" -eq 0 ]; then
            echo "入口 jar 缺 $coordinate：jar 里没有任何 ${prefix}* 条目（宣称打包了，实际没有）" >&2
            missing=$((missing + 1))
        fi
    done
    IFS=$old_ifs

    if [ "$missing" -gt 0 ]; then
        echo "入口 jar 核对失败：$total 个宣称坐标里有 $missing 个在 jar 里找不到类（$jar）" >&2
        return 1
    fi
    echo "入口 jar 核对通过：bundled 的 $total 个坐标在 jar 里都有类（$jar）"
    return 0
}
