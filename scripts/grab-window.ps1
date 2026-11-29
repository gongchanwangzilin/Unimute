# Capture the target window's own pixels - and say what it saw before it says what it captured.
#
# This tool answers two questions only: "which windows exist right now" and "which block did I read".
# It makes no product judgement (no "the page is clipped", no "the game failed") - that belongs to callers.
#
# Printed lines:
#   seen        count of top-level windows, then the first 20 with hwnd / pid / process / visible / title
#   match       the predicate in words, and the window that matched (hwnd, title, pid, process)
#   reason=     why nothing was captured: no-env / enum-empty / no-java-process / no-window-matched /
#               window-is-minimized / client-empty
#   window=/client=/image=   the three widths;  mode=printwindow|bitblt  bg=#rrggbb  clipped=true|false
# `clipped` = non-background pixels inside the last 8 columns or rows of the captured image.
#
# ASCII-only on purpose: Windows PowerShell 5.1 decodes a BOM-less script with the ANSI code page,
# and a Chinese comment once swallowed the `Add-Type -AssemblyName System.Drawing` line.
Add-Type -AssemblyName System.Drawing
Add-Type -Namespace W -Name U -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);
public delegate bool EnumProc(IntPtr h, IntPtr p);
[DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, System.Text.StringBuilder s, int n);
[DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
[DllImport("user32.dll")] public static extern bool IsIconic(IntPtr h);
[DllImport("user32.dll")] public static extern int GetWindowThreadProcessId(IntPtr h, out int pid);
[DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr h, out RECT r);
[DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
[DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint flags);
[DllImport("user32.dll")] public static extern IntPtr GetDC(IntPtr h);
[DllImport("user32.dll")] public static extern int ReleaseDC(IntPtr h, IntPtr dc);
[DllImport("gdi32.dll")] public static extern bool BitBlt(IntPtr dst, int x, int y, int w, int h, IntPtr src, int sx, int sy, uint rop);
public struct RECT { public int Left, Top, Right, Bottom; }
'@

$outPath = $env:GV_OUT
if ([string]::IsNullOrWhiteSpace($outPath)) { Write-Output "reason=no-env GV_OUT=missing"; exit 1 }
# Default title set covers both products we capture. GV_TITLE replaces the set instead of adding to it,
# so "no such window" can actually be produced: an explicit title that matches nothing must not fall back
# to the Minecraft pattern and quietly capture some other window.
$script:titleMatches = if ([string]::IsNullOrWhiteSpace($env:GV_TITLE)) { @("*Unimute*", "*Minecraft*") } else { @($env:GV_TITLE) }
function Test-Title([string]$title) {
  foreach ($pattern in $script:titleMatches) { if ($title -like $pattern) { return $true } }
  return $false
}

# 1) What exists right now. Every top-level window, visible or not, with its owner process.
$all = New-Object System.Collections.ArrayList
$cb = [W.U+EnumProc]{ param($h,$p)
  $sb = New-Object System.Text.StringBuilder 512
  [void][W.U]::GetWindowText($h, $sb, 512)
  $ownerId = 0
  [void][W.U]::GetWindowThreadProcessId($h, [ref]$ownerId)
  $proc = ""
  if ($ownerId -gt 0) { $proc = (Get-Process -Id $ownerId -ErrorAction SilentlyContinue).ProcessName }
  [void]$script:all.Add([pscustomobject]@{
    Handle = $h; Title = $sb.ToString(); Pid = $ownerId; Proc = $proc
    Visible = [W.U]::IsWindowVisible($h); Minimized = [W.U]::IsIconic($h)
  })
  return $true
}
[void][W.U]::EnumWindows($cb, [IntPtr]::Zero)
Write-Output ("seen total={0}" -f $all.Count)
if ($all.Count -eq 0) { Write-Output "reason=enum-empty"; exit 2 }
$titled = $all | Where-Object { $_.Title -ne "" }
# Titled windows first: an empty title is a helper window, and burying the real ones under 20 of those
# is exactly how "I saw nothing" becomes the reported conclusion.
$ordered = @($titled) + @($all | Where-Object { $_.Title -eq "" })
Write-Output ("seen titled={0} shown={1}" -f $titled.Count, [math]::Min(20, $all.Count))
$index = 0
foreach ($w in $ordered) {
  if ($index -ge 20) { break }
  $index++
  Write-Output ("seen[{0}] hwnd=0x{1:X} pid={2} proc={3} visible={4} minimized={5} title={6}" -f
    $index, $w.Handle.ToInt64(), $w.Pid, $w.Proc, $w.Visible, $w.Minimized, $w.Title)
}

# 2) The predicate, spelled out, then the window it picked.
Write-Output ("match rule=visible AND title like one of [{0}]" -f (($script:titleMatches | ForEach-Object { "'" + $_ + "'" }) -join ", "))
$matched = $all | Where-Object { $_.Visible -and (Test-Title $_.Title) } | Select-Object -First 1
if ($null -eq $matched) {
  $java = Get-Process -Name java -ErrorAction SilentlyContinue
  if ($null -eq $java) {
    Write-Output "match=none reason=no-java-process"
  } else {
    $pids = ($java | ForEach-Object { $_.Id }) -join ","
    Write-Output ("match=none reason=no-window-matched javaPids={0}" -f $pids)
  }
  exit 2
}
$target = $matched.Handle
Write-Output ("match hwnd=0x{0:X} pid={1} proc={2} minimized={3} title={4}" -f
  $target.ToInt64(), $matched.Pid, $matched.Proc, $matched.Minimized, $matched.Title)
if ($matched.Minimized) { Write-Output "reason=window-is-minimized"; exit 7 }

# 3) What block did I read.
$clientRect = New-Object W.U+RECT
[void][W.U]::GetClientRect($target, [ref]$clientRect)
$windowRect = New-Object W.U+RECT
[void][W.U]::GetWindowRect($target, [ref]$windowRect)
$cw = $clientRect.Right - $clientRect.Left; $ch = $clientRect.Bottom - $clientRect.Top
$ww = $windowRect.Right - $windowRect.Left; $wh = $windowRect.Bottom - $windowRect.Top
if ($cw -le 0 -or $ch -le 0 -or $ww -le 0 -or $wh -le 0) { Write-Output "reason=client-empty"; exit 4 }

function Get-Darkness([System.Drawing.Bitmap]$image) {
  $dark = 0; $total = 0
  for ($y = 0; $y -lt $image.Height; $y += 7) { for ($x = 0; $x -lt $image.Width; $x += 7) {
    $c = $image.GetPixel($x, $y); $total++
    if (($c.R + $c.G + $c.B) -lt 24) { $dark++ }
  } }
  if ($total -gt 0 -and ($dark / $total) -gt 0.5) { return "black" }
  return "content"
}

$mode = "printwindow"
$full = New-Object System.Drawing.Bitmap $ww, $wh
$gfx = [System.Drawing.Graphics]::FromImage($full)
$hdc = $gfx.GetHdc()
$ok = [W.U]::PrintWindow($target, $hdc, 2)
$gfx.ReleaseHdc($hdc); $gfx.Dispose()
$offsetX = $clientRect.Left - $windowRect.Left
$offsetY = $clientRect.Top - $windowRect.Top
$bmp = New-Object System.Drawing.Bitmap $cw, $ch
$cropGfx = [System.Drawing.Graphics]::FromImage($bmp)
$cropGfx.DrawImage($full, (New-Object System.Drawing.Rectangle 0,0,$cw,$ch),
  (New-Object System.Drawing.Rectangle $offsetX,$offsetY,$cw,$ch), [System.Drawing.GraphicsUnit]::Pixel)
$cropGfx.Dispose(); $full.Dispose()

if ((Get-Darkness $bmp) -eq "black") {
  $bmp.Dispose()
  $mode = "bitblt"
  $bmp = New-Object System.Drawing.Bitmap $cw, $ch
  $dstGfx = [System.Drawing.Graphics]::FromImage($bmp)
  $dstDc = $dstGfx.GetHdc()
  $srcDc = [W.U]::GetDC($target)
  $ok = [W.U]::BitBlt($dstDc, 0, 0, $cw, $ch, $srcDc, 0, 0, 0x00CC0020)
  [void][W.U]::ReleaseDC($target, $srcDc)
  $dstGfx.ReleaseHdc($dstDc); $dstGfx.Dispose()
}
$bmp.Save($outPath, [System.Drawing.Imaging.ImageFormat]::Png)

$counts = @{}
for ($y = 0; $y -lt $ch; $y += 5) { for ($x = 0; $x -lt $cw; $x += 5) {
  $key = $bmp.GetPixel($x, $y).ToArgb()
  if ($counts.ContainsKey($key)) { $counts[$key] = $counts[$key] + 1 } else { $counts[$key] = 1 }
} }
$bg = ($counts.GetEnumerator() | Sort-Object -Property Value -Descending | Select-Object -First 1).Key
$bgColor = [System.Drawing.Color]::FromArgb($bg)
$clipped = $false
for ($y = 0; $y -lt $ch -and -not $clipped; $y++) {
  for ($x = [math]::Max(0, $cw - 8); $x -lt $cw; $x++) {
    $c = $bmp.GetPixel($x, $y)
    if ([math]::Abs($c.R - $bgColor.R) -gt 12 -or [math]::Abs($c.G - $bgColor.G) -gt 12 -or [math]::Abs($c.B - $bgColor.B) -gt 12) { $clipped = $true; break }
  }
}
for ($x = 0; $x -lt $cw -and -not $clipped; $x++) {
  for ($y = [math]::Max(0, $ch - 8); $y -lt $ch; $y++) {
    $c = $bmp.GetPixel($x, $y)
    if ([math]::Abs($c.R - $bgColor.R) -gt 12 -or [math]::Abs($c.G - $bgColor.G) -gt 12 -or [math]::Abs($c.B - $bgColor.B) -gt 12) { $clipped = $true; break }
  }
}
$colors = New-Object 'System.Collections.Generic.HashSet[int]'
$sum = 0.0; $sum2 = 0.0; $n = 0
for ($y = 0; $y -lt $ch; $y += 9) { for ($x = 0; $x -lt $cw; $x += 9) {
  $c = $bmp.GetPixel($x, $y); $v = ($c.R + $c.G + $c.B) / 3.0
  $sum += $v; $sum2 += $v * $v; $n++; [void]$colors.Add($c.ToArgb())
} }
$bmp.Dispose()
$mean = $sum / $n; $sd = [math]::Sqrt([math]::Max(0, ($sum2 / $n) - ($mean * $mean)))
Write-Output ("window={0}x{1} client={2}x{3} image={2}x{3} mode={4} bg=#{5:X2}{6:X2}{7:X2} clipped={8} printwindow={9} mean={10:N1} sd={11:N1} uniqueColors={12}" -f `
  $ww, $wh, $cw, $ch, $mode, $bgColor.R, $bgColor.G, $bgColor.B, $clipped, $ok, $mean, $sd, $colors.Count)
if ($ok -and -not $clipped -and $colors.Count -gt 50) { exit 0 } else { exit 5 }
