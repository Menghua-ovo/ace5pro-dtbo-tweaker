# ============================================================================
# a5p dtbo tool - manual build (no Gradle)
# aapt2 compile -> link -> javac -> d8 -> package -> zipalign -> apksigner
# ============================================================================
param([string]$Variant = 'full')
$ErrorActionPreference = 'Continue'

$ROOT  = if ($PSScriptRoot) { $PSScriptRoot } else { (Get-Location).Path }
$APP   = Join-Path $ROOT 'app'
$BUILD = Join-Path $ROOT 'build'
$DIST  = Join-Path $ROOT 'dist'
$SDK   = if ($env:ANDROID_SDK_ROOT) { $env:ANDROID_SDK_ROOT }
         elseif ($env:ANDROID_HOME) { $env:ANDROID_HOME }
         else { 'D:\android-sdk' }
$BT    = Join-Path $SDK 'build-tools\34.0.0'
$AJAR  = Join-Path $SDK 'platforms\android-34\android.jar'
$JDK   = 'C:\Program Files\Microsoft\jdk-17.0.21.103-hotspot'
$JAVAC   = Join-Path $JDK 'bin\javac.exe'
$KEYTOOL = Join-Path $JDK 'bin\keytool.exe'
$KS    = Join-Path $ROOT 'keystore.jks'
$KS_PW = 'a5pdtbo2024'
$ALIAS = 'a5pdtbo'
$LIBS  = Join-Path $ROOT 'libs'

$env:JAVA_HOME = $JDK

foreach ($p in @($BT, $AJAR, $JAVAC)) {
    if (-not (Test-Path $p)) { throw "missing dependency: $p" }
}

if (Test-Path $BUILD) { Remove-Item $BUILD -Recurse -Force }
New-Item -ItemType Directory -Path $BUILD, $DIST, "$BUILD\gen", "$BUILD\classes", "$BUILD\dex" -Force | Out-Null

function Step($msg) { Write-Host "`n==> $msg" -ForegroundColor Cyan }

# --- preprocess sources for variant (strip FULL/CHARGE blocks) ---
$APPPREP = Join-Path $BUILD 'app'
$PYEXE = if ($env:PYTHON) { $env:PYTHON } else { 'python' }
Step 'preprocess sources'
& $PYEXE (Join-Path $ROOT 'prep.py') $Variant $APP $APPPREP
if ($LASTEXITCODE -ne 0) { throw 'prep.py failed (需要 Python 3；可用 $env:PYTHON 指定解释器)' }

Step 'aapt2 compile resources'
& "$BT\aapt2.exe" compile --dir "$APPPREP\res" -o "$BUILD\res.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }

# --- write build variant ---
$vtxt = 'var APP_VARIANT = "' + $Variant + '";' + [char]10
[System.IO.File]::WriteAllText((Join-Path $APPPREP 'assets\variant.js'), $vtxt, (New-Object System.Text.UTF8Encoding $false))
Write-Host "    variant: $Variant"

Step 'aapt2 link manifest + resources + assets'
& "$BT\aapt2.exe" link `
    -o "$BUILD\base.apk" `
    -I $AJAR `
    --manifest "$APP\AndroidManifest.xml" `
    -R "$BUILD\res.zip" `
    -A "$APPPREP\assets" `
    --java "$BUILD\gen" `
    --min-sdk-version 29 `
    --target-sdk-version 34 `
    --version-code 1 `
    --version-name '1.0.0' `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

Step 'javac'
$srcs = @()
$srcs += Get-ChildItem "$APPPREP\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$srcs += Get-ChildItem "$BUILD\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$jars = @()
if (Test-Path $LIBS) { $jars = Get-ChildItem $LIBS -Filter *.jar | ForEach-Object { $_.FullName } }
$JARCP = ($jars -join ';')
Write-Host "    source files: $($srcs.Count)   jars: $($jars.Count)"
& $JAVAC -encoding UTF-8 -source 8 -target 8 -nowarn `
    -bootclasspath $AJAR -classpath "$AJAR;$JARCP" `
    -d "$BUILD\classes" $srcs
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }

Step 'd8 -> dex'
$classes = Get-ChildItem "$BUILD\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName }
& "$BT\d8.bat" --lib $AJAR --min-api 29 --output "$BUILD\dex" $classes $jars
if (-not (Test-Path "$BUILD\dex\classes.dex")) { throw 'd8 failed' }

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
if (-not (Test-Path "$BUILD\aligned.apk")) { throw 'zipalign failed' }

if (-not (Test-Path $KS)) {
    Step 'generate keystore'
    & $KEYTOOL -genkeypair -v `
        -keystore $KS -storepass $KS_PW -keypass $KS_PW `
        -alias $ALIAS -keyalg RSA -keysize 2048 -validity 10950 `
        -dname 'CN=Menghua, OU=a5p, O=Menghua, L=CN, ST=CN, C=CN' 2>&1 | Out-Null
    if (-not (Test-Path $KS)) { throw 'keytool failed' }
}

Step 'apksigner'
$outApk = Join-Path $DIST 'menghua-ovo-ace5pro-dtbo-tweaker-v1.0.1.apk'
if (Test-Path $outApk) { Remove-Item $outApk -Force }
& "$BT\apksigner.bat" sign `
    --ks $KS --ks-pass "pass:$KS_PW" --key-pass "pass:$KS_PW" `
    --ks-key-alias $ALIAS `
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
    --out $outApk "$BUILD\aligned.apk" 2>&1 | Out-Null
if (-not (Test-Path $outApk)) { throw 'apksigner failed' }

Step 'verify'
& "$BT\apksigner.bat" verify --print-certs $outApk 2>&1 | Select-Object -First 5

$f = Get-Item $outApk
Write-Host "`nBUILD OK" -ForegroundColor Green
Write-Host "  $($f.FullName)"
Write-Host "  size: $([math]::Round($f.Length/1KB,1)) KB"
