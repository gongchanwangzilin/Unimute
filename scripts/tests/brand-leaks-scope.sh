#!/usr/bin/env bash
# 品牌泄漏尺子（scripts/brand-leaks.sh）的正反判据。全部用合成日志，不启动游戏。
#
# 这条尺子唯一的用途是回答「门面是不是我们的」。它一旦把「我们自己的诚实交代」数成泄漏，
# 数字就会被自己的坦白推高（实测 create-selftest.log：旧的按子串数法给出 brand_leaks=1499，
# 而品牌面里一条都没有），此后真泄漏出现时没人会信这个数。
#
# 六条判据，正反各三条：
#   正（必须报出来）：窗口标题里写 Forge / KnotClient / FML，各自都要计数 > 0；
#   反（不许报）：我们台账里的格式名 `（FORGE）`、模组类名 `FlywheelForge#<init>`、
#               游戏自己的 Forge 行、制品文件名里的 forge —— 全部为 0；
#   空：没有任何品牌面行时 count=0 但必须同时给出 NOTE，明确这个 0 不是证据。
set -uo pipefail

HERE=$(cd "$(dirname "$0")" && pwd)
REPO=$(cd "$HERE/../.." && pwd)
RULER="$REPO/scripts/brand-leaks.sh"
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
FAILED=0

pass() { echo "PASS  $1"; }
fail() { echo "FAIL  $1"; FAILED=$((FAILED + 1)); }

count_of() { bash "$RULER" --count "$1"; }
surface_of() { bash "$RULER" --surface "$1"; }

# 1) 真泄漏：窗口标题里出现别的加载器名
printf '%s\n' 'UNIMUTE_TITLE set brand=Forge 1.20.1 windowHandle=0x1' > "$WORK/title-forge.log"
C=$(count_of "$WORK/title-forge.log")
if [ "${C:-0}" -gt 0 ]; then
    pass "leak-title-forge：窗口标题里的 Forge 被数成泄漏（count=$C）"
else
    fail "leak-title-forge：窗口标题写着 Forge，尺子却报 0 —— 这条尺子的正向方向是坏的"
fi

# 2) 真泄漏：Fabric 的 knot 启动器名出现在我们的资源包描述里
printf '%s\n' 'UNIMUTE_UI pack=KnotClient texture=unimute-ui.png size=512' > "$WORK/ui-knot.log"
C=$(count_of "$WORK/ui-knot.log")
if [ "${C:-0}" -gt 0 ]; then
    pass "leak-ui-knotclient：资源包文案里的 KnotClient 被数成泄漏（count=$C）"
else
    fail "leak-ui-knotclient：KnotClient 出现在品牌面却没被数到"
fi

# 3) 真泄漏：失败页文案里出现 FML
printf '%s\n' 'UNIMUTE_FAILURE page code=MOD_CLASS_LINK_FAILED title=FML 加载失败 detail=x' > "$WORK/failure-fml.log"
C=$(count_of "$WORK/failure-fml.log")
if [ "${C:-0}" -gt 0 ]; then
    pass "leak-failure-fml：失败页文案里的 FML 被数成泄漏（count=$C）"
else
    fail "leak-failure-fml：FML 出现在失败页文案却没被数到"
fi

# 4) 假阳性（这次事故的形态）：我们的台账、模组类名、游戏自己的行、制品名，一律不算
cat > "$WORK/honest.log" <<'LOG'
abandoned create（FORGE）格式：Forge 事件订阅者的分派我们暂时不承载
entrypoints outcome mod=flywheel slot=INIT ok entrypoint=dev.engine_room.flywheel.impl.FlywheelForge#<init>()V
entrypoints outcome mod=ponder slot=INIT ok entrypoint=net.createmod.ponder.ForgePonder#<init>()V
[12:00:00] [main/INFO]: Forge mod loading, version 47.4.28, for MC 1.20.1
[12:00:01] [main/INFO]: Loading mod cloth-config-11.1.136-forge.jar
UNIMUTE_TITLE set brand=Unimute 0.1.0-dev (1.20.1) windowHandle=0x1
UNIMUTE_UI pack=unimute-ui texture=unimute-ui.png size=512
LOG
C=$(count_of "$WORK/honest.log"); S=$(surface_of "$WORK/honest.log")
if [ "${C:-1}" -eq 0 ] && [ "${S:-0}" -eq 2 ]; then
    pass "honest-zero：诚实交代（格式名/模组类名/游戏行/制品名）= 0 泄漏，品牌面 2 行照查"
