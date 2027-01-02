param([string]$Tools='C:\Windows\Temp\recipe-tools26')
$ErrorActionPreference='Stop'
$java="$Tools\jdk\bin"
$android="$Tools\platform\android.jar"
$cache="$Tools\ocr"
$aar="$cache\tesseract4android-4.9.0.aar"
if(!(Test-Path $aar)){ throw "Missing $aar (run build.ps1 first)" }
$jsonJar="$cache\json-20240303.jar"
$jsonSha='3CF6CD6892E32E2B4C1C39E0F52F5248A2F5B37646FDFBB79A66B46B618414ED'
if(!(Test-Path $jsonJar)){
    curl.exe -fsSL 'https://repo1.maven.org/maven2/org/json/json/20240303/json-20240303.jar' -o $jsonJar
    if($LASTEXITCODE -ne 0){ throw "download org.json failed: $LASTEXITCODE" }
}
if((Get-FileHash -Algorithm SHA256 $jsonJar).Hash -ne $jsonSha){
    throw "SHA256 mismatch: $jsonJar (remove it and retry)"
}
$root=Split-Path -Parent $PSScriptRoot
$out=Join-Path ([IO.Path]::GetTempPath()) ("fr-verify-" + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Force $out | Out-Null
$code=1
try {
    $ocrJar="$cache\cache-4.9.0\classes.jar"
    if(!(Test-Path $ocrJar)){
        Push-Location $out
        try { & "$java\jar.exe" xf $aar classes.jar; if($LASTEXITCODE -ne 0){ throw "jar xf failed: $LASTEXITCODE" } }
        finally { Pop-Location }
        $ocrJar="$out\classes.jar"
    }
    $sources=@((Get-ChildItem "$root\src" -Filter '*.java' -Recurse).FullName) + (Join-Path $PSScriptRoot 'RegressionCheck.java')
    & "$java\javac.exe" -encoding UTF-8 --release 8 -cp "$android;$ocrJar" -d $out @sources
    if($LASTEXITCODE -ne 0){ throw "javac failed: $LASTEXITCODE" }
    $parity=Join-Path $out 'parity.json'
    & "$java\java.exe" "-Dfile.encoding=UTF-8" -cp "$out;$jsonJar;$android" cn.family.cookbook.RegressionCheck (Join-Path $PSScriptRoot 'samples.tsv') $parity
    $code=$LASTEXITCODE
    if($code -eq 0){
        if(Get-Command node -ErrorAction SilentlyContinue){
            $trDir=Join-Path $root 'dsh-recipe-trainer'
            foreach($f in 'trainer.mjs','index.mjs','client.mjs'){
                & node --check (Join-Path $trDir $f)
                if($LASTEXITCODE -ne 0){ throw "node syntax check failed: $f" }
            }
            $jsPkg=Join-Path $out 'js-pkg.json'
            $nodeScript=@'
import fs from 'node:fs'
import path from 'node:path'
import { pathToFileURL } from 'node:url'
const [trDir, parityPath, pkgOut] = process.argv.slice(1)
const norm = s => s.replace(/\r\n/g, '\n')
const core = norm(fs.readFileSync(path.join(trDir, 'trainer.mjs'), 'utf8')).replace(/^export /gm, '').trim()
const client = norm(fs.readFileSync(path.join(trDir, 'client.mjs'), 'utf8'))
const m = client.match(/\/\/ BEGIN trainer\.mjs\n([\s\S]*?)\n\/\/ END trainer\.mjs/)
if (!m || m[1].trim() !== core) throw new Error('client.mjs trainer block out of sync')
const { train, score, learnRules, validateBundle } = await import(pathToFileURL(path.join(trDir, 'trainer.mjs')).href)
const data = JSON.parse(fs.readFileSync(parityPath, 'utf8'))
const jsModel = train(data.dishes)
const canon = v => Array.isArray(v) ? '[' + v.map(canon).join(',') + ']'
  : v && typeof v === 'object' ? '{' + Object.keys(v).sort().map(k => JSON.stringify(k) + ':' + canon(v[k])).join(',') + '}'
  : JSON.stringify(v)
if (canon(jsModel) !== canon(data.javaModel))
  throw new Error('FoodModel/trainer.mjs model mismatch:\nJS=' + canon(jsModel) + '\nJava=' + canon(data.javaModel))
for (const [w, jScore] of Object.entries(data.javaScores)) {
  const s = score(jsModel, w)
  if (Math.abs(s - jScore) > 1e-12) throw new Error(`score mismatch [${w}]: js=${s} java=${jScore}`)
}
const { rules: jsRules } = learnRules(data.dishes, data.tips, { cloud: true })
const strip = list => list.map(({ kind, heading, from, toHeading, to }) => ({ kind, heading, from, toHeading, to }))
  .sort((a, b) => canon(a).localeCompare(canon(b)))
if (canon(strip(jsRules)) !== canon(strip(data.javaRules)))
  throw new Error('rules mismatch:\nJS=' + canon(strip(jsRules)) + '\nJava=' + canon(strip(data.javaRules)))
const pkg = validateBundle({ format: 'recipe-model-v1', version: 1700000000, food: jsModel, rules: jsRules })
fs.writeFileSync(pkgOut, JSON.stringify(pkg))
console.log(`NODE PARITY OK: syntax=3/3 sync=OK weights=${Object.keys(jsModel.weights).length} rules=${jsRules.length}`)
'@
            & node --input-type=module -e $nodeScript $trDir $parity $jsPkg
            if($LASTEXITCODE -ne 0){ $code=$LASTEXITCODE }
            else {
                & "$java\java.exe" "-Dfile.encoding=UTF-8" -cp "$out;$jsonJar;$android" cn.family.cookbook.RegressionCheck --validate-pkg $jsPkg
                $code=$LASTEXITCODE
            }
        } else {
            Write-Output 'NODE CHECK SKIPPED: node not found in PATH'
        }
    }
} finally {
    if(Test-Path $out){ Remove-Item -LiteralPath $out -Recurse -Force }
}
exit $code
