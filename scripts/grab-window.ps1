# Capture the target window's own pixels, and prove whether the capture is trustworthy.
#
# Two capture paths, because neither alone is enough on Windows:
#   1. PrintWindow(PW_RENDERFULLCONTENT) - works for most windows, prints the frame too;
#   2. BitBlt from GetDC(hwnd) - a real screen read of the client area, used when path 1 returns
#      a mostly black bitmap (observed here: a Swing window whose composite came back black on the
#      left half with the content shoved to the right edge, which reads exactly like "text clipped").
#
# Printed numbers, so "the picture is narrower than the window" can never hide again:
#   window=<w>x<h>  GetWindowRect   client=<w>x<h>  GetClientRect   image=<w>x<h>  the PNG written
#   mode=printwindow|bitblt   bg=#rrggbb   clipped=true|false   mean sd uniqueColors
# `clipped` = non-background pixels inside the last 8 columns or rows of the image.
#
# ASCII-only on purpose: Windows PowerShell 5.1 decodes a BOM-less script with the ANSI code page,
# and a Chinese comment once swallowed the `Add-Type -AssemblyName System.Drawing` line.
Add-Type -AssemblyName System.Drawing
Add-Type -Namespace W -Name U -MemberDefinition @'
[DllImport("user32.dll")] public static extern bool EnumWindows(EnumProc cb, IntPtr p);
public delegate bool EnumProc(IntPtr h, IntPtr p);
[DllImport("user32.dll")] public static extern int GetWindowText(IntPtr h, System.Text.StringBuilder s, int n);
[DllImport("user32.dll")] public static extern bool IsWindowVisible(IntPtr h);
[DllImport("user32.dll")] public static extern bool GetClientRect(IntPtr h, out RECT r);
[DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
[DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr hdc, uint flags);
[DllImport("user32.dll")] public static extern IntPtr GetDC(IntPtr h);
[DllImport("user32.dll")] public static extern int ReleaseDC(IntPtr h, IntPtr dc);
[DllImport("gdi32.dll")] public static extern bool BitBlt(IntPtr dst, int x, int y, int w, int h, IntPtr src, int sx, int sy, uint rop);
public struct RECT { public int Left, Top, Right, Bottom; }
'@
$outPath = $env:GV_OUT
if ([string]::IsNullOrWhiteSpace($outPath)) { Write-Output "GV_OUT=missing"; exit 1 }
$titleMatch = $env:GV_TITLE
if ([string]::IsNullOrWhiteSpace($titleMatch)) { $titleMatch = "*Unimute*" }
$target = [IntPtr]::Zero; $title = ""
$cb = [W.U+EnumProc]{ param($h,$p)
  $sb = New-Object System.Text.StringBuilder 512
  [void][W.U]::GetWindowText($h, $sb, 512)
  $t = $sb.ToString()
  if ($t -like $titleMatch -or $t -like "*Minecraft*") {
    if ([W.U]::IsWindowVisible($h)) { $script:target = $h; $script:title = $t; return $false }
  }
  return $true
}
[void][W.U]::EnumWindows($cb, [IntPtr]::Zero)
if ($target -eq [IntPtr]::Zero) { Write-Output "window=NOT_FOUND"; exit 2 }

$clientRect = New-Object W.U+RECT
[void][W.U]::GetClientRect($target, [ref]$clientRect)
$windowRect = New-Object W.U+RECT
[void][W.U]::GetWindowRect($target, [ref]$windowRect)
$cw = $clientRect.Right - $clientRect.Left; $ch = $clientRect.Bottom - $clientRect.Top
$ww = $windowRect.Right - $windowRect.Left; $wh = $windowRect.Bottom - $windowRect.Top
if ($cw -le 0 -or $ch -le 0 -or $ww -le 0 -or $wh -le 0) { Write-Output "client=EMPTY"; exit 4 }

function Get-Mode([System.Drawing.Bitmap]$image) {
  $dark = 0; $total = 0
  for ($y = 0; $y -lt $image.Height; $y += 7) { for ($x = 0; $x -lt $image.Width; $x += 7) {
    $c = $image.GetPixel($x, $y); $total++
    if (($c.R + $c.G + $c.B) -lt 24) { $dark++ }
  } }
  if ($total -gt 0 -and ($dark / $total) -gt 0.5) { return "black" }
  return "content"
}

# Path 1: print the whole window, then crop to the client area.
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
$src = New-Object System.Drawing.Rectangle $offsetX, $offsetY, $cw, $ch
$dst = New-Object System.Drawing.Rectangle 0, 0, $cw, $ch
$cropGfx.DrawImage($full, $dst, $src, [System.Drawing.GraphicsUnit]::Pixel)
$cropGfx.Dispose()
$full.Dispose()

if ((Get-Mode $bmp) -eq "black") {
  # Path 2: real screen read of the client area. Requires the window to be unoccluded (it is always-on-top).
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
$bgHex = ("#{0:X2}{1:X2}{2:X2}" -f $bgColor.R, $bgColor.G, $bgColor.B)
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
Write-Output ("title={0} window={1}x{2} client={3}x{4} image={3}x{4} mode={5} bg={6} clipped={7} printwindow={8} mean={9:N1} sd={10:N1} uniqueColors={11}" -f $title, $ww, $wh, $cw, $ch, $mode, $bgHex, $clipped, $ok, $mean, $sd, $colors.Count)
if ($ok -and -not $clipped -and $colors.Count -gt 50) { exit 0 } else { exit 5 }
