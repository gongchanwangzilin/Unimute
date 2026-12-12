#!/usr/bin/env bash
# scripts/lib/verdict.sh 的正反两面：**拒绝与崩溃不许同形**。
#
# 为什么需要它：`EXIT_REFUSED=1` 与 JVM 未捕获崩溃的默认退出码是同一个数。旧脚本看退出码归因，
# 于是「带码拒绝」和「我们崩了」在报表上是同一个 `REFUSED`——真实教训：classpath 写错时
# 13 件制品全部 exit=1 且零 refusal 行，那个分布与「13 件全部被拒」一模一样。
#
# 本用例只喂合成日志（不起 JVM、不碰沙箱），每条日志对应一种真实形态：
#   A 拒绝：有 `REFUSED` + 逐条 `refusal <类别>/<码> …`          → REFUSED，且**不**出现「没跑起来」
#   B 崩溃：只有 `Exception in thread "main"` 首帧、零判决行      → CRASHED，且**不**出现 REFUSED
#   C 没跑起来：零判决行、零崩溃、零进度行（classpath 写错）      → DID_NOT_RUN，打印命令行/退出码/stderr 首行
#   D 正常：`PASS` + 进度行 + 退出码 0                            → RAN
#   E 参数错：零判决行 + 退出码 2                                 → USAGE（不是拒绝，也不是没跑起来）
#
# 用法：bash scripts/tests/sandbox-verdict.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
LIB="$REPO/scripts/lib/verdict.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# 一次调用把 lib 的两条入口都跑出来：`fields` 是归因结果，`report` 是给人看的那几行。
run_case() {
    local log=$1 exit_code=$2 recipe=$3
    bash -c '
        . "$1"
        unimute_verdict "$2" "$3"
        unimute_no_judgement_report "$2" "$3" "$4" "$5"
    ' _ "$LIB" "$log" "$exit_code" "$recipe" "$log.stderr"
}

expect_has() { # <name> <text> <needle>
    if printf '%s' "$2" | grep -qF -- "$3"; then pass "$1 含「$3」"; else fail "$1 缺「$3」（实际：$2）"; fi
}
expect_lacks() { # <name> <text> <needle>
    if printf '%s' "$2" | grep -qF -- "$3"; then fail "$1 不该含「$3」（实际：$2）"; else pass "$1 不含「$3」"; fi
}

# —— A 拒绝：判决行在 stdout，退出码 1（与崩溃同码），必须按判决行归因。
A="$WORK/refused.log"
cat >"$A" <<'EOS'
UNIMUTE_PROGRESS step=CONVERT mod=demo
REFUSED
refusal MOD_DEFECT/MOD_METADATA_MISSING clause=CLS-006 subject=demo.jar#/version detail=fabric.mod.json 缺 version
tally CAPABILITY_GAP=0 LOADER_SELF_DEFECT=0 LOADER_DEFECT=0 MOD_DEFECT=1 MOD_CONFLICT=0 total=1
EOS
: >"$A.stderr"
printf '%s\n' "$REPO/tools/java -cp cp dev.unimute.boot.BootMain run --entry-jar dist/x.jar" >"$WORK/a.recipe"
out=$(run_case "$A" 1 "$WORK/a.recipe")
expect_has "A 拒绝" "$out" "verdict=REFUSED"
expect_has "A 拒绝" "$out" "judgement=refused"
expect_has "A 拒绝" "$out" "refusal=MOD_DEFECT/MOD_METADATA_MISSING"
expect_lacks "A 拒绝" "$out" "没跑起来"
expect_lacks "A 拒绝" "$out" "NO_JUDGEMENT"

# —— B 崩溃：JVM 未捕获异常，退出码同为 1，但零判决行 → 崩了，不是拒绝。
B="$WORK/crashed.log"
cat >"$B" <<'EOS'
UNIMUTE_PROGRESS step=CONVERT mod=demo
Exception in thread "main" java.lang.NullPointerException: Cannot invoke "java.net.URL.getPath()" because "location" is null
	at dev.unimute.boot.UnimuteEntry.asmVersion(UnimuteEntry.java:113)
