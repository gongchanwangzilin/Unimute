#!/usr/bin/env bash
# 判一份沙箱启动日志里的**四件证据**（1.20.1 引导链的"跑起来了"）。
#
# 四件（主导者口径，逐条列，缺一条就是没起来）：
#   E1 构建戳      `UNIMUTE_BUILD build=<7+ 个十六进制> … source=entry-jar`
#                  —— 证明跑的是**出厂那只**入口 jar，而不是现场自打的薄 jar；
#                  同时 `build=unknown` 单独算失败：那说明这一版根本没带戳。
#   E2 无缺失类    `UNIMUTE_LAUNCH` 之后不许再出现 `NoClassDefFoundError`
#                  —— 缺失类出现在启动之前是"我们自己没跑起来"，之后是"装配漏了库"。
#   E3 atlas       一轮 **12** 条 `Created: <w>x<h>x<mip> minecraft:textures/atlas/…`
#                  —— 依据是 vanilla 四份日志实测单轮都是 12 条。
#   E4a 生成在跑（云端闸）  `Preparing spawn area: N%` 单调不减、末值严格高于首值、且末值 ≥5%。
#                  **不判速度**：同一份代码实测 300 秒涨 40 点、600 秒涨 17 点（12 倍速率差），
#                  绝对点数测的是共享 runner 有多挤，不是我们的加载器。末值与实测速率作为证据打在行上，不当闸。
#                  5% 这个下限取「我们见过的最坏情况 17%」的三倍余量，是为了扛住邻居负载，不是目标值。
#   E4b 生成完成（本机窗口闸） 到 99%。**云端只打 NOTE 不打 MISS**：
#                  实测同一份代码 600 秒到 96%、900 秒到 78%——云端那一格测的是邻居负载，不是我们的加载器；
#                  一条在我们自己的硬件上永远满足不了的判据，只会教所有人学会无视 MISS。
#
# 另外把 `SANDBOX_VERDICT` 整行原样打出来并**要求它是 RAN**：四件证据齐而判决不是 RAN 的组合
# 不该存在，这条不是为了多一条判据，是为了读的人不用自己去推。
#
# 为什么不用 `Time: N` 当 tick 证据：1.20.1 里含 `Time: ` 的只有崩溃报告模板那个类，那是时间戳。
#
# 用法： bash scripts/sandbox-evidence.sh --log <日志文件> [--machine cloud|local] [--expect-entrypoint]
# 输出：`OK E1…` / `MISS E1 …` 逐条（E4b 在云端是 `NOTE`），末尾
#       `SANDBOX_EVIDENCE verdict=pass|fail machine=… ok=N/4|5`；任何一条闸不成立即以 1 退出。
#       任何一条不成立即以 1 退出（0 = 四件齐）。
set -uo pipefail

LOG=""
# 入口点探针那一行是**另一条用例**（mods=probe），不进四件证据：
# 四件证据回答「引导链起来了」，它回答「入口点真的被执行」。两个问题分开判，
# 免得有人把「探针没打出 token」读成「atlas 失败」，或者反过来。
EXPECT_ENTRYPOINT=0
# 这台机器是什么：cloud（GitHub runner）还是 local（本机窗口）。E4b 只在本机窗口判——
# 判据里写明它测的是谁，读日志的人不用问「这一行是哪台机器上判的」。
MACHINE=cloud
while [ $# -gt 0 ]; do
    case "$1" in
        --log) LOG=$2; shift 2 ;;
        --machine) MACHINE=$2; shift 2 ;;
        --expect-entrypoint) EXPECT_ENTRYPOINT=1; shift ;;
        -h|--help) sed -n '2,24p' "$0"; exit 0 ;;
        *) echo "unknown option: $1" >&2; exit 2 ;;
    esac
done
[ -n "$LOG" ] || { echo "用法: sandbox-evidence.sh --log <日志文件> [--machine cloud|local] [--expect-entrypoint]" >&2; exit 2; }
case "$MACHINE" in
    cloud|local) ;;
    *) echo "--machine 只认 cloud 或 local，收到: $MACHINE" >&2; exit 2 ;;
esac
# 云端 4 条闸（E1 / E2 / E3 / E4a），本机窗口 5 条（多一条 E4b）。分母跟着判据走，不写死。
if [ "$MACHINE" = "local" ]; then GATES=5; else GATES=4; fi

