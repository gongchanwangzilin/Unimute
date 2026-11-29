#!/usr/bin/env bash
# entry-jar.sh 的「宣称打包了」核对：`bundled=` 说带了某个库，jar 里就必须真有它的类。
#
# 为什么必须有用例：`entry-jar.sh` 曾经把 `unzip` 的失败吞掉（`|| true`），于是产物宣称带着 jackson、
# 实际一个类都没有，直到 `NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper` 才暴露。
# 只加检查而不给它一条「该失败时必须失败」的用例，等于下次谁把检查改松了都没人知道。
#
# 用法：bash scripts/tests/entry-jar-libs-check.sh      （不需要 Gradle，不需要网络）
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
. "$HERE/../entry-jar-libs-check.sh"

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
FAILED=0

# 造一个 jar：条目由参数给定（用 python 的 zipfile，避免依赖 zip 命令的参数差异）。
make_jar() {
    local name=$1
    shift
    JAR="$(cygpath -w "$WORK/$name.jar")" ENTRIES="$*" python - <<'PY'
import os, zipfile
out = os.environ["JAR"]
entries = os.environ["ENTRIES"].split()
with zipfile.ZipFile(out, "w") as jar:
    jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nMain-Class: dev.unimute.boot.UnimuteEntry\r\n\r\n")
    for entry in entries:
        jar.writestr(entry, b"stub")
PY
}

properties_claiming_both() {
    local path=$1
    {
        echo "asm.core=9.11.1"
        echo "asm.tree=9.11.1"
        echo "bundled=com.fasterxml.jackson.core:jackson-databind:2.23.0,org.ow2.asm:asm-tree:9.11.1"
    } > "$path"
}

expect_pass() {
    local name=$1 jar=$2 props=$3
    if entry_jar_verify_bundled "$jar" "$props" > "$WORK/$name.out" 2>&1; then
        echo "PASS  $name：核对通过"
    else
        echo "FAIL  $name：本该通过却失败了 —— $(tr '\n' ' ' < "$WORK/$name.out")"
        FAILED=$((FAILED + 1))
    fi
}

expect_fail() {
    local name=$1 jar=$2 props=$3 needle=$4
    if entry_jar_verify_bundled "$jar" "$props" > "$WORK/$name.out" 2>&1; then
        echo "FAIL  $name：缺失的库没有让核对失败（这正是「宣称打包了、实际没有」的静默形态）"
        FAILED=$((FAILED + 1))
        return
    fi
    if grep -q -- "$needle" "$WORK/$name.out"; then
        echo "PASS  $name：核对失败且点名了 $needle"
    else
        echo "FAIL  $name：核对失败，但没有说明缺的是哪个坐标 —— $(tr '\n' ' ' < "$WORK/$name.out")"
        FAILED=$((FAILED + 1))
    fi
}

properties_claiming_both "$WORK/props-both.txt"

make_jar good "com/fasterxml/jackson/databind/ObjectMapper.class" "org/objectweb/asm/tree/ClassNode.class"
expect_pass "both-present" "$WORK/good.jar" "$WORK/props-both.txt"

# 今天那个真实缺陷：清单里写着 jackson，jar 里只有 asm。
make_jar no-jackson "org/objectweb/asm/tree/ClassNode.class"
expect_fail "no-jackson" "$WORK/no-jackson.jar" "$WORK/props-both.txt" "jackson-databind"

# 反过来也要拦：只有 jackson、没有 asm。
make_jar no-asm "com/fasterxml/jackson/databind/ObjectMapper.class"
expect_fail "no-asm" "$WORK/no-asm.jar" "$WORK/props-both.txt" "asm-tree"

# 前缀只按包名匹配：一个 `com/fasterxml/jacksonx/…` 不该被算成 jackson 的类。
make_jar lookalike "com/fasterxml/jacksonx/Fake.class" "org/objectweb/asm/tree/ClassNode.class"
expect_fail "lookalike-package" "$WORK/lookalike.jar" "$WORK/props-both.txt" "jackson-databind"

# 没有 bundled= 就是「无从核对」，必须失败而不是默认通过。
printf 'asm.core=9.11.1\n' > "$WORK/props-no-bundled.txt"
expect_fail "no-bundled-line" "$WORK/good.jar" "$WORK/props-no-bundled.txt" "bundled="

# 真制品（本机有 dist/ 时才跑）：今天的 dist 产物正是「宣称 jackson、实际没有」的那一份。
REAL=~/.capy/work/unimute-verify/dist/unimute-boot-0.1.0.jar
if [ -f "$REAL" ]; then
    if unzip -Z1 "$REAL" | grep -q '^unimute-boot-libs\.properties$'; then
        unzip -p "$REAL" unimute-boot-libs.properties > "$WORK/real-props.txt" 2>/dev/null
        if grep -q '^bundled=' "$WORK/real-props.txt" && grep -q 'jackson' "$WORK/real-props.txt"; then
            real_jackson=$(unzip -Z1 "$REAL" | grep -c '^com/fasterxml/jackson/' || true)
            echo "INFO  真制品 $REAL：bundled 宣称 jackson、jar 里 $real_jackson 个 jackson 条目"
            if [ "$real_jackson" -eq 0 ]; then
                expect_fail "real-dist-no-jackson" "$REAL" "$WORK/real-props.txt" "jackson"
            else
                expect_pass "real-dist" "$REAL" "$WORK/real-props.txt"
            fi
        else
            echo "SKIP  真制品自述清单里没有 jackson，本机这份不构成用例"
        fi
    else
        echo "SKIP  真制品里没有 unimute-boot-libs.properties"
    fi
else
    echo "SKIP  本机没有 $REAL（不影响其余用例）"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "ENTRY_JAR_CHECK FAIL  $FAILED 条用例失败"
    exit 1
fi
echo "ENTRY_JAR_CHECK PASS  5 条合成用例 + 真制品（若在）全部符合预期"
