#!/usr/bin/env bash
# fetch-mappings.sh 的离线用例：判「缓存的表算不算数」和「坏表拒得对不对」。
#
# 真实下载路径由 CI 上的 sandbox job 覆盖（真去 maven.fabricmc.net 取一次并核对 sha1），
# 这里只钉不需要网络的那几条——它们恰好也是「本地已经有表」时唯一会走的分支。
#
# 用例：
#   1) 已存在且形如 Tiny v2 → ok cached=true，且不打网络；
#   2) 已存在但不是 Tiny v2 → MAPPINGS_FAILED kind=cached，退出 3（坏表不许当缓存用）；
#   3) 缺 --meta → 用法错误，退出 2。
#
# 用法： bash scripts/tests/fetch-mappings.sh
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
SCRIPT="$REPO/scripts/fetch-mappings.sh"

BASE=$(cygpath -m "$REPO" 2>/dev/null || printf '%s' "$REPO")
WORK="$BASE/.tmp-mappings-test-$$"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/meta/mappings"

META_ARG=$(cygpath -w "$WORK/meta" 2>/dev/null || printf '%s' "$WORK/meta")
TABLE="$WORK/meta/mappings/mappings.tiny"

PASSED=0
FAILED=0
pass() { echo "PASS  $1"; PASSED=$((PASSED + 1)); }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

# 1) 合法缓存：首行是 tiny v2，直接复用。
printf 'tiny\t2\t0\tofficial\tintermediary\nc\ta\tnet/minecraft/class_1\n' > "$TABLE"
OUT=$(bash "$SCRIPT" --meta "$META_ARG" --version 1.20.1 2>&1)
RC=$?
if [ "$RC" -eq 0 ] && printf '%s' "$OUT" | grep -q 'MAPPINGS ok .*cached=true'; then
    pass "合法缓存直接复用（cached=true，不打网络）"
else
    fail "合法缓存没有被复用（rc=$RC）：$(printf '%s' "$OUT" | tail -2)"
fi

# 2) 坏缓存：不是 Tiny v2 就必须拒，不许拿它当表用。
printf 'this is not a tiny table\n' > "$TABLE"
OUT=$(bash "$SCRIPT" --meta "$META_ARG" --version 1.20.1 2>&1)
RC=$?
if [ "$RC" -eq 3 ] && printf '%s' "$OUT" | grep -q 'MAPPINGS_FAILED kind=cached'; then
    pass "坏缓存带码拒绝（kind=cached）"
else
    fail "坏缓存没有被拒（rc=$RC）：$(printf '%s' "$OUT" | tail -2)"
fi

# 3) 用法错误：缺 --meta 是 2，不是 3——「你把命令写错了」和「表取不到」不是一回事。
OUT=$(bash "$SCRIPT" --version 1.20.1 2>&1)
RC=$?
if [ "$RC" -eq 2 ]; then
    pass "缺 --meta 归于用法错误（退出 2）"
else
    fail "缺 --meta 的退出码是 $RC（期望 2）"
fi

echo
if [ "$FAILED" -gt 0 ]; then
    echo "FETCH_MAPPINGS FAIL  $FAILED 条用例失败（通过 $PASSED 条）"
    exit 1
fi
echo "FETCH_MAPPINGS PASS  $PASSED 条用例全部符合预期"
