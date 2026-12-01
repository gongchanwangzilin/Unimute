#!/usr/bin/env bash
# 入口 jar 的「宣称打包了什么」与「真的打包进去了什么」之间的判据。
#
# 三类真实缺陷，各有一条用例钉在这里：
#   1. `unzip ... || true` 吞掉解包失败 → 产物宣称带 jackson、实际一个类都没有；
#   2. 核对器按 **group 前缀**判 → `net.fabricmc` 命中我们自己的垫片 `net/fabricmc/api/*`，
#      于是 `net.fabricmc:tiny-remapper` 从没被打进发行件，核对却一直通过；
#   3. 核对器解析 `unzip -Z1` / python 的**文本输出** → 行尾带 \\r，`grep -Fxq` 精确匹配失败，
#      而前缀计数照样对得上：**锚点类都在 jar 里，它报「10 个坐标全部找不到」**。
#      错的方向最坏——把正确的产物判成废品，逼人去手拼产物。
#      所以条目名先用 python 的 `zipfile.namelist()` 写成 LF 临时文件，判据只读文件。
#
# **这条判据扫的是哪条路**：只扫 jar 的**条目名**（每个坐标登记一个锚点类，看它在不在产物里），
# 不扫字节码里的引用面。两者不是一回事：条目名回答「真库有没有被打进去」，
# 引用面回答「模组要用到的那个成员在不在」——后者必须**常量池条目 + 描述符里的类型两条路都扫**
# （L5 实测：只扫常量池得 35 个类型，补上描述符是 43 个，少扫一条就会「补一个露下一个」）。
# 所以本脚本的输出末尾带一行 `LIB_CHECK_SCOPE routes=jar-entries`，读的人不必猜它验到哪一层。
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
        org.ow2.asm:asm-tree:*) printf 'org/objectweb/asm/tree/ClassNode.class' ;;
        org.ow2.asm:asm-analysis:*) printf 'org/objectweb/asm/tree/analysis/Analyzer.class' ;;
        org.ow2.asm:asm:*) printf 'org/objectweb/asm/ClassReader.class' ;;
        com.fasterxml.jackson.core:jackson-databind:*) printf 'com/fasterxml/jackson/databind/ObjectMapper.class' ;;
        com.fasterxml.jackson.core:jackson-core:*) printf 'com/fasterxml/jackson/core/JsonParser.class' ;;
        com.fasterxml.jackson.core:jackson-annotations:*) printf 'com/fasterxml/jackson/annotation/JsonIgnore.class' ;;
        com.electronwill.night-config:core:*) printf 'com/electronwill/nightconfig/core/Config.class' ;;
        com.electronwill.night-config:toml:*) printf 'com/electronwill/nightconfig/toml/Toml.class' ;;
        *) return 1 ;;
    esac
}

# 把 jar 的条目名写进一个临时文件（一行一条，LF）。成功返回 0，失败（文件坏了/python 不在）返回非 0。
entry_jar_names_file() {
    local jar=$1 out=$2 windows out_windows
    windows=$(cygpath -w "$jar" 2>/dev/null || printf '%s' "$jar")
    # 输出文件也要转成 Windows 路径：python 是 Windows 进程，写 /tmp/... 会直接 OSError，
    # 而失败被上层读成「条目不存在」——又是一个把正确产物判成废品的假阴性。
    out_windows=$(cygpath -w "$out" 2>/dev/null || printf '%s' "$out")
    JAR="$windows" OUT="$out_windows" python - <<'PY'
import os, zipfile
with zipfile.ZipFile(os.environ["JAR"]) as jar:
    with open(os.environ["OUT"], "w", encoding="utf-8", newline="") as sink:
        for name in jar.namelist():
            sink.write(name + "\n")
PY
}

# 从某个 jar 里挑「只可能由它提供」的锚点条目。
#   规则：非 META-INF、非 module-info、非内部类（$）、非包信息，取路径最短者。
#   挑不出来（比如纯资源 jar）就打印空串，由调用方决定怎么记——这里不编一个假的锚点。
entry_jar_anchor_of() {
    local jar=$1 names entries
    names=$(mktemp)
    if ! entry_jar_names_file "$jar" "$names"; then
        rm -f "$names"
        printf ''
        return 0
    fi
    entries=$(grep -E '\.class$' "$names" \
        | grep -vE '^(META-INF/|module-info|.*package-info)' \
        | grep -v '\$')
    rm -f "$names"
    [ -n "$entries" ] || { printf ''; return 0; }
    # 取「最短、其次字典序最小」的一条，**一次 awk 算完**：`sort | head -1` 里 head 读到第一条就关管道，
    # sort 于是拿到 EPIPE（`sort: write failed: standard output: Broken pipe`），在 pipefail 下整条流水线判失败。
    # 实测在 CI 上偶发（同一条命令上一次绿、下一次红），而它判的是身份锚点：偶发失败会让人以为「打包坏了」。
    printf '%s' "$entries" | awk '
        { size = length($0) }
        size == 0 { next }
        (best == "" || size < best_size || (size == best_size && $0 < best)) { best = $0; best_size = size }
        END { if (best != "") print best }'
}

# 统计 jar 里以给定前缀开头的条目数。
entry_jar_entries_under() {
    local jar=$1 prefix=$2 names count
    names=$(mktemp)
    if ! entry_jar_names_file "$jar" "$names"; then
        rm -f "$names"
        printf '0'
        return 0
    fi
    count=$(grep -c -F -- "$prefix" "$names" || true)
    rm -f "$names"
    printf '%s' "${count:-0}"
}

# jar 里有没有这个精确条目（精确到路径，不许前缀、不许模糊）。
entry_jar_has_entry() {
    local jar=$1 entry=$2 names status
    [ -n "$entry" ] || return 1
    names=$(mktemp)
    if ! entry_jar_names_file "$jar" "$names"; then
        rm -f "$names"
        return 1
    fi
    grep -Fxq -- "$entry" "$names"
    status=$?
    rm -f "$names"
    return $status
}

entry_jar_verify_bundled() {
    local jar=$1 properties=$2
    [ -f "$jar" ] || { echo "入口 jar 不存在，无从核对：$jar" >&2; return 1; }
    [ -f "$properties" ] || { echo "没有 $properties：拿不到「宣称打包了哪些库」" >&2; return 1; }

    local declared
    declared=$(grep -a '^bundled=' "$properties" | sed -n '1p' | cut -d= -f2-)
    [ -n "${declared// /}" ] || { echo "$properties 里没有 bundled=：无法核对宣称与实际" >&2; return 1; }

    local missing=0 total=0 coordinate anchor required declared_anchor under
    local old_ifs=$IFS
    IFS=','
    for coordinate in $declared; do
        [ -n "${coordinate// /}" ] || continue
        total=$((total + 1))
        # 关键坐标以登记表为准：清单自己挑的锚点只作参考，作不了证据。
        required=""
        required=$(entry_jar_required_anchor "$coordinate" || true)
        declared_anchor=$(grep -a "^anchor\.${coordinate}=" "$properties" | sed -n '1p' | cut -d= -f2-)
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
            under=$(entry_jar_entries_under "$jar" "${anchor%/*}/")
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
    # 机器可读的口径声明：这条只验「真库在产物里」，不验模组引用面（那要常量池 + 描述符两条路）。
    echo "LIB_CHECK_SCOPE routes=jar-entries coordinates=$total anchors=registered references=not-scanned"
    return 0
}
