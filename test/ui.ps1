# Uses the app on a connected phone like a hand would: taps, drags, swipes, turning. It installs a copy of
# the app under another name (build it first: phone\build.ps1 -Preview) that talks to a test PC program with
# its own VLC and Edge on a hidden desktop. Everything is removed at the end.
# The test copy says itself what stands where (onphone\preview\Probe.java), so nothing waits longer than it has to.
# -Only runs parts of it. -Pictures also keeps pictures of the screens in test\shots, which takes longer.
param([switch]$Pictures, [string]$Exe = "$PSScriptRoot\..\pc\target\debug\RedDeck.exe", [switch]$NoTabs, [ValidateSet('drag', 'taps', 'panels', 'swipe', 'apps', 'tiles', 'remote', 'films', 'turn', 'air', 'rest', 'tv', 'lost')][string[]]$Only = @('drag', 'taps', 'panels', 'swipe', 'apps', 'tiles', 'remote', 'films', 'turn', 'air', 'rest', 'tv', 'lost'))
$ErrorActionPreference = 'Stop'; . "$PSScriptRoot\hidden.ps1"
$root = Split-Path $PSScriptRoot; $adb = "$root\.tools\sdk\platform-tools\adb.exe"; $app = 'com.rsevora.reddeck.preview'
$tmp = Join-Path $env:TEMP "red-deck-ui-$PID"; New-Item -ItemType Directory "$tmp\films\Other", "$tmp\films\Test", "$tmp\pins" -Force | Out-Null
$Shots = if ($Pictures) { "$PSScriptRoot\shots" } else { $tmp }; New-Item -ItemType Directory $Shots -Force | Out-Null
$edge = @("${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
$mine = @(); $deck = 0; $bad = 0; $watch = [Diagnostics.Stopwatch]::StartNew()
$auth = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes(':test-only')) }

# The tool reports progress as errors; what matters is checked by its effect.
function Adb { $ErrorActionPreference = "SilentlyContinue"; & $adb @args 2>$null }
function Check($what, $ok) { if (-not $ok) { $script:bad++ }; '{0} {1}' -f $(if ($ok) { 'ok   ' } else { 'WRONG' }), $what }
function Vlc { Invoke-RestMethod -Headers $auth -Uri 'http://127.0.0.1:48815/requests/status.json' -TimeoutSec 3 }
function Until($ms, $test) { $t = [Diagnostics.Stopwatch]::StartNew(); while ($t.ElapsedMilliseconds -lt $ms) { if (& $test) { return $true }; Start-Sleep -Milliseconds 60 }; $false }
function Hold { if ((Vlc).state -eq 'playing') { [void](Invoke-RestMethod -Headers $auth -Uri 'http://127.0.0.1:48815/requests/status.json?command=pl_pause'); [void](Until 2500 { (Vlc).state -eq 'paused' }); Start-Sleep -Milliseconds 300 } }
# What the test copy shows: its size, then each part with its place. Nothing while its window is not the one in front.
function Screen {
    $c = New-Object Net.Sockets.TcpClient
    try { $c.Connect('127.0.0.1', 48816); $c.ReceiveTimeout = 4000; $lines = (New-Object IO.StreamReader($c.GetStream(), [Text.Encoding]::UTF8)).ReadToEnd().Split("`n") } catch { return $null } finally { $c.Dispose() }
    if ($lines[0] -notlike 'front*') { return $null }
    $size = $lines[0].Split("`t"); $script:lies = [int]$size[1] -gt [int]$size[2]; $lines
}
function Pinch($x, $y, $from, $to) {
    if (-not (InFront)) { throw 'the test app is not in front' }
    $c = New-Object Net.Sockets.TcpClient
    try { $c.Connect('127.0.0.1', 48817); $c.ReceiveTimeout = 8000; $s = $c.GetStream(); $b = [Text.Encoding]::ASCII.GetBytes("$x $y $from $to`n"); $s.Write($b, 0, $b.Length); (New-Object IO.StreamReader($s)).ReadToEnd() -eq 'done' } catch { $false } finally { $c.Dispose() }
}
# After how many milliseconds without a touch the phone goes dark; from the next touch on.
function Rests($ms) { Ask "rest $ms" }
# Presses a button of the lock screen's card, the way the system does.
function Press($what) { Ask "card $what" }
function Ask($s1) { $c = New-Object Net.Sockets.TcpClient; try { $c.Connect('127.0.0.1', 48817); $c.ReceiveTimeout = 4000; $s = $c.GetStream(); $b = [Text.Encoding]::ASCII.GetBytes("$s1`n"); $s.Write($b, 0, $b.Length); [void](New-Object IO.StreamReader($s)).ReadToEnd() } finally { $c.Dispose() } }
function InFront { $null -ne (Screen) }
function Shell { if (-not (Until 1500 { InFront })) { throw 'the test app is not in front; stopped so nothing else is touched' }; Adb shell @args | Out-Null }
function Shot($name) { if ($Pictures -and (InFront)) { Start-Sleep -Milliseconds 400; Adb shell screencap -p /data/local/tmp/rd-ui.png; Adb pull /data/local/tmp/rd-ui.png "$Shots\$name.png" | Out-Null } }
# The middle and size of the part with this name or text, as it is now.
function Find($name) {
    foreach ($l in @(Screen | Select-Object -Skip 1)) {
        $p = $l.Split("`t"); if ($p.Count -lt 6 -or -not ($p[4] -like $name -or $p[5] -like $name)) { continue }
        $b = [int[]]$p[0..3]
        return [pscustomobject]@{ L = $b[0]; T = $b[1]; R = $b[2]; B = $b[3]; X = [int](($b[0] + $b[2]) / 2); Y = [int](($b[1] + $b[3]) / 2); W = $b[2] - $b[0]; Text = $p[5]; Name = $p[4] }
    }
}
# The same, waiting until it is there and no longer moves.
function See($name, $ms = 4000) {
    $t = [Diagnostics.Stopwatch]::StartNew(); $was = ''
    while ($t.ElapsedMilliseconds -lt $ms) { $f = Find $name; $is = if ($f) { "$($f.L) $($f.T) $($f.R) $($f.B)" } else { '' }; if ($is -and $is -eq $was) { return $f }; $was = $is; Start-Sleep -Milliseconds 50 }
}
# The button with this name in the same line as the part with that one.
function Beside($name, $button) {
    $f = See $name; if (-not $f) { return $false }
    foreach ($l in @(Screen | Select-Object -Skip 1)) { $p = $l.Split("`t"); if ($p.Count -ge 6 -and $p[4] -eq $button -and [int]$p[1] -le $f.Y -and [int]$p[3] -ge $f.Y) { Shell input tap ([int](([int]$p[0] + [int]$p[2]) / 2)) $f.Y; return $true } }
    $false
}
function Gone($name, $ms = 4000) { Until $ms { (InFront) -and -not (Find $name) } }
function Tap($name, $ms = 4000) { $f = See $name $ms; if (-not $f) { return $false }; Shell input tap $f.X $f.Y; $true }
# Which windows forbid pictures of them: the app's own, the keyboard, or another.
function Secret { $w = ''; $all = foreach ($l in (Adb shell dumpsys window windows)) { if ($l -match '^\s*Window #\d+ Window\{\S+ \S+ (.+)\}:') { $w = $Matches[1] } elseif ($l -match '^\s*fl=.*\bSECURE\b') { $w } }; (@($all | ForEach-Object { if ($_ -like "$app*") { 'app' } elseif ($_ -eq 'InputMethod') { 'keyboard' } }) | Select-Object -Unique) -join ', ' }
# From here on keys and taps reach what is chosen on the phone. It has to be the film of this test, never what the user plays.
function Ours { if (-not (Until 6000 { (Find 'Test Film') -or (Find 'Other Film') })) { throw 'something else is chosen on the phone; stopped so that the players of the user are left alone' } }
function Drag($x1, $y1, $x2, $y2, $ms) { Shell input swipe ([int]$x1) ([int]$y1) ([int]$x2) ([int]$y2) $ms }
function Turn($sideways) { Adb shell settings put system user_rotation ([int]$sideways); if (-not (Until 5000 { (InFront) -and $script:lies -eq [bool]$sideways })) { throw 'the phone does not turn' }
    # The phone takes no touch until its turning picture is done.
    $script:was = ''; $script:same = 0; [void](Until 4000 { $is = (Screen) -join '|'; if ($is -and $is -eq $script:was) { $script:same++ } else { $script:same = 0 }; $script:was = $is; Start-Sleep -Milliseconds 100; $script:same -ge 5 }) }

