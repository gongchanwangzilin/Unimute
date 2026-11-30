#!/usr/bin/env bash
# 入口 jar 的资源目录判定（全程只碰临时目录，不构建、不打包、不启动游戏）。
#
# 事故背景见 scripts/entry-jar-resources.sh 的头注释：entry-jar.sh 只搬 classes，从不搬
# build/resources/main，于是 AT 配置这类资源在源码树里、在构建输出里，但不在发行 jar 里。
# 这里的五条用例把三态判定与产物回读钉住：
#   1. build/resources/main 非空 → 拷进 staging，并打 resources_files=<N>；
#   2. 两边都没有 → resources_files=0，不算错误；
#   3. src/main/resources 非空而 build/resources/main 空/不存在 → 带码失败（不是「跳过」）；
#   4. 产物里每个资源条目都在 → resources_in_jar=<N>；
#   5. 产物里缺一条 → 失败并点名缺的那条。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
LIB="$REPO/scripts/entry-jar-resources.sh"
FAILED=0
WORK=$(mktemp -d)

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

cleanup() { rm -rf "$WORK"; }
trap cleanup EXIT

. "$LIB"

# 造一个假仓库：只放资源相关的两个目录。
make_repo() {
    rm -rf "$1"
    mkdir -p "$1"
}

# 按相对路径清单在 $1 下建文件（每行一个）。
touch_files() {
    local root=$1
    shift
    local rel
    for rel in "$@"; do
        mkdir -p "$root/$(dirname "$rel")"
        printf 'x' > "$root/$rel"
    done
}

AT=dev/unimute/host/at/forge-47.4.28.cfg
OTHER=dev/unimute/host/at/forge-47.4.28.srg

# 1) 构建输出非空 → 拷进去 + 自证行
R1="$WORK/with-resources"
make_repo "$R1"
touch_files "$R1/src/main/resources" "$AT" "$OTHER"
touch_files "$R1/build/resources/main" "$AT" "$OTHER"
S1="$WORK/stage1"; rm -rf "$S1"; mkdir -p "$S1"
OUT=$(entry_jar_stage_resources "$S1" "$R1" 2>&1); CODE=$?
if [ "$CODE" -eq 0 ] && printf '%s' "$OUT" | grep -q 'resources_files=2' \
    && [ -f "$S1/$AT" ] && [ -f "$S1/$OTHER" ]; then
    pass "构建输出非空时资源进 staging，并打 resources_files=2（$OUT）"
else
    fail "构建输出非空时资源没进 staging（code=$CODE out=$OUT）"
fi

# 2) 两边都没有 → resources_files=0，退出 0
R2="$WORK/no-resources"
make_repo "$R2"
S2="$WORK/stage2"; rm -rf "$S2"; mkdir -p "$S2"
OUT=$(entry_jar_stage_resources "$S2" "$R2" 2>&1); CODE=$?
if [ "$CODE" -eq 0 ] && printf '%s' "$OUT" | grep -q 'resources_files=0' \
    && [ -z "$(find "$S2" -type f 2>/dev/null)" ]; then
    pass "没有资源时记 resources_files=0 且不算错误"
else
    fail "没有资源时的判定不对（code=$CODE out=$OUT）"
fi

# 3) 源码树有、输出为空 → 带码失败（不许静默跳过）
R3="$WORK/unbuilt"
make_repo "$R3"
touch_files "$R3/src/main/resources" "$AT" "$OTHER"
S3="$WORK/stage3"; rm -rf "$S3"; mkdir -p "$S3"
OUT=$(entry_jar_stage_resources "$S3" "$R3" 2>&1); CODE=$?
if [ "$CODE" -eq 6 ] && printf '%s' "$OUT" | grep -q 'RESOURCES_UNBUILT' \
    && printf '%s' "$OUT" | grep -q '有 2 个文件'; then
    pass "源码树有资源而构建输出为空时带码拒绝（code=6）"
else
    fail "源码树有资源而输出为空时没有拒绝（code=$CODE out=$OUT）"
fi

# 3b) 输出目录存在但为空，同样要拒
R3B="$WORK/unbuilt-empty"
make_repo "$R3B"
touch_files "$R3B/src/main/resources" "$AT"
mkdir -p "$R3B/build/resources/main"
S3B="$WORK/stage3b"; rm -rf "$S3B"; mkdir -p "$S3B"
OUT=$(entry_jar_stage_resources "$S3B" "$R3B" 2>&1); CODE=$?
if [ "$CODE" -eq 6 ]; then
    pass "构建输出目录存在但为空时同样拒绝（code=6）"
else
    fail "空的 build/resources/main 被当成正常（code=$CODE out=$OUT）"
fi

# 4) 产物里资源齐全 → resources_in_jar=N
JAR4="$WORK/complete.jar"
# python 是 Windows 程序：喂它 /tmp/... 这种 Git Bash 路径，它会一个文件都不建就抛 FileNotFound，
# 于是「产物齐全」那条会因为 jar 压根不存在而判失败（或者更糟——被读成通过）。
python - "$(cygpath -w "$JAR4")" "$AT" "$OTHER" <<'PY'
import sys, zipfile
jar, *entries = sys.argv[1:]
with zipfile.ZipFile(jar, "w") as z:
    z.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
    for e in entries:
        z.writestr(e, "x")
