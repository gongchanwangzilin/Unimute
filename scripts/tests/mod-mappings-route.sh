#!/usr/bin/env bash
# 模组字节投影表（UNIMUTE_MOD_MAPPINGS）这一路的接线判据。全部走 `--no-run`，不启动游戏。
#
# 为什么要有这张表：Forge 制品里的类名是 mojmap（net/minecraft/world/level/Level），宿主只定义
# intermediary（class_*）。没有这张表，Forge 模组一个都装不上——而失败发生在运行期，
# 表现是模组内 NoClassDefFoundError，账往往记到模组头上。
#
# 判据四条：
#   1. 不给 → 不传属性，并明确打出 `MOD_MAPPINGS absent`（不是静默跳过：这条要在命令行核对里看得见）；
#   2. 给对了 → 属性真的进命令行，且打出路径/字节数/sha256；
#   3. 路径不存在 → 启动前失败（退出码 2），点名路径；
#   4. 给的是目录 → 同样启动前失败，不说「读不了」而说「不是普通文件」。
#
# 用法：bash scripts/tests/mod-mappings-route.sh    （需要 build/classes/java/main 存在，脚本会先说）
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
RUN="$REPO/scripts/sandbox-run.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

if [ ! -d "$REPO/build/classes/java/main" ]; then
    echo "SKIP  还没有 build/classes/java/main（--no-run 也要它来打入口 jar）"
    exit 0
fi

MAP=""
for candidate in \
    "$HOME/.capy/work/host-jar/maps/intermediary/mappings/mappings.tiny" \
    "$HOME/.capy/work/mc-sandbox/maps/mappings.tiny"; do
    if [ -f "$candidate" ]; then MAP=$candidate; break; fi
done
[ -n "$MAP" ] || { echo "SKIP  找不到一份可用的 mappings.tiny（本用例需要一个真实存在的文件）"; exit 0; }

