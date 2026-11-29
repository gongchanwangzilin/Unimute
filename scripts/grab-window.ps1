# Capture only the target window's own composited pixels: PrintWindow(PW_RENDERFULLCONTENT).
# Output path comes from the GV_OUT environment variable (avoids PowerShell parameter binding surprises).
# Window pixels only = no other window on the user's desktop ends up in a deliverable.
#
# ASCII-only on purpose: this file is read by Windows PowerShell 5.1, which decodes a BOM-less
# script with the ANSI code page. The previous revision carried Chinese comments and lost
# `Add-Type -AssemblyName System.Drawing` on that path, so every capture reported
# `window=... printwindow= mean=0.0 sd=0.0 uniqueColors=0` and saved nothing usable.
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
