#!/usr/bin/env bash
# 启动前失败页（XKX-18）的可重跑验收：三个失败形态各跑一次，逐项核对。
#
# 为什么不用真启动：这条要验的是「窗口还没建起来就失败」的那一刻。真启动要等游戏起来才失败，
# 而失败页专门服务的是「游戏根本没起来」的那些终局——拿真实制品反而验不到它。
#
# 每个场景检查五件事，缺一不可：
#   1. 退出码是 1（与改动前一致，界面不参与判定）；
#   2. stdout 有 UNIMUTE_LAUNCH_REFUSED 判决行（机器读的那条）；
#   3. 崩溃记录与装载报告先落盘（有码、有明细、有完整栈）；
#   4. stdout 有 UNIMUTE_FAILURE 一行，说明页面这一步真的走到了；
#   5. 页面上**没有一个文字块被裁掉**：证据里的每个 block 都是 fits=true（超长消息那条专验这个）。
#
# 用法：bash scripts/failure-page-check.sh [沙箱根目录]
#   JAR  入口 jar，默认取沙箱里 PCL2 那份
#   GAME 原版客户端 jar，默认取 meta 里的 1.20.1
set -uo pipefail

SANDBOX=${1:-$HOME/.capy/work/mc-sandbox}
JAR=${JAR:-$SANDBOX/pcl2/libraries/dev/unimute/unimute-boot/0.1.0/unimute-boot-0.1.0.jar}
GAME=${GAME:-D:/Minecraft/meta/versions/1.20.1-47.4.28/1.20.1-47.4.28.jar}
JAVA=${JAVA:-D:/Minecraft/meta/java_versions/mojang-java-runtime-epsilon-windows-x64-b374544c680d/bin/java}
HOLD=${HOLD:-1500}
FAILED=0

