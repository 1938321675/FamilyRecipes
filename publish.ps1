param(
    [string]$Version,
    [string]$Notes,
    [switch]$SkipBuild,
    [switch]$DryRun,
    [switch]$SkipRelease,
    [string]$Tools = 'C:\Windows\Temp\recipe-tools26'
)

$ErrorActionPreference = 'Stop'
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$RepoSlug    = '1938321675/FamilyRecipes'
$Root        = $PSScriptRoot
$Manifest    = Join-Path $Root 'AndroidManifest.xml'
$BuildPs1    = Join-Path $Root 'build.ps1'
$ApkPath     = Join-Path $Root 'FamilyRecipes.apk'
$DocsDir     = Join-Path $Root 'docs'
$Versions    = Join-Path $DocsDir 'versions.json'
$Aapt2       = Join-Path $Tools 'tools\aapt2.exe'
$MaxApkBytes = 120 * 1024 * 1024
$Utf8NoBom   = New-Object System.Text.UTF8Encoding($false)

function Escape-Json([string]$Text) {
    if ($null -eq $Text) { return '' }
    $sb = New-Object System.Text.StringBuilder
    foreach ($ch in $Text.ToCharArray()) {
        $c = [int]$ch
        switch ($c) {
            0x22 { [void]$sb.Append('\"') }
            0x5C { [void]$sb.Append('\\') }
            0x08 { [void]$sb.Append('\b') }
            0x0C { [void]$sb.Append('\f') }
            0x0A { [void]$sb.Append('\n') }
            0x0D { [void]$sb.Append('\r') }
            0x09 { [void]$sb.Append('\t') }
            default { if ($c -lt 0x20) { [void]$sb.AppendFormat('\u{0:x4}', $c) } else { [void]$sb.Append($ch) } }
        }
    }
    return $sb.ToString()
}

