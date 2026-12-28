# Installs, updates and removes a test build on a hidden desktop, with folders and a corner of the registry of its
# own. The firewall is left alone, because changing it asks for approval on the screen.
param([string]$Exe = "$PSScriptRoot\..\pc\target\debug\RedDeck.exe")
$ErrorActionPreference = 'Stop'; . "$PSScriptRoot\hidden.ps1"
$tmp = Join-Path $env:TEMP "red-deck-setup-$PID"; New-Item -ItemType Directory "$tmp\local", "$tmp\roaming", "$tmp\from" | Out-Null
$reg = "Software\Red Deck test $PID"; $bad = 0; $keep = $env:LOCALAPPDATA, $env:APPDATA
$there = "$tmp\local\Programs\Red Deck\RedDeck.exe"; $link = "$tmp\roaming\Microsoft\Windows\Start Menu\Programs\Red Deck.lnk"
$run = "HKCU:\$reg\Software\Microsoft\Windows\CurrentVersion\Run"; $list = "HKCU:\$reg\Software\Microsoft\Windows\CurrentVersion\Uninstall\Red Deck"
function Check($what, $ok) { if (-not $ok) { $script:bad++ }; '{0} {1}' -f $(if ($ok) { 'ok   ' } else { 'WRONG' }), $what }
function Until($ms, $test) { $t = [Diagnostics.Stopwatch]::StartNew(); while ($t.ElapsedMilliseconds -lt $ms) { if (& $test) { return $true }; Start-Sleep -Milliseconds 150 }; $false }
function Running { Get-CimInstance Win32_Process -Filter "Name='RedDeck.exe'" | Where-Object { $_.ExecutablePath -like "$tmp\*" } }
function Value($key, $name) { (Get-ItemProperty $key -ErrorAction SilentlyContinue).$name }
function Deck($exe, $what) { $id = [Hidden]::Start("`"$exe`" $what --quiet --port 48831 --vlcrc `"$tmp\vlcrc`" --registry `"$reg`" --firewall none"); $p = Get-Process -Id $id -ErrorAction SilentlyContinue; if ($p) { [void]$p.WaitForExit(20000) } }
$rc = "[core]`r`n#extraintf=`r`n#http-host=`r`nvolume-step=5`r`n#http-port=8080`r`n#http-password=`r`n"
try {
    [IO.File]::WriteAllText("$tmp\vlcrc", $rc); Copy-Item $Exe "$tmp\from\RedDeck.exe"
    $env:LOCALAPPDATA = "$tmp\local"; $env:APPDATA = "$tmp\roaming"
    Deck "$tmp\from\RedDeck.exe" '--install'
    Check 'the installed copy runs from its own folder' (Until 8000 { $r = @(Running); $r.Count -eq 1 -and $r[0].ExecutablePath -eq $there })
    Check 'the Start menu leads to it' ((Test-Path $link) -and (New-Object -ComObject WScript.Shell).CreateShortcut($link).TargetPath -eq $there)
    Check 'it starts with Windows, without a window' ((Value $run 'Red Deck') -eq "`"$there`" --quiet")
    Check 'Windows lists it with a way to remove it' ((Value $list 'DisplayName') -eq 'Red Deck' -and (Value $list 'UninstallString') -eq "`"$there`" --uninstall" -and (Value $list 'EstimatedSize') -gt 500)
    Check 'the VLC link is on' (Until 5000 { [IO.File]::ReadAllText("$tmp\vlcrc") -match '(?m)^extraintf=http' })
    [void](Until 5000 { Test-Path "$tmp\local\Red Deck\red-deck.dat" }); $data = (Get-FileHash "$tmp\local\Red Deck\red-deck.dat").Hash

    $first = @(Running)[0].ProcessId; Remove-ItemProperty $run 'Red Deck'
    Deck "$tmp\from\RedDeck.exe" '--install'
    Check 'an update replaces the running one' (Until 8000 { $r = @(Running); $r.Count -eq 1 -and $r[0].ProcessId -ne $first -and $r[0].ExecutablePath -eq $there })
    Check 'an update keeps the pairing' ((Get-FileHash "$tmp\local\Red Deck\red-deck.dat").Hash -eq $data)
    Check 'an update does not turn starting with Windows on again' (-not (Value $run 'Red Deck'))
    Check 'nothing half done is left' (-not (Test-Path "$tmp\local\Programs\Red Deck\RedDeck.new"))

    New-Item -ItemType Directory "$tmp\local\Red Deck\tv\EBWebView" -Force | Out-Null; 'sign-in' | Out-File "$tmp\local\Red Deck\tv\EBWebView\x"
    New-Item -ItemType Directory "$tmp\local\Red Deck signing" | Out-Null; 'key' | Out-File "$tmp\local\Red Deck signing\key"
    Deck $there '--uninstall'
    Check 'removing closes it' (Until 8000 { @(Running).Count -eq 0 })
    Check 'the program folder goes away' (Until 10000 { -not (Test-Path "$tmp\local\Programs\Red Deck") })
    Check 'so do the Start menu entry, the list entry and the settings' (-not (Test-Path $link) -and -not (Test-Path $list) -and -not (Test-Path "$tmp\local\Red Deck"))
    Check 'VLC has its old settings again' ([IO.File]::ReadAllText("$tmp\vlcrc") -ceq $rc)
    Check 'the folder with the signing key stays' (Test-Path "$tmp\local\Red Deck signing\key")
} finally {
    $env:LOCALAPPDATA, $env:APPDATA = $keep
    Running | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Remove-Item "HKCU:\$reg" -Recurse -Force -ErrorAction SilentlyContinue
    for ($i = 0; $i -lt 10 -and (Test-Path $tmp); $i++) { Start-Sleep -Milliseconds 500; Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue }
}
if ($bad) { "$bad WRONG" } else { 'ALL GOOD' }