# Java 是 Windows 程序，只认 Windows 路径：`/c/Users/...` 这种形态在 -cp 上会让它一条都找不到，
# 于是所有场景都退出 1 且零判决行——那个分布和「全部被拒绝」一模一样（本项目踩过一次）。
win() { case "$1" in /*) cygpath -w "$1" ;; *) printf '%s' "$1" ;; esac; }

# 超长消息样本：这一条的用处是让结论超过一屏宽度，验证「换行而不截断」。
# 消息的最后几个字就是这三个词的来源（见 LaunchRequest 的 MAPPINGS_UNREADABLE 明细）。
LONG_TAIL=但这个文件读不到
LONG_DIR=$(printf 'very-long-directory-name-%.0s' $(seq 1 10))
LONG_PATH=$SANDBOX/$LONG_DIR/does-not-exist.tiny

say() { echo "== $*"; }
fail() { echo "FAIL $*"; FAILED=$((FAILED + 1)); }

# 用像素判「有没有被裁」，不用眼睛判。判据同一条：内容落在离右/下边缘 8 像素以内 = 被裁。
# 对象是页面自己的渲染帧（failure-page.png，768×543 的客户区内容），不是窗口抓图——
# 本机对 Swing 窗口的三种抓法各自失真（PrintWindow 回来是黑的并把内容推到右下、客户区 BitBlt 偏 6 像素
# 且右边截掉、桌面 DC 抓到的是另一块区域），抓图因此只作环境证据，不作判据。
panel_clip() {
    local name=$1
    local image="$SANDBOX/shots-dump-$name/failure-page.png"
    [ -f "$image" ] || { fail "$name: 没有页面渲染帧 $image"; return; }
    python - "$(win "$image")" "$name" <<'PY'
import sys
from collections import Counter
from PIL import Image

path, name = sys.argv[1], sys.argv[2]
im = Image.open(path).convert('RGB')
w, h = im.size
bg = Counter(im.getdata()).most_common(1)[0][0]
def nonbg(p):
    return abs(p[0] - bg[0]) > 12 or abs(p[1] - bg[1]) > 12 or abs(p[2] - bg[2]) > 12
cols = [x for x in range(w) if any(nonbg(im.getpixel((x, y))) for y in range(h))]
rows = [y for y in range(h) if any(nonbg(im.getpixel((x, y))) for x in range(w))]
right_edge = sum(1 for y in range(h) for x in range(max(0, w - 8), w) if nonbg(im.getpixel((x, y))))
bottom_edge = sum(1 for x in range(w) for y in range(max(0, h - 8), h) if nonbg(im.getpixel((x, y))))
clipped = right_edge > 0 or bottom_edge > 0
print("   panel=%dx%d bg=#%02X%02X%02X content=%d..%d x %d..%d rightEdgeNonBg=%d bottomEdgeNonBg=%d clipped=%s"
      % (w, h, bg[0], bg[1], bg[2], min(cols), max(cols), min(rows), max(rows),
         right_edge, bottom_edge, "true" if clipped else "false"))
if clipped:
    print("FAIL %s: 页面渲染帧里有内容贴在右/下边缘（右 %d 像素、下 %d 像素）" % (name, right_edge, bottom_edge))
    sys.exit(3)
PY
    [ $? -eq 0 ] || FAILED=$((FAILED + 1))
}

# 页面上列出的每个路径，盘上必须真的有；没生成的必须写成「尚未生成」，不许给一个空头路径。
page_paths() {
    local name=$1
    local mirror="$SANDBOX/shots-dump-$name/failure-page.txt"
    python - "$(win "$mirror")" "$name" <<'PY'
import os, sys

mirror, name = sys.argv[1], sys.argv[2]
failed = 0
with open(mirror, encoding="utf-8") as handle:
    for line in handle:
        for field in ("crashFile: ", "report: "):
            if not line.startswith(field):
                continue
            value = line[len(field):].strip()
            not_generated = "尚未生成" in value
            path = value.split(" （尚未生成")[0].strip()
            exists = os.path.isfile(path)
            state = "exists" if exists else "missing"
            print("   %s=%s %s%s" % (field.strip(": "), path, state, " notGenerated" if not_generated else ""))
            if not_generated and exists:
                print("FAIL %s: %s 标成「尚未生成」但文件其实在" % (name, path))
                failed += 1
            if not not_generated and not exists:
                print("FAIL %s: 页面给出的路径不存在 %s" % (name, path))
                failed += 1
sys.exit(3 if failed else 0)
PY
    [ $? -eq 0 ] || FAILED=$((FAILED + 1))
}

check_dump() {
    local name=$1 expected_tail=$2 min_rows=${3:-1}
    local mirror="$SANDBOX/shots-dump-$name/failure-page.txt"
    [ -f "$mirror" ] || { fail "$name: 没有页面证据文件 $mirror"; return; }
    grep -q "fits=false" "$mirror" && fail "$name: 有文字块被裁掉了：$(grep 'fits=false' "$mirror" | tr '\n' ' ')"
    # 结论必须真的折行了才算验到「换行不截断」：只排一行说明度量又退回「按换行符数行数」那个错。
    local rows
    rows=$(sed -n 's/^block conclusion .* rows=\([0-9]*\) .*/\1/p' "$mirror")
    [ -n "${rows:-}" ] || fail "$name: 证据里没有结论块的几何"
    if [ -n "${rows:-}" ] && [ "$((rows + 0))" -lt "$min_rows" ]; then
        fail "$name: 结论只排了 $rows 行（应至少 $min_rows）——超宽消息应当折行，度量可能退回按逻辑行数算"
    fi
    grep -q "^conclusion: " "$mirror" || fail "$name: 证据里没有结论行"
    if [ -n "$expected_tail" ]; then
        grep -q -- "$expected_tail" "$mirror" || fail "$name: 结论里看不到消息的最后一句"
    fi
}

