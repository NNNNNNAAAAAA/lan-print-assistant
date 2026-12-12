param(
    [string]$SdkRoot,
    [string]$JdkRoot,
    [string]$Keystore,
    [ValidateSet('arm64','mobile','qa','all')][string]$Flavor = 'mobile'
)
$ErrorActionPreference = 'Stop'
$taskAndroid = Join-Path $PSScriptRoot 'android'
$taskBuild = Join-Path (Join-Path $PSScriptRoot 'build') ([DateTime]::Now.ToString('yyyyMMdd-HHmmss-fff') + '-' + $Flavor)
$taskDist = Join-Path $PSScriptRoot 'dist'
$taskRuntime = Join-Path $PSScriptRoot '.runtime'
$localConfig = Join-Path $taskRuntime 'build-local.json'
$localOptions = if (Test-Path -LiteralPath $localConfig) { Get-Content -Raw -LiteralPath $localConfig | ConvertFrom-Json }
if (!$SdkRoot) { $SdkRoot = $localOptions.SdkRoot ?? $env:ANDROID_HOME }
if (!$JdkRoot) { $JdkRoot = $localOptions.JdkRoot ?? $env:JAVA_HOME }
if (!$Keystore) { $Keystore = $localOptions.Keystore ?? $env:LANPRINT_KEYSTORE }
if (!$SdkRoot -or !$JdkRoot -or !$Keystore -or !(Test-Path -LiteralPath $Keystore -PathType Leaf)) {
    throw 'Set SdkRoot, JdkRoot and Keystore (see README.md).'
}
$manifest = [xml](Get-Content -Raw -LiteralPath (Join-Path $taskAndroid 'AndroidManifest.xml'))
$version = $manifest.manifest.versionName
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Expected Android version X.Y.Z' }
$taskTools = Join-Path $SdkRoot 'build-tools\35.0.0'
$taskAndroidJar = Join-Path $SdkRoot 'platforms\android-36\android.jar'
$env:JAVA_HOME = $JdkRoot
$env:PATH = (Join-Path $JdkRoot 'bin') + ';' + $env:PATH
foreach ($taskPath in @($taskBuild,$taskDist,$taskRuntime,(Join-Path $taskBuild 'generated'),(Join-Path $taskBuild 'classes'),(Join-Path $taskBuild 'dex'))) {
    New-Item -ItemType Directory -Path $taskPath -Force | Out-Null
}
function Invoke-PrintBuild {
    param([string]$Tool,[string[]]$ToolArguments)
    & $Tool @ToolArguments
    if ($LASTEXITCODE -ne 0) { throw ('Build tool failed: ' + $Tool + ', code ' + $LASTEXITCODE) }
}
$taskResourceZip = Join-Path $taskBuild 'resources.zip'
$taskResourceApk = Join-Path $taskBuild 'resources.apk'
Invoke-PrintBuild (Join-Path $taskTools 'aapt2.exe') @('compile','--dir',(Join-Path $taskAndroid 'res'),'-o',$taskResourceZip)
$taskLinkArgs = @('link','-o',$taskResourceApk,'-I',$taskAndroidJar,'--manifest',(Join-Path $taskAndroid 'AndroidManifest.xml'),'--java',(Join-Path $taskBuild 'generated'),'--auto-add-overlay',$taskResourceZip)
if (Test-Path -LiteralPath (Join-Path $taskAndroid 'assets')) { $taskLinkArgs += @('-A',(Join-Path $taskAndroid 'assets')) }
if ($Flavor -eq 'qa') { $taskLinkArgs += '--debug-mode' }
Invoke-PrintBuild (Join-Path $taskTools 'aapt2.exe') $taskLinkArgs
$taskSources = @(Get-ChildItem -LiteralPath (Join-Path $taskAndroid 'src'),(Join-Path $taskBuild 'generated') -Recurse -Filter '*.java' -File | Select-Object -ExpandProperty FullName)
$taskSourceList = Join-Path $taskBuild 'sources.txt'
[IO.File]::WriteAllLines($taskSourceList, @($taskSources | ForEach-Object { '"' + $_.Replace('\','/') + '"' }), [Text.UTF8Encoding]::new($false))
Invoke-PrintBuild (Join-Path $JdkRoot 'bin\javac.exe') @('-J-Duser.language=en','-J-Dfile.encoding=UTF-8','-Xlint:-options','-encoding','UTF-8','--release','8','-classpath',$taskAndroidJar,'-d',(Join-Path $taskBuild 'classes'),('@' + $taskSourceList))
$taskClassesJar = Join-Path $taskBuild 'classes.jar'
Invoke-PrintBuild (Join-Path $JdkRoot 'bin\jar.exe') @('--create','--file',$taskClassesJar,'-C',(Join-Path $taskBuild 'classes'),'.')
Invoke-PrintBuild (Join-Path $taskTools 'd8.bat') @('--min-api','26','--lib',$taskAndroidJar,'--output',(Join-Path $taskBuild 'dex'),$taskClassesJar)
Invoke-PrintBuild (Join-Path $JdkRoot 'bin\jar.exe') @('--update','--file',$taskResourceApk,'-C',(Join-Path $taskBuild 'dex'),'classes.dex')
Invoke-PrintBuild 'python.exe' @((Join-Path $PSScriptRoot 'pack-office.py'),$taskResourceApk,$Flavor)
$taskAligned = Join-Path $taskBuild 'aligned.apk'
Invoke-PrintBuild (Join-Path $taskTools 'zipalign.exe') @('-f','-p','4',$taskResourceApk,$taskAligned)
$taskApk = Join-Path $taskDist ("LAN-Print-Assistant-$version-$Flavor.apk")
$passArgs = @()
if ($env:LANPRINT_STORE_PASS) { $passArgs += @('--ks-pass','env:LANPRINT_STORE_PASS') }
if ($env:LANPRINT_KEY_PASS) { $passArgs += @('--key-pass','env:LANPRINT_KEY_PASS') }
Invoke-PrintBuild (Join-Path $taskTools 'apksigner.bat') (@('sign','--ks',$Keystore,'--ks-key-alias','lanprint','--out',$taskApk) + $passArgs + @($taskAligned))
Invoke-PrintBuild (Join-Path $taskTools 'apksigner.bat') @('verify','--verbose','--print-certs',$taskApk)
[pscustomobject]@{Path=$taskApk;SHA256=(Get-FileHash -LiteralPath $taskApk -Algorithm SHA256).Hash;Bytes=(Get-Item -LiteralPath $taskApk).Length} | ConvertTo-Json
