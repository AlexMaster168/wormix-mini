param(
    [Parameter(Mandatory)][ValidateSet('play-pc','build-pc','deploy-pc','build-apk','install-apk')][string]$Task,
    [string]$Version='',
    [switch]$Force
)
# Single entry point behind the .bat files in the project root.
$ErrorActionPreference='Stop'
$root=Split-Path -Parent $PSScriptRoot
. (Join-Path $PSScriptRoot 'Prepare-BuildEnvironment.ps1')
$match=Select-String -LiteralPath (Join-Path $root 'app/build.gradle.kts') -Pattern 'versionName\s*=\s*"([^"]+)"'
if(-not $match) {throw 'versionName not found in app/build.gradle.kts'}
$appVersion=$match.Matches[0].Groups[1].Value
# File names must match what is inside the build; the version lives in one place only.
if($Version -and $Version -ne $appVersion) {throw "Version $Version differs from versionName $appVersion. Change versionName in app/build.gradle.kts instead."}
$Version=$appVersion
if($Version -notmatch '^\d+\.\d+\.\d+$') {throw "Bad version: $Version"}
$dist=Join-Path $root 'dist'
$player=Join-Path $root '.tmp/pc050'
$exe=Join-Path $player 'RIFT-Artillery.exe'
$releaseApk=Join-Path $root 'app/build/outputs/apk/release/app-release.apk'
$releaseAab=Join-Path $root 'app/build/outputs/bundle/release/app-release.aab'

function Assert-NewRelease([string[]]$Files) {
    $existing=@($Files | Where-Object {Test-Path -LiteralPath $_})
    if($existing.Count -gt 0 -and -not $Force) {
        throw ("Already published: "+(($existing | ForEach-Object {Split-Path -Leaf $_}) -join ', ')+
            ". Raise versionName in app/build.gradle.kts, or run with 'force' to overwrite.")
    }
}
function Update-Checksums([string[]]$Files) {
    $sums=Join-Path $dist 'SHA256SUMS.txt'
    $names=$Files | ForEach-Object {Split-Path -Leaf $_}
    $lines=@(if(Test-Path -LiteralPath $sums) {Get-Content -LiteralPath $sums | Where-Object {$_ -and ($names -notcontains ($_ -split '\s+',2)[1])}})
    foreach($file in $Files) {$lines+=('{0}  {1}' -f (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash.ToLower(),(Split-Path -Leaf $file))}
    $lines | Set-Content -LiteralPath $sums -Encoding ascii
}
function Find-Adb {
    $adb=if($env:ANDROID_HOME) {Join-Path $env:ANDROID_HOME 'platform-tools/adb.exe'} else {''}
    if($adb -and (Test-Path -LiteralPath $adb)) {return $adb}
    $command=Get-Command adb -ErrorAction SilentlyContinue
    if($command) {return $command.Source}
    throw 'adb not found: install Android SDK platform-tools or set ANDROID_HOME.'
}

switch($Task) {
    'play-pc' {
        if(-not (Test-Path -LiteralPath $exe) -or -not (Test-Path -LiteralPath (Join-Path $player 'Engine/runtime/bin/java.exe'))) {
            Write-Host 'No Windows build yet - building first (several minutes)...'
            & (Join-Path $PSScriptRoot 'Build-Unity.ps1') -Version $Version
        }
        Start-Process -FilePath $exe -WorkingDirectory $player
        Write-Host "Started: $exe"
    }
    'build-pc' {
        & (Join-Path $PSScriptRoot 'Build-Unity.ps1') -Version $Version
        Write-Host "Windows build ready: $exe"
    }
    'deploy-pc' {
        $zip=Join-Path $dist "RIFT-Artillery-Windows-$Version.zip"
        Assert-NewRelease @($zip)
        & (Join-Path $PSScriptRoot 'Build-Unity.ps1') -Package -Version $Version
        Update-Checksums @($zip)
        Write-Host "Windows release: $zip"
    }
    'build-apk' {
        $apk=Join-Path $dist "RIFT-Artillery-$Version.apk";$aab=Join-Path $dist "RIFT-Artillery-$Version.aab"
        Assert-NewRelease @($apk,$aab)
        & (Join-Path $PSScriptRoot 'Build-Release.ps1')
        Copy-Item -LiteralPath $releaseApk -Destination $apk -Force
        Copy-Item -LiteralPath $releaseAab -Destination $aab -Force
        Update-Checksums @($apk,$aab)
        Write-Host "Signed Android release: $apk, $aab"
    }
    'install-apk' {
        $adb=Find-Adb
        $devices=@(& $adb devices | Select-Object -Skip 1 | Where-Object {$_ -match '\tdevice$'})
        if($devices.Count -eq 0) {throw 'No phone found. Connect it by USB with USB debugging enabled and allow this computer.'}
        & (Join-Path $PSScriptRoot 'Build-Release.ps1') -ApkOnly
        Invoke-Native $adb @('install','-r',$releaseApk)
        if($LASTEXITCODE -ne 0) {throw 'Install failed. If an older copy has a different signature, uninstall it from the phone first.'}
        Invoke-Native $adb @('shell','am','start','-n','com.riftartillery.game/.MainActivity')
        Write-Host 'Installed and started on the phone.'
    }
}