run_case() {
    local name=$1 cp=$2 property=$3 code=$4 expected_tail=${5:-} min_rows=${6:-1}
    local run="$SANDBOX/run-$name" log="$SANDBOX/out/fail-$name.log"
    local dump="$SANDBOX/shots-dump-$name"
    rm -rf "$run" "$dump"
    mkdir -p "$run" "$dump" "$(dirname "$log")"
    # shellcheck disable=SC2086
    "$JAVA" -cp "$cp" $property -Dunimute.bootstrap.main=net.minecraft.client.main.Main \
        -Dunimute.failure.hold="$HOLD" -Dunimute.failure.dump="$(win "$dump")" \
        dev.unimute.boot.UnimuteEntry --gameDir "$(cygpath -w "$run")" --version 1.20.1 > "$log" 2>&1
    local exit_code=$?

    if grep -aq "ClassNotFoundException" "$log"; then
        fail "$name: 入口类都没找到——按「没跑起来」记，不是「被拒绝」"
        echo "   exit=$exit_code 见 $log"
        return
    fi
    [ "$exit_code" = 1 ] || fail "$name: 退出码 $exit_code（应为 1）"
    grep -aq "UNIMUTE_LAUNCH_REFUSED code=$code" "$log" || fail "$name: 没有 $code 的判决行"
    grep -aq "UNIMUTE_FAILURE crash=" "$log" || fail "$name: 没有走到开窗那一步"

    local crash report
    crash=$(ls "$run"/crash-reports/unimute-boot-*.txt 2>/dev/null | head -1)
    report="$run/unimute-report.json"
    [ -n "${crash:-}" ] || fail "$name: 没有崩溃记录"
    if [ -n "${crash:-}" ]; then
        grep -q "^码: $code" "$crash" || fail "$name: 崩溃记录里的码不是 $code"
        grep -q "^堆栈:" "$crash" || fail "$name: 崩溃记录里没有堆栈段"
    fi
    [ -f "$report" ] || fail "$name: 没有装载报告"
    check_dump "$name" "$expected_tail" "$min_rows"
    page_paths "$name"
    panel_clip "$name"
    echo "   exit=$exit_code crash=${crash:-<none>} report=$report dump=$dump/failure-page.txt"
}

say "场景 1：-Dunimute.mappings 指向不存在的文件 → MAPPINGS_UNREADABLE"
run_case mappings "$(win "$JAR");$(win "$GAME")" \
    "-Dunimute.mappings=$(win "$SANDBOX")/does-not-exist.tiny" MAPPINGS_UNREADABLE

say "场景 2：-cp 上没有客户端 jar → HOST_JAR_UNRESOLVED"
run_case hostjar "$(win "$JAR")" "-Dunimute.keep=1" HOST_JAR_UNRESOLVED

say "场景 3：超长消息（近 300 字符的映射路径）→ MAPPINGS_UNREADABLE，且页面上一个字都不许被裁"
run_case longpath "$(win "$JAR");$(win "$GAME")" "-Dunimute.mappings=$(win "$LONG_PATH")" \
    MAPPINGS_UNREADABLE "$LONG_TAIL" 2

say "场景 4：宿主 jar 是坏 zip（走到接缝才失败）→ INTERNAL_DEFECT，且明细带当时的输入"
BROKEN=${BROKEN:-$SANDBOX/broken-host.jar}
if [ ! -f "$BROKEN" ]; then
    python - "$BROKEN" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'w') as jar:
    jar.writestr('net/minecraft/client/main/Main.class', b'not a class file at all')
PY
fi
run_case brokenhost "$(win "$JAR");$(win "$BROKEN")" "-Dunimute.keep=1" INTERNAL_DEFECT \
    "我们自己的前提被破坏" 1

if [ "$FAILED" -ne 0 ]; then
    echo "FAIL $FAILED 项不符合预期"
    exit 1
fi
echo "OK 启动前失败页四项场景全部通过（判据是页面渲染帧的像素，不是窗口抓图）"
