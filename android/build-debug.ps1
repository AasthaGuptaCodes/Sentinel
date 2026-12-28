param(
    [string]$Jdk = $env:JAVA_HOME,
    [string]$Sdk = $env:ANDROID_HOME,
    [string]$SigningKey
)

$ErrorActionPreference = 'Stop'
$toolsCache = Join-Path ([System.IO.Path]::GetTempPath()) 'sentinel-android-build-tools'
if (-not $Jdk) {
    $cached = Get-ChildItem -LiteralPath (Join-Path $toolsCache 'jdk17') -Directory -ErrorAction SilentlyContinue | Select-Object -First 1
    $Jdk = $cached.FullName
}
if (-not $Sdk) { $Sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
if (-not $SigningKey) { $SigningKey = Join-Path $toolsCache 'debug.p12' }
if (-not $Jdk -or -not (Test-Path -LiteralPath (Join-Path $Jdk 'bin\javac.exe'))) {
    throw 'Set JAVA_HOME or pass -Jdk with a JDK 17 path.'
}
$env:JAVA_HOME = $Jdk
$platform = Join-Path $Sdk 'platforms\android-36.1\android.jar'
$buildTools = Join-Path $Sdk 'build-tools\36.1.0'
if (-not (Test-Path -LiteralPath $platform) -or -not (Test-Path -LiteralPath $buildTools)) {
    throw 'Install the Android 36.1 SDK platform and 36.1.0 build tools.'
}
if (-not (Test-Path -LiteralPath $SigningKey)) {
    throw 'Supply the existing PKCS12 debug key with -SigningKey. Updates require the same signing certificate.'
}

function Invoke-BuildTool {
    param([string]$Program, [string[]]$Arguments)
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build step failed: $Program" }
}

$app = Join-Path $PSScriptRoot 'app'
$configuration = Get-Content -LiteralPath (Join-Path $app 'build.gradle') -Raw
$versionCode = [regex]::Match($configuration, 'versionCode\s+(\d+)').Groups[1].Value
$versionName = [regex]::Match($configuration, "versionName\s+'([^']+)'").Groups[1].Value
if (-not $versionCode -or -not $versionName) { throw 'Could not read the Android version.' }

$stage = Join-Path (Join-Path $app 'build\local') ([guid]::NewGuid().ToString('N'))
$classes = Join-Path $stage 'classes'
$testClasses = Join-Path $stage 'test-classes'
$dex = Join-Path $stage 'dex'
$output = Join-Path $app 'build\outputs\apk\debug'
foreach ($directory in @($classes, $testClasses, $dex, $output)) {
    New-Item -ItemType Directory -Force -Path $directory | Out-Null
}
$javac = Join-Path $Jdk 'bin\javac.exe'
$java = Join-Path $Jdk 'bin\java.exe'
$jar = Join-Path $Jdk 'bin\jar.exe'
$aapt = Join-Path $buildTools 'aapt2.exe'
$signer = Join-Path $buildTools 'apksigner.bat'
$sources = Get-ChildItem -LiteralPath (Join-Path $app 'src\main\java') -Recurse -Filter '*.java' |
    Select-Object -ExpandProperty FullName
Invoke-BuildTool $javac (@('-encoding', 'UTF-8', '--release', '11', '-cp', $platform, '-d', $classes) + $sources)
$tests = Join-Path $PSScriptRoot 'tests\AndroidChecks.java'
Invoke-BuildTool $javac @('-encoding', 'UTF-8', '-cp', $classes, '-d', $testClasses, $tests)
Invoke-BuildTool $java @('-cp', "$classes$([IO.Path]::PathSeparator)$testClasses", 'app.sentinel.android.AndroidChecks')

$manifest = Join-Path $stage 'AndroidManifest.xml'
$main = Get-Content -Raw -LiteralPath (Join-Path $app 'src\main\AndroidManifest.xml')
$overlay = Get-Content -Raw -LiteralPath (Join-Path $app 'src\debug\AndroidManifest.xml')
$overlayConfig = [regex]::Match($overlay, 'android:networkSecurityConfig="[^"]+"').Value
if (-not $overlayConfig) { throw 'The debug USB network configuration was not found.' }
$main = $main.Replace('<manifest xmlns:', '<manifest package="app.sentinel.android" xmlns:')
$main = $main.Replace('android:allowBackup=', 'android:debuggable="true" ' + $overlayConfig + ' android:allowBackup=')
[IO.File]::WriteAllText($manifest, $main, [Text.UTF8Encoding]::new($false))
$classJar = Join-Path $stage 'classes.jar'
$mainResources = Join-Path $stage 'main-resources.zip'
$debugResources = Join-Path $stage 'debug-resources.zip'
$unsigned = Join-Path $stage 'unsigned.apk'
$aligned = Join-Path $stage 'aligned.apk'
$candidate = Join-Path $stage 'signed.apk'
$apk = Join-Path $output 'sentinel-handoff-debug.apk'
Invoke-BuildTool $jar @('--create', '--file', $classJar, '-C', $classes, '.')
Invoke-BuildTool (Join-Path $buildTools 'd8.bat') @('--lib', $platform, '--min-api', '31', '--output', $dex, $classJar)
Invoke-BuildTool $aapt @('compile', '--dir', (Join-Path $app 'src\main\res'), '-o', $mainResources)
Invoke-BuildTool $aapt @('compile', '--dir', (Join-Path $app 'src\debug\res'), '-o', $debugResources)
Invoke-BuildTool $aapt @('link', '-I', $platform, '--manifest', $manifest, '--min-sdk-version', '31', '--target-sdk-version', '34', '--version-code', $versionCode, '--version-name', $versionName, '-o', $unsigned, $mainResources, $debugResources)
Invoke-BuildTool $jar @('uf', $unsigned, '-C', $dex, 'classes.dex')
Invoke-BuildTool (Join-Path $buildTools 'zipalign.exe') @('-f', '4', $unsigned, $aligned)
Invoke-BuildTool $signer @('sign', '--ks', $SigningKey, '--ks-pass', 'pass:android', '--out', $candidate, $aligned)
$next = Invoke-BuildTool $signer @('verify', '--print-certs', $candidate) | Select-String 'certificate SHA-256 digest'
if (-not $next) { throw 'Could not verify the signing certificate.' }
if (Test-Path -LiteralPath $apk) {
    $old = Invoke-BuildTool $signer @('verify', '--print-certs', $apk) | Select-String 'certificate SHA-256 digest'
    if (-not $old -or $old.Line -ne $next.Line) { throw 'The previous APK was signed with a different key.' }
}
Copy-Item -LiteralPath $candidate -Destination $apk -Force
Write-Output "Signed Sentinel $versionName at $apk"
