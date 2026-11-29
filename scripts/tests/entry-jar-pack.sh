#!/usr/bin/env bash
# entry-jar-pack.py 的两条硬要求：落盘失败必须非零退出，核对的必须是落盘后的那一份。
#
# 真实事故：`dist/unimute-boot-0.1.0.jar` 被一个在跑的游戏 JVM 占着，`os.replace` 抛 PermissionError，
# 脚本继续往下走并给**上一次的旧 jar** 盖了「核对通过」；那一份连起四次游戏，四次都死在
# `NoClassDefFoundError: ObjectMapper`。所以「核对」这个动作的对象只能是最终产物。
#
# 用法：bash scripts/tests/entry-jar-pack.sh      （不需要 Gradle，不需要网络）
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
PACK=$(cygpath -w "$HERE/../entry-jar-pack.py")
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
FAILED=0

STAGE="$WORK/stage"
mkdir -p "$STAGE/dev/unimute/boot" "$STAGE/org/objectweb/asm/tree"
printf 'stub' > "$STAGE/dev/unimute/boot/UnimuteEntry.class"
printf 'stub' > "$STAGE/org/objectweb/asm/tree/ClassNode.class"

out_w() { cygpath -w "$1"; }

# 用例 1：正常打包 —— 退出码 0，盘上产物存在，且打包器报的 sha256 与盘上一致。
OUT1="$WORK/ok.jar"
LOG1=$(python "$PACK" --stage "$(out_w "$STAGE")" --out "$(out_w "$OUT1")" 2>&1)
CODE1=$?
if [ "$CODE1" -ne 0 ]; then
    echo "FAIL  normal：退出码 $CODE1 —— $(printf '%s' "$LOG1" | tr '\n' ' ')"
    FAILED=$((FAILED + 1))
else
    reported=$(printf '%s\n' "$LOG1" | sed -n 's/^ENTRY_JAR_SHA256=//p' | head -1)
    on_disk=$(sha256sum "$OUT1" | cut -d' ' -f1)
    if [ -n "$reported" ] && [ "$reported" = "$on_disk" ]; then
        echo "PASS  normal：退出码 0，盘上 $(stat -c %s "$OUT1") 字节，sha256 与打包器一致"
    else
        echo "FAIL  normal：打包器报 '$reported'，盘上是 '$on_disk'（核对的输入与产物对不上）"
        FAILED=$((FAILED + 1))
    fi
fi

# 用例 2：目标 jar 被占用 —— 必须非零退出，且**不许**打印成功行（更不许走到核对）。
OUT2="$WORK/locked.jar"
cp "$OUT1" "$OUT2" 2>/dev/null || printf 'old' > "$OUT2"
HOLD_PID=""
python - "$(out_w "$OUT2")" <<'PY' &
import sys, time
handle = open(sys.argv[1], "ab")
handle.write(b"")
handle.flush()
time.sleep(20)
PY
HOLD_PID=$!
sleep 2

LOG2=$(python "$PACK" --stage "$(out_w "$STAGE")" --out "$(out_w "$OUT2")" 2>&1)
CODE2=$?
kill "$HOLD_PID" 2>/dev/null
wait "$HOLD_PID" 2>/dev/null

if [ "$CODE2" -eq 0 ]; then
    echo "FAIL  locked-out：目标被占用却退出 0（盘上留下的会是旧产物）"
    FAILED=$((FAILED + 1))
elif printf '%s' "$LOG2" | grep -q '^entry jar: '; then
    echo "FAIL  locked-out：非零退出但打印了成功行 —— $(printf '%s' "$LOG2" | tr '\n' ' ')"
    FAILED=$((FAILED + 1))
elif printf '%s' "$LOG2" | grep -q '^ENTRY_JAR_SHA256='; then
    echo "FAIL  locked-out：非零退出但仍打印了产物 sha256（下游会把它当成功）"
    FAILED=$((FAILED + 1))
else
    echo "PASS  locked-out：退出码 $CODE2，没有成功行、没有 sha256 行 —— $(printf '%s' "$LOG2" | head -1)"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "ENTRY_JAR_PACK FAIL  $FAILED 条用例失败"
    exit 1
fi
echo "ENTRY_JAR_PACK PASS  2 条用例全部符合预期"