PY
OUT=$(entry_jar_verify_resources "$JAR4" "$R1/build/resources/main" 2>&1); CODE=$?
if [ -f "$JAR4" ] && [ "$CODE" -eq 0 ] && printf '%s' "$OUT" | grep -q 'resources_in_jar=2'; then
    pass "产物里资源齐全（$OUT）"
else
    fail "产物里资源齐全却判失败（code=$CODE out=$OUT）"
fi

# 5) 产物缺一条 → 失败并点名那条
JAR5="$WORK/incomplete.jar"
python - "$(cygpath -w "$JAR5")" "$OTHER" <<'PY'
import sys, zipfile
jar, *entries = sys.argv[1:]
with zipfile.ZipFile(jar, "w") as z:
    z.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
    for e in entries:
        z.writestr(e, "x")
PY
OUT=$(entry_jar_verify_resources "$JAR5" "$R1/build/resources/main" 2>&1); CODE=$?
if [ -f "$JAR5" ] && [ "$CODE" -eq 7 ] && printf '%s' "$OUT" | grep -q "资源没有进产物：$AT"; then
    pass "产物缺资源时失败并点名缺的那条（code=7）"
else
    fail "产物缺资源没有被抓住（code=$CODE out=$OUT）"
fi

# 7) 端到端：真的跑一次 scripts/entry-jar.sh（假仓库 + 假依赖），从**产物**里读回资源。
# 这一条抓的是接线回归：把 stage 调用删掉、或者挪到 `rm -rf "$STAGE/META-INF"` 之前，它才红。
E2E="$WORK/e2e"
mkdir -p "$E2E/scripts" "$E2E/deps" \
    "$E2E/build/classes/java/main/dev/unimute" \
    "$E2E/build/resources/main/dev/unimute/host/at" \
    "$E2E/src/main/resources/dev/unimute/host/at"
for f in entry-jar.sh build-gate.sh entry-jar-libs-check.sh entry-jar-resources.sh entry-jar-pack.py; do
    cp "$REPO/scripts/$f" "$E2E/scripts/"
done
printf 'x' > "$E2E/build/classes/java/main/dev/unimute/Fake.class"
touch_files "$E2E/build/resources/main" "$AT" "$OTHER"
touch_files "$E2E/src/main/resources" "$AT"
python - "$(cygpath -w "$E2E/deps/asm.jar")" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], "w") as z:
    z.writestr("org/objectweb/asm/ClassReader.class", "x")
PY
cat > "$E2E/scripts/runtime-libs.sh" <<STUB
#!/usr/bin/env bash
printf 'org.ow2.asm:asm:9.11.1\t%s\n' "$(cygpath -w "$E2E/deps/asm.jar")"
STUB
# 标记必须在 .class 之后：闸门要求 finished 不早于最新 .class。
sleep 1
printf 'finished=%s\n' "$(date +%s)" > "$E2E/build/.unimute-build-ok"
JAR7="$E2E/out/unimute-boot.jar"
OUT=$(bash "$E2E/scripts/entry-jar.sh" "$JAR7" 2>&1); CODE=$?
if [ "$CODE" -eq 0 ] && [ -f "$JAR7" ] \
    && printf '%s' "$OUT" | grep -q 'resources_files=2' \
    && printf '%s' "$OUT" | grep -q 'resources_in_jar=2' \
    && unzip -Z1 "$JAR7" | tr -d '\r' | grep -qxF "$AT"; then
    pass "端到端：真 entry-jar.sh 打出的产物里读得到资源"
else
    fail "端到端：产物里没有资源（code=$CODE out=$(printf '%s' "$OUT" | tail -3)）"
fi

# 8) 名字形态不同：产物里是 `./dev/...`，必须失败，但要把同名条目贴出来（不是静默报「缺」）。
# 这一条是那类错报的判据：日志必须让「真的没打进去」与「打进去了但名字形态不同」分得开。
JAR8="$WORK/prefixed.jar"
python - "$(cygpath -w "$JAR8")" "$AT" "$OTHER" <<'PY'
import sys, zipfile
jar, *entries = sys.argv[1:]
with zipfile.ZipFile(jar, "w") as z:
    z.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
    for e in entries:
        z.writestr("./" + e, "x")
PY
OUT=$(entry_jar_verify_resources "$JAR8" "$R1/build/resources/main" 2>&1); CODE=$?
if [ "$CODE" -eq 7 ] && printf '%s' "$OUT" | grep -q '产物里同名的条目（形态可能不同）'; then
    pass "名字形态不同时失败，并把产物里的同名条目贴出来"
else
    fail "名字形态不同时没有给出形态提示（code=$CODE out=$OUT）"
fi

echo
if [ "$FAILED" -eq 0 ]; then
    echo "全部通过（8 条）"
else
    echo "$FAILED 条失败"
fi
exit "$FAILED"