if ((Adb shell dumpsys window) -match 'mDreamingLockscreen=true') { throw 'the phone is locked: unlock it first' }
$auto = (Adb shell settings get system accelerometer_rotation).Trim(); $turn = (Adb shell settings get system user_rotation).Trim()
try {
    # Installing takes a while, so it goes on beside the rest.
    $install = Start-Process -PassThru -WindowStyle Hidden $adb -ArgumentList "install -r `"$root\phone\out\preview\RedDeck.apk`""; [void]$install.Handle
    # --- the PC side
    $h = New-Object byte[] 44; [Text.Encoding]::ASCII.GetBytes('RIFF').CopyTo($h, 0); [BitConverter]::GetBytes([int]32000036).CopyTo($h, 4); [Text.Encoding]::ASCII.GetBytes('WAVEfmt ').CopyTo($h, 8)
    [BitConverter]::GetBytes([int]16).CopyTo($h, 16); $h[20] = 1; $h[22] = 1; [BitConverter]::GetBytes([int]8000).CopyTo($h, 24); [BitConverter]::GetBytes([int]8000).CopyTo($h, 28); $h[32] = 1; $h[34] = 8
    [Text.Encoding]::ASCII.GetBytes('data').CopyTo($h, 36); [BitConverter]::GetBytes([int]32000000).CopyTo($h, 40); $q = New-Object byte[] 1000000; for ($i = 0; $i -lt 1000000; $i++) { $q[$i] = 128 }
    foreach ($f in "$tmp\films\Test\Test.Film.2020.1080p.mkv", "$tmp\films\Other\Other.Film.2021.2160p.mkv") { $s = [IO.File]::Open($f, 'Create'); $s.Write($h, 0, 44); for ($i = 0; $i -lt 32; $i++) { $s.Write($q, 0, 1000000) }; $s.Close() }
    "1`n00:00:01,000 --> 01:00:00,000`nHello`n" | Out-File -Encoding ascii "$tmp\films\Test\Test.Film.2020.1080p.srt"
    # Pictures painted here: a wide one for a film and a square one for a song.
    Add-Type -AssemblyName System.Drawing
    foreach ($a in @("$tmp\films\Other\poster.jpg", 1280, 720, 'SteelBlue', 'MidnightBlue'), @("$tmp\films\Test\poster.jpg", 1280, 720, 'SeaGreen', 'DarkSlateGray'), @("$tmp\cover.jpg", 640, 640, 'Orange', 'DeepPink')) {
        $b = New-Object Drawing.Bitmap $a[1], $a[2]; $g = [Drawing.Graphics]::FromImage($b); $g.SmoothingMode = 'AntiAlias'
        $g.FillRectangle((New-Object Drawing.Drawing2D.LinearGradientBrush (New-Object Drawing.Point 0, 0), (New-Object Drawing.Point 0, $a[2]), ([Drawing.Color]$a[3]), ([Drawing.Color]$a[4])), 0, 0, $a[1], $a[2])
        $g.FillEllipse([Drawing.Brushes]::Moccasin, [int]($a[1] * .52), [int]($a[2] * .15), [int]($a[2] * .4), [int]($a[2] * .4))
        for ($i = 0; $i -lt 90; $i++) { $g.DrawLine([Drawing.Pens]::Indigo, 0, [int]($a[2] * .7 + $i * 3), $a[1], [int]($a[2] * .6 + $i * 5)) }
        $g.Dispose(); $b.Save($a[0], [Drawing.Imaging.ImageFormat]::Jpeg); $b.Dispose()
    }
    # A download that is not finished: full size, nothing in it yet.
    $half = "$tmp\films\Half.Film.2022.1080p.mkv"; $s = [IO.File]::Open($half, 'Create'); $s.Write($h, 0, 44); $s.SetLength(40000000); $s.Close(); (Get-Item $half).LastWriteTime = (Get-Date).AddMinutes(-5)
    $n = 960000; $w = [IO.File]::Open("$tmp\silence.wav", 'Create'); [BitConverter]::GetBytes([int]($n + 36)).CopyTo($h, 4); [BitConverter]::GetBytes([int]$n).CopyTo($h, 40); $w.Write($h, 0, 44); $w.Write($q, 0, $n); $w.Close()
    # Test Film was left after 1000 seconds.
    "[RecentsMRL]`nlist=file:///$("$tmp\films\Test\Test.Film.2020.1080p.mkv".Replace('\', '/').Replace(' ', '%20'))`ntimes=1000000`n" | Out-File -Encoding ascii "$tmp\vlc-qt-interface.ini"
    "extraintf=http`nhttp-host=127.0.0.1`nhttp-port=48815`nhttp-password=test-only`n" | Out-File -Encoding ascii "$tmp\vlcrc"
    $l = (New-Object -ComObject WScript.Shell).CreateShortcut("$tmp\pins\Test pad.lnk"); $l.TargetPath = "$env:SystemRoot\System32\notepad.exe"; $l.Save()
    '<title>First page - Test site</title>one' | Out-File -Encoding ascii "$tmp\one.html"; '<title>Second page - Test site</title>two' | Out-File -Encoding ascii "$tmp\two.html"
    $film = [Hidden]::Start("`"$env:ProgramFiles\VideoLAN\VLC\vlc.exe`" -I dummy --dummy-quiet --no-one-instance --ignore-config --extraintf http --http-host 127.0.0.1 --http-port 48815 --http-password test-only --aout directsound --loop `"$tmp\films\Other\Other.Film.2021.2160p.mkv`"")
    $mine += $film; $mine += $song = (Start-Process -PassThru -WindowStyle Hidden powershell.exe -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSScriptRoot\player.ps1`"", "`"$tmp\silence.wav`"", '-Seconds', '240', '-Paused', '-Cover', "`"$tmp\cover.jpg`"").Id
    if (-not $NoTabs) { [void][Hidden]::Start("`"$edge`" --user-data-dir=`"$tmp\edge`" --no-first-run --no-default-browser-check --disable-extensions --disable-sync --disable-gpu --mute-audio `"$tmp\one.html`" `"$tmp\two.html`"") }
    New-Item -ItemType Directory "$tmp\data\shortcuts" | Out-Null; $wide = 'https://example.com/else?a=1&b=2'
    "Second | https://example.com/second | Second page`nElsewhere | $wide`nNotes | https://example.com/n`nMail | https://example.com/m`nMaps | https://example.com/p" | Out-File -Encoding utf8 "$tmp\data\shortcuts.txt"
    Add-Type -AssemblyName System.Drawing; $s = [IO.File]::Create("$tmp\data\shortcuts\Second.ico"); [Drawing.SystemIcons]::Shield.Save($s); $s.Close()
    $run = "`"$Exe`" --port 48811 --dir `"$tmp\data`" --vlcrc `"$tmp\vlcrc`" --films `"$tmp\films`" --pins `"$tmp\pins`" --only powershell.exe --opened `"$tmp\opened.txt`" --hand `"$tmp\hand.txt`" --tv-site $(([Uri]"$PSScriptRoot\service.html").AbsoluteUri) --tv-log `"$tmp\tv.txt`""
    $deck = [Hidden]::Start("$run --pair-file `"$tmp\qr.txt`"")
    [void](Until 10000 { Test-Path "$tmp\qr.txt" })
    # --- the phone side
    Adb reverse tcp:48812 tcp:48812 | Out-Null; Adb forward tcp:48816 localabstract:com.rsevora.reddeck.preview | Out-Null; Adb forward tcp:48817 localabstract:com.rsevora.reddeck.preview.pinch | Out-Null
    if (-not $install.WaitForExit(60000) -or $install.ExitCode) { throw 'the test copy cannot be installed' }
    Adb shell "pm grant $app android.permission.CAMERA; settings put system accelerometer_rotation 0; settings put system user_rotation 0"
    $qr = (Get-Content "$tmp\qr.txt" -Raw).Trim(); $slow = if ($Pictures) { '--ez slow true' }
    Adb shell "am start -W -n $app/com.rsevora.reddeck.MainActivity --es qr '$qr' $slow" | Out-Null

    Shot 'start'
    Check 'the start screen offers to scan' (Tap 'Scan the code' 8000)
    if ($Pictures) { Start-Sleep -Milliseconds 1500; Shot 'scan-looking'; Start-Sleep -Milliseconds 3300; Shot 'scan-seen' }
    Check 'scanning leads to the deck' ((See 'Apps and tabs' 15000) -ne $null)
    Check 'it opens with the shortcuts' ((See 'Elsewhere' 6000) -ne $null); [void](Tap 'Playing')
    # The film that plays is VLC's; choose it by its icon.
    # A message that comes in on the phone may cover it for a while.
    Hold; Check 'the film has its clean name' (Until 30000 { [void](Tap 'VLC' 6000); (See 'Other Film' 1500) -ne $null }); Shot 'playing'
    Ours
    $ready = $watch.Elapsed.TotalSeconds

    # --- dragging
    if ($Only -contains 'drag') {
    Ours
    function At($part) { $script:v = Vlc; Until 1500 { $script:v = Vlc; [math]::Abs($script:v.position - $part) -lt .03 } }
    $p = See 'Position'
    Drag ($p.L + $p.W * .1) $p.Y ($p.L + $p.W * .75) $p.Y 600; $ok = At .75; Check ("dragging the position to 75 % ({0:p0})" -f $v.position) $ok
    Drag ($p.L + 2) $p.Y ($p.L + $p.W * .4) ($p.Y - 500) 600; $ok = At .4; Check ("a drag from the edge that slips off the line still counts ({0:p0})" -f $v.position) ((InFront) -and $ok)
    Shell input motionevent DOWN ([int]($p.L + $p.W * .4)) $p.Y; Shell input motionevent MOVE ([int]($p.L + $p.W * .6)) $p.Y; Start-Sleep -Milliseconds 400; Shot 'dragging'
    $v = Vlc; Check ("nothing jumps before the finger is up ({0:p0})" -f $v.position) ($v.position -lt .45)
    Shell input motionevent UP ([int]($p.L + $p.W * .6)) $p.Y; $ok = At .6; Check ("it jumps when the finger is up ({0:p0})" -f $v.position) $ok
    $o = See 'Volume'; $was = (Vlc).volume; Drag ($o.L + $o.W * .3) $o.Y ($o.L + $o.W * .6) $o.Y 600; $ok = Until 1500 { $script:v = Vlc; [math]::Abs(($v.volume - $was) / 256 - .6 * $o.W / ($o.W - 120)) -lt .08 }; Shot 'loud'
    Check ("dragging the volume above 100 % ({0} to {1} of 256)" -f $was, $v.volume) $ok
    Start-Sleep -Milliseconds 300; $v = Vlc; Shell input tap ([int]($o.L + $o.W * .95)) $o.Y; Start-Sleep -Milliseconds 500; Check 'a touch alone does not change the volume' ((Vlc).volume -eq $v.volume)
    }
    # --- taps
    if ($Only -contains 'taps') {
    Ours
    $b = See 'Play'; Shell input tap $b.X $b.Y; Check 'play' (Until 2500 { (Vlc).state -eq 'playing' }); [void](See 'Pause'); Shell input tap $b.X $b.Y; Check 'pause' (Until 2500 { (Vlc).state -eq 'paused' }); [void](See 'Play')
    $a = (Vlc).time; Check 'forward 10 seconds' ((Tap 'Forward 10 seconds') -and (Until 2500 { [math]::Abs((Vlc).time - $a - 10) -le 1 }))
    Check 'back 10 seconds' ((Tap 'Back 10 seconds') -and (Until 2500 { [math]::Abs((Vlc).time - $a) -le 1 }))
    Shell input tap 540 540; Check 'a tap on the picture plays' (Until 2500 { (Vlc).state -eq 'playing' }); Hold
    }
    # --- a panel can be closed in every way one would try
    if ($Only -contains 'panels') {
    # The button on the screen has a name, the heading of the panel a text.
    function Panel { $f = See 'Audio' 1000; if ($f -and $f.Text) { $f } }
    foreach ($way in "a tap beside it", "dragging it down", "Back") {
        [void](Tap 'Audio track'); $script:x = $null; $there = Until 3000 { $script:x = Panel; $script:x -ne $null }; if ($way -eq "a tap beside it") { Shot "panel" }
        if ($there) { switch ($way) { "a tap beside it" { Shell input tap 540 400 } "dragging it down" { Drag 500 $script:x.Y 500 ($script:x.Y + 500) 300 } "Back" { Shell input keyevent KEYCODE_BACK } } }
        Check "a panel closes with $way" ($there -and (Until 3000 { (Find 'Audio track') -and -not (Find 'Audio') }))
    }
    Start-Sleep -Milliseconds 800 # the app takes a Back right after a drag for a slip of the hand
    Shell input keyevent KEYCODE_BACK; Check 'Back leads to the shortcuts' ((See 'Elsewhere') -ne $null); Shot 'back'
    Shell input keyevent KEYCODE_BACK; Start-Sleep -Milliseconds 1000; Check 'one Back there does not leave the app' (InFront); Start-Sleep -Milliseconds 1700; [void](Tap 'Playing'); [void](See 'Position')
    }
    # --- swiping the picture
    if ($Only -contains 'swipe') {
    Shell input motionevent DOWN 700 540; Shell input motionevent MOVE 560 545; Shell input motionevent MOVE 420 545; Shot 'swiping'; Shell input motionevent MOVE 690 545; Shell input motionevent UP 690 545
    Start-Sleep -Milliseconds 600; Check 'a swipe taken back changes nothing' (((See 'Other Film') -ne $null) -and (Vlc).state -eq 'paused')
    Drag 850 540 250 545 180; Check 'a swipe goes to the next player' ((Gone 'Other Film') -and (Until 4000 { (Find 'Play') -or (Find 'Pause') })); Shot 'music'
    Drag 250 540 850 545 180; Check 'and one back returns' ((See 'Other Film') -ne $null)
    Ours; $x = (Vlc).volume; Shell input keyevent KEYCODE_VOLUME_DOWN; Check 'the volume key turns the player down' (Until 2500 { (Vlc).volume -lt $x })
    }
    # --- apps and tabs
    if ($Only -contains 'apps') {
    [void](Tap 'Apps and tabs'); if (-not $NoTabs) { Check 'both tabs are shown' ((See 'First page*' 15000) -ne $null -and (See 'Second page*' 15000) -ne $null) }; Shot 'tabs'
    if (-not $NoTabs) {
        # Whichever is chosen comes first; both are tried, so neither order is there by chance.
        function First($a, $b) { Until 9000 { $x = Find $a; $y = Find $b; $x -and $y -and $x.Y -lt $y.Y } }
        [void](Tap 'Second page*'); $ok = First 'Second page*' 'First page*'; [void](Tap 'First page*'); Check 'the tab in view comes first' ($ok -and (First 'First page*' 'Second page*'))
    }
    Check 'a closed app is started' ((Tap 'Test pad') -and (Until 9000 { Get-CimInstance Win32_Process -Filter "Name='notepad.exe' and ParentProcessId=$deck" }))
    # Its icon opens the panel only once the phone knows of the window.
    function Windows { Until 9000 { $t = See 'Test pad' 1000; if ($t) { Drag $t.X $t.Y $t.X $t.Y 900 }; (See 'Close window' 1200) -ne $null } }
    Check 'its window stands under what is open' (Until 9000 { $t = Find 'Test pad'; $t -and $t.W -gt 450 }); Start-Sleep -Milliseconds 800; Shot 'open'
    Check 'a long press shows its windows' (Windows); Shot 'windows'
    $c = Find 'Close window'
    if ($c) {
        Drag 540 ($c.Y - 130) 540 ($c.Y + 500) 300; Check 'the panel can be dragged away' (Gone 'Close window')
        Check 'its cross closes the window' ((Windows) -and (Tap 'Close window') -and (Until 6000 { -not (Get-CimInstance Win32_Process -Filter "Name='notepad.exe' and ParentProcessId=$deck") }))
        if (Find 'Close window') { [void](Gone 'Close window' 3000) }
    }
    if (-not $NoTabs) {
        '<title>First page, newer - Test site</title>one' | Out-File -Encoding ascii "$tmp\one.html"; [void](Beside 'First page*' 'Refresh tab')
        Check 'a tab is refreshed' ((See 'First page, newer*' 8000) -ne $null); Shot 'tabs-new'
        [void](Beside 'First page*' 'Close tab')
        Check 'the cross of a tab closes that tab only' ((Gone 'First page*' 6000) -and (See 'Second page*') -ne $null)
    }
    }
    # --- shortcuts
    if ($Only -contains 'tiles') {
    [void](Tap 'Shortcuts'); Shot 'tiles'
    $l = See 'Lock the PC'; Shell input tap $l.X $l.Y; Start-Sleep -Milliseconds 900
    Check 'a tap on the lock does nothing' (@(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue) -notcontains 'Lock')
    [void](Invoke-RestMethod -Headers $auth -Uri 'http://127.0.0.1:48815/requests/status.json?command=pl_forceresume'); $ok = Until 2500 { (Vlc).state -eq 'playing' }
    Drag $l.X $l.Y $l.X $l.Y 1100; Check 'held it locks the PC' ((Until 3000 { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue)[-1] -eq 'Lock' }))
    Check 'and pauses what plays' ($ok -and (Until 3000 { (Vlc).state -eq 'paused' }))
    if ((Vlc).information.category.meta.filename -like 'Other.Film*') {
        Check 'the last film can be gone on with' ((See 'Continue the last film') -ne $null); Shot 'again'
        Check 'from where it was' ((Tap 'Continue the last film') -and (Until 6000 { $v = Vlc; $v.information.category.meta.filename -like 'Test.Film*' -and [math]::Abs($v.time - 1000) -lt 20 }))
        Hold; [void](Tap 'Shortcuts')
    } else { 'left out: going on with the last film, as it is open already' }
    Check 'a shortcut opens its page' ((Tap 'Elsewhere') -and (Until 4000 { (Get-Content "$tmp\opened.txt" -ErrorAction SilentlyContinue) -eq $wide }))
    if (-not $NoTabs) { Check 'one that is open is marked' ((See 'Second, open' 20000) -ne $null); Shot 'tiles-open' }
    Turn 1; Check 'turning keeps the shortcuts' ((See 'Elsewhere') -ne $null); Shot 'wide-tiles'
    Turn 0; [void](Tap 'Playing'); Check 'what plays is one tap away' ((See 'Position') -ne $null)
    }
    # --- the magic remote
    if ($Only -contains 'remote') {
    function Hand { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue) }
    # What the PC was told since then: how many steps, how far to the right and down.
    function Sum($n) { $script:h = @(Hand | Select-Object -Skip $n); $script:x = 0; $script:y = 0; foreach ($s in $script:h) { if ($s -match 'By\((-?\d+), (-?\d+)\)') { $script:x += [int]$Matches[1]; $script:y += [int]$Matches[2] } } }
    [void](Tap 'Shortcuts'); [void](Tap 'Magic remote'); Start-Sleep -Milliseconds 800; Shot 'remote-off'
    Check 'the remote stays shut until the PC allows it' ((InFront) -and -not (Find 'Pointer pad'))
    [void][Hidden]::Picture("$Shots\pc-window.png", 108)
    Check 'then its tile opens it' (Until 9000 { [void](Tap 'Magic remote' 1000); (See 'Pointer pad' 700) -ne $null }); Shot 'remote'
    $p = See 'Pointer pad'; $w = See 'Scroll'
    Shell input tap $p.X $p.Y; Check 'a tap clicks' (Until 3000 { @(Hand)[-1] -eq 'Click' })
    Start-Sleep -Milliseconds 500; $n = @(Hand).Count; Drag ($p.X - 200) $p.Y ($p.X + 200) $p.Y 400; Start-Sleep -Milliseconds 300; Sum $n
    Check "sliding moves the pointer ($x to the right, $y down, $($h.Count) steps) and does not click" ($x -gt 1000 -and [math]::Abs($y) -lt 100 -and $h -notcontains 'Click')
    Start-Sleep -Milliseconds 500; $n = @(Hand).Count; Drag $p.X $p.Y $p.X $p.Y 1500; Start-Sleep -Milliseconds 300; Sum $n
    Check "a resting thumb on a phone that lies still moves nothing ($($h.Count) steps, $x to the right, $y down)" ($h.Count -le 3)
    $n = @(Hand).Count; Drag $w.X ($w.Y + 300) $w.X ($w.Y - 300) 500; Start-Sleep -Milliseconds 300; Sum $n; Check 'the strip scrolls' (@($h -like 'Wheel(-*').Count -gt 5 -and @($h -notlike 'Wheel(-*').Count -eq 0)
    foreach ($z in @(300, 620, 'Zoom(1)', 'larger'), @(620, 300, 'Zoom(-1)', 'smaller')) {
        Start-Sleep -Milliseconds 400; $n = @(Hand).Count; $b = Pinch $p.X $p.Y $z[0] $z[1]; Start-Sleep -Milliseconds 400; Sum $n
        Check "two fingers make it $($z[3]) ($($h.Count) steps), without a click or moving the pointer" ($b -and $h.Count -eq 5 -and @($h -ne $z[2]).Count -eq 0)
    }
    Shell input tap $p.X $p.Y; Check 'and then a tap clicks again' (Until 3000 { @(Hand)[-1] -eq 'Click' })
    Check 'the buttons' ((Tap 'Page back') -and (Until 2000 { @(Hand)[-1] -eq 'Back' }) -and (Tap 'Right click') -and (Until 2000 { @(Hand)[-1] -eq 'Menu' }))
    # The remote does not say what plays; the shortcuts do.
    Start-Sleep -Milliseconds 800; [void](Tap 'Leave the remote'); Ours; [void](Tap 'Magic remote'); [void](See 'Pointer pad')
    $s = (Vlc).state; $b = Tap $(if ($s -eq 'playing') { 'Pause' } else { 'Play' }); $t = Until 3000 { (Vlc).state -ne $s }; Check "play and pause (was $s, is $((Vlc).state), button $(if ($b) { 'found' } else { 'not found' }))" ($b -and $t); Hold
    Start-Sleep -Milliseconds 800; Shell input keyevent KEYCODE_BACK; Check 'Back leads to the shortcuts' ((See 'Elsewhere') -ne $null)
    [void](Tap 'Playing'); [void](See 'Position'); Shot 'playing-remote'; Check 'what plays has the remote too' ((Tap 'Magic remote') -and (See 'Pointer pad') -ne $null)
    Start-Sleep -Milliseconds 400; [void](Tap 'Leave the remote'); Check 'and leaving it returns there' ((See 'Position') -ne $null)
    [void](Tap 'Magic remote'); [void](See 'Pointer pad'); Start-Sleep -Milliseconds 800; Shell input keyevent KEYCODE_BACK; Check 'with Back as well' ((See 'Position') -ne $null)
    [void](Tap 'Shortcuts'); Turn 1; [void](Tap 'Magic remote'); Check 'it works sideways' ((See 'Pointer pad') -ne $null); Shot 'wide-remote'
    [void][Hidden]::Picture("$Shots\pc-window-off.png", 108); Check 'switched off on the PC it closes' (Gone 'Pointer pad' 5000)
    Turn 0; [void](Tap 'Playing'); [void](See 'Position')
    }
    # --- films
    if ($Only -contains 'films') {
    [void](Tap 'Films'); Check 'a film that is still downloading is marked' ((See 'Half Film, still downloading' 8000) -ne $null); Shot 'films'
    $s = [IO.File]::Open($half, 'Open'); $s.Position = 44; for ($i = 0; $i -lt 40; $i++) { $s.Write($q, 0, 1000000) }; $s.Close()
    [void](Tap 'Playing'); [void](See 'Position'); [void](Tap 'Films'); Check 'and no longer once it is complete' ((See 'Half Film' 8000) -ne $null -and (Gone '*still downloading*'))
    Drag 540 1500 540 700 400; [void](Tap 'Test Film'); [void](See 'Continue at*'); Shot 'film'
    Check 'a film opens its panel and plays' ((Tap 'Continue at*') -and (Until 5000 { (Vlc).information.category.meta.filename -like 'Test.Film*' }))
    Hold; Check 'and the deck shows it' ((See '*Film') -ne $null)
    }
    # --- sideways
    if ($Only -contains 'turn') {
    [void](Tap 'Playing'); Turn 1; $p = See 'Position'; Shot 'wide-playing'; Check 'turning keeps the film' ($p -ne $null -and (See '*Film') -ne $null)
    Ours; if ($p) { Drag ($p.L + $p.W * .1) $p.Y ($p.L + $p.W * .5) $p.Y 500; $ok = Until 1500 { $script:v = Vlc; [math]::Abs($v.position - .5) -lt .03 }; Check ("dragging the position sideways ({0:p0})" -f $v.position) $ok }
    [void](Tap 'Apps and tabs'); Check 'the apps are there sideways' ((See 'Test pad') -ne $null); Shot 'wide-tabs'; [void](Tap 'Films'); [void](See 'Other Film'); Shot 'wide-films'
    Check 'and a film opens sideways' ((Tap 'Other Film') -and (See '*on the PC') -ne $null); Shot 'wide-film'; Shell input keyevent KEYCODE_BACK
    Turn 0
    }
    # --- the lock screen's card, tried from the phone's home screen, as a test must not lock the phone
    if ($Only -contains 'air') {
    [void](Tap 'Playing'); Ours
    # What the system has of the test copy's card. Of other apps nothing is looked at.
    function Card { $s = (Adb shell dumpsys media_session) -join "`n"; if ($s -match "(?s)Red Deck $([regex]::Escape($app))/.*?state=PlaybackState \{state=(\d).*?volumeType=(\d)") { [pscustomobject]@{ On = $Matches[1] -eq '3'; Far = $Matches[2] -eq '2' } } }
    function Wakes { [bool]((Adb shell dumpsys power) -match "^\s*PARTIAL_WAKE_LOCK\s+'RedDeck:playing'") }
    function Noted { [bool]((Adb shell dumpsys notification) -match "NotificationRecord.*pkg=$([regex]::Escape($app)) ") }
    Hold; [void](Tap 'Play'); Check 'what plays gets a card on the lock screen' ((Until 5000 { $script:c = Card; $c -and $c.On }) -and (Noted))
    if ($c) {
        Check 'and the volume keys are the PC''s' $c.Far
        Shell input keyevent KEYCODE_HOME; Start-Sleep -Milliseconds 1500; Check 'the app is no longer in front, the PC goes on' (-not (InFront) -and (Vlc).state -eq 'playing')
        Press 'toggle'; Check 'pause works from there' ((Until 3000 { (Vlc).state -eq 'paused' }) -and (Until 3000 { $c = Card; $c -and -not $c.On }))
        $a = (Vlc).time; Press 'on'; Check 'and ten seconds on' (Until 3000 { [math]::Abs((Vlc).time - $a - 10) -le 1 })
        Press 'toggle'; Check 'and play' (Until 3000 { (Vlc).state -eq 'playing' })
        $a = (Vlc).volume; Adb shell input keyevent KEYCODE_VOLUME_DOWN | Out-Null; $ok = Until 2500 { (Vlc).volume -lt $a }; if (-not $ok) { Adb shell input keyevent KEYCODE_VOLUME_UP | Out-Null }; Check 'and the volume keys' $ok
        Check 'the phone stays awake for it' (Wakes)
        Adb shell "am start -W -n $app/com.rsevora.reddeck.MainActivity" | Out-Null
        Check 'back in the app it is there at once' ((Until 1500 { Find 'Position' }) -and (See 'Pause') -ne $null); Check 'and the phone may sleep again' (Until 2000 { -not (Wakes) }); if (Wakes) { Adb shell dumpsys power | Select-String 'RedDeck:playing' | Select-Object -First 5 }; Hold
    }
    }
    # --- the dark screen on the charger
    if ($Only -contains 'rest') {
    [void](Tap 'Playing'); Ours; Hold; Rests 2500; [void](Tap 'Shortcuts'); [void](Tap 'Playing')
    Check 'left alone the phone goes dark' ((See 'Touch to use' 6000) -ne $null -and -not (Find 'Play')); Start-Sleep 1; Shot 'rest'
    $n = @(Get-Content "$tmp\opened.txt" -ErrorAction SilentlyContinue).Count; Shell input tap 540 540
    Check 'a touch wakes it and does nothing else' ((Until 2500 { Find 'Position' }) -and -not (Find 'Touch to use') -and (Vlc).state -eq 'paused'); Rests 90000; [void](Tap 'Shortcuts'); [void](Tap 'Playing')
    Start-Sleep 3; Check 'and it stays awake' (-not (Find 'Touch to use'))
    }
    # --- TV mode
    if ($Only -contains 'tv') {
    function Says($what, $ms = 6000) { Until $ms { @(Get-Content "$tmp\tv.txt" -ErrorAction SilentlyContinue) -contains $what } }
    [void][Hidden]::Picture("$Shots\pc-window.png", 108) # allows the pointer
    [void](Tap 'Shortcuts'); Shot 'tv-tile'; Check 'its tile opens TV mode' ((Tap 'TV mode') -and (See 'Close TV mode') -ne $null -and (Says 'home' 20000)); Start-Sleep 1; Shot 'tv'
    function Awake { [bool]((Adb shell dumpsys wifi) -match 'WifiLock\{Red Deck remote.*') }
    Check 'the Wi-Fi stays awake for the remote' (Until 3000 { Awake })
    Check 'the remote shows the film that is chosen on the TV' ((See 'Test Film') -ne $null -and (See 'Home, seen up to *') -ne $null)
    # Held, an arrow goes on by itself: from the first service to the last.
    [void](Tap 'Down'); $r = See 'Right'; Drag $r.X $r.Y $r.X $r.Y 1100; [void](Tap 'OK')
    Check 'an arrow that is held goes on, and OK opens the service' ((See 'On the TV' 15000) -ne $null -and (Says 'site YouTube') -and (Says 'page Test service' 15000)); Shot 'tv-site'
    # A text box of the service: what is typed on the phone shows there, and Enter ends it.
    Start-Sleep 1; foreach ($k in @('Right', 'Up') + @('Left') * 5 + @('Right') * 5) { [void](Tap $k); Start-Sleep -Milliseconds 250 }; [void](Tap 'OK'); [void](Says 'page Boxes'); Start-Sleep -Milliseconds 600; [void](Tap 'Right'); Start-Sleep -Milliseconds 600; [void](Tap 'OK')
    Check 'OK on a text box brings the keyboard' ((See 'Text for the TV' 6000) -ne $null -and (See 'YouTube on the TV') -ne $null); Start-Sleep 1; Shell input text night
    Check 'what is typed shows on the TV' (Says 'page box q night'); Shot 'tv-typing'
    [void](Tap 'Clear'); Check 'it can be cleared' (Says 'page box q empty'); [void](Tap '2'); [void](Tap '4'); Check 'figures have keys of their own' (Says 'page box q 24'); [void](Tap 'Clear'); [void](Says 'page box q empty'); Shell input text moon; [void](Says 'page box q moon')
    Turn 1; Check 'turning the phone keeps it' ((See 'Text for the TV' 6000) -ne $null -and (See 'moon') -ne $null); Shot 'wide-tv-typing'; Turn 0; [void](See 'moon')
    Shell input keyevent KEYCODE_ENTER; Check 'Enter ends the search and brings the arrows back' ((Says 'page enter q real') -and (See 'OK') -ne $null -and (Gone 'Text for the TV' 3000))
    Check 'the keyboard is one tap away' ((Tap 'Type on the TV') -and (See 'moon') -ne $null); [void](Tap 'Back to the arrows'); [void](See 'OK')
    [void](Tap 'Down'); Start-Sleep -Milliseconds 600; [void](Tap 'OK'); [void](See 'Email or number' 6000); Shell input text me; Shell input keyevent KEYCODE_ENTER
    Check 'a sign-in goes on to the password' ((See 'Password' 6000) -ne $null -and (Says 'page box mail me')); Shell input text abc; Check 'which is typed too' (Says 'page box pass abc'); $s = Secret; [void](Tap 'Back to the arrows')
    Check "no picture can be taken of a password ($s), but of what follows ($(Start-Sleep 1; Secret))" ($s -match 'app' -and -not (Secret))
    [void](Tap 'Open Netflix'); Check 'a service opens straight from the remote' ((Says 'site Netflix') -and (See 'On the TV' 15000) -ne $null)
    # A film of the service: back and on take the keyboard's place, and go with the film.
    Check 'without a film there is the keyboard, and no ten seconds' ((See 'Type on the TV') -ne $null -and -not (Find 'Back 10 seconds'))
    Start-Sleep 1; foreach ($k in @('Right', 'Up') + @('Left') * 5 + @('Right') * 2) { [void](Tap $k); Start-Sleep -Milliseconds 250 }; [void](Tap 'OK')
    Check 'a film of a service brings ten seconds back and on' ((Says 'page A film') -and (See 'Back 10 seconds' 6000) -ne $null -and (See 'Forward 10 seconds') -ne $null -and -not (Find 'Type on the TV')); Shot 'tv-service-film'
    Check 'on works' ((Tap 'Forward 10 seconds') -and (Says 'page got ArrowRight')); Check 'and back' ((Tap 'Back 10 seconds') -and (Says 'page got ArrowLeft'))
    Turn 1; Check 'they are there sideways' ((See 'Back 10 seconds') -ne $null -and (See 'Forward 10 seconds') -ne $null); Shot 'wide-tv-service-film'; Turn 0
    [void](Tap 'Back'); Check 'they go with the film' ((See 'Type on the TV' 8000) -ne $null -and -not (Find 'Forward 10 seconds'))
    Check 'the pointer takes the place of the arrows' ((Until 9000 { [void](Tap 'Touchpad' 1000); (See 'Slide to move the pointer' 700) -ne $null })); Shot 'tv-pointer'
    $s = See 'Slide to move the pointer'; Remove-Item "$tmp\hand.txt" -ErrorAction SilentlyContinue; Drag ($s.X - 200) ($s.Y - 200) ($s.X + 100) ($s.Y - 200) 300; Shell input tap $s.X ($s.Y - 200)
    Check 'a finger that slides moves it, a tap clicks' (Until 3000 { $h = @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue); ($h -like 'by *' -or $h -like 'By*') -and ($h -like '*click*') })
    [void](Tap 'Point'); Check 'pointing with the phone is the third way' ((See 'Pointer pad') -ne $null -and -not (Find 'Slide to move the pointer')); Shot 'tv-point'
    function Hand { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue) }; function Sum { $x = 0; $y = 0; foreach ($l in Hand) { if ($l -match 'By\((-?\d+), (-?\d+)\)') { $x += [int]$Matches[1]; $y += [int]$Matches[2] } }; $x, $y }; function Fresh { Start-Sleep -Milliseconds 300; Remove-Item "$tmp\hand.txt" -ErrorAction SilentlyContinue }
    Check 'the pointer comes to the middle of the TV' (Until 3000 { (Hand) -contains 'Middle' }); Fresh
    Ask 'turn 0.6 0 700'; Start-Sleep -Milliseconds 300; $r = Sum; Check "turning the phone moves it, without a finger ($($r -join ', '))" ($r[0] -gt 1500 -and [math]::Abs($r[1]) -lt 200 -and (Hand) -notcontains 'Click'); Fresh
    Ask 'turn 0 0.6 700'; Start-Sleep -Milliseconds 300; $r = Sum; Check "and its tip raised moves it up ($($r -join ', '))" ($r[1] -lt -1500 -and [math]::Abs($r[0]) -lt 200)
    Rests 2500; $q = [Diagnostics.Stopwatch]::StartNew(); while ($q.ElapsedMilliseconds -lt 4000) { Ask 'turn 0.3 0 400' }; Check 'pointing keeps the phone awake' (-not (Find 'Touch to use')); Rests 90000; [void](Tap 'Point'); Fresh; [void](Tap 'Point'); Check 'chosen again it comes back to the middle' (Until 3000 { (Hand) -contains 'Middle' })
    $s = See 'Pointer pad'; Fresh; $j = Start-Job { param($adb, $x, $y) & $adb shell input swipe $x $y $x $y 2500 } -ArgumentList $adb, $s.X, $s.Y; [void](Until 6000 { (Adb shell dumpsys input) -match 'Down: true|down=true' }); Start-Sleep -Milliseconds 300; Ask 'turn 0.6 0 500'; [void](Wait-Job $j); Remove-Job $j; Check 'a finger that rests holds it still' (@(Hand) -notcontains 'Click' -and [math]::Abs((Sum)[0]) -lt 200)
    Fresh; Drag $s.X ($s.Y + 150) $s.X ($s.Y - 150) 400; Check 'a finger that slides scrolls' (Until 3000 { @((Hand) -like 'Wheel(-*').Count -gt 0 -and (Hand) -notcontains 'Click' })
    $s = Find 'Pointer pad'; if ($s) { Remove-Item "$tmp\hand.txt" -ErrorAction SilentlyContinue; Shell input tap $s.X $s.Y; Check 'there a tap clicks too' (Until 3000 { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue) -contains 'Click' }) }
    [void](Tap 'Arrows'); Check 'the arrows come back' ((See 'OK') -ne $null)
    Shell input keyevent KEYCODE_VOLUME_UP; Check "the phone's volume keys are the TV's" (Until 3000 { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue)[-1] -eq 'Louder' })
    $s = See 'Volume'; Drag ($s.L + $s.W * .3) $s.Y ($s.L + $s.W * .6) $s.Y 500; Check 'and there is a line for them' (Until 3000 { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue)[-1] -match 'Loud\((\d+)\)' -and [int]$Matches[1] -gt 60 })
    Start-Sleep -Milliseconds 800; Shell input keyevent KEYCODE_BACK; Check 'Back of the phone only hides the remote' ((See 'TV mode, on') -ne $null); Shot 'tv-on'
    Check 'while the TV is on the remote is the TV''s' ((Tap 'Magic remote') -and (See 'Close TV mode') -ne $null -and (See 'Pointer pad') -ne $null); [void](Tap 'Arrows'); [void](Tap 'Hide this remote')
    Check 'and the Wi-Fi may rest again' (Until 3000 { -not (Awake) })
    [void](Tap 'TV mode, on'); Check 'Home leaves the service' ((Tap 'Home') -and (See 'Home, app') -ne $null -and (Says 'asleep'))
    [void](Tap 'Play'); Check 'Play goes on with the last film' ((See 'On the TV, * left' 9000) -ne $null -and (Until 6000 { (Vlc).state -eq 'playing' })); Shot 'tv-film'
    $p = See 'Position'; Drag ($p.L + 20) $p.Y ($p.L + $p.W * .5) $p.Y 600; Check 'its time can be dragged' (Until 2500 { [math]::Abs((Vlc).position - .5) -lt .04 })
    Hold; $was = (Vlc).volume; Shell input keyevent KEYCODE_VOLUME_DOWN; Check "the phone's volume keys are the film's" (Until 2500 { [math]::Abs($was - (Vlc).volume - 12.8) -lt 3 })
    [void](Tap 'Subtitles'); Check 'subtitles can be moved' ((Tap 'Subtitles later') -and (Tap 'Subtitles later') -and (See '0.5 s later') -ne $null -and (Until 2500 { (Vlc).subtitledelay -eq .5 })); Shot 'tv-subs'
    Check 'and switched off' ((Tap 'Off') -and (Gone 'Subtitle timing' 3000) -and (See 'Off') -ne $null)
    Turn 1; Check 'it works sideways' ((Tap 'Play') -and (Until 4000 { (Vlc).state -eq 'playing' }) -and (See 'On the TV, *') -ne $null); Shot 'wide-tv'; Turn 0
    Check 'the cross ends the film' ((Tap 'End the film') -and (See 'Home, *' 6000) -ne $null -and (Until 4000 { (Vlc).state -eq 'stopped' }))
    Check 'closing it leads to the shortcuts' ((Tap 'Close TV mode') -and (See 'Elsewhere') -ne $null -and (See 'TV mode') -ne $null)
    [void][Hidden]::Picture("$Shots\pc-window-off.png", 108)
    }
    # --- nothing plays, then the PC goes away and comes back
    if ($Only -contains 'lost') {
    [void](Tap 'Shortcuts'); [void](See 'Elsewhere'); Stop-Process -Id $film, $song -Force; [void](Until 3000 { -not (Get-Process -Id $film -ErrorAction SilentlyContinue) })
    if (Get-Process vlc -ErrorAction SilentlyContinue) { 'left out: the shortcuts while nothing plays, as another VLC is open' } else {
        Check 'when nothing plays the last film takes the large card' ((See 'Last film' 9000) -ne $null -and (See 'Seen up to*') -ne $null); Shot 'last'
        Check 'which leads to the films' ((Tap 'Last film') -and (See 'All films' 4000) -ne $null)
        Turn 1; [void](Tap 'Shortcuts'); Check 'it is there sideways' ((See 'Last film') -ne $null); Shot 'wide-last'; Turn 0
    }
    Stop-Process -Id $deck -Force; Check 'the phone notices that the PC is gone' (Gone 'Apps and tabs' 15000)
    Check 'and says that it is asleep or off' ((See 'The PC is asleep or off' 15000) -ne $null -and -not (Find '*127.0.0.1*') -and -not (Find '*reachable*')); Shot 'connecting'
    Check 'trying again starts anew' ((Tap 'Try again') -and (Until 1500 { Find 'Looking for the PC' }) -and (See 'Try again' 12000) -ne $null)
    Turn 1; Check 'the same sideways' ((See 'The PC is asleep or off' 12000) -ne $null); Shot 'wide-connecting'; Turn 0
    $deck = [Hidden]::Start($run); Check 'it connects again by itself' ((See 'Apps and tabs' 20000) -ne $null)
    }
    $crash = Adb logcat -d -b crash | Select-String $app; Check 'the app never crashed' (-not $crash); if ($crash) { Adb logcat -d -b crash | Select-Object -Last 25 }
} finally {
    Adb shell "settings put system user_rotation $turn; settings put system accelerometer_rotation $auto; rm -f /data/local/tmp/rd-ui.png"
    Adb uninstall $app | Out-Null; Adb reverse --remove tcp:48812; Adb forward --remove tcp:48816; Adb forward --remove tcp:48817
    foreach ($i in $mine + $deck) { if ($i) { Stop-Process -Id $i -Force -ErrorAction SilentlyContinue } }
    Get-CimInstance Win32_Process -Filter "Name='msedge.exe' or Name='notepad.exe' or Name='vlc.exe'" | Where-Object { $_.CommandLine -like "*$tmp*" } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    for ($i = 0; $i -lt 10 -and (Test-Path $tmp); $i++) { Start-Sleep -Milliseconds 500; Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue }
}
"{0}, {1:n0} seconds, {2:n0} of them to get ready" -f $(if ($bad) { "$bad WRONG" } else { 'ALL GOOD' }), $watch.Elapsed.TotalSeconds, $ready