function Format-Entry($E, [string]$Pad) {
    $in = "$Pad  "
    $urls = @($E.urls | Where-Object { $_ } | ForEach-Object { "$in  `"$(Escape-Json ([string]$_))`"" })
    $uBlk = if ($urls.Count -gt 0) { "[`n$($urls -join ",`n")`n$in]" } else { '[]' }
    return "$Pad{`n$in`"versionCode`": $([int]$E.versionCode),`n$in`"versionName`": `"$(Escape-Json ([string]$E.versionName))`",`n$in`"date`": `"$(Escape-Json ([string]$E.date))`",`n$in`"notes`": `"$(Escape-Json ([string]$E.notes))`",`n$in`"size`": $([long]$E.size),`n$in`"sha256`": `"$(Escape-Json ([string]$E.sha256))`",`n$in`"urls`": $uBlk`n$Pad}"
}

function Build-VersionsJson($Latest, $HistoryList) {
    $blocks = @($HistoryList | Where-Object { $null -ne $_ } | ForEach-Object { Format-Entry $_ '    ' })
    $hBlk = if ($blocks.Count -gt 0) { "[`n$($blocks -join ",`n")`n  ]" } else { '[]' }
    $latestBlk = (Format-Entry $Latest '  ').TrimStart()
    return "{`n  `"latest`": $latestBlk,`n  `"history`": $hBlk`n}`n"
}

function Get-DefaultNotes([string]$VerName) {
    $prev = [Console]::OutputEncoding
    try {
        [Console]::OutputEncoding = $Utf8NoBom
        Push-Location $Root
        try {
            $msg = (git log -1 --pretty=%s 2>$null | Out-String).Trim()
            if ($LASTEXITCODE -eq 0 -and $msg) { return $msg }
        } finally { Pop-Location }
    } finally { [Console]::OutputEncoding = $prev }
    return "版本 $VerName 发布"
}

function Get-GitHubToken {
    if ($env:GITHUB_TOKEN) { return $env:GITHUB_TOKEN.Trim() }
    if ($env:GH_TOKEN)     { return $env:GH_TOKEN.Trim() }
    $gitExe = (Get-Command git -ErrorAction SilentlyContinue).Source
    if ($gitExe) {
        $prevPrompt = $env:GIT_TERMINAL_PROMPT; $prevGcm = $env:GCM_INTERACTIVE
        try {
            $env:GIT_TERMINAL_PROMPT = '0'; $env:GCM_INTERACTIVE = 'Never'
            $psi = New-Object System.Diagnostics.ProcessStartInfo
            $psi.FileName = $gitExe; $psi.Arguments = 'credential fill'; $psi.UseShellExecute = $false
            $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
            $psi.CreateNoWindow = $true; $psi.StandardOutputEncoding = $Utf8NoBom
            $p = [System.Diagnostics.Process]::Start($psi)
            $p.StandardInput.Write("protocol=https`nhost=github.com`n`n"); $p.StandardInput.Close()
            $out = $p.StandardOutput.ReadToEnd(); $p.WaitForExit()
            if ($p.ExitCode -eq 0 -and $out) {
                foreach ($line in ($out -split "`r?`n")) {
                    if ($line -match '^password=(.+)$') { return $Matches[1].Trim() }
                }
            }
        } finally {
            $env:GIT_TERMINAL_PROMPT = $prevPrompt; $env:GCM_INTERACTIVE = $prevGcm
        }
    }
    throw '未找到 GitHub 凭据。请设置 $env:GITHUB_TOKEN（需具备 repo 写权限），或确认 git credential helper 已保存 github.com 登录凭据。'
}

function Invoke-GitHubApi([string]$Method, [string]$Url, [string]$Token, $BodyObj) {
    $headers = @{
        Authorization = "Bearer $Token"; Accept = 'application/vnd.github+json'
        'User-Agent' = 'FamilyRecipes-Publisher'; 'X-GitHub-Api-Version' = '2022-11-28'
    }
    $params = @{ Method = $Method; Uri = $Url; Headers = $headers }
    if ($null -ne $BodyObj) {
        $params.Body = $Utf8NoBom.GetBytes(($BodyObj | ConvertTo-Json -Depth 4 -Compress))
        $params.ContentType = 'application/json; charset=utf-8'
    }
    return Invoke-RestMethod @params
}

function Upload-Asset([string]$UploadUrl, [string]$LocalFile, [string]$Token) {
    $curlExe = (Get-Command curl.exe -ErrorAction SilentlyContinue).Source
    if (-not $curlExe) { throw '未找到 curl.exe，无法上传 APK 资产。' }
    $safeToken = $Token.Replace('\', '\\').Replace('"', '\"')
    $fileName = [System.IO.Path]::GetFileName($LocalFile)
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $curlExe
    $psi.WorkingDirectory = [System.IO.Path]::GetDirectoryName($LocalFile)
    $psi.Arguments = "-sS -K - -X POST -H `"Accept: application/vnd.github+json`" -H `"User-Agent: FamilyRecipes-Publisher`" -H `"X-GitHub-Api-Version: 2022-11-28`" -H `"Content-Type: application/vnd.android.package-archive`" --data-binary `"@$fileName`" -w `"\n%{http_code}`" `"$UploadUrl`""
    $psi.UseShellExecute = $false
    $psi.RedirectStandardInput = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $psi.CreateNoWindow = $true
    $psi.StandardOutputEncoding = $Utf8NoBom
    $psi.StandardErrorEncoding = $Utf8NoBom
    $p = [System.Diagnostics.Process]::Start($psi)
    $p.StandardInput.Write("header = `"Authorization: Bearer $safeToken`"`n"); $p.StandardInput.Close()
    $raw = $p.StandardOutput.ReadToEnd(); $err = $p.StandardError.ReadToEnd(); $p.WaitForExit()
    if ($p.ExitCode -ne 0) { throw "curl 上传失败 (exit $($p.ExitCode)): $err" }
    $idx = $raw.LastIndexOf("`n")
    $body = if ($idx -ge 0) { $raw.Substring(0, $idx) } else { '' }
    $code = if ($idx -ge 0) { $raw.Substring($idx + 1).Trim() } else { $raw.Trim() }
    if ($code -ne '200' -and $code -ne '201') {
        $msg = if ($body.Length -gt 300) { $body.Substring(0, 300) } else { $body }
        throw "GitHub 资产上传失败 (HTTP $code): $msg"
    }
    return ($body | ConvertFrom-Json)
}

function Assert-ApkVersion([string]$File, [int]$ExpectedCode, [string]$ExpectedName) {
    if (-not (Test-Path -LiteralPath $File)) { throw "未找到安装包：$File（请先运行 build.ps1 或去掉 -SkipBuild）" }
    $size = [long](Get-Item -LiteralPath $File).Length
    if ($size -le 0 -or $size -gt $MaxApkBytes) { throw "安装包大小异常：$size 字节（允许范围 1 字节 ~ 120 MB）" }
    if (-not (Test-Path -LiteralPath $Aapt2)) { throw "未找到 aapt2.exe：$Aapt2，无法校验 APK 内部版本号。" }
    $prev = [Console]::OutputEncoding
    try {
        [Console]::OutputEncoding = $Utf8NoBom
        $global:LASTEXITCODE = 0
        $badging = (& $Aapt2 dump badging $File 2>&1 | Out-String)
        $code = $LASTEXITCODE
    } finally { [Console]::OutputEncoding = $prev }
    if ($code -ne 0) { throw "aapt2 校验 APK 失败 (exit $code)：$badging" }
    if ($badging -notmatch "package:[^\r\n]*?\sversionCode='(\d+)'") { throw "无法从 APK 解析内部 versionCode：$File" }
    $apkCode = [int]$Matches[1]
    if ($badging -notmatch "package:[^\r\n]*?\sversionName='([^']+)'") { throw "无法从 APK 解析内部 versionName：$File" }
    $apkName = $Matches[1]
    if ($apkCode -ne $ExpectedCode -or $apkName -ne $ExpectedName) {
        throw "APK 内部版本号与目标不一致：APK 为 $apkName (versionCode=$apkCode)，目标为 $ExpectedName (versionCode=$ExpectedCode)。请重新构建后再发布。"
    }
    Write-Host "APK 内部版本校验通过：$apkName (versionCode=$apkCode，大小=$size 字节)"
}

if (-not (Test-Path -LiteralPath $Manifest)) { throw "未找到 AndroidManifest.xml：$Manifest" }
$manifestText = [System.IO.File]::ReadAllText($Manifest, [System.Text.Encoding]::UTF8)
if ($manifestText -notmatch 'android:versionCode="(\d+)"') { throw '无法读取 android:versionCode' }
$curCode = [int]$Matches[1]
if ($manifestText -notmatch 'android:versionName="([^"]+)"') { throw '无法读取 android:versionName' }
$curName = $Matches[1]

$targetName = $curName; $targetCode = $curCode; $needUpdateManifest = $false
if ($PSBoundParameters.ContainsKey('Version') -and $Version.Trim()) {
    $want = $Version.Trim()
    if ($want -notmatch '^[0-9A-Za-z][0-9A-Za-z._-]*$') { throw "版本号格式非法：$want" }
    if ($want -ne $curName) { $targetName = $want; $targetCode = $curCode + 1; $needUpdateManifest = $true }
}
$notesText = if ($PSBoundParameters.ContainsKey('Notes') -and $null -ne $Notes -and $Notes.Trim()) {
    $Notes.Trim()
} else { Get-DefaultNotes $targetName }

if ($SkipBuild -and -not $DryRun) {
    Assert-ApkVersion $ApkPath $targetCode $targetName
}
if ($needUpdateManifest -and -not $DryRun) {
    $updated = ($manifestText -replace 'android:versionCode="\d+"', "android:versionCode=`"$targetCode`"") -replace 'android:versionName="[^"]+"', "android:versionName=`"$targetName`""
    [System.IO.File]::WriteAllText($Manifest, $updated, $Utf8NoBom)
    Write-Host "已更新 AndroidManifest.xml：versionCode $curCode -> $targetCode，versionName $curName -> $targetName"
}
if (-not $SkipBuild -and -not $DryRun) {
    Write-Host '开始调用 build.ps1 构建 APK...'
    $global:LASTEXITCODE = 0
    & $BuildPs1 -Tools $Tools
    if ($LASTEXITCODE -ne 0) { throw "build.ps1 执行失败 (exit $LASTEXITCODE)" }
    Assert-ApkVersion $ApkPath $targetCode $targetName
}
if ($DryRun) {
    if ($SkipBuild -or -not $needUpdateManifest) {
        Assert-ApkVersion $ApkPath $targetCode $targetName
    } elseif (-not (Test-Path -LiteralPath $ApkPath)) {
        throw "未找到安装包：$ApkPath（请先运行 build.ps1 或去掉 -SkipBuild）"
    }
}
if (-not (Test-Path -LiteralPath $ApkPath)) { throw "未找到安装包：$ApkPath（请先运行 build.ps1 或去掉 -SkipBuild）" }

$apkSize = [long](Get-Item -LiteralPath $ApkPath).Length
$apkSha  = (Get-FileHash -Algorithm SHA256 -LiteralPath $ApkPath).Hash.ToLowerInvariant()
$tag = "v$targetName"; $asset = "FamilyRecipes-$targetName.apk"
$dlUrl = "https://github.com/$RepoSlug/releases/download/$tag/$asset"
$today = Get-Date -Format 'yyyy-MM-dd'

$oldItems = New-Object System.Collections.ArrayList
if (Test-Path -LiteralPath $Versions) {
    $rawJson = [System.IO.File]::ReadAllText($Versions, [System.Text.Encoding]::UTF8)
    if ($rawJson.Trim()) {
        $existing = $rawJson | ConvertFrom-Json
        if ($null -ne $existing.latest) { [void]$oldItems.Add($existing.latest) }
        foreach ($h in @($existing.history)) { if ($null -ne $h) { [void]$oldItems.Add($h) } }
    }
}
$history = @($oldItems | Where-Object { ([string]$_.versionName -ne $targetName) -and ([int]$_.versionCode -ne $targetCode) } | Sort-Object { [int]$_.versionCode } -Descending)
$newEntry = [ordered]@{ versionCode = $targetCode; versionName = $targetName; date = $today; notes = $notesText; size = $apkSize; sha256 = $apkSha; urls = @($dlUrl) }
$versionsJson = Build-VersionsJson $newEntry $history

if ($DryRun) {
    Write-Host '=== 演练模式 (-DryRun)：未修改任何文件，未调用 GitHub API ==='
    Write-Host "当前清单：$curName (versionCode=$curCode)"
    Write-Host "目标版本：$targetName (versionCode=$targetCode)$(if ($needUpdateManifest) { ' [正式模式将更新 Manifest]' })"
    Write-Host "发布日期：$today | APK 大小：$apkSize 字节 ($([math]::Round($apkSize / 1MB, 2)) MB)"
    Write-Host "SHA-256 ：$apkSha"
    Write-Host "Release ：$tag / $asset"
    Write-Host "更新说明：$notesText"
    Write-Host '--- versions.json 预览 ---'
    Write-Host $versionsJson
    exit 0
}

if (-not $SkipRelease) {
    $token = Get-GitHubToken
    $relUrl = "https://api.github.com/repos/$RepoSlug/releases"
    $release = $null
    try {
        $release = Invoke-GitHubApi 'GET' "$relUrl/tags/$tag" $token $null
        Write-Host "已找到现有 Release：$tag (id=$($release.id))"
    } catch {
        $status = if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { $null }
        if ($status -ne 404) { throw }
        Write-Host "正在创建 Release：$tag"
        $release = Invoke-GitHubApi 'POST' $relUrl $token ([ordered]@{ tag_name = $tag; name = "家常菜谱 $tag"; body = $notesText; draft = $false; prerelease = $false })
    }
    if (-not (Test-Path -LiteralPath $ApkPath) -or [long](Get-Item -LiteralPath $ApkPath).Length -ne $apkSize) {
        throw "上传前校验失败：本地 APK 已缺失或大小发生变化（$ApkPath），已中止覆盖旧资产。"
    }
    foreach ($a in @($release.assets)) {
        if ($null -ne $a -and $a.name -eq $asset) {
            Write-Host "删除已有同名资产：$asset (id=$($a.id))"
            [void](Invoke-GitHubApi 'DELETE' "$relUrl/assets/$($a.id)" $token $null)
        }
    }
    $uploadUrl = "https://uploads.github.com/repos/$RepoSlug/releases/$($release.id)/assets?name=$([uri]::EscapeDataString($asset))"
    Write-Host "正在上传 APK 资产：$asset ..."
    $uploaded = Upload-Asset $uploadUrl $ApkPath $token
    if (-not $uploaded.browser_download_url -or [long]$uploaded.size -ne $apkSize) {
        throw "资产上传校验失败：远端大小 $($uploaded.size) 与本地 $apkSize 不一致。"
    }
    $newEntry.urls = @([string]$uploaded.browser_download_url)
    $versionsJson = Build-VersionsJson $newEntry $history
    Write-Host "上传完成并校验通过：$($uploaded.browser_download_url)"
} else {
    Write-Host '已指定 -SkipRelease：跳过 GitHub Release 上传。'
}

if (-not (Test-Path -LiteralPath $DocsDir)) { New-Item -ItemType Directory -Path $DocsDir | Out-Null }
[System.IO.File]::WriteAllText($Versions, $versionsJson, $Utf8NoBom)
Write-Host "已写入 $Versions（UTF-8 无 BOM）"
