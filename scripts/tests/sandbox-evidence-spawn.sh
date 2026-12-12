#!/usr/bin/env bash
# E4a「生成在跑」这条闸的正反两面。
#
# 为什么需要这条用例：E4a 原本判「至少涨 50 个百分点」，而同一份代码实测 300 秒涨 40 点、600 秒涨 17 点——
# 它测的是共享 runner 有多挤，不是我们的加载器。改成「单调不减 + 末值严格高于首值 + 末值 ≥5%」之后，
# 判据只剩三件事，每一件都必须有一条用例证明它在该拒的形态上真的拒了。
#
# 反面（必须 MISS）：末值等于首值（客户端打了一行就停住）、不单调（进度回退）、末值低于下限。
# 正面（必须 OK）：推进很小但确实在推进——40 点、17 点、6 点都必须过，因为天数本来就该由机器决定。
# 旁证：末值与实测速率要打在行上（`elapsed=` 缺失时写「速率未记录」，不猜）。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
EVIDENCE="$REPO/scripts/sandbox-evidence.sh"
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT

# 一份能把 E1/E2/E3/判决行都喂饱的底子，只让 E4a 那一段随用例变化——
# 否则一条 MISS 里分不清是 E4a 拒了还是别的闸没喂饱。
skeleton() {
    cat <<'EOS'
UNIMUTE_BUILD build=826f3ac4d source=entry-jar
UNIMUTE_LAUNCH delegating to dev.unimute.boot.BootMain args=24
Created: 256x256x4 minecraft:textures/atlas/blocks.png-atlas
Created: 256x256x4 minecraft:textures/atlas/signs.png-atlas
Created: 256x256x4 minecraft:textures/atlas/banner_patterns.png-atlas
Created: 256x256x4 minecraft:textures/atlas/shield_patterns.png-atlas
Created: 256x256x4 minecraft:textures/atlas/chest.png-atlas
Created: 256x256x4 minecraft:textures/atlas/armor_trims.png-atlas
Created: 256x256x4 minecraft:textures/atlas/decorated_pot.png-atlas
Created: 256x256x4 minecraft:textures/atlas/glint.png-atlas
Created: 256x256x4 minecraft:textures/atlas/entity.png-atlas
Created: 256x256x4 minecraft:textures/atlas/mob_effects.png-atlas
Created: 256x256x4 minecraft:textures/atlas/paintings.png-atlas
Created: 256x256x4 minecraft:textures/atlas/particles.png-atlas
EOS
}

# 用例：$1 名字，$2 期望（ok|miss），$3 百分比序列，$4 elapsed 秒（空 = 不写这格）
case_spawn() {
    # $5 = 判决名（缺省 RAN）；exit= 由它决定——产品侧现在只有 exit=0 才可能出 RAN，
    # 所以夹具不许再把 RAN 与 exit=4 拼在一起。
    local name=$1 want=$2 seq=$3 elapsed=$4 verdict=${5:-RAN}
    local exit_code=0
    [ "$verdict" = "TIMED_OUT" ] && exit_code=4
    local log="$WORK/$name.log"
    {
        skeleton
        for pct in $seq; do echo "Preparing spawn area: ${pct}%"; done
        echo "SANDBOX_VERDICT verdict=${verdict} elapsed=${elapsed}s stop=$([ "$verdict" = TIMED_OUT ] && echo deadline || echo child-exit) crash_source=none exit=${exit_code} child_exit=none progress_steps=12 main_exceptions=0 refusal=none atlas=12 spawn=$(echo "$seq" | wc -w) tick_lines=0 brand_leaks=0 brand_surface=4"
    } >"$log"
    local out
    out=$(bash "$EVIDENCE" --log "$log" --machine cloud 2>&1)
    local line
    line=$(printf '%s\n' "$out" | grep -E '^(OK|MISS) +E4a' || true)
    if [ "$want" = "any" ]; then
        printf '%s
' "$out" | grep -E '^(OK|MISS) +E4a' >/dev/null
        LAST_OUT=$out
        return 0
    fi
    if [ "$want" = "ok" ]; then
        if printf '%s' "$line" | grep -q '^OK'; then
            pass "$name: $line"
        else
            fail "$name: 期望 OK，实际「${line:-没有 E4a 行}」"
        fi
    else
        if printf '%s' "$line" | grep -q '^MISS'; then
            pass "$name: $line"
        else
            fail "$name: 期望 MISS，实际「${line:-没有 E4a 行}」"
        fi
    fi
    printf '%s\n' "$line" >"$WORK/$name.line"
    LAST_OUT=$out
}

LAST_OUT=""

# —— 正面：慢，但确实在跑。这三个数是实测里真实出现过的末值。
case_spawn slow-17 ok "0 3 7 11 14 17" 600
case_spawn slow-40 ok "0 5 12 19 28 40" 300
case_spawn just-over-floor ok "0 2 4 5 6" 420

# —— 反面：打了一行就停住（形态与「没跑起来」一模一样）。
case_spawn stalled miss "0 0 0" 300
# —— 反面：进度回退（世界重来了，或者日志被拼接）。
case_spawn regressed miss "0 20 12 30" 300
# —— 反面：末值没到下限，只有 4%——刚起步就停住。
case_spawn below-floor miss "0 1 4" 300

# —— 旁证：末值与速率都在行上；elapsed 缺失时不许猜速率。
case_spawn slow-17 ok "0 3 7 11 14 17" 600
line=$(cat "$WORK/slow-17.line")
case "$line" in
    *"17%"*) pass "evidence: 末值原样打在行上（$line）" ;;
    *) fail "evidence: 行上没有末值（$line）" ;;
esac
case "$line" in
    *"点/秒"*) pass "evidence: 实测速率打在行上（$line）" ;;
    *) fail "evidence: 行上没有速率（$line）" ;;
esac

case_spawn no-elapsed ok "0 6 12" ""
line=$(cat "$WORK/no-elapsed.line")
case "$line" in
    *"速率未记录"*) pass "evidence: 没有 elapsed= 时写「速率未记录」，不猜（$line）" ;;
    *) fail "evidence: 没有 elapsed= 却算出了速率（$line）" ;;
esac

# 证据齐但判决是 TIMED_OUT：闸门必须对它出 MISS。旧的映射把 exit=4 记成 RAN，于是「脚本超时」
# 被算成「跑起来了」——这一条盯的正是那一步：spawn/atlas 都好看，也不能把超时读成通过。
case_spawn timeout-is-not-ran any "0 25 50" 300 TIMED_OUT
if printf '%s
' "$LAST_OUT" | grep -qE '^MISS +verdict|^MISS +E4 .*底层证据有意义的是'; then
    pass "timeout-is-not-ran: 判决 TIMED_OUT 被判 MISS"
elif printf '%s
' "$LAST_OUT" | grep -qE '^MISS'; then
    pass "timeout-is-not-ran: 判决 TIMED_OUT 出了 MISS 行（$(printf '%s
' "$LAST_OUT" | grep -m1 -E '^MISS')）"
else
    fail "timeout-is-not-ran: 判决 TIMED_OUT 却没有任何 MISS 行——那意味着超时仍会被算成通过"
fi

if [ "$FAILED" -gt 0 ]; then
    echo "SPAWN_GATE FAILED=$FAILED"
    exit 1
fi
echo "SPAWN_GATE OK 8 条用例全过（慢但推进 / 停住 / 回退 / 低于下限 / 速率证据 / 超时不算通过）"
