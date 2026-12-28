# Uses the app on a connected phone like a hand would: taps, drags, swipes, turning. It installs a copy of
# the app under another name (build it first: phone\build.ps1 -Preview) that talks to a test PC program with
# its own VLC and Edge on a hidden desktop. Everything is removed at the end.
# All of it takes about four minutes; -Only runs parts of it, each well under one.
param([string]$Shots = "$PSScriptRoot\shots", [string]$Exe = "$PSScriptRoot\..\pc\target\debug\RedDeck.exe", [switch]$NoTabs, [ValidateSet('drag', 'taps', 'panels', 'swipe', 'apps', 'tiles', 'remote', 'films', 'turn', 'lost')][string[]]$Only = @('drag', 'taps', 'panels', 'swipe', 'apps', 'tiles', 'remote', 'films', 'turn', 'lost'))
$ErrorActionPreference = 'Stop'; . "$PSScriptRoot\hidden.ps1"
$root = Split-Path $PSScriptRoot; $adb = "$root\.tools\sdk\platform-tools\adb.exe"; $app = 'com.rsevora.reddeck.preview'
$tmp = Join-Path $env:TEMP "red-deck-ui-$PID"; New-Item -ItemType Directory "$tmp\films", "$tmp\pins", $Shots -Force | Out-Null
$edge = @("${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
$mine = @(); $deck = 0; $bad = 0; $watch = [Diagnostics.Stopwatch]::StartNew()
$auth = @{ Authorization = 'Basic ' + [Convert]::ToBase64String([Text.Encoding]::ASCII.GetBytes(':test-only')) }

# The tool reports progress as errors; what matters is checked by its effect.
function Adb { $ErrorActionPreference = "SilentlyContinue"; & $adb @args 2>$null }
function Check($what, $ok) { if (-not $ok) { $script:bad++ }; '{0} {1}' -f $(if ($ok) { 'ok   ' } else { 'WRONG' }), $what }
function Vlc { Invoke-RestMethod -Headers $auth -Uri 'http://127.0.0.1:48815/requests/status.json' -TimeoutSec 3 }
# The screen can only be read while no time is ticking on it.
function Hold { if ((Vlc).state -eq 'playing') { [void](Invoke-RestMethod -Headers $auth -Uri 'http://127.0.0.1:48815/requests/status.json?command=pl_pause') }; Start-Sleep -Milliseconds 1300 }
function Until($ms, $test) { $t = [Diagnostics.Stopwatch]::StartNew(); while ($t.ElapsedMilliseconds -lt $ms) { if (& $test) { return $true }; Start-Sleep -Milliseconds 150 }; $false }
# A panel of the app has a window of its own, so the app is asked for, and that no system panel lies over it.
function InFront { $w = (Adb shell dumpsys window) -match 'mCurrentFocus|mFocusedApp'; [bool]($w -match "mFocusedApp.*$([regex]::Escape($app))/") -and -not ($w -match 'mCurrentFocus.*(StatusBar|NotificationShade|Keyguard)') }
function Shell { if (-not (InFront)) { throw 'the test app is not in front; stopped so nothing else is touched' }; Adb shell @args | Out-Null }
function Shot($name) { if (InFront) { Adb shell screencap -p /data/local/tmp/rd-ui.png; Adb pull /data/local/tmp/rd-ui.png "$Shots\$name.png" 2>$null | Out-Null } }
function Look { for ($i = 0; $i -lt 2; $i++) { $x = (Adb exec-out uiautomator dump /dev/tty) -join ''; if ($x -match '(<hierarchy.*</hierarchy>)') { return [xml]$Matches[1] } }; $null }
# The middle and size of the part with this name or text.
function Find($name) {
    $x = Look; if (-not $x) { return $null }
    $n = $x.SelectNodes('//node') | Where-Object { $_.package -eq $app -and ($_.'content-desc' -like $name -or $_.text -like $name) } | Select-Object -First 1
    if (-not $n) { return $null }
    $b = [regex]::Matches($n.bounds, '\d+') | ForEach-Object { [int]$_.Value }
    [pscustomobject]@{ L = $b[0]; T = $b[1]; R = $b[2]; B = $b[3]; X = [int](($b[0] + $b[2]) / 2); Y = [int](($b[1] + $b[3]) / 2); W = $b[2] - $b[0]; Text = $n.text; Name = $n.'content-desc' }
}
function Tap($name) { $f = Find $name; if (-not $f) { return $false }; Shell input tap $f.X $f.Y; $true }
function Drag($x1, $y1, $x2, $y2, $ms) { Shell input swipe ([int]$x1) ([int]$y1) ([int]$x2) ([int]$y2) $ms }

$auto = (Adb shell settings get system accelerometer_rotation).Trim(); $turn = (Adb shell settings get system user_rotation).Trim()
try {
    # --- the PC side
    $h = New-Object byte[] 44; [Text.Encoding]::ASCII.GetBytes('RIFF').CopyTo($h, 0); [BitConverter]::GetBytes([int]32000036).CopyTo($h, 4); [Text.Encoding]::ASCII.GetBytes('WAVEfmt ').CopyTo($h, 8)
    [BitConverter]::GetBytes([int]16).CopyTo($h, 16); $h[20] = 1; $h[22] = 1; [BitConverter]::GetBytes([int]8000).CopyTo($h, 24); [BitConverter]::GetBytes([int]8000).CopyTo($h, 28); $h[32] = 1; $h[34] = 8
    [Text.Encoding]::ASCII.GetBytes('data').CopyTo($h, 36); [BitConverter]::GetBytes([int]32000000).CopyTo($h, 40); $q = New-Object byte[] 1000000; for ($i = 0; $i -lt 1000000; $i++) { $q[$i] = 128 }
    foreach ($f in "$tmp\films\Test.Film.2020.1080p.mkv", "$tmp\films\Other.Film.2021.2160p.mkv") { $s = [IO.File]::Open($f, 'Create'); $s.Write($h, 0, 44); for ($i = 0; $i -lt 32; $i++) { $s.Write($q, 0, 1000000) }; $s.Close() }
    $n = 960000; $w = [IO.File]::Open("$tmp\silence.wav", 'Create'); [BitConverter]::GetBytes([int]($n + 36)).CopyTo($h, 4); [BitConverter]::GetBytes([int]$n).CopyTo($h, 40); $w.Write($h, 0, 44); $w.Write($q, 0, $n); $w.Close()
    "extraintf=http`nhttp-host=127.0.0.1`nhttp-port=48815`nhttp-password=test-only`n" | Out-File -Encoding ascii "$tmp\vlcrc"
    $l = (New-Object -ComObject WScript.Shell).CreateShortcut("$tmp\pins\Test pad.lnk"); $l.TargetPath = "$env:SystemRoot\System32\notepad.exe"; $l.Save()
    '<title>First page - Test site</title>one' | Out-File -Encoding ascii "$tmp\one.html"; '<title>Second page - Test site</title>two' | Out-File -Encoding ascii "$tmp\two.html"
    $mine += [Hidden]::Start("`"$env:ProgramFiles\VideoLAN\VLC\vlc.exe`" -I dummy --dummy-quiet --no-one-instance --ignore-config --extraintf http --http-host 127.0.0.1 --http-port 48815 --http-password test-only --aout directsound --loop `"$tmp\films\Other.Film.2021.2160p.mkv`"")
    $mine += (Start-Process -PassThru -WindowStyle Hidden powershell.exe -ArgumentList '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', "`"$PSScriptRoot\player.ps1`"", "`"$tmp\silence.wav`"", '-Seconds', '240', '-Paused').Id
    if (-not $NoTabs) { [void][Hidden]::Start("`"$edge`" --user-data-dir=`"$tmp\edge`" --no-first-run --no-default-browser-check --disable-extensions --disable-sync --disable-gpu --mute-audio `"$tmp\one.html`" `"$tmp\two.html`"") }
    New-Item -ItemType Directory "$tmp\data\shortcuts" | Out-Null; $wide = 'https://example.com/else?a=1&b=2'
    "Second | https://example.com/second | Second page`nElsewhere | $wide`nNotes | https://example.com/n`nMail | https://example.com/m`nMaps | https://example.com/p" | Out-File -Encoding utf8 "$tmp\data\shortcuts.txt"
    Add-Type -AssemblyName System.Drawing; $s = [IO.File]::Create("$tmp\data\shortcuts\Second.ico"); [Drawing.SystemIcons]::Shield.Save($s); $s.Close()
    $run = "`"$Exe`" --port 48811 --dir `"$tmp\data`" --vlcrc `"$tmp\vlcrc`" --films `"$tmp\films`" --pins `"$tmp\pins`" --opened `"$tmp\opened.txt`" --hand `"$tmp\hand.txt`""
    $deck = [Hidden]::Start("$run --pair-file `"$tmp\qr.txt`"")
    [void](Until 10000 { Test-Path "$tmp\qr.txt" })
    # --- the phone side
    Adb reverse tcp:48812 tcp:48812 | Out-Null
    Adb install -r "$root\phone\out\preview\RedDeck.apk" | Out-Null; Adb shell pm grant $app android.permission.CAMERA
    Adb shell settings put system accelerometer_rotation 0; Adb shell settings put system user_rotation 0
    $qr = (Get-Content "$tmp\qr.txt" -Raw).Trim()
    Adb shell "am start -W -n $app/com.rsevora.reddeck.MainActivity --es qr '$qr'" | Out-Null

    Shot 'start'
    Check 'the start screen offers to scan' (Tap 'Scan the code')
    Start-Sleep -Milliseconds 1500; Shot 'scan-looking'; Start-Sleep -Milliseconds 3300; Shot 'scan-seen'
    Check 'scanning leads to the deck' (Until 15000 { (Find 'Apps and tabs') -ne $null })
    # The film that plays is VLC's; choose it by its icon.
    Check 'it opens with the shortcuts' (Until 6000 { (Find 'Elsewhere') -ne $null }); [void](Tap 'Playing')
    Hold
    [void](Until 15000 { Tap 'VLC' }); Start-Sleep 1; Shot 'playing' # something of the user's may tick just now
    Check 'the film has its clean name' ((Find 'Other Film') -ne $null)

    # --- dragging
    if ($Only -contains 'drag') {
    $p = Find 'Position'
    Drag ($p.L + $p.W * .1) $p.Y ($p.L + $p.W * .75) $p.Y 600; Start-Sleep -Milliseconds 700; $v = Vlc
    Check ("dragging the position to 75 % ({0:p0})" -f $v.position) ([math]::Abs($v.position - .75) -lt .03)
    Drag ($p.L + 2) $p.Y ($p.L + $p.W * .4) ($p.Y - 500) 600; Start-Sleep -Milliseconds 700; $v = Vlc
    Check ("a drag from the edge that slips off the line still counts ({0:p0})" -f $v.position) ((InFront) -and [math]::Abs($v.position - .4) -lt .03)
    Shell input motionevent DOWN ([int]($p.L + $p.W * .4)) $p.Y; Shell input motionevent MOVE ([int]($p.L + $p.W * .6)) $p.Y; Start-Sleep -Milliseconds 400; Shot 'dragging'
    $v = Vlc; Check ("nothing jumps before the finger is up ({0:p0})" -f $v.position) ($v.position -lt .45)
    Shell input motionevent UP ([int]($p.L + $p.W * .6)) $p.Y; Start-Sleep -Milliseconds 700; $v = Vlc
    Check ("it jumps when the finger is up ({0:p0})" -f $v.position) ([math]::Abs($v.position - .6) -lt .03)
    $o = Find 'Volume'; $was = (Vlc).volume; Drag ($o.L + $o.W * .3) $o.Y ($o.L + $o.W * .6) $o.Y 600; Start-Sleep -Milliseconds 600; $v = Vlc; Shot 'loud'
    Check ("dragging the volume above 100 % ({0} to {1} of 256)" -f $was, $v.volume) ([math]::Abs(($v.volume - $was) / 256 - .6) -lt .08)
    Shell input tap ([int]($o.L + $o.W * .95)) $o.Y; Start-Sleep -Milliseconds 500; Check 'a touch alone does not change the volume' ((Vlc).volume -eq $v.volume)

    }
    # --- taps
    if ($Only -contains 'taps') {
    $b = Find 'Play'; Shell input tap $b.X $b.Y; Check 'play' (Until 2500 { (Vlc).state -eq 'playing' }); Start-Sleep -Milliseconds 400; Shell input tap $b.X $b.Y; Check 'pause' (Until 2500 { (Vlc).state -eq 'paused' }); Start-Sleep 1
    $a = (Vlc).time; Check 'forward 10 seconds' ((Tap 'Forward 10 seconds') -and (Until 2500 { [math]::Abs((Vlc).time - $a - 10) -le 1 }))
    Check 'back 10 seconds' ((Tap 'Back 10 seconds') -and (Until 2500 { [math]::Abs((Vlc).time - $a) -le 1 }))
    Shell input tap 540 540; Check 'a tap on the picture plays' (Until 2500 { (Vlc).state -eq 'playing' }); Hold
    }
    # --- a panel can be closed in every way one would try
    if ($Only -contains 'panels') {
    # The button on the screen has a name, the heading of the panel a text.
    function Panel { $f = Find "Audio track"; if ($f -and $f.Text) { $f } }
    foreach ($way in "a tap beside it", "dragging it down", "Back") {
        [void](Tap "Audio track"); $script:x = $null; [void](Until 3000 { $script:x = Panel; $script:x -ne $null }); if ($way -eq "a tap beside it") { Shot "panel" }
        $there = $script:x -ne $null
        if ($there) { switch ($way) { "a tap beside it" { Shell input tap 540 400 } "dragging it down" { Drag 500 $script:x.Y 500 ($script:x.Y + 500) 300 } "Back" { Shell input keyevent KEYCODE_BACK } } }
        Start-Sleep -Milliseconds 500; $f = Find "Audio track"; Check "a panel closes with $way" ($there -and $f -and -not $f.Text)
    }
    Start-Sleep 1; Shell input keyevent KEYCODE_BACK; Start-Sleep -Milliseconds 500; Shot 'back'; Check 'Back leads to the shortcuts' ((InFront) -and (Find 'Elsewhere') -ne $null)
    Shell input keyevent KEYCODE_BACK; Start-Sleep -Milliseconds 500; Check 'one Back there does not leave the app' (InFront); Start-Sleep 3; [void](Tap 'Playing'); Start-Sleep 1
    }
    # --- swiping the picture
    if ($Only -contains 'swipe') {
    Shell input motionevent DOWN 700 540; Shell input motionevent MOVE 560 545; Shell input motionevent MOVE 420 545; Shot 'swiping'; Shell input motionevent MOVE 690 545; Shell input motionevent UP 690 545
    Start-Sleep -Milliseconds 500; Check 'a swipe taken back changes nothing' (((Find 'Other Film') -ne $null) -and (Vlc).state -eq 'paused')
    Drag 850 540 250 545 180; Start-Sleep -Milliseconds 900; Check 'a swipe goes to the next player' ((Find 'Play') -ne $null -and (Find 'Other Film') -eq $null)
    Drag 250 540 850 545 180; Start-Sleep -Milliseconds 900; Check 'and one back returns' ((Find 'Other Film') -ne $null)
    $x = (Vlc).volume; Shell input keyevent KEYCODE_VOLUME_DOWN; Check 'the volume key turns the player down' (Until 2500 { (Vlc).volume -lt $x })

    }
    # --- apps and tabs
    if ($Only -contains 'apps') {
    [void](Tap 'Apps and tabs'); Start-Sleep 2; if (-not $NoTabs) { Check 'both tabs are shown' (Until 15000 { (Find 'First page*') -ne $null -and (Find 'Second page*') -ne $null }) }; Shot 'tabs'
    Check 'a closed app is started' ((Tap 'Test pad') -and (Until 9000 { Get-CimInstance Win32_Process -Filter "Name='notepad.exe' and ParentProcessId=$deck" }))
    Start-Sleep 2; $t = Find 'Test pad'; Drag $t.X $t.Y $t.X $t.Y 900; Start-Sleep -Milliseconds 700; Shot 'windows'
    $c = Find 'Close window'; Check 'a long press shows its windows' ($c -ne $null)
    if ($c) {
        Drag 540 ($c.Y - 130) 540 ($c.Y + 500) 300; Start-Sleep -Milliseconds 700; Check 'the panel can be dragged away' ((Find 'Close window') -eq $null)
        $t = Find 'Test pad'; Drag $t.X $t.Y $t.X $t.Y 900; Start-Sleep -Milliseconds 700
        Check 'its cross closes the window' ((Tap 'Close window') -and (Until 6000 { -not (Get-CimInstance Win32_Process -Filter "Name='notepad.exe' and ParentProcessId=$deck") }))
    }
    if (-not $NoTabs) {
        '<title>First page, newer - Test site</title>one' | Out-File -Encoding ascii "$tmp\one.html"; $f = Find 'First page*'; Shell input tap 816 $f.Y
        Check 'a tab is refreshed' (Until 8000 { (Find 'First page, newer*') -ne $null }); Shot 'tabs-new'
        $f = Find 'First page*'; Shell input tap 930 $f.Y; Start-Sleep 2
        Check 'the cross of a tab closes that tab only' ((Find 'First page*') -eq $null -and (Find 'Second page*') -ne $null)
    }

    }
    # --- shortcuts
    if ($Only -contains 'tiles') {
    [void](Tap 'Shortcuts'); Start-Sleep 3; Shot 'tiles'
    Check 'a shortcut opens its page' ((Tap 'Elsewhere') -and (Until 4000 { (Get-Content "$tmp\opened.txt" -ErrorAction SilentlyContinue) -eq $wide }))
    if (-not $NoTabs) { Start-Sleep 5; Check 'one that is open is marked' (Until 15000 { (Find 'Second, open') -ne $null }); Shot 'tiles-open' }
    Adb shell settings put system user_rotation 1; Start-Sleep 2; Shot 'wide-tiles'; Check 'turning keeps the shortcuts' ((Find 'Elsewhere') -ne $null)
    Adb shell settings put system user_rotation 0; Start-Sleep 2; [void](Tap 'Playing'); Start-Sleep 1; Check 'what plays is one tap away' ((Find 'Position') -ne $null)
    }
    # --- the magic remote
    if ($Only -contains 'remote') {
    function Hand { @(Get-Content "$tmp\hand.txt" -ErrorAction SilentlyContinue) }
    [void](Tap 'Shortcuts'); Start-Sleep 3; [void](Tap 'Magic remote'); Start-Sleep 1; Shot 'remote-off'
    Check 'the remote stays shut until the PC allows it' ((Find 'Pointer pad') -eq $null)
    [void][Hidden]::Picture("$Shots\pc-window.png", 108)
    Check 'then its tile opens it' (Until 9000 { [void](Tap 'Magic remote'); Start-Sleep -Milliseconds 700; (Find 'Pointer pad') -ne $null }); Shot 'remote'
    $p = Find 'Pointer pad'; $w = Find 'Scroll'
    Shell input tap $p.X $p.Y; Check 'a tap clicks' (Until 3000 { @(Hand)[-1] -eq 'Click' })
    Start-Sleep 1; $n = @(Hand).Count; Drag ($p.X - 200) $p.Y ($p.X + 200) $p.Y 400; Start-Sleep -Milliseconds 500; $x = 0; $y = 0; $h = @(Hand | Select-Object -Skip $n)
    foreach ($s in $h) { if ($s -match 'By\((-?\d+), (-?\d+)\)') { $x += [int]$Matches[1]; $y += [int]$Matches[2] } }
    Check "sliding moves the pointer ($x to the right, $y down, $($h.Count) steps) and does not click" ($x -gt 1000 -and [math]::Abs($y) -lt 100 -and $h -notcontains 'Click')
    Start-Sleep 1; $n = @(Hand).Count; Drag $p.X $p.Y $p.X $p.Y 1500; Start-Sleep -Milliseconds 300; $h = @(Hand | Select-Object -Skip $n); $x = 0; $y = 0; foreach ($s in $h) { if ($s -match 'By\((-?\d+), (-?\d+)\)') { $x += [int]$Matches[1]; $y += [int]$Matches[2] } }; Check "a resting thumb on a phone that lies still moves nothing ($($h.Count) steps, $x to the right, $y down)" ($h.Count -le 3)
    $n = @(Hand).Count; Drag $w.X ($w.Y + 300) $w.X ($w.Y - 300) 500; Start-Sleep -Milliseconds 500; $h = @(Hand | Select-Object -Skip $n); Check 'the strip scrolls' (@($h -like 'Wheel(-*').Count -gt 5 -and @($h -notlike 'Wheel(-*').Count -eq 0)
    Check 'the buttons' ((Tap 'Page back') -and (Until 2000 { @(Hand)[-1] -eq 'Back' }) -and (Tap 'Right click') -and (Until 2000 { @(Hand)[-1] -eq 'Menu' }))
    $s = (Vlc).state; $b = (Tap 'Play') -or (Tap 'Pause'); $t = Until 3000 { (Vlc).state -ne $s }; Check "play and pause (was $s, is $((Vlc).state), button $(if ($b) { 'found' } else { 'not found' }))" ($b -and $t); Hold
    Start-Sleep 1; Shell input keyevent KEYCODE_BACK; Start-Sleep 1; Check 'Back leads to the shortcuts' ((Find 'Elsewhere') -ne $null)
    Adb shell settings put system user_rotation 1; Start-Sleep 2; [void](Tap 'Magic remote'); Start-Sleep 1; Shot 'wide-remote'; Check 'it works sideways' ((Find 'Pointer pad') -ne $null)
    [void][Hidden]::Picture("$Shots\pc-window-off.png", 108); Check 'switched off on the PC it closes' (Until 5000 { (Find 'Pointer pad') -eq $null })
    Adb shell settings put system user_rotation 0; Start-Sleep 2; [void](Tap 'Playing'); Start-Sleep 1
    }
    # --- films
    if ($Only -contains 'films') {
    [void](Tap 'Films'); Start-Sleep 1; Shot 'films'
    [void](Tap 'Test Film'); Start-Sleep -Milliseconds 700; Shot 'film'
    Check 'a film opens its panel and plays' ((Tap 'Play on the PC') -and (Until 5000 { (Vlc).information.category.meta.filename -like 'Test.Film*' }))
    Hold; Check 'and the deck shows it' ((Find '*Film') -ne $null)

    }
    # --- sideways
    if ($Only -contains 'turn') {
    Adb shell settings put system user_rotation 1; Start-Sleep 2; Shot 'wide-playing'
    $p = Find 'Position'; Check 'turning keeps the film' ($p -ne $null -and (Find '*Film') -ne $null)
    if ($p) { Drag ($p.L + $p.W * .1) $p.Y ($p.L + $p.W * .5) $p.Y 500; Start-Sleep -Milliseconds 700; $v = Vlc; Check ("dragging the position sideways ({0:p0})" -f $v.position) ([math]::Abs($v.position - .5) -lt .03) }
    [void](Tap 'Apps and tabs'); Start-Sleep 1; Shot 'wide-tabs'; [void](Tap 'Films'); Start-Sleep 1; Shot 'wide-films'
    [void](Tap 'Other Film'); Start-Sleep -Milliseconds 700; Shot 'wide-film'; Shell input keyevent KEYCODE_BACK; Start-Sleep -Milliseconds 400
    Adb shell settings put system user_rotation 0; Start-Sleep 1; 
    }
    # --- the PC goes away and comes back
    if ($Only -contains 'lost') {
    Stop-Process -Id $deck -Force; Start-Sleep 2; Shot 'connecting'
    $deck = [Hidden]::Start($run); Check 'it connects again by itself' (Until 20000 { (Find 'Apps and tabs') -ne $null })
    }
    $crash = Adb logcat -d -b crash | Select-String $app; Check 'the app never crashed' (-not $crash); if ($crash) { Adb logcat -d -b crash | Select-Object -Last 25 }
} finally {
    Adb shell settings put system user_rotation $turn; Adb shell settings put system accelerometer_rotation $auto
    Adb uninstall $app | Out-Null; Adb reverse --remove tcp:48812; Adb shell rm -f /data/local/tmp/rd-ui.png
    foreach ($i in $mine + $deck) { if ($i) { Stop-Process -Id $i -Force -ErrorAction SilentlyContinue } }
    Get-CimInstance Win32_Process -Filter "Name='msedge.exe' or Name='notepad.exe' or Name='vlc.exe'" | Where-Object { $_.CommandLine -like "*$tmp*" } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    for ($i = 0; $i -lt 10 -and (Test-Path $tmp); $i++) { Start-Sleep -Milliseconds 500; Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue }
}
"{0}, {1:n0} seconds" -f $(if ($bad) { "$bad WRONG" } else { 'ALL GOOD' }), $watch.Elapsed.TotalSeconds