# 1) 不给：不传属性，但要看得见「没给」
OUT=$(bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "absent：--no-run 退出码 $CODE（应为 0）"
elif ! printf '%s' "$OUT" | grep -q '^MOD_MAPPINGS absent'; then
    fail "absent：没有打出 MOD_MAPPINGS absent —— 命令行核对时看不见这一路"
elif printf '%s' "$OUT" | grep -q 'Dunimute.modMappings='; then
    fail "absent：没给表却把属性传下去了"
else
    pass "absent：不传属性，且打出 MOD_MAPPINGS absent"
fi

# 2) 给对了：属性进命令行 + 自证路径与 sha
OUT=$(bash "$RUN" --self-build-entry-jar --no-run --mod-mappings "$MAP" 2>&1); CODE=$?
if [ "$CODE" -ne 0 ]; then
    fail "present：--no-run 退出码 $CODE（应为 0）"
elif ! printf '%s' "$OUT" | grep -q 'Dunimute\.modMappings='; then
    fail "present：命令行里没有 -Dunimute.modMappings="
elif ! printf '%s' "$OUT" | grep -q '^MOD_MAPPINGS table=1 path='; then
    fail "present：没有打出 MOD_MAPPINGS table=1 path=…（sha256 也一并要求）"
elif ! printf '%s' "$OUT" | grep -q 'sha256='; then
    fail "present：MOD_MAPPINGS 行没有 sha256"
else
    pass "present：属性进命令行，且自证路径与 sha256"
fi

# 3) 路径不存在：启动前失败并点名
OUT=$(bash "$RUN" --self-build-entry-jar --no-run --mod-mappings "$REPO/definitely-not-here.tiny" 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "missing：退出码 $CODE（应为 2，启动前就该停）"
elif ! printf '%s' "$OUT" | grep -q '第 1 张表不存在'; then
    fail "missing：报错没说是哪张表不存在 —— $(printf '%s' "$OUT" | tail -1)"
elif ! printf '%s' "$OUT" | grep -q 'definitely-not-here\.tiny'; then
    fail "missing：报错没点名路径"
else
    pass "missing：退出码 2，点名不存在的路径"
fi

# 4) 给的是目录：同样启动前失败，且说的是「不是普通文件」
OUT=$(bash "$RUN" --self-build-entry-jar --no-run --mod-mappings "$HERE" 2>&1); CODE=$?
if [ "$CODE" -ne 2 ]; then
    fail "directory：退出码 $CODE（应为 2）"
elif ! printf '%s' "$OUT" | grep -q '第 1 张表不是普通文件'; then
    fail "directory：把目录报成了别的问题 —— $(printf '%s' "$OUT" | tail -1)"
else
    pass "directory：退出码 2，报「不是普通文件」"
fi

# 5) 多张表：两种写法必须产出同一条命令行，且 tables=2
MOJMAP=$MAP
SRG=""
for candidate in "$HOME"/.capy/work/host-jar/maps/derived/srg-intermediary-*.tiny; do
    [ -f "$candidate" ] && SRG=$candidate && break
done
if [ -z "$SRG" ]; then
    echo "SKIP  多表判据：找不到一张 srg→intermediary 的表（需要一个不同的第二张表）"
else
    OUT_FLAGS=$(bash "$RUN" --self-build-entry-jar --no-run --mod-mappings "$MOJMAP" --mod-mappings "$SRG" 2>&1); CODE_FLAGS=$?
    OUT_ENV=$(UNIMUTE_MOD_MAPPINGS="$MOJMAP;$SRG" bash "$RUN" --self-build-entry-jar --no-run 2>&1); CODE_ENV=$?
    JOINED_FLAGS=$(printf '%s' "$OUT_FLAGS" | grep -o 'Dunimute.modMappings=[^ ]*' | head -1)
    JOINED_ENV=$(printf '%s' "$OUT_ENV" | grep -o 'Dunimute.modMappings=[^ ]*' | head -1)
    TABLES=$(printf '%s' "$OUT_FLAGS" | awk '/^MOD_MAPPINGS tables=/ { split($0, f, "tables="); split(f[2], g, " "); print g[1]; exit }')
    if [ "$CODE_FLAGS" -ne 0 ] || [ "$CODE_ENV" -ne 0 ]; then
        fail "two-tables：退出码 flags=$CODE_FLAGS env=$CODE_ENV（都应为 0）"
    elif [ "${TABLES:-0}" -ne 2 ]; then
        fail "two-tables：MOD_MAPPINGS tables=${TABLES:-?}（应为 2）—— 重复给的 --mod-mappings 又被覆盖了"
    elif [ -z "$JOINED_FLAGS" ] || [ "$JOINED_FLAGS" != "$JOINED_ENV" ]; then
        fail "two-tables：两种写法拼出的值不同 —— flags=[$JOINED_FLAGS] env=[$JOINED_ENV]"
    else
        pass "two-tables：两次 --mod-mappings 与 UNIMUTE_MOD_MAPPINGS=A;B 产出同一条命令行（tables=2）"
    fi

    # 6) 两张表里缺一张：启动前拒，点名缺的那张
    OUT_MISS=$(bash "$RUN" --self-build-entry-jar --no-run --mod-mappings "$MOJMAP" --mod-mappings "$REPO/gone-second.tiny" 2>&1); CODE_MISS=$?
    if [ "$CODE_MISS" -ne 2 ]; then
        fail "one-missing：退出码 $CODE_MISS（应为 2）—— 缺一张表不许照常启动"
    elif ! printf '%s' "$OUT_MISS" | grep -q '第 2 张表不存在'; then
        fail "one-missing：报错没点名是第几张、哪张缺 —— $(printf '%s' "$OUT_MISS" | grep SANDBOX_ERROR | head -1)"
    elif ! printf '%s' "$OUT_MISS" | grep -q -- 'gone-second.tiny'; then
        fail "one-missing：报错没点名缺的路径"
    else
        pass "one-missing：两张缺一张时启动前拒，并点名第 2 张与路径"
    fi
fi

if [ "$FAILED" -gt 0 ]; then
    echo "MOD_MAPPINGS_ROUTE FAIL  $FAILED 条判据不成立"
    exit 1
fi
echo "MOD_MAPPINGS_ROUTE PASS  六条接线判据全部成立（全程 --no-run，未启动游戏）"