# 解析 `Preparing spawn area` 要用 python：`python` 与 `python3` 在两个平台上不一定叫同一个名字
# （runner 上通常只有 python3，本机通常只有 python），一次探测、后面一处不落。
PY=${PYTHON:-python}
command -v "$PY" >/dev/null 2>&1 || { PY=python3; }
command -v "$PY" >/dev/null 2>&1 || { echo "找不到 python（用 PYTHON 指一个）" >&2; exit 2; }
[ -f "$LOG" ] || { echo "SANDBOX_EVIDENCE verdict=fail reason=日志不存在 log=$LOG" ; exit 1; }

OK=0
MISS=0
ok() { echo "OK   $1"; OK=$((OK + 1)); }
miss() { echo "MISS $1"; MISS=$((MISS + 1)); }

# E1 构建戳：出厂那只的戳必须带 source=entry-jar；`build=unknown` 单独算一条失败。
if grep -aqE 'UNIMUTE_BUILD build=[0-9a-f]{7,} .*source=entry-jar( |$)' "$LOG"; then
    grep -am1 -E 'UNIMUTE_BUILD build=' "$LOG" | sed 's/^/     /'
    ok "E1 build-stamp"
else
    miss "E1 build-stamp（没有带 source=entry-jar 的 UNIMUTE_BUILD 行；这一版可能没带戳，或跑的是自打 jar）"
fi
if grep -aq 'UNIMUTE_BUILD build=unknown' "$LOG"; then
    miss "E1 stamp-unknown（构建戳是 unknown：这一版拿不到 sha，玩家无法判断自己看的是哪一版）"
fi

# E2 缺失类只数 `UNIMUTE_LAUNCH` 之后的那一段：之前的 NoClassDefFoundError 属于"没跑起来"。
if awk '/UNIMUTE_LAUNCH[ ]/{seen=1; next} seen && /NoClassDefFoundError/{print; found=1} END{exit found?1:0}' "$LOG" >/dev/null; then
    ok "E2 no-NoClassDefFoundError"
else
    miss "E2 no-NoClassDefFoundError（UNIMUTE_LAUNCH 之后出现了 NoClassDefFoundError）"
    awk '/UNIMUTE_LAUNCH[ ]/{seen=1} seen && /NoClassDefFoundError/{print "     " $0; exit}' "$LOG"
fi

# E3 atlas：一轮 12 条。条数是 vanilla 实测值，不是"越多越好"。
atlas=$(grep -acE 'Created: [0-9]+x[0-9]+x[0-9]+ minecraft:textures/atlas/' "$LOG")
if [ "$atlas" -eq 12 ]; then
    ok "E3 atlas=12"
else
    miss "E3 atlas=$atlas（期望一轮 12 条：多了说明跑了两轮或日志被拼接，少了说明 atlas 没建全）"
fi

# E4 出生区：**两件事，两条判据**——云端与本机窗口测的不是同一个东西。
#   E4a 生成在跑（云端闸）：单调不减 + 末值严格高于首值 + 末值 ≥5 个百分点；末值与实测速率打在行上。
#       2 核共享 runner 能诚实作证的就是这一格：客户端活着、世界在生成、而且是被我们拉起来的。
#       速度不进闸——同一份代码的绝对点数随邻居负载摆动 12 倍，拿它当闸就是拿抽签当验收。
#   E4b 生成完成（只在**本机窗口**判）：到 99%。云端打 NOTE 不打 MISS——
#       一条在我们自己的硬件上永远满足不了的判据，教学效果是让所有人学会无视 MISS。
# 中文 locale 是全角的「准备生成区域中：N%」，两种写法都要认。
# 日志**从 stdin 读**，不传路径：Windows 上 bash 给的是 `/tmp/x`、`/c/...` 这种 MSYS 路径，
# 而 `python` 是原生 Windows 解释器，`open()` 它一律 FileNotFoundError——判据会在「出生区采样 0 个」
# 上把一次成功的启动判成没跑起来，而那个形态与「客户端没在生成区块」一模一样（实测踩到）。
spawn=$("$PY" -c '
import re, sys
text = sys.stdin.buffer.read().decode("utf-8", "replace")
pattern = re.compile(r"Preparing spawn area:?\s*(\d+)%|准备生成区域中[：:]?\s*(\d+)%")
values = [m.group(1) or m.group(2) for m in pattern.finditer(text)]
print(" ".join(values))
' < "$LOG"
)
read -r -a spawn_values <<< "$spawn"
if [ "${#spawn_values[@]}" -lt 2 ]; then
    miss "E4a spawn 采样只有 ${#spawn_values[@]} 个（客户端没有真的在生成区块）"
