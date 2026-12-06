# Export matching static layouts and raster fallbacks for launchers without previewLayout support.
# Previews use neutral placeholders, never real or invented financial amounts.
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing
$repoRoot = Split-Path $PSScriptRoot -Parent
$resources = Join-Path $repoRoot 'android/app/src/main/res'
$utf8 = [Text.UTF8Encoding]::new($false)
$widgets = @(
    @{ Name = 'today'; Title = '今日支出'; Main = '¥ —'; Detail = '今天的消费'; Width = 160; Height = 140 },
    @{ Name = 'budget'; Title = '本月预算剩余'; Main = '¥ —'; Detail = '预算进度'; Width = 160; Height = 144 },
    @{ Name = 'month'; Title = '月度收支'; Detail = '本月结余'; Width = 280; Height = 152 },
    @{ Name = 'upcoming'; Title = '近期扣费'; Detail = '预计扣费，以实际账单为准'; Width = 250; Height = 205 },
    @{ Name = 'recent'; Title = '最近消费'; Width = 250; Height = 220 }
)
[IO.Directory]::CreateDirectory((Join-Path $resources 'drawable-nodpi')) | Out-Null
foreach ($widget in $widgets) {
    $mainSize = 28
    $bodyMarkup = @"
    <TextView android:layout_width="match_parent" android:layout_height="wrap_content"
      android:text="$($widget.Main)" android:textSize="$($mainSize)sp" android:fontFamily="sans-serif-medium"
      android:textColor="#262626" android:includeFontPadding="false" />
    <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:layout_marginTop="8dp"
      android:text="$($widget.Detail)" android:textSize="12sp" android:textColor="#595959" />
"@
    if ($widget.Name -eq 'month') {
        $bodyMarkup = @'
    <LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content">
      <LinearLayout android:layout_width="0dp" android:layout_weight="1" android:layout_height="wrap_content" android:orientation="vertical">
        <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:text="支出" android:textSize="12sp" android:textColor="#595959" />
        <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:text="¥ —" android:textSize="24sp" android:textStyle="bold" android:textColor="#262626" />
      </LinearLayout>
      <LinearLayout android:layout_width="0dp" android:layout_weight="1" android:layout_height="wrap_content" android:orientation="vertical">
        <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:text="收入" android:textSize="12sp" android:textColor="#595959" />
        <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:text="¥ —" android:textSize="24sp" android:textStyle="bold" android:textColor="#262626" />
      </LinearLayout>
    </LinearLayout>
    <ImageView android:layout_width="match_parent" android:layout_height="1dp" android:layout_marginTop="8dp"
      android:src="#DFD1C7" android:scaleType="fitXY" android:importantForAccessibility="no" />
    <LinearLayout android:layout_width="match_parent" android:layout_height="wrap_content" android:layout_marginTop="8dp">
      <TextView android:layout_width="0dp" android:layout_weight="1" android:layout_height="wrap_content" android:text="本月结余" android:textSize="12sp" android:textColor="#595959" />
      <TextView android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="¥ —" android:textSize="15sp" android:textStyle="bold" android:textColor="#A6532D" />
    </LinearLayout>
'@
    }
    if ($widget.Name -in @('recent', 'upcoming')) {
        $rowTitle = if ($widget.Name -eq 'recent') { '消费分类' } else { '预计扣费' }
        $rowCount = if ($widget.Name -eq 'recent') { 3 } else { 2 }
        $bodyMarkup = ''
        for ($row = 0; $row -lt $rowCount; $row++) {
            $bodyMarkup += @"
    <LinearLayout android:layout_width="match_parent" android:layout_height="51dp" android:gravity="center_vertical">
      <LinearLayout android:layout_width="0dp" android:layout_height="wrap_content" android:layout_weight="1" android:orientation="vertical">
        <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:text="$rowTitle" android:textSize="14sp" android:textColor="#262626" />
        <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:text="日期" android:textSize="12sp" android:textColor="#595959" />
      </LinearLayout>
      <TextView android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="¥ —" android:textSize="16sp" android:textStyle="bold" android:textColor="#262626" />
    </LinearLayout>
"@
            if ($row -lt $rowCount - 1) {
                $bodyMarkup += @'
    <ImageView android:layout_width="match_parent" android:layout_height="1dp"
      android:src="#DFD1C7" android:scaleType="fitXY" android:importantForAccessibility="no" />
'@
            }
        }
        if ($widget.Name -eq 'upcoming') {
            $bodyMarkup += @"
    <TextView android:layout_width="match_parent" android:layout_height="wrap_content"
      android:layout_marginTop="4dp" android:text="$($widget.Detail)" android:textSize="11sp" android:textColor="#595959" />
"@
        }
    }
    if ($widget.Name -eq 'budget') {
        $bodyMarkup = $bodyMarkup.Replace('    <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:layout_marginTop="8dp"', @'
    <ProgressBar style="?android:attr/progressBarStyleHorizontal" android:layout_width="match_parent" android:layout_height="6dp"
      android:layout_marginTop="6dp" android:indeterminate="false" android:progress="0" android:progressBackgroundTint="#DFD1C7" />
    <TextView android:layout_width="match_parent" android:layout_height="wrap_content" android:layout_marginTop="8dp"
'@)
    }
    $headerDetail = if ($widget.Name -eq 'upcoming') {
        '    <TextView android:layout_width="wrap_content" android:layout_height="wrap_content" android:text="未来 7 天" android:textSize="12sp" android:textColor="#595959" />'
    } else { '' }
    $layout = @"
<?xml version="1.0" encoding="utf-8"?>
<!-- Generated by scripts/export-widget-previews.ps1. -->
<LinearLayout xmlns:android="http://schemas.android.com/apk/res/android"
  android:layout_width="match_parent" android:layout_height="match_parent" android:paddingHorizontal="16dp" android:paddingVertical="14dp"
  android:orientation="vertical" android:background="@drawable/widget_surface" android:backgroundTint="#F8F2EE">
  <LinearLayout android:layout_width="match_parent" android:layout_height="26dp" android:gravity="center_vertical" android:layout_marginBottom="8dp">
    <FrameLayout android:layout_width="26dp" android:layout_height="26dp" android:layout_marginEnd="8dp"
      android:background="@drawable/widget_icon_surface" android:backgroundTint="#F3E7DF" android:importantForAccessibility="noHideDescendants">
      <ImageView android:layout_width="18dp" android:layout_height="18dp" android:layout_gravity="center"
        android:src="@drawable/widget_icon_$($widget.Name)" android:tint="#A6532D" />
    </FrameLayout>
    <TextView android:layout_width="0dp" android:layout_weight="1" android:layout_height="wrap_content"
      android:text="$($widget.Title)" android:textSize="13sp" android:textStyle="bold"
      android:textColor="#262626" android:includeFontPadding="false" />
$headerDetail
  </LinearLayout>
  <LinearLayout android:layout_width="match_parent" android:layout_height="0dp" android:layout_weight="1"
    android:orientation="vertical" android:gravity="center_vertical">
$bodyMarkup
  </LinearLayout>
</LinearLayout>
"@
    [IO.File]::WriteAllText((Join-Path $resources "layout/widget_preview_$($widget.Name).xml"), $layout + "`n", $utf8)
    # Render at 3x so launcher scaling keeps text and corners crisp.
    $bitmap = [Drawing.Bitmap]::new($widget.Width * 3, $widget.Height * 3)
    $graphics = [Drawing.Graphics]::FromImage($bitmap)
    $graphics.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
    $graphics.TextRenderingHint = [Drawing.Text.TextRenderingHint]::AntiAliasGridFit
    $graphics.Clear([Drawing.Color]::Transparent)
    $graphics.ScaleTransform(3, 3)
    $path = [Drawing.Drawing2D.GraphicsPath]::new()
    $cornerSource = Get-Content (Join-Path $resources 'values/widgets.xml') -Raw
    $radius = [int]([regex]::Match($cornerSource, 'name="widget_corner">(\d+)dp').Groups[1].Value)
    $diameter = $radius * 2
    $path.AddArc(0, 0, $diameter, $diameter, 180, 90)
    $path.AddArc($widget.Width - $diameter, 0, $diameter, $diameter, 270, 90)
    $path.AddArc($widget.Width - $diameter, $widget.Height - $diameter, $diameter, $diameter, 0, 90)
    $path.AddArc(0, $widget.Height - $diameter, $diameter, $diameter, 90, 90)
    $path.CloseFigure()
    $surface = [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#F8F2EE'))
    $badge = [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#F3E7DF'))
    $ink = [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#262626'))
    $muted = [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#595959'))
    $accent = [Drawing.SolidBrush]::new([Drawing.ColorTranslator]::FromHtml('#A6532D'))
    $line = [Drawing.Pen]::new([Drawing.ColorTranslator]::FromHtml('#DFD1C7'), 1)
    $icon = [Drawing.Pen]::new($accent.Color, 1.4)
    $graphics.FillPath($surface, $path)
    $graphics.FillEllipse($badge, 16, 14, 26, 26)
    switch ($widget.Name) {
        'today' { $graphics.DrawRectangle($icon, 22, 23, 14, 9); $graphics.DrawLine($icon, 31, 27, 36, 27) }
        'budget' { $graphics.DrawArc($icon, 22, 20, 14, 14, 142, 256); $graphics.DrawLine($icon, 29, 28, 33, 24) }
        'month' { $graphics.DrawLine($icon, 24, 30, 24, 26); $graphics.DrawLine($icon, 29, 30, 29, 22); $graphics.DrawLine($icon, 34, 30, 34, 25) }
        'upcoming' { $graphics.DrawEllipse($icon, 22, 20, 14, 14); $graphics.DrawLine($icon, 29, 23, 29, 27); $graphics.DrawLine($icon, 29, 27, 32, 29) }
        'recent' { $graphics.DrawRectangle($icon, 23, 20, 12, 14); $graphics.DrawLine($icon, 26, 25, 32, 25); $graphics.DrawLine($icon, 26, 29, 32, 29) }
    }
    function Draw-Label([string]$label, [single]$size, [single]$x, [single]$y, [bool]$bold = $false, [Drawing.Brush]$brush = $ink) {
        $style = if ($bold) { [Drawing.FontStyle]::Bold } else { [Drawing.FontStyle]::Regular }
        $font = [Drawing.Font]::new('Microsoft YaHei UI', $size, $style, [Drawing.GraphicsUnit]::Pixel)
        $graphics.DrawString($label, $font, $brush, $x, $y)
        $font.Dispose()
    }
    Draw-Label $widget.Title 13 48 18 $true
    $bodyY = 48 + ($widget.Height - 62 - 56) / 2
    if ($widget.Name -in @('recent', 'upcoming')) {
        $footerHeight = if ($widget.Name -eq 'upcoming') { 20 } else { 0 }
        $rowsY = 48 + ($widget.Height - 62 - 52 * $rowCount - $footerHeight) / 2
        for ($row = 0; $row -lt $rowCount; $row++) {
            $y = $rowsY + $row * 52
            Draw-Label $rowTitle 14 16 ($y + 4)
            Draw-Label '日期' 12 16 ($y + 25) $false $muted
            Draw-Label '¥ —' 16 ($widget.Width - 54) ($y + 13) $true
            if ($row -lt $rowCount - 1) { $graphics.DrawLine($line, 16, ($y + 51), ($widget.Width - 16), ($y + 51)) }
        }
        if ($widget.Name -eq 'upcoming') {
            Draw-Label '未来 7 天' 12 ($widget.Width - 70) 19 $false $muted
            Draw-Label $widget.Detail 11 16 ($rowsY + 52 * $rowCount) $false $muted
        }
    } elseif ($widget.Name -eq 'month') {
        Draw-Label '支出' 12 16 55 $false $muted
        Draw-Label '收入' 12 ($widget.Width / 2) 55 $false $muted
        Draw-Label '¥ —' 24 16 73 $true
        Draw-Label '¥ —' 24 ($widget.Width / 2) 73 $true
        $graphics.DrawLine($line, 16, 108, ($widget.Width - 16), 108)
        Draw-Label '本月结余' 12 16 115 $false $muted
        Draw-Label '¥ —' 15 ($widget.Width - 54) 114 $true $accent
    } else {
        Draw-Label $widget.Main $mainSize 16 $bodyY $true
        if ($widget.Name -eq 'budget') {
            $pen = [Drawing.Pen]::new($line.Color, 6)
            $graphics.DrawLine($pen, 16, $bodyY + 40, $widget.Width - 16, $bodyY + 40)
            $pen.Dispose()
            Draw-Label $widget.Detail 12 16 ($bodyY + 49) $false $muted
        } else {
            Draw-Label $widget.Detail 12 16 ($bodyY + 38) $false $muted
        }
    }
    $bitmap.Save((Join-Path $resources "drawable-nodpi/widget_preview_$($widget.Name).png"), [Drawing.Imaging.ImageFormat]::Png)
    $path.Dispose()
    $icon.Dispose()
    $line.Dispose()
    $accent.Dispose()
    $muted.Dispose()
    $ink.Dispose()
    $badge.Dispose()
    $surface.Dispose()
    $graphics.Dispose()
    $bitmap.Dispose()
}
