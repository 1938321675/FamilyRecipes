param([string]$Tools='C:\Windows\Temp\recipe-tools26')
$ErrorActionPreference='Stop'
$env:JAVA_HOME="$Tools\jdk"
$java="$Tools\jdk\bin"
$bt="$Tools\tools"
$android="$Tools\platform\android.jar"
$out=Join-Path $Tools ([guid]::NewGuid().ToString())
New-Item -Type Directory "$out\classes"|Out-Null
function run($exe){ & $exe @args; if($LASTEXITCODE){throw "$exe : $LASTEXITCODE"} }
Copy-Item "$PSScriptRoot\res" "$out\res" -Recurse
Copy-Item "$PSScriptRoot\AndroidManifest.xml" $out
run "$bt\aapt2.exe" compile --dir "$out\res" -o "$out\res.zip"
run "$bt\aapt2.exe" link -I $android --manifest "$out\AndroidManifest.xml" -o "$out\base.apk" "$out\res.zip"
run "$java\javac.exe" -encoding UTF-8 --release 8 -cp $android -d "$out\classes" "$PSScriptRoot\src\Main.java" "$PSScriptRoot\src\Recipe.java" "$PSScriptRoot\src\Import.java" "$PSScriptRoot\src\Shopping.java" "$PSScriptRoot\src\CookPlan.java"
run "$java\jar.exe" cf "$out\app.jar" -C "$out\classes" .
run "$java\java.exe" -cp "$bt\lib\d8.jar" com.android.tools.r8.D8 --lib $android --min-api 26 --output $out "$out\app.jar"
run "$java\jar.exe" uf "$out\base.apk" -C $out classes.dex
run "$bt\zipalign.exe" -f 4 "$out\base.apk" "$out\aligned.apk"
$key="$env:USERPROFILE\.android\family-recipes-debug.jks"
if(!(Test-Path $key)){New-Item -ItemType Directory -Force "$env:USERPROFILE\.android"|Out-Null; run "$java\keytool.exe" -genkeypair -keystore $key -storepass android -keypass android -alias family -dname CN=FamilyRecipes -keyalg RSA -keysize 2048 -validity 10000}
run "$java\java.exe" -jar "$bt\lib\apksigner.jar" sign --ks $key --ks-pass pass:android --out "$out\FamilyRecipes.apk" "$out\aligned.apk"
run "$java\java.exe" -jar "$bt\lib\apksigner.jar" verify --verbose "$out\FamilyRecipes.apk"
Copy-Item "$out\FamilyRecipes.apk" "$PSScriptRoot\FamilyRecipes.apk" -Force
