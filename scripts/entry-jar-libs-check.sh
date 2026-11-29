#!/usr/bin/env bash
# 入口 jar 的「宣称打包了什么」与「真的打包进去了什么」之间的判据。
#
# 为什么要有这个文件：`entry-jar.sh` 曾用 `unzip ... || true` 解包依赖，解包失败被吞掉，
# 而写 `bundled=` 那一步照旧把坐标写进去——于是产物**宣称带着 jackson、实际一个类都没有**，
# 直到玩家那边 `NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper` 才暴露。
#
# 第二形态（2026-11-29，`net.fabricmc:tiny-remapper` 从没被打进发行件）：核对器按 **group 前缀**判，
# `net.fabricmc` 命中了我们自己的垫片 `net/fabricmc/api/*`，于是「有类」成立、核对通过，而
# `net/fabricmc/tinyremapper/TinyRemapper` 一个都没有。**前缀判据证明不了「这个坐标的类在」**，
# 因为同一个前缀下可以站着另一个坐标。
#
# 所以判据改成**具体坐标 → 只可能由它提供的锚点条目**（精确路径，大小写不敏感地逐条比对）：
#   * 锚点由打包那一步从**该坐标自己的 jar** 里挑出来，写进 properties 的 `anchor.<坐标>`；
#   * 核对器只认这个精确条目在入口 jar 里存在；
#   * 没有锚点的坐标**一律失败**——不许退回 group 前缀去猜（猜就是上一个缺陷）。
#
# 用法（被 entry-jar.sh 与测试共同调用）：
#   . scripts/entry-jar-libs-check.sh
#   entry_jar_verify_bundled <入口 jar> <unimute-boot-libs.properties>

# 关键坐标的锚点类是**登记死的**，不接受「打包时自己挑一个」。
#
# 理由：锚点若完全由打包方挑，一个把垫片 jar 写成 tiny-remapper 的清单也能自证通过——那正是
# 「声称与事实脱钩」的同一个形态，只是换了一处脱钩。所以这几件按坐标点名，缺了就失败并写出该有的路径。
entry_jar_required_anchor() {
    case "$1" in
        net.fabricmc:tiny-remapper:*) printf 'net/fabricmc/tinyremapper/TinyRemapper.class' ;;
        net.fabricmc:mapping-io:*) printf 'net/fabricmc/mappingio/MappingUtil.class' ;;
        org.ow2.asm:asm-commons:*) printf 'org/objectweb/asm/commons/Remapper.class' ;;
        org.ow2.asm:asm:*) printf 'org/objectweb/asm/ClassReader.class' ;;
        org.ow2.asm:asm-tree:*) printf 'org/objectweb/asm/tree/ClassNode.class' ;;
        org.ow2.asm:asm-analysis:*) printf 'org/objectweb/asm/tree/analysis/Analyzer.class' ;;
        com.fasterxml.jackson.core:jackson-databind:*) printf 'com/fasterxml/jackson/databind/ObjectMapper.class' ;;
        com.fasterxml.jackson.core:jackson-core:*) printf 'com/fasterxml/jackson/core/JsonParser.class' ;;
        com.fasterxml.jackson.core:jackson-annotations:*) printf 'com/fasterxml/jackson/annotation/JsonIgnore.class' ;;
        *) return 1 ;;
    esac
}

# 从某个 jar 里挑「只可能由它提供」的锚点条目。
#   规则：非 META-INF、非 module-info、非内部类（$）、非包信息，优先顶层 public 类，取路径最短者。
#   挑不出来（比如纯资源 jar）就打印空串，由调用方决定怎么记——这里不编一个假的锚点。
entry_jar_anchor_of() {
    local jar=$1 entries
    entries=$(unzip -Z1 "$jar" 2>/dev/null \
        | grep -E '\.class$' \
        | grep -vE '^(META-INF/|module-info|.*package-info)' \
        | grep -v '\$')
    [ -n "$entries" ] || { printf ''; return 0; }
    printf '%s\n' "$entries" | awk '{ print length($0) "\t" $0 }' | sort -k1,1n -k2,2 | head -1 | cut -f2
}

# 统计 jar 里以给定前缀开头的条目数（-Z1 只列名字，不依赖 unzip -l 的排版）。
entry_jar_entries_under() {
    local jar=$1 prefix=$2 count
    count=$(unzip -Z1 "$jar" 2>/dev/null | grep -c "^${prefix}" || true)
    printf '%s' "${count:-0}"
}

# jar 里有没有这个精确条目（精确到路径，不许前缀、不许模糊）。
entry_jar_has_entry() {
    local jar=$1 entry=$2
    [ -n "$entry" ] || return 1
    unzip -Z1 "$jar" 2>/dev/null | grep -Fxq -- "$entry"
}

entry_jar_verify_bundled() {
    local jar=$1 properties=$2
    [ -f "$jar" ] || { echo "入口 jar 不存在，无从核对：$jar" >&2; return 1; }
    [ -f "$properties" ] || { echo "没有 $properties：拿不到「宣称打包了哪些库」" >&2; return 1; }

    local declared
    declared=$(grep -a '^bundled=' "$properties" | head -1 | cut -d= -f2-)
    [ -n "${declared// /}" ] || { echo "$properties 里没有 bundled=：无法核对宣称与实际" >&2; return 1; }

    local missing=0 total=0 coordinate anchor
    local old_ifs=$IFS
    IFS=','
    for coordinate in $declared; do
        [ -n "${coordinate// /}" ] || continue
        total=$((total + 1))
        # 关键坐标以登记表为准：清单自己挑的锚点只作参考，作不了证据。
        local required="" declared_anchor
        required=$(entry_jar_required_anchor "$coordinate" || true)
        declared_anchor=$(grep -a "^anchor\.${coordinate}=" "$properties" | head -1 | cut -d= -f2-)
        if [ -n "${required// /}" ]; then
            anchor=$required
        else
            anchor=$declared_anchor
        fi
        if [ -z "${anchor// /}" ]; then
            echo "入口 jar 缺 $coordinate：没有登记它的锚点类（不许用 group 前缀猜——前缀会把别的坐标算成它）" >&2
            missing=$((missing + 1))
            continue
        fi
        if ! entry_jar_has_entry "$jar" "$anchor"; then
            local under
            under=$(entry_jar_entries_under "$jar" "$(printf '%s' "${anchor%/*}" )/")
            echo "入口 jar 缺 $coordinate：锚点 ${anchor} 不在里面（该包下共 ${under} 条条目）" >&2
            missing=$((missing + 1))
        fi
    done
    IFS=$old_ifs

    if [ "$missing" -gt 0 ]; then
        echo "入口 jar 核对失败：$total 个宣称坐标里有 $missing 个的锚点类在 jar 里找不到（$jar）" >&2
        return 1
    fi
    echo "入口 jar 核对通过：bundled 的 $total 个坐标，各自的锚点类都在 jar 里（$jar）"
    return 0
}