else
    fail "honest-zero：count=${C:-?} surface=${S:-?}（应为 count=0 surface=2）—— 假阳性回来了"
fi

# 5) 模组类名形态即使在品牌面行里也不许算（按形态剥掉，而不是整行跳过）
printf '%s\n' 'UNIMUTE_TITLE set brand=Unimute 0.1.0-dev (1.20.1) mod=dev.engine_room.flywheel.impl.FlywheelForge#<init>' > "$WORK/modclass.log"
C=$(count_of "$WORK/modclass.log"); S=$(surface_of "$WORK/modclass.log")
if [ "${C:-1}" -eq 0 ] && [ "${S:-0}" -eq 1 ]; then
    pass "mod-class-shape：品牌面行里的 FlywheelForge#<init> 按形态剥掉（该行仍被查过）"
else
    fail "mod-class-shape：count=${C:-?} surface=${S:-?}（应为 count=0 surface=1）"
fi

# 6) 空输入：没有任何品牌面行时，0 必须带 NOTE（0 不许冒充证据）
printf '%s\n' '[12:00:00] [main/INFO]: Preparing spawn area: 97%' > "$WORK/nosurface.log"
OUT=$(bash "$RULER" "$WORK/nosurface.log")
C=$(count_of "$WORK/nosurface.log"); S=$(surface_of "$WORK/nosurface.log")
if [ "${C:-1}" -ne 0 ] || [ "${S:-1}" -ne 0 ]; then
    fail "no-surface：count=${C:-?} surface=${S:-?}（都应 0）"
elif ! printf '%s' "$OUT" | grep -q '^BRAND_LEAKS_NOTE '; then
    fail "no-surface：surface=0 却没给 NOTE —— 这个 0 会被当成证据"
else
    pass "no-surface：surface=0 时给出 NOTE，0 不冒充证据"
fi


# 第十三轮实测的误报：失败页证据行里的 FQN 被算成品牌面。
# 两向各一条——只测「不报」会让尺子可以被改成永远不报，只测「报」则回到旧的量法。
case_fqn() {
    local dir
    dir=$(mktemp -d "${HOME}/brand-fqn-XXXXXX")
    printf 'UNIMUTE_FAILURE evidence=net/minecraftforge/common/extensions/IForgeBlockState#getExpDrop
' >"$dir/fqn.log"
    printf 'UNIMUTE_TITLE Unimute dev (1.20.1) - Minecraft Forge 47.4.28
' >"$dir/title.log"
    local a b
    a=$(bash "$RULER" "$dir/fqn.log" | tail -1)
    b=$(bash "$RULER" "$dir/title.log" | tail -1)
    case "$a" in
        BRAND_LEAKS*count=0*) pass "证据行 FQN 不算品牌面（$a）" ;;
        *) fail "证据行 FQN 被算成泄漏（$a）" ;;
    esac
    case "$b" in
        BRAND_LEAKS*count=0*) fail "标题里的 Minecraft Forge 没被算成泄漏（$b）" ;;
        *) pass "标题里的 Minecraft Forge 算泄漏（$b）" ;;
    esac
    rm -rf "$dir"
}
case_fqn

if [ "$FAILED" -gt 0 ]; then
    echo "BRAND_LEAKS_SCOPE FAIL  $FAILED 条判据不成立"
    exit 1
fi
echo "BRAND_LEAKS_SCOPE PASS  八条判据成立（真泄漏三种都报得出，诚实交代与模组类名都不算）"
