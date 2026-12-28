# Tries apps, windows and browser tabs on a hidden desktop, with an Edge profile of its own. About half a minute.
param([string]$Exe = "$PSScriptRoot\..\pc\target\debug\RedDeck.exe")
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot; $jdk = (Get-ChildItem "$root\.tools\jdk" -Directory | Select-Object -First 1).FullName
$tmp = Join-Path $env:TEMP "red-deck-desk-$PID"; New-Item -ItemType Directory "$tmp\pins", "$tmp\films" | Out-Null
. "$PSScriptRoot\hidden.ps1"
$edge = @("${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe", "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
$deck = 0
try {
    $l = (New-Object -ComObject WScript.Shell).CreateShortcut("$tmp\pins\Test pad.lnk"); $l.TargetPath = "$env:SystemRoot\System32\notepad.exe"; $l.Save()
    '<title>First page - Test site</title>one' | Out-File -Encoding ascii "$tmp\one.html"; '<title>Second page - Test site</title>two' | Out-File -Encoding ascii "$tmp\two.html"
    "" | Out-File "$tmp\vlcrc"
    New-Item -ItemType Directory "$tmp\data\shortcuts" | Out-Null
    "First | https://example.com/first | First page`nSecond | https://example.com/second | Second page`nElsewhere | https://example.com/else?a=1&b=2`nShop | https://www.shop.test/ | Never in a title`nNo page | file:///c:/windows/system32/calc.exe" | Out-File -Encoding utf8 "$tmp\data\shortcuts.txt"
    Add-Type -AssemblyName System.Drawing; $s = [IO.File]::Create("$tmp\data\shortcuts\First.ico"); [Drawing.SystemIcons]::Shield.Save($s); $s.Close()
    & "$jdk\bin\javac.exe" -nowarn -d $tmp -cp "$root\.tools\dl\json-test.jar;$root\.tools\dl\zxing-core.jar" "$root\phone\src\com\rsevora\reddeck\Link.java" "$PSScriptRoot\com\rsevora\reddeck\TestPhone.java" "$PSScriptRoot\com\rsevora\reddeck\TestDesk.java" "$PSScriptRoot\com\rsevora\reddeck\TestAim.java" "$PSScriptRoot\com\rsevora\reddeck\TestShelves.java" "$root\phone\src\com\rsevora\reddeck\Shelves.java" "$root\phone\src\com\rsevora\reddeck\Aim.java" "$root\phone\src\com\rsevora\reddeck\Eye.java"
    if ($LASTEXITCODE) { throw 'the test phone does not compile' }
    [void][Hidden]::Start("`"$edge`" --user-data-dir=`"$tmp\edge`" --no-first-run --no-default-browser-check --disable-extensions --disable-sync --disable-gpu --mute-audio `"$tmp\one.html`" `"$tmp\two.html`" http://shop.test/orders --host-resolver-rules=`"MAP shop.test 127.0.0.1:9`"")
    $deck = [Hidden]::Start("`"$Exe`" --port 48821 --dir `"$tmp\data`" --vlcrc `"$tmp\vlcrc`" --films `"$tmp\films`" --pins `"$tmp\pins`" --opened `"$tmp\opened.txt`" --hand `"$tmp\hand.txt`" --pair-file `"$tmp\qr.txt`"")
    # A private window beside the others; nothing of it may reach the phone. Edge drops one of two windows that start
    # at the same moment, so it waits until the first has opened its tabs.
    for ($i = 0; $i -lt 60 -and -not (Get-ChildItem "$tmp\edge\Default\Sessions\Tabs_*", "$tmp\edge\Default\Sessions\Session_*" -ErrorAction SilentlyContinue); $i++) { Start-Sleep -Milliseconds 200 }; Start-Sleep 2
    '<title>Secret page</title>three' | Out-File -Encoding ascii "$tmp\three.html"
    [void][Hidden]::Start("`"$edge`" --user-data-dir=`"$tmp\edge`" --inprivate `"$tmp\three.html`"")
    for ($i = 0; $i -lt 50 -and -not (Test-Path "$tmp\qr.txt"); $i++) { Start-Sleep -Milliseconds 200 }; Start-Sleep 1
    [void][Hidden]::Picture("$PSScriptRoot\window.png", 108) # allows the remote
    & "$jdk\bin\java.exe" -Xmx64m "-Djdk.tls.client.protocols=TLSv1.2" -cp "$tmp;$root\.tools\dl\json-test.jar" com.rsevora.reddeck.TestDesk "$tmp\qr.txt" "$tmp\opened.txt" "$tmp"
    Start-Sleep 1; '{0} a phone that leaves lets go of the button' -f $(if ((Get-Content "$tmp\hand.txt")[-1] -eq 'Up') { 'ok   ' } else { 'WRONG' })
    $d = Get-Process -Id $deck; "PC program: {0:n1} MB, {1:n0} ms of processor time" -f ($d.PrivateMemorySize64 / 1MB), $d.TotalProcessorTime.TotalMilliseconds
} finally {
    if ($deck) { Stop-Process -Id $deck -Force -ErrorAction SilentlyContinue }
    # Only what this test started: its own Edge profile, and children of its own Red Deck.
    Get-CimInstance Win32_Process -Filter "Name='msedge.exe' or Name='notepad.exe'" | Where-Object { $_.CommandLine -like "*$tmp*" -or ($deck -and $_.ParentProcessId -eq $deck) } | ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    for ($i = 0; $i -lt 10 -and (Test-Path $tmp); $i++) { Start-Sleep -Milliseconds 500; Remove-Item -Recurse -Force $tmp -ErrorAction SilentlyContinue }
}
