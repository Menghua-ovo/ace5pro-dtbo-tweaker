# ============================================================================
# a5p dtbo tool - manual build (no Gradle)
# aapt2 compile -> link -> javac -> d8 -> package -> zipalign -> apksigner
#
# 签名口令与密钥路径必须来自环境变量：
#   $env:KS_PASS   keystore / key 口令（必需）
#   $env:KS_PATH   keystore 路径（可选，默认仓库根目录 keystore.jks）
# 仅显式传 -InitKeystore 且 keystore 不存在时才允许初始化新密钥。
# ============================================================================
param(
    [switch]$InitKeystore
)
$ErrorActionPreference = 'Stop'

$ROOT  = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$APP   = Join-Path $ROOT 'app'
$DIST  = Join-Path $ROOT 'dist'
$SDK   = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
         elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
         else { 'D:\android-sdk' }
$BT    = Join-Path $SDK 'build-tools\34.0.0'
$AJAR  = Join-Path $SDK 'platforms\android-34\android.jar'
$JDK   = if ($env:JAVA_HOME) { $env:JAVA_HOME.TrimEnd('\') }
         else { 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot' }
$JAVAC   = Join-Path $JDK 'bin\javac.exe'
$KEYTOOL = Join-Path $JDK 'bin\keytool.exe'
$KS    = if ($env:KS_PATH) { $env:KS_PATH } else { Join-Path $ROOT 'keystore.jks' }
$ALIAS = 'a5pdtbo'
$LIBS  = Join-Path $ROOT 'libs'

if (-not $env:KS_PASS) {
    throw '缺少环境变量 KS_PASS（签名口令）；已拒绝使用任何内置默认口令'
}
if (-not (Test-Path $KS) -and -not $InitKeystore) {
    throw "缺少 keystore：$KS。请设置 KS_PATH，或显式传 -InitKeystore 初始化新密钥"
}

$env:JAVA_HOME = $JDK

foreach ($p in @($BT, $AJAR, $JAVAC, $KEYTOOL)) {
    if (-not (Test-Path $p)) { throw "missing dependency: $p" }
}

# aapt2 不认非 ASCII 路径：所有编译产物放到纯 ASCII 临时目录
$ASCBASE = $null
$candidates = @()
if ($env:TEMP) { $candidates += $env:TEMP }
if ($env:PUBLIC) { $candidates += $env:PUBLIC }
if ($env:SystemDrive) { $candidates += (Join-Path $env:SystemDrive 'Temp') }
foreach ($c in $candidates) {
    if (-not $c) { continue }
    if ($c -notmatch '^[\x20-\x7E]+$') { continue }
    if (-not (Test-Path $c)) { continue }
    $tryDir = Join-Path $c ('a5p_dtbo_build_' + $PID)
    try {
        if (Test-Path $tryDir) { Remove-Item $tryDir -Recurse -Force }
        New-Item -ItemType Directory -Path $tryDir -Force | Out-Null
        $ASCBASE = $tryDir
        break
    } catch { }
}
if (-not $ASCBASE) {
    throw '找不到可用的纯 ASCII 临时目录（aapt2 不支持非 ASCII 路径）'
}
if ($ASCBASE -notmatch '^[\x20-\x7E]+$') {
    throw "临时目录不是纯 ASCII：$ASCBASE"
}

try {
$BUILD = Join-Path $ASCBASE 'build'
if (Test-Path $BUILD) { Remove-Item $BUILD -Recurse -Force }
New-Item -ItemType Directory -Path $BUILD, $DIST, "$BUILD\gen", "$BUILD\classes", "$BUILD\dex" -Force | Out-Null

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }
function Assert-LastExit($what) {
    if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}

# --- copy sources to build directory ---
$APPPREP = Join-Path $BUILD 'app'
Step 'preprocess sources'
$pyCmd = $null
if ($env:PYTHON -and (Test-Path $env:PYTHON)) {
    $pyCmd = $env:PYTHON
} else {
    foreach ($cand in @('python', 'python3', 'py')) {
        $cmdObj = Get-Command $cand -ErrorAction SilentlyContinue
        if ($cmdObj -and $cmdObj.Source -and ($cmdObj.Source -notlike '*\WindowsApps\*')) {
            $pyCmd = $cmdObj.Source
            break
        }
    }
}
if ($pyCmd) {
    & $pyCmd (Join-Path $ROOT 'prep.py') $APP $APPPREP
    Assert-LastExit 'prep.py'
} elseif (Get-Command wsl.exe -ErrorAction SilentlyContinue) {
    $toWsl = {
        param([string]$winPath)
        $full = [System.IO.Path]::GetFullPath($winPath)
        $drv = $full.Substring(0, 1).ToLowerInvariant()
        $rest = $full.Substring(2).Replace('\', '/')
        return "/mnt/$drv$rest"
    }
    $wPrep = & $toWsl (Join-Path $ROOT 'prep.py')
    $wApp  = & $toWsl $APP
    $wOut  = & $toWsl $APPPREP
    & wsl.exe -- python3 $wPrep $wApp $wOut
    Assert-LastExit 'prep.py (via WSL python3)'
} else {
    throw '未找到可用的 Python 3 解释器（也未检测到 WSL python3）；请安装 Python 3 或通过 $env:PYTHON 指定路径'
}

# --- version from AndroidManifest.xml (single source of truth) ---
$manifestPath = Join-Path $APP 'AndroidManifest.xml'
$manifestText = [System.IO.File]::ReadAllText($manifestPath, [System.Text.Encoding]::UTF8)
$mCode = [regex]::Match($manifestText, 'android:versionCode\s*=\s*"(\d+)"')
$mName = [regex]::Match($manifestText, 'android:versionName\s*=\s*"([^"]+)"')
if (-not $mCode.Success) { throw 'AndroidManifest.xml 缺少 versionCode' }
if (-not $mName.Success) { throw 'AndroidManifest.xml 缺少 versionName' }
$versionCode = $mCode.Groups[1].Value
$versionName = $mName.Groups[1].Value
Write-Host "    version: $versionName ($versionCode)"

Step 'aapt2 compile resources'
& "$BT\aapt2.exe" compile --dir "$APPPREP\res" -o "$BUILD\res.zip"
Assert-LastExit 'aapt2 compile'

Step 'aapt2 link manifest + resources + assets'
& "$BT\aapt2.exe" link `
    -o "$BUILD\base.apk" `
    -I $AJAR `
    --manifest "$APPPREP\AndroidManifest.xml" `
    -R "$BUILD\res.zip" `
    -A "$APPPREP\assets" `
    --java "$BUILD\gen" `
    --min-sdk-version 29 `
    --target-sdk-version 34 `
    --version-code $versionCode `
    --version-name $versionName `
    --auto-add-overlay
Assert-LastExit 'aapt2 link'

Step 'javac'
$srcs = @()
$srcs += Get-ChildItem "$APPPREP\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$srcs += Get-ChildItem "$BUILD\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$jars = @()
if (Test-Path $LIBS) { $jars = @(Get-ChildItem $LIBS -Filter *.jar | ForEach-Object { $_.FullName }) }
$JARCP = ($jars -join ';')
Write-Host "    source files: $($srcs.Count)   jars: $($jars.Count)"
& $JAVAC -encoding UTF-8 -source 8 -target 8 -nowarn `
    -bootclasspath $AJAR -classpath "$AJAR;$JARCP" `
    -d "$BUILD\classes" $srcs
Assert-LastExit 'javac'

Step 'd8 -> dex'
$classes = Get-ChildItem "$BUILD\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --lib $AJAR --min-api 29 --output "$BUILD\dex" $classes $jars
Assert-LastExit 'd8'
if (-not (Test-Path "$BUILD\dex\classes.dex")) { throw 'd8 failed: 未生成 classes.dex' }

Step 'inject classes.dex into apk'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = "$BUILD\base.apk"
$zip = [System.IO.Compression.ZipFile]::Open($apk, 'Update')
$old = $zip.Entries | Where-Object { $_.FullName -eq 'classes.dex' }
if ($old) { $old.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
    $zip, "$BUILD\dex\classes.dex", 'classes.dex',
    [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
$zip.Dispose()

Step 'zipalign'
& "$BT\zipalign.exe" -f -p 4 $apk "$BUILD\aligned.apk"
Assert-LastExit 'zipalign'
if (-not (Test-Path "$BUILD\aligned.apk")) { throw 'zipalign failed' }

if (-not (Test-Path $KS)) {
    if (-not $InitKeystore) {
        throw "缺少 keystore：$KS。请设置 KS_PATH，或显式传 -InitKeystore 初始化新密钥"
    }
    Step 'generate keystore'
    & $KEYTOOL -genkeypair -v `
        -keystore $KS `
        -storepass:env KS_PASS `
        -keypass:env KS_PASS `
        -alias $ALIAS -keyalg RSA -keysize 2048 -validity 10950 `
        -dname 'CN=Menghua, OU=a5p, O=Menghua, L=CN, ST=CN, C=CN'
    Assert-LastExit 'keytool'
    if (-not (Test-Path $KS)) { throw 'keytool failed' }
}

Step 'apksigner'
$signed = Join-Path $BUILD 'signed.apk'
if (Test-Path $signed) { Remove-Item $signed -Force }
& "$BT\apksigner.bat" sign `
    --ks $KS --ks-pass "env:KS_PASS" --key-pass "env:KS_PASS" `
    --ks-key-alias $ALIAS `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
    --out $signed "$BUILD\aligned.apk"
Assert-LastExit 'apksigner sign'
if (-not (Test-Path $signed)) { throw 'apksigner failed' }

Step 'verify'
& "$BT\apksigner.bat" verify --print-certs $signed
Assert-LastExit 'apksigner verify'

$outName = 'menghua-ovo-ace5pro-dtbo-tweaker-v' + $versionName + '.apk'
$outApk = Join-Path $DIST $outName
if (Test-Path $outApk) { Remove-Item $outApk -Force }
Copy-Item -Path $signed -Destination $outApk -Force

$f = Get-Item $outApk
Write-Host "`nBUILD OK" -ForegroundColor Green
Write-Host "  $($f.FullName)"
Write-Host "  size: $([math]::Round($f.Length/1KB,1)) KB"
} finally {
    if ($ASCBASE -and (Test-Path -LiteralPath $ASCBASE)) {
        Remove-Item -LiteralPath $ASCBASE -Recurse -Force -ErrorAction SilentlyContinue
    }
}
