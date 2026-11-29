#!/usr/bin/env bash
# entry-jar.sh 的「宣称打包了」核对：`bundled=` 说带了某个库，jar 里就必须真有**它自己的**类。
#
# 两个真实缺陷，各有一条用例钉在这里：
#   1. `unzip ... || true` 吞掉解包失败 → 产物宣称带 jackson、实际一个类都没有；
#   2. 核对器按 **group 前缀**判 → `net.fabricmc` 命中我们自己的垫片 `net/fabricmc/api/*`，
#      于是 `net.fabricmc:tiny-remapper` 从没被打进发行件，核对却一直通过
#      （玩家侧 `NoClassDefFoundError: net/fabricmc/tinyremapper/TinyRemapper`）。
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

# 一份「宣称两个坐标」的清单，锚点按坐标登记（打包那一步就是这么写的）。
cat > "$WORK/props-both.txt" <<'EOF'
asm.core=9.11.1
asm.tree=9.11.1
bundled=com.fasterxml.jackson.core:jackson-databind:2.23.0,org.ow2.asm:asm-tree:9.11.1
anchor.com.fasterxml.jackson.core:jackson-databind:2.23.0=com/fasterxml/jackson/databind/ObjectMapper.class
anchor.org.ow2.asm:asm-tree:9.11.1=org/objectweb/asm/tree/ClassNode.class
EOF

make_jar good "com/fasterxml/jackson/databind/ObjectMapper.class" "org/objectweb/asm/tree/ClassNode.class"
expect_pass "both-present" "$WORK/good.jar" "$WORK/props-both.txt"

# 缺陷 1 的形态：清单里写着 jackson，jar 里只有 asm。
make_jar no-jackson "org/objectweb/asm/tree/ClassNode.class"
expect_fail "no-jackson" "$WORK/no-jackson.jar" "$WORK/props-both.txt" "jackson-databind"

# 反过来也要拦：只有 jackson、没有 asm。
make_jar no-asm "com/fasterxml/jackson/databind/ObjectMapper.class"
expect_fail "no-asm" "$WORK/no-asm.jar" "$WORK/props-both.txt" "asm-tree"

# 前缀相同但条目不同：`com/fasterxml/jacksonx/…` 不该被算成 jackson 的类。
make_jar lookalike "com/fasterxml/jacksonx/Fake.class" "org/objectweb/asm/tree/ClassNode.class"
expect_fail "lookalike-package" "$WORK/lookalike.jar" "$WORK/props-both.txt" "jackson-databind"

# —— 缺陷 2 的形态（今天这一条）：jar 里有我们自己的垫片 net/fabricmc/api/*，但没有 tiny-remapper。
cat > "$WORK/props-fabric.txt" <<'EOF'
bundled=net.fabricmc:tiny-remapper:0.15.0,net.fabricmc:mapping-io:0.7.1
anchor.net.fabricmc:tiny-remapper:0.15.0=net/fabricmc/tinyremapper/TinyRemapper.class
anchor.net.fabricmc:mapping-io:0.7.1=net/fabricmc/mappingio/MappingUtil.class
EOF

make_jar shim-only "net/fabricmc/api/ModInitializer.class" "net/fabricmc/api/EnvType.class"
expect_fail "shim-prefix-is-not-tinyremapper" "$WORK/shim-only.jar" "$WORK/props-fabric.txt" "tiny-remapper"

# 真的带上了这两个坐标的类：这一份必须通过（否则「该放的没放」）。
make_jar fabric-real "net/fabricmc/api/ModInitializer.class" \
    "net/fabricmc/tinyremapper/TinyRemapper.class" "net/fabricmc/mappingio/MappingUtil.class"
expect_pass "tinyremapper-and-mappingio-present" "$WORK/fabric-real.jar" "$WORK/props-fabric.txt"

# 没有锚点就是「无从核对」：不许退回 group 前缀去猜（猜出来的通过就是缺陷 2 本身）。
# 这里用一个**不在登记表里**的坐标：登记表覆盖的坐标按登记路径核对，登记表之外的坐标只能靠
# 打包时写下的 anchor. 行，两样都没有就必须失败。
cat > "$WORK/props-no-anchor.txt" <<'EOF'
bundled=com.example:unlisted-lib:1.0
EOF
expect_fail "no-anchor-line" "$WORK/fabric-real.jar" "$WORK/props-no-anchor.txt" "锚点"

# 登记表优先于清单自述：清单把「我们的垫片」写成 tiny-remapper 的锚点也没用，缺的是登记的那个类。
cat > "$WORK/props-lying-anchor.txt" <<'EOF'
bundled=net.fabricmc:tiny-remapper:0.15.0
anchor.net.fabricmc:tiny-remapper:0.15.0=net/fabricmc/api/ModInitializer.class
EOF
make_jar shim-claims-anchor "net/fabricmc/api/ModInitializer.class"
expect_fail "lying-anchor-line" "$WORK/shim-claims-anchor.jar" "$WORK/props-lying-anchor.txt" "TinyRemapper.class"

# 没有 bundled= 就是「无从核对」，必须失败而不是默认通过。
printf 'asm.core=9.11.1\n' > "$WORK/props-no-bundled.txt"
expect_fail "no-bundled-line" "$WORK/good.jar" "$WORK/props-no-bundled.txt" "bundled="

# 真制品回归（本机有 dist/ 时才跑）：这条钉的是**假阴性**。
# 实测形态：asm 与 jackson 的锚点类确实在 jar 里（ClassReader.class、ObjectMapper.class），
# 而旧的核对器因为解析 unzip 的 CRLF 文本输出把 10 个坐标全判成找不到。
REAL=~/.capy/work/unimute-verify/dist/unimute-boot-0.1.0.jar
if [ -f "$REAL" ]; then
    cat > "$WORK/props-real.txt" <<'EOF'
bundled=org.ow2.asm:asm:9.11.1,org.ow2.asm:asm-tree:9.11.1,com.fasterxml.jackson.core:jackson-databind:2.23.0
EOF
    expect_pass "real-artifact-anchors-present" "$REAL" "$WORK/props-real.txt"
    tiny=$(entry_jar_entries_under "$REAL" "net/fabricmc/tinyremapper/")
    jackson=$(entry_jar_entries_under "$REAL" "com/fasterxml/jackson/")
    echo "INFO  真制品 $REAL：tinyremapper 条目 $tiny，jackson 条目 $jackson"
    if [ "${tiny:-0}" -eq 0 ]; then
        echo "PASS  real-dist-missing-tinyremapper：真制品确实缺 tiny-remapper（这就是要补的那一刀）"
    else
        echo "INFO  real-dist 已带 tiny-remapper"
    fi
else
    echo "SKIP  本机没有 $REAL（不影响其余用例）"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "ENTRY_JAR_CHECK FAIL  $FAILED 条用例失败"
    exit 1
fi
echo "ENTRY_JAR_CHECK PASS  8 条合成用例 + 真制品（若在）全部符合预期"
