param([string]$Tools='C:\Windows\Temp\recipe-tools26', [string]$Abi='arm64-v8a')
$ErrorActionPreference='Stop'
$env:JAVA_HOME="$Tools\jdk"
$java="$Tools\jdk\bin"
$bt="$Tools\tools"
$android="$Tools\platform\android.jar"
$out=Join-Path $Tools ([guid]::NewGuid().ToString())
try {
New-Item -Type Directory "$out\classes"|Out-Null
function run($exe){ & $exe @args; if($LASTEXITCODE){throw "$exe : $LASTEXITCODE"} }
$cache="$Tools\ocr"
New-Item -ItemType Directory -Force $cache,"$out\assets\licenses" | Out-Null
function fetch($name,$url,$sha){
    $file="$cache\$name"
    if(!(Test-Path $file)){run curl.exe -fsSL $url -o $file}
    if((Get-FileHash -Algorithm SHA256 $file).Hash -ne $sha){throw "SHA256 mismatch: $file (remove it and rebuild)"}
}
$aar='tesseract4android-4.9.0.aar'
fetch $aar "https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/$aar" 'BCE5D6413A1A5AE3D7240033FBBC851BA3217D0A08D9769400E17A077F42CB2A'
fetch chi_sim.traineddata 'https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/chi_sim.traineddata' 'A5FCB6F0DB1E1D6D8522F39DB4E848F05984669172E584E8D76B6B3141E1F730'
fetch source.tgz 'https://codeload.github.com/adaptech-cz/Tesseract4Android/tar.gz/refs/tags/4.9.0' '4569F9093D641D13188BA2DD36A74396661EAA3F9E44637FF1CAC9A36076A20E'
Copy-Item "$cache\chi_sim.traineddata" "$out\assets"
Push-Location $out
try {
    run "$java\jar.exe" xf "$cache\$aar" classes.jar jni
    Rename-Item jni lib
    if($Abi -ne 'all'){
        $want=@($Abi.Split(',') | ForEach-Object {$_.Trim()} | Where-Object {$_})
        Get-ChildItem "$out\lib" -Directory | Where-Object {$want -notcontains $_.Name} | Remove-Item -Recurse -Force
        $kept=@(Get-ChildItem "$out\lib" -Directory | Where-Object {@(Get-ChildItem $_.FullName -File).Count -gt 0})
        if($kept.Count -lt 1){throw "No matching non-empty ABI directory under lib/ for -Abi '$Abi'"}
    }
    $root='Tesseract4Android-4.9.0'
    $cpp="$root/tesseract4android/src/main/cpp"
    run tar.exe xf "$cache\source.tgz" "$root/LICENSE" "$cpp/tesseract/src/LICENSE" "$cpp/libjpeg/src/README" "$cpp/libpng/src/LICENSE" "$cpp/leptonica/src/leptonica-license.txt"
    Copy-Item "$root/LICENSE" assets/licenses/Tesseract4Android.txt
    Copy-Item "$cpp/tesseract/src/LICENSE" assets/licenses/Tesseract-and-tessdata_fast.txt
    Copy-Item "$cpp/libjpeg/src/README" assets/licenses/libjpeg.txt
    Copy-Item "$cpp/libpng/src/LICENSE" assets/licenses/libpng.txt
    Copy-Item "$cpp/leptonica/src/leptonica-license.txt" assets/licenses
    'This software is based in part on the work of the Independent JPEG Group.' | Set-Content assets/licenses/NOTICE.txt -Encoding ASCII
} finally {Pop-Location}
Copy-Item "$PSScriptRoot\res" "$out\res" -Recurse
Copy-Item "$PSScriptRoot\AndroidManifest.xml" $out
run "$bt\aapt2.exe" compile --dir "$out\res" -o "$out\res.zip"
run "$bt\aapt2.exe" link -I $android -A "$out\assets" --manifest "$out\AndroidManifest.xml" -o "$out\base.apk" "$out\res.zip"
$sources=(Get-ChildItem "$PSScriptRoot\src\*.java").FullName
run "$java\javac.exe" -encoding UTF-8 --release 8 -cp "$android;$out\classes.jar" -d "$out\classes" @sources
run "$java\jar.exe" cf "$out\app.jar" -C "$out\classes" .
run "$java\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --lib $android --min-api 26 --output $out "$out\app.jar" "$out\classes.jar"
run "$java\jar.exe" uf "$out\base.apk" -C $out classes.dex
run "$java\jar.exe" uf0 "$out\base.apk" -C $out lib
run "$bt\zipalign.exe" -f -P 16 4 "$out\base.apk" "$out\aligned.apk"
$key="$env:USERPROFILE\.android\family-recipes-debug.jks"
if(!(Test-Path $key)){New-Item -ItemType Directory -Force "$env:USERPROFILE\.android"|Out-Null; run "$java\keytool.exe" -genkeypair -keystore $key -storepass android -keypass android -alias family -dname CN=FamilyRecipes -keyalg RSA -keysize 2048 -validity 10000}
run "$java\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $key --ks-pass pass:android --out "$out\FamilyRecipes.apk" "$out\aligned.apk"
run "$java\java.exe" -jar "$bt\lib\apksigner.jar" verify --verbose "$out\FamilyRecipes.apk"
Copy-Item "$out\FamilyRecipes.apk" "$PSScriptRoot\FamilyRecipes.apk" -Force
} finally {
    if (Test-Path -LiteralPath $out) {
        Remove-Item -LiteralPath $out -Recurse -Force -ErrorAction SilentlyContinue
    }
}
