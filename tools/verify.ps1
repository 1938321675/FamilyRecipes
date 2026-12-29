param([string]$Tools='C:\Windows\Temp\recipe-tools26')
$ErrorActionPreference='Stop'
$java="$Tools\jdk\bin"
$android="$Tools\platform\android.jar"
$aar="$Tools\ocr\tesseract4android-4.9.0.aar"
if(!(Test-Path $aar)){ throw "Missing $aar (run build.ps1 first)" }
$root=Split-Path -Parent $PSScriptRoot
$out=Join-Path ([IO.Path]::GetTempPath()) ("fr-verify-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $out | Out-Null
$code=1
try {
    Push-Location $out
    try { & "$java\jar.exe" xf $aar classes.jar; if($LASTEXITCODE -ne 0){ throw "jar xf failed: $LASTEXITCODE" } }
    finally { Pop-Location }
    $sources=@(
        (Join-Path $root 'src\Shopping.java'),
        (Join-Path $root 'src\Import.java'),
        (Join-Path $root 'src\CookPlan.java'),
        (Join-Path $root 'src\Recipe.java'),
        (Join-Path $root 'src\Learning.java'),
        (Join-Path $root 'src\Backup.java'),
        (Join-Path $root 'src\LocalOcr.java'),
        (Join-Path $root 'src\VideoFrames.java'),
        (Join-Path $PSScriptRoot 'RegressionCheck.java')
    )
    & "$java\javac.exe" -encoding UTF-8 --release 8 -cp "$android;$out\classes.jar" -d $out @sources
    if($LASTEXITCODE -ne 0){ throw "javac failed: $LASTEXITCODE" }
    & "$java\java.exe" "-Dfile.encoding=UTF-8" -cp "$out;$android" cn.family.cookbook.RegressionCheck (Join-Path $PSScriptRoot 'samples.tsv')
    $code=$LASTEXITCODE
} finally {
    if(Test-Path $out){ Remove-Item -LiteralPath $out -Recurse -Force }
}
exit $code