EOS
printf 'Exception in thread "main" java.lang.NullPointerException: location is null\n' >"$B.stderr"
printf '%s\n' "$REPO/tools/java -cp cp dev.unimute.boot.BootMain run --entry-jar dist/x.jar" >"$WORK/b.recipe"
out=$(run_case "$B" 1 "$WORK/b.recipe")
expect_has "B 崩溃" "$out" "verdict=CRASHED"
expect_has "B 崩溃" "$out" "crash=main"
expect_has "B 崩溃" "$out" "没跑起来"
expect_lacks "B 崩溃" "$out" "verdict=REFUSED"
expect_lacks "B 崩溃" "$out" "judgement=refused"

# —— C 没跑起来：零判决行、零崩溃、零进度行（classpath 写错就是这个形态）。
C="$WORK/did-not-run.log"
printf 'SANDBOX_JAVA java=/d/jdk/bin/java source=JAVA_HOME\n' >"$C"
printf 'Error: Could not find or load main class dev.unimute.boot.BootMain\n' >"$C.stderr"
printf '%s\n' "$REPO/tools/java -cp build/classes/java/main dev.unimute.boot.BootMain run --meta meta" >"$WORK/c.recipe"
out=$(run_case "$C" 1 "$WORK/c.recipe")
expect_has "C 没跑起来" "$out" "verdict=DID_NOT_RUN"
expect_has "C 没跑起来" "$out" "judgement=none"
expect_has "C 没跑起来" "$out" "没跑起来"
expect_has "C 没跑起来" "$out" "Could not find or load main class"
expect_has "C 没跑起来" "$out" "command: "
expect_has "C 没跑起来" "$out" "exit:    1"
expect_lacks "C 没跑起来" "$out" "verdict=REFUSED"

# —— D 正常：PASS 判决行 + 进度行 + 退出码 0。
D="$WORK/ran.log"
cat >"$D" <<'EOS'
UNIMUTE_PROGRESS step=BOOT
PASS demo.jar mods=demo
Created: 256x256x4 minecraft:textures/atlas/blocks.png-atlas
Preparing spawn area: 97%
EOS
: >"$D.stderr"
out=$(run_case "$D" 0 "$WORK/d.recipe")
expect_has "D 正常" "$out" "verdict=RAN"
expect_has "D 正常" "$out" "judgement=pass"
expect_lacks "D 正常" "$out" "没跑起来"

# —— E 参数错：零判决行、退出码 2。参数错是我们这一侧的判决，不是制品被拒，也不是「没跑起来」。
E="$WORK/usage.log"
printf 'usage: java -cp <classpath> dev.unimute.host.LoaderMain <hostJar> [<modJar>...]\n' >"$E"
printf 'missing host jar: 参数错\n' >"$E.stderr"
out=$(run_case "$E" 2 "$WORK/e.recipe")
expect_has "E 参数错" "$out" "verdict=USAGE"
expect_lacks "E 参数错" "$out" "verdict=REFUSED"

# —— F 判决行优先级：逐件 `PASS` 之后 `--strict` 打出的 `REFUSED strict: …` 才是判决。
F="$WORK/strict.log"
cat >"$F" <<'EOS'
PASS demo.jar mods=demo
REFUSED strict: 2 条能力缺口（--strict）
refusal STRICT/UNMAPPED_DEBT detail=accessWidener
EOS
: >"$F.stderr"
out=$(run_case "$F" 1 "$WORK/f.recipe")
expect_has "F strict" "$out" "verdict=REFUSED"
expect_has "F strict" "$out" "refusal=STRICT/UNMAPPED_DEBT"
expect_lacks "F strict" "$out" "没跑起来"

# —— G 崩溃报告形态：没有 main 异常，只有原版崩在渲染线程留下的那一行，同样不许记成拒绝。
G="$WORK/game-crash.log"
cat >"$G" <<'EOS'
UNIMUTE_PROGRESS step=BOOT
#@!@# Game crashed! Crash report saved to: ./crash-reports/crash-2026-12-12_01.00.00-client.txt
EOS
: >"$G.stderr"
out=$(run_case "$G" 1 "$WORK/g.recipe")
expect_has "G 游戏崩溃" "$out" "verdict=CRASHED"
expect_has "G 游戏崩溃" "$out" "crash=game"
expect_lacks "G 游戏崩溃" "$out" "verdict=REFUSED"

if [ "$FAILED" -gt 0 ]; then
    echo "SANDBOX_VERDICT TEST FAILED=$FAILED"
    exit 1
fi
echo "SANDBOX_VERDICT OK"
