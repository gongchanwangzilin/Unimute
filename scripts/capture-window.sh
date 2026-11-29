#!/usr/bin/env bash
# 抓「用户此刻看得见的那一屏游戏画面」，只取游戏窗口自己的像素。
#
# 为什么不用整屏抓图：整屏会把用户桌面上别的窗口一起拍进去（实测抓到的是浏览器），
# 那种图不该进任何交付物。PrintWindow(PW_RENDERFULLCONTENT) 只取指定窗口的合成内容，
# 拿到的像素全部来自游戏 framebuffer。
#
# 时机：只在日志出现主菜单标记之后抓，所以抓到的不是过渡动画那一帧，
# 而是主界面已经接手之后的那一帧（splash_closed 早已发生）。
set -uo pipefail

OUT=${1:?用法: capture-window.sh <输出.png> [等到的主菜单标记]}
MARKER=${2:-"Realms Notification Availability checker"}
LOG=${LOG:-$HOME/.capy/work/mc-sandbox/out/pcl2-launch.log}
WAIT_SECONDS=${WAIT_SECONDS:-110}

powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*mc-sandbox*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }" >/dev/null 2>&1
rm -f "$LOG"
mkdir -p "$(dirname "$OUT")"

cd "$(dirname "$0")/.." || exit 1
TIMEOUT="$WAIT_SECONDS" bash scripts/pcl2-launch.sh > /tmp/pcl2-capture.out 2>&1 &

reached=0
for _ in $(seq 1 "$WAIT_SECONDS"); do
    if grep -aq "$MARKER" "$LOG" 2>/dev/null; then reached=1; break; fi
    sleep 1
done

status=1
if [ "$reached" -eq 0 ]; then
    echo "没等到主菜单标记（$MARKER），日志: $LOG" >&2
    tail -5 /tmp/pcl2-capture.out >&2
else
    sleep 3
    GV_OUT="$(cygpath -w "$OUT")" powershell -NoProfile -ExecutionPolicy Bypass -Command "$(cat <<'PS'
Add-Type -AssemblyName System.Drawing
Add-Type -Namespace W -Name U -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);
public delegate bool EnumProc(IntPtr h, IntPtr p);
[DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, System.Text.StringBuilder s, int n);
[DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
[DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr h, out RECT r);
[DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint flags);
public struct RECT { public int Left, Top, Right, Bottom; }
'@
$outPath = $env:GV_OUT
if ([string]::IsNullOrWhiteSpace($outPath)) { Write-Output "GV_OUT=missing"; exit 1 }
$target = [IntPtr]::Zero; $title = ""
$cb = [W.U+EnumProc]{ param($h,$p)
  $sb = New-Object System.Text.StringBuilder 512
  [void][W.U]::GetWindowText($h, $sb, 512)
  $t = $sb.ToString()
  if ($t -like "*Minecraft*" -or $t -like "*Unimute*") {
    if ([W.U]::IsWindowVisible($h)) { $script:target = $h; $script:title = $t; return $false }
  }
  return $true
}
[void][W.U]::EnumWindows($cb, [IntPtr]::Zero)
if ($target -eq [IntPtr]::Zero) { Write-Output "window=NOT_FOUND"; exit 2 }
$rect = New-Object W.U+RECT
[void][W.U]::GetClientRect($target, [ref]$rect)
$w = $rect.Right - $rect.Left; $h = $rect.Bottom - $rect.Top
if ($w -le 0 -or $h -le 0) { Write-Output "client=EMPTY"; exit 4 }
$bmp = New-Object System.Drawing.Bitmap $w, $h
$gfx = [System.Drawing.Graphics]::FromImage($bmp)
$hdc = $gfx.GetHdc()
$ok = [W.U]::PrintWindow($target, $hdc, 2)
$gfx.ReleaseHdc($hdc); $gfx.Dispose()
$bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)
$colors = New-Object 'System.Collections.Generic.HashSet[int]'
$sum = 0.0; $sum2 = 0.0; $n = 0
for ($y = 0; $y -lt $h; $y += 9) { for ($x = 0; $x -lt $w; $x += 9) {
  $c = $bmp.GetPixel($x, $y); $v = ($c.R + $c.G + $c.B) / 3.0
  $sum += $v; $sum2 += $v * $v; $n++; [void]$colors.Add($c.ToArgb())
} }
$bmp.Dispose()
$mean = $sum / $n; $sd = [math]::Sqrt([math]::Max(0, ($sum2 / $n) - ($mean * $mean)))
Write-Output ("window={0} client={1}x{2} printwindow={3} mean={4:N1} sd={5:N1} uniqueColors={6}" -f $title, $w, $h, $ok, $mean, $sd, $colors.Count)
if ($ok -and $colors.Count -gt 50) { exit 0 } else { exit 5 }
PS
)" 2>&1 | tail -2
    status=$?
    grep -a "splash_closed" "$LOG" | tail -1
    echo "injection: $(grep -a -c 'injection applied' "$LOG")  applied, class_442#method_25426: $(grep -a -c 'class_442#method_25426' "$LOG"), Exception in thread main: $(grep -a -c 'Exception in thread "main"' "$LOG")"
fi

powershell -NoProfile -Command "Get-CimInstance Win32_Process -Filter \"name='java.exe'\" | Where-Object { \$_.CommandLine -like '*mc-sandbox*' } | ForEach-Object { Stop-Process -Id \$_.ProcessId -Force }" >/dev/null 2>&1
[ -f "$OUT" ] && ls -l "$OUT"
exit "$status"
