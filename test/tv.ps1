# TV mode on a hidden desktop, with a page of its own instead of the real services. About a minute and a half.
# -Pictures keeps pictures of the TV in test\shots.
param([string]$Exe = "$PSScriptRoot\..\pc\target\debug\RedDeck.exe", [switch]$Pictures)
$ErrorActionPreference = 'Stop'; . "$PSScriptRoot\hidden.ps1"
$root = Split-Path $PSScriptRoot; $jdk = (Get-ChildItem "$root\.tools\jdk" -Directory | Select-Object -First 1).FullName; $lib = "$root\.tools\dl\json-test.jar"
$tmp = Join-Path $env:TEMP "red-deck-tv-$PID"; New-Item -ItemType Directory "$tmp\films" | Out-Null
if ($Pictures) { New-Item -ItemType Directory "$tmp\shots" | Out-Null }
# four minutes of silence, as a film
$n = 32000000; $h = New-Object IO.MemoryStream; $w = New-Object IO.BinaryWriter $h
$w.Write([Text.Encoding]::ASCII.GetBytes('RIFF')); $w.Write([int](36 + $n)); $w.Write([Text.Encoding]::ASCII.GetBytes('WAVEfmt ')); $w.Write(16); $w.Write([int16]1); $w.Write([int16]1)
$w.Write(8000); $w.Write(8000); $w.Write([int16]1); $w.Write([int16]8); $w.Write([Text.Encoding]::ASCII.GetBytes('data')); $w.Write([int]$n)
$s = [IO.File]::Create("$tmp\films\Test.Film.2020.1080p.mkv"); $h.WriteTo($s); $q = New-Object byte[] 1000000; for ($i = 0; $i -lt 1000000; $i++) { $q[$i] = 128 }; for ($i = 0; $i -lt 32; $i++) { $s.Write($q, 0, 1000000) }; $s.Close()
# a second one of the same set
New-Item -ItemType HardLink -Path "$tmp\films\Test.Film.2.2021.1080p.mkv" -Target "$tmp\films\Test.Film.2020.1080p.mkv" | Out-Null
# their picture
Add-Type -AssemblyName System.Drawing; $b = New-Object Drawing.Bitmap 1280, 720; $g = [Drawing.Graphics]::FromImage($b); $g.SmoothingMode = 'AntiAlias'
$g.FillRectangle((New-Object Drawing.Drawing2D.LinearGradientBrush (New-Object Drawing.Point 0, 0), (New-Object Drawing.Point 0, 720), ([Drawing.Color]'SteelBlue'), ([Drawing.Color]'Coral')), 0, 0, 1280, 720)
$g.FillEllipse([Drawing.Brushes]::Moccasin, 850, 120, 200, 200); $g.FillEllipse([Drawing.Brushes]::Indigo, 500, 480, 1100, 500); $g.FillEllipse([Drawing.Brushes]::MidnightBlue, -300, 560, 1200, 500)
$g.Dispose(); $b.Save("$tmp\films\poster.jpg", [Drawing.Imaging.ImageFormat]::Jpeg); $b.Dispose()
"extraintf=http`nhttp-host=127.0.0.1`nhttp-port=48818`nhttp-password=test-only`n" | Out-File -Encoding ascii "$tmp\vlcrc"
$page = ([Uri]"$PSScriptRoot\service.html").AbsoluteUri; $mine = @(); $deck = 0
try {
    & "$jdk\bin\javac.exe" -nowarn -d $tmp -cp $lib "$root\phone\src\com\rsevora\reddeck\Link.java" "$PSScriptRoot\com\rsevora\reddeck\TestPhone.java" "$PSScriptRoot\com\rsevora\reddeck\TestTv.java"
    if ($LASTEXITCODE) { throw 'the test phone does not compile' }
    $mine += [Hidden]::Start("`"$env:ProgramFiles\VideoLAN\VLC\vlc.exe`" -I dummy --dummy-quiet --no-one-instance --ignore-config --extraintf http --http-host 127.0.0.1 --http-port 48818 --http-password test-only --aout directsound")
    $deck = [Hidden]::Start("`"$Exe`" --port 48841 --dir `"$tmp\data`" --vlcrc `"$tmp\vlcrc`" --films `"$tmp\films`" --only none.exe --hand `"$tmp\hand.txt`" --pair-file `"$tmp\qr.txt`" --tv-site $page --tv-log `"$tmp\tv.txt`" --tv-shot `"$tmp\shot.png`""); $mine += $deck
    for ($i = 0; $i -lt 50 -and -not (Test-Path "$tmp\qr.txt"); $i++) { Start-Sleep -Milliseconds 200 }; Start-Sleep 1
    & "$jdk\bin\java.exe" -Xmx64m "-Djdk.tls.client.protocols=TLSv1.2" -cp "$tmp;$lib" com.rsevora.reddeck.TestTv $tmp
    for ($i = 0; $i -lt 24 -and ($left = @(Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" | Where-Object { $_.CommandLine -like "*$tmp*" }).Count); $i++) { Start-Sleep -Milliseconds 500 }
    '{0} the browser is gone once TV mode is closed' -f $(if ($left) { 'WRONG' } else { 'ok   ' })
    $d = Get-Process -Id $deck; "PC program still running: {0}; {1:n1} MB; {2} threads" -f (-not $d.HasExited), ($d.PrivateMemorySize64 / 1MB), $d.Threads.Count
    if ($Pictures) { Copy-Item "$tmp\shots\*" "$PSScriptRoot\shots" }
} finally {
    if (Test-Path "$tmp\tv.txt") { Copy-Item "$tmp\tv.txt" "$PSScriptRoot\shots\tv.txt" -ErrorAction SilentlyContinue }
    foreach ($id in $mine) { Stop-Process -Id $id -Force -ErrorAction SilentlyContinue }
    Get-CimInstance Win32_Process -Filter "Name='msedgewebview2.exe'" | Where-Object { $_.CommandLine -like "*$tmp*" } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    for ($i = 0; $i -lt 10 -and (Test-Path $tmp); $i++) { Start-Sleep -Milliseconds 500; Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue }
}
