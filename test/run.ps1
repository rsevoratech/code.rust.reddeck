# Runs Red Deck on a hidden desktop and plays the phone against it. Takes about a minute.
param([string]$Exe = "$PSScriptRoot\..\pc\target\debug\RedDeck.exe", [string]$Tls = "TLSv1.2")
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot; $jdk = (Get-ChildItem "$root\.tools\jdk" -Directory | Select-Object -First 1).FullName
$tmp = Join-Path $env:TEMP "red-deck-run-$PID"; New-Item -ItemType Directory $tmp | Out-Null
. "$PSScriptRoot\hidden.ps1"
# two minutes of silence
$n = 8000 * 120; $w = New-Object IO.BinaryWriter ([IO.File]::Create("$tmp\silence.wav"))
$w.Write([Text.Encoding]::ASCII.GetBytes('RIFF')); $w.Write([int](36 + $n)); $w.Write([Text.Encoding]::ASCII.GetBytes('WAVEfmt '))
$w.Write(16); $w.Write([int16]1); $w.Write([int16]1); $w.Write(8000); $w.Write(8000); $w.Write([int16]1); $w.Write([int16]8)
$w.Write([Text.Encoding]::ASCII.GetBytes('data')); $w.Write([int]$n); $b = New-Object byte[] $n; for ($i = 0; $i -lt $n; $i++) { $b[$i] = 128 }; $w.Write($b); $w.Close()
New-Item -ItemType Directory "$tmp\films" | Out-Null; $s = [IO.File]::Open("$tmp\films\Test.Film.2020.1080p.mkv", "Create"); $h = [IO.File]::ReadAllBytes("$tmp\silence.wav")[0..43]
[BitConverter]::GetBytes([int]32000000).CopyTo($h, 40); [BitConverter]::GetBytes([int]32000036).CopyTo($h, 4); $s.Write($h, 0, 44); $q = New-Object byte[] 1000000; for ($i = 0; $i -lt 1000000; $i++) { $q[$i] = 128 }; for ($i = 0; $i -lt 32; $i++) { $s.Write($q, 0, 1000000) }; $s.Close()
"extraintf=http`nhttp-host=127.0.0.1`nhttp-port=48815`nhttp-password=test-only`n" | Out-File -Encoding ascii "$tmp\vlcrc"
$mine = @()
try {
    $java = Start-Process -PassThru -Wait -NoNewWindow "$jdk\bin\javac.exe" -ArgumentList '-nowarn', '-d', "`"$tmp`"", '-cp', "`"$root\.tools\dl\json-test.jar;$root\.tools\dl\zxing-core.jar`"", "`"$root\phone\src\com\rsevora\reddeck\Link.java`"", "`"$PSScriptRoot\com\rsevora\reddeck\TestPhone.java`"", "`"$root\phone\src\com\rsevora\reddeck\QrText.java`"", "`"$PSScriptRoot\com\rsevora\reddeck\ReadPicture.java`""
    if ($java.ExitCode) { throw 'the test phone does not compile' }
    $mine += [Hidden]::Start("`"$env:ProgramFiles\VideoLAN\VLC\vlc.exe`" -I dummy --dummy-quiet --no-one-instance --ignore-config --extraintf http --http-host 127.0.0.1 --http-port 48815 --http-password test-only --aout directsound --loop `"$tmp\silence.wav`"")
    # Windows lists a player only when it runs on the normal desktop; it has no window.
    $mine += (Start-Process -PassThru -WindowStyle Hidden powershell.exe -ArgumentList "-NoProfile", "-ExecutionPolicy", "Bypass", "-File", "`"$PSScriptRoot\player.ps1`"", "`"$tmp\silence.wav`"").Id
    $deck = [Hidden]::Start("`"$Exe`" --port 48811 --dir `"$tmp\data`" --vlcrc `"$tmp\vlcrc`" --films `"$tmp\films`" --only powershell.exe --hand `"$tmp\hand.txt`" --pair-file `"$tmp\qr.txt`""); $mine += $deck
    for ($i = 0; $i -lt 50 -and -not (Test-Path "$tmp\qr.txt"); $i++) { Start-Sleep -Milliseconds 200 }
    Start-Sleep 2
    & "$jdk\bin\java.exe" -Xmx64m "-Djdk.tls.client.protocols=$Tls" -cp "$tmp;$root\.tools\dl\json-test.jar" com.rsevora.reddeck.TestPhone "$tmp\qr.txt" $deck
    $d = Get-Process -Id $deck; "PC program still running: {0}; {1:n1} MB; {2} threads" -f (-not $d.HasExited), ($d.PrivateMemorySize64 / 1MB), $d.Threads.Count
    "window: " + [Hidden]::Picture("$root\test\window.png", 0)
    $c = (Get-Process -Id $deck).TotalProcessorTime; Start-Sleep 8; $d = Get-Process -Id $deck
    "with no phone: {0:n1} MB own memory, {1:n2} % of one processor core" -f ($d.PrivateMemorySize64 / 1MB), (($d.TotalProcessorTime - $c).TotalSeconds / 8 * 100)
    "pairing: " + [Hidden]::Picture("$root\test\pairing.png", 101)
    & "$jdk\bin\java.exe" -Xmx64m -cp "$tmp;$root\.tools\dl\json-test.jar;$root\.tools\dl\zxing-core.jar" com.rsevora.reddeck.ReadPicture "$root\test\pairing.png"
} finally {
    foreach ($id in $mine) { Stop-Process -Id $id -Force -ErrorAction SilentlyContinue }
    Start-Sleep -Milliseconds 500; Remove-Item -Recurse -Force $tmp
}
