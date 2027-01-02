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
$aarSha='BCE5D6413A1A5AE3D7240033FBBC851BA3217D0A08D9769400E17A077F42CB2A'
$srcSha='4569F9093D641D13188BA2DD36A74396661EAA3F9E44637FF1CAC9A36076A20E'
fetch $aar "https://jitpack.io/cz/adaptech/tesseract4android/tesseract4android/4.9.0/$aar" $aarSha
fetch chi_sim.traineddata 'https://raw.githubusercontent.com/tesseract-ocr/tessdata_fast/4.1.0/chi_sim.traineddata' 'A5FCB6F0DB1E1D6D8522F39DB4E848F05984669172E584E8D76B6B3141E1F730'
fetch source.tgz 'https://codeload.github.com/adaptech-cz/Tesseract4Android/tar.gz/refs/tags/4.9.0' $srcSha
$ocrCache="$cache\cache-4.9.0"
$stamp="$aarSha|$srcSha|min26"
$cacheOk=(Test-Path "$ocrCache\.stamp") -and (Test-Path "$ocrCache\classes.jar") -and (Test-Path "$ocrCache\ocr-dex.zip") -and (Test-Path "$ocrCache\lib") -and (Test-Path "$ocrCache\licenses") -and ((Get-Content -Raw "$ocrCache\.stamp").Trim() -eq $stamp)
if(!$cacheOk){
    $stage="$out\ocr-stage"
    New-Item -ItemType Directory -Force "$stage\licenses" | Out-Null
    Push-Location $stage
    try {
        run "$java\jar.exe" xf "$cache\$aar" classes.jar jni
        Rename-Item jni lib
        $root='Tesseract4Android-4.9.0'
        $cpp="$root/tesseract4android/src/main/cpp"
        run tar.exe xf "$cache\source.tgz" "$root/LICENSE" "$cpp/tesseract/src/LICENSE" "$cpp/libjpeg/src/README" "$cpp/libpng/src/LICENSE" "$cpp/leptonica/src/leptonica-license.txt"
        Copy-Item "$root/LICENSE" licenses/Tesseract4Android.txt
        Copy-Item "$cpp/tesseract/src/LICENSE" licenses/Tesseract-and-tessdata_fast.txt
        Copy-Item "$cpp/libjpeg/src/README" licenses/libjpeg.txt
        Copy-Item "$cpp/libpng/src/LICENSE" licenses/libpng.txt
        Copy-Item "$cpp/leptonica/src/leptonica-license.txt" licenses
        'This software is based in part on the work of the Independent JPEG Group.' | Set-Content licenses/NOTICE.txt -Encoding ASCII
        Remove-Item -LiteralPath $root -Recurse -Force
    } finally {Pop-Location}
    run "$java\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --lib $android --min-api 26 --intermediate --output "$stage\ocr-dex.zip" "$stage\classes.jar"
    Set-Content "$stage\.stamp" $stamp -Encoding ASCII -NoNewline
    if(Test-Path -LiteralPath $ocrCache){ Remove-Item -LiteralPath $ocrCache -Recurse -Force }
    Move-Item -LiteralPath $stage -Destination $ocrCache
}
Copy-Item "$cache\chi_sim.traineddata" "$out\assets"
Copy-Item "$ocrCache\licenses\*" "$out\assets\licenses"
Copy-Item -LiteralPath "$PSScriptRoot\catalog\recipes.json" -Destination "$out\assets\builtin-recipes.json"
Copy-Item -LiteralPath "$PSScriptRoot\catalog\NOTICE.txt" -Destination "$out\assets\builtin-NOTICE.txt"
$coverDir="$PSScriptRoot\catalog\covers"
if(Test-Path -LiteralPath $coverDir -PathType Container){
    Get-ChildItem -LiteralPath $coverDir -Filter '*.webp' -File | ForEach-Object {
        if($_.Name -match '^[a-z0-9]{24}\.webp$'){
            Copy-Item -LiteralPath $_.FullName -Destination "$out\assets\cover-$($_.Name)"
        }
    }
}
New-Item -ItemType Directory -Force "$out\lib" | Out-Null
if($Abi -eq 'all'){
    Copy-Item "$ocrCache\lib\*" "$out\lib" -Recurse
} else {
    $want=@($Abi.Split(',') | ForEach-Object {$_.Trim()} | Where-Object {$_})
    foreach($d in Get-ChildItem "$ocrCache\lib" -Directory){
        if($want -contains $d.Name){ Copy-Item $d.FullName "$out\lib\$($d.Name)" -Recurse }
    }
}
$kept=@(Get-ChildItem "$out\lib" -Directory | Where-Object {@(Get-ChildItem $_.FullName -File).Count -gt 0})
if($kept.Count -lt 1){throw "No matching non-empty ABI directory under lib/ for -Abi '$Abi'"}
$officialModel="$PSScriptRoot\models\official-model.json"
$officialPrev="$PSScriptRoot\models\official-previous.json"
$hasOfficial=Test-Path -LiteralPath $officialModel
$hasPrev=Test-Path -LiteralPath $officialPrev
if($hasOfficial -and !(Test-Path -LiteralPath $officialModel -PathType Leaf)){throw "Not a file: $officialModel"}
if($hasPrev -and !(Test-Path -LiteralPath $officialPrev -PathType Leaf)){throw "Not a file: $officialPrev"}
if($hasPrev -and !$hasOfficial){throw "Found models/official-previous.json without models/official-model.json"}
$ttsCache="$Tools\tts"
$ttsAar='sherpa-onnx-static-link-onnxruntime-2.0.4.aar'
$ttsAarSha='0A8A733AEEC4DA28F0A22375606EE1C7D8B9C7125BABD707A9A0D4E3A3975087'
New-Item -ItemType Directory -Force $ttsCache | Out-Null
$ttsAarFile="$ttsCache\$ttsAar"
if(!(Test-Path $ttsAarFile)){run curl.exe -fsSL "https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/$ttsAar" -o $ttsAarFile}
if((Get-FileHash -Algorithm SHA256 $ttsAarFile).Hash -ne $ttsAarSha){throw "SHA256 mismatch: $ttsAarFile (remove it and rebuild)"}
$ttsStage="$out\tts-stage"
New-Item -ItemType Directory -Force $ttsStage | Out-Null
Push-Location $ttsStage
try { run "$java\jar.exe" xf $ttsAarFile jni } finally { Pop-Location }
if($Abi -eq 'all'){
    $ttsWant=@(Get-ChildItem "$ttsStage\jni" -Directory | ForEach-Object {$_.Name})
} else {
    $ttsWant=@($Abi.Split(',') | ForEach-Object {$_.Trim()} | Where-Object {$_})
}
$ttsKept=0
foreach($a in $ttsWant){
    $so="$ttsStage\jni\$a\libsherpa-onnx-jni.so"
    if(Test-Path -LiteralPath $so -PathType Leaf){
        New-Item -ItemType Directory -Force "$out\lib\$a" | Out-Null
        Copy-Item -LiteralPath $so -Destination "$out\lib\$a\libsherpa-onnx-jni.so" -Force
        $ttsKept++
    }
}
if($ttsKept -lt 1){throw "No matching libsherpa-onnx-jni.so under AAR jni/ for -Abi '$Abi'"}
$ttsNotice = "sherpa-onnx (v2.0.4)`nLicense: Apache License 2.0`nSource: https://github.com/k2-fsa/sherpa-onnx`n`nOptional on-demand offline Chinese voice pack: zh_CN-xiao_ya-medium (int8)`nDataset: BZNSYP (https://huggingface.co/openspeech/BZNSYP)`nLicense: Non-commercial use (https://www.data-baker.com/data/index/TNtts/)`n"
[System.IO.File]::WriteAllText("$out\assets\licenses\sherpa-onnx.txt", $ttsNotice, [System.Text.UTF8Encoding]::new($false))
$sources=(Get-ChildItem "$PSScriptRoot\src" -Filter '*.java' -Recurse).FullName
run "$java\javac.exe" -encoding UTF-8 --release 8 -cp "$android;$ocrCache\classes.jar" -d "$out\classes" @sources
if($hasOfficial){
    fetch json-20240303.jar 'https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar' '3CF6CD6892E32E2B4C1C39E0F52F5248A2F5B37646FDFBB79A66B46B618414ED'
    $jsonJar="$cache\json-20240303.jar"
    New-Item -Type Directory "$out\check-classes"|Out-Null
    run "$java\javac.exe" -encoding UTF-8 --release 8 -cp "$jsonJar;$android;$ocrCache\classes.jar;$out\classes" -d "$out\check-classes" "$PSScriptRoot\tools\CheckOfficial.java"
    $checkArgs=@($officialModel)
    if($hasPrev){ $checkArgs+=$officialPrev }
    run "$java\java.exe" "-Dfile.encoding=UTF-8" -cp "$out\check-classes;$out\classes;$jsonJar;$android;$ocrCache\classes.jar" cn.family.cookbook.CheckOfficial @checkArgs
    Copy-Item -LiteralPath $officialModel "$out\assets\official-model.json" -Force
    if($hasPrev){ Copy-Item -LiteralPath $officialPrev "$out\assets\official-previous.json" -Force }
}
Copy-Item "$PSScriptRoot\res" "$out\res" -Recurse
Copy-Item "$PSScriptRoot\AndroidManifest.xml" $out
run "$bt\aapt2.exe" compile --dir "$out\res" -o "$out\res.zip"
run "$bt\aapt2.exe" link -I $android -A "$out\assets" --manifest "$out\AndroidManifest.xml" -o "$out\base.apk" "$out\res.zip"
run "$java\jar.exe" cf "$out\app.jar" -C "$out\classes" .
run "$java\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --lib $android --min-api 26 --output $out "$out\app.jar" "$ocrCache\ocr-dex.zip"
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
