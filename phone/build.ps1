# Builds the phone app with Google's command line tools only. Result: phone\out\RedDeck.apk
# -Preview: a copy under another name for test\ui.ps1, with a painted picture instead of the camera.
param([switch]$Preview)
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot; $tools = Join-Path (Split-Path $here) '.tools'; $out = Join-Path $here $(if ($Preview) { 'out\preview' } else { 'out' })
$jdk = (Get-ChildItem "$tools\jdk" -Directory | Select-Object -First 1).FullName
$bt = (Get-ChildItem "$tools\sdk\build-tools" -Directory | Select-Object -Last 1).FullName
$android = "$tools\sdk\platforms\android-35\android.jar"; $zxing = "$tools\dl\zxing-core.jar"
function Invoke-Step($what, $exe, $list) { & $exe @list; if ($LASTEXITCODE) { throw "$what failed" } }
if (Test-Path $out) { Remove-Item -Recurse -Force $out }
New-Item -ItemType Directory "$out\classes", "$out\dex" | Out-Null
$manifest = "$here\AndroidManifest.xml"
if ($Preview) {
    # The test copy also tells the test what is on the screen.
    $x = [IO.File]::ReadAllText($manifest).Replace('</application>', '<provider android:name="com.rsevora.reddeck.Probe" android:authorities="com.rsevora.reddeck.preview.probe" android:exported="false" /></application>')
    $manifest = "$out\AndroidManifest.xml"; [IO.File]::WriteAllText($manifest, $x)
}

Invoke-Step 'resources' "$bt\aapt2.exe" @('compile', '--dir', "$here\res", '-o', "$out\res.zip")
Invoke-Step 'package' "$bt\aapt2.exe" @('link', '-o', "$out\base.apk", '-I', $android, '--manifest', $manifest,
    '--min-sdk-version', '28', '--target-sdk-version', '35', '--version-code', '16', '--version-name', '0.10.0',
    '--rename-manifest-package', $(if ($Preview) { 'com.rsevora.reddeck.preview' } else { 'com.rsevora.reddeck' }), '--proguard', "$out\keep.txt", '-A', "$here\assets", '--java', "$out\gen", "$out\res.zip")
$src = Get-ChildItem "$here\src", "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName
if ($Preview) { $src = @($src | Where-Object { $_ -notlike '*\ScanView.java' }) + @(Get-ChildItem "$here\..\test\onphone\preview" -Filter *.java | ForEach-Object FullName) }
Invoke-Step 'javac' "$jdk\bin\javac.exe" (@('-J-Xmx384m', '-nowarn', '-Xlint:-options', '-source', '11', '-target', '11', '-classpath', "$android;$zxing", '-d', "$out\classes") + $src)
Invoke-Step 'jar' "$jdk\bin\jar.exe" @('cf', "$out\app.jar", '-C', "$out\classes", '.')
Invoke-Step 'shrink' "$jdk\bin\java.exe" @('-Xmx512m', '-cp', "$bt\lib\d8.jar", 'com.android.tools.r8.R8', '--release', '--min-api', '28',
    '--lib', $android, '--pg-conf', "$out\keep.txt", '--pg-conf', "$here\keep.txt", '--output', "$out\dex", "$out\app.jar", $zxing)
Copy-Item "$out\base.apk" "$out\plain.apk"
Invoke-Step 'add code' "$jdk\bin\jar.exe" @('uf0M', "$out\plain.apk", '-C', "$out\dex", 'classes.dex')
Invoke-Step 'align' "$bt\zipalign.exe" @('-f', '-p', '4', "$out\plain.apk", "$out\aligned.apk")

# The signing key stays on this PC, outside the project. Updates need the same key.
$keys = "$env:LOCALAPPDATA\Red Deck signing"
if (-not (Test-Path "$keys\phone.keystore")) {
    New-Item -ItemType Directory -Force $keys | Out-Null
    $b = New-Object byte[] 24; $rng = [Security.Cryptography.RandomNumberGenerator]::Create(); $rng.GetBytes($b)
    $new = ([BitConverter]::ToString($b) -replace '-', '').ToLower()
    ConvertTo-SecureString $new -AsPlainText -Force | ConvertFrom-SecureString | Out-File -Encoding ascii "$keys\password.dat"
    $env:RD_PASS = $new
    Invoke-Step 'new key' "$jdk\bin\keytool.exe" @('-genkeypair', '-keystore', "$keys\phone.keystore", '-storepass:env', 'RD_PASS', '-alias', 'reddeck',
        '-keyalg', 'EC', '-groupname', 'secp256r1', '-validity', '10000', '-dname', 'CN=Red Deck')
}
$sec = Get-Content "$keys\password.dat" | ConvertTo-SecureString
$env:RD_PASS = (New-Object Net.NetworkCredential('', $sec)).Password
try {
    Invoke-Step 'sign' "$jdk\bin\java.exe" @('-Xmx256m', '-jar', "$bt\lib\apksigner.jar", 'sign', '--ks', "$keys\phone.keystore", '--ks-pass', 'env:RD_PASS',
        '--min-sdk-version', '28', '--out', "$out\RedDeck.apk", "$out\aligned.apk")
} finally { $env:RD_PASS = $null }
Invoke-Step 'check' "$jdk\bin\java.exe" @('-Xmx256m', '-jar', "$bt\lib\apksigner.jar", 'verify', "$out\RedDeck.apk")
"built $out\RedDeck.apk ({0:n0} KB)" -f ((Get-Item "$out\RedDeck.apk").Length / 1KB)
