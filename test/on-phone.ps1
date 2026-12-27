# Checks the shrunk app code on a connected phone (USB debugging on). Leaves nothing behind there.
# Needs test\pairing.png, which test\run.ps1 makes.
$ErrorActionPreference = 'Stop'; . "$PSScriptRoot\hidden.ps1"
$root = Split-Path $PSScriptRoot; $jdk = (Get-ChildItem "$root\.tools\jdk" -Directory | Select-Object -First 1).FullName
$bt = (Get-ChildItem "$root\.tools\sdk\build-tools" -Directory | Select-Object -Last 1).FullName; $adb = "$root\.tools\sdk\platform-tools\adb.exe"
$android = "$root\.tools\sdk\platforms\android-35\android.jar"; $zxing = "$root\.tools\dl\zxing-core.jar"
$tmp = Join-Path $env:TEMP "red-deck-phone-$PID"; New-Item -ItemType Directory "$tmp\c", "$tmp\d", "$tmp\f" | Out-Null; $deck = 0
try {
    $src = "$root\phone\src\com\rsevora\reddeck"
    & "$jdk\bin\javac.exe" -d "$tmp\f" "$PSScriptRoot\onphone\Frame.java"; & "$jdk\bin\java.exe" -cp "$tmp\f" Frame "$PSScriptRoot\pairing.png" "$tmp\frame.y"
    & "$jdk\bin\javac.exe" -nowarn -Xlint:-options -source 11 -target 11 -cp "$android;$zxing" -d "$tmp\c" "$src\QrText.java" "$src\Link.java" "$PSScriptRoot\onphone\SelfTest.java"
    & "$jdk\bin\jar.exe" cf "$tmp\t.jar" -C "$tmp\c" .
    '-keep class com.rsevora.reddeck.SelfTest { public static void main(java.lang.String[]); }' | Out-File -Encoding ascii "$tmp\k.txt"
    & "$jdk\bin\java.exe" -Xmx512m -cp "$bt\lib\d8.jar" com.android.tools.r8.R8 --release --min-api 28 --lib $android --pg-conf "$tmp\k.txt" --pg-conf "$root\phone\keep.txt" --output "$tmp\d" "$tmp\t.jar" $zxing
    & "$jdk\bin\jar.exe" cfM "$tmp\p.jar" -C "$tmp\d" classes.dex
    $deck = [Hidden]::Start("`"$root\pc\target\debug\RedDeck.exe`" --port 48811 --dir `"$tmp\data`" --vlcrc `"$tmp\none`" --films `"$tmp`" --pair-file `"$tmp\qr.txt`"")
    for ($i = 0; $i -lt 50 -and -not (Test-Path "$tmp\qr.txt"); $i++) { Start-Sleep -Milliseconds 200 }; Start-Sleep 1
    & $adb shell mkdir -p /data/local/tmp/red-deck
    foreach ($f in 'frame.y', 'p.jar', 'qr.txt') { & $adb push "$tmp\$f" /data/local/tmp/red-deck/ | Out-Null }
    & $adb reverse tcp:48812 tcp:48812 | Out-Null
    & $adb shell 'cd /data/local/tmp/red-deck; CLASSPATH=p.jar app_process / com.rsevora.reddeck.SelfTest frame.y qr.txt'
} finally {
    if ($deck) { Stop-Process -Id $deck -Force -ErrorAction SilentlyContinue }
    & $adb reverse --remove tcp:48812; & $adb shell rm -rf /data/local/tmp/red-deck /data/local/tmp/rd-frame.y /data/local/tmp/rd-r8.jar /data/local/tmp/rd-d8.jar
    Start-Sleep -Milliseconds 400; Remove-Item -Recurse -Force $tmp
}