else
    monotonic=$("$PY" - "${spawn_values[@]}" <<'PY'
import sys
values = [int(v) for v in sys.argv[1:]]
print("yes" if all(a <= b for a, b in zip(values, values[1:])) else "no")
PY
)
    first=${spawn_values[0]}
    last=${spawn_values[${#spawn_values[@]}-1]}
    gained=$(( last - first ))
    # 速率只是证据：墙钟来自 SANDBOX_VERDICT 的 elapsed=，缺了就写「未记录」而不猜。
    elapsed=$(grep -a -o 'elapsed=[0-9]\{1,\}s' "$LOG" | tail -1 | tr -dc '0-9')
    if [ -n "$elapsed" ] && [ "$elapsed" -gt 0 ]; then
        rate=$(awk -v g="$gained" -v e="$elapsed" 'BEGIN{printf "%.2f", g / e}')
        rate_text="${rate} 点/秒"
    else
        rate_text="速率未记录（SANDBOX_VERDICT 没有 elapsed=）"
    fi
    if [ "$monotonic" != "yes" ]; then
        miss "E4a spawn 不单调：${spawn_values[*]:0:10}"
    elif [ "$gained" -le 0 ]; then
        # 「单调」不等于「在跑」：两行相等的百分比也满足 a <= b，而客户端停在原地不动时正是这个形态。
        miss "E4a spawn 没有推进（first=$first% last=$last%，末值必须严格高于首值）"
    elif [ "$last" -lt 5 ]; then
        # 下限只为区分「开始了」与「打了一行就停住」，与速度无关。
        miss "E4a spawn 末值只有 ${last}%（下限 5%：低于这个数说明世界刚起步就停住了）"
    else
        ok "E4a spawn=${first}%→${last}%（${#spawn_values[@]} 个采样，${elapsed:-?} 秒，${rate_text}；速度是证据不是闸）"
    fi
    if [ "$MACHINE" = "local" ]; then
        if [ "$last" -ge 99 ]; then
            ok "E4b spawn 到 99%（本机窗口闸）"
        else
            miss "E4b spawn 未到 99%（本机窗口闸，first=$first% last=$last%）：生成未完成"
        fi
    else
        echo "NOTE E4b spawn 末值 ${last}%：99% 只在本机窗口判，云端不打 pass/miss（2 核 runner 的速率取决于邻居负载）"
    fi
fi

verdict_line=$(grep -a 'SANDBOX_VERDICT' "$LOG" | tail -1)
echo "     ${verdict_line:-SANDBOX_VERDICT 缺失}"
case "$verdict_line" in
    *verdict=RAN*) : ;;
    *) miss "verdict（判决行不是 RAN：${verdict_line:-缺失}）" ;;
esac

if [ "$EXPECT_ENTRYPOINT" = "1" ]; then
    token=$(grep -a -m1 'UNIMUTE_ENTRYPOINT_PROBE OK' "$LOG" || true)
    if [ -n "$token" ]; then
        echo "OK   ENTRYPOINT ${token#*UNIMUTE_ENTRYPOINT_PROBE }（入口点真的被执行）"
    else
        echo "MISS ENTRYPOINT（日志里没有 UNIMUTE_ENTRYPOINT_PROBE OK：这条是入口点用例，不并进四件证据）"
        ENTRYPOINT_MISS=1
    fi
fi

if [ "$MISS" -gt 0 ] || [ "${ENTRYPOINT_MISS:-0}" = "1" ]; then
    echo "SANDBOX_EVIDENCE verdict=fail machine=$MACHINE ok=$OK/$GATES missing=$MISS log=$LOG"
    exit 1
fi
echo "SANDBOX_EVIDENCE verdict=pass machine=$MACHINE ok=$OK/$GATES log=$LOG"
