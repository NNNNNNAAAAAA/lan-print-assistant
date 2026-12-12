# Local test APK only. No instrumentation or fixtures are bundled in the main APK.
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$settings=Get-Content (Join-Path $root '.runtime/build-local.json') -Raw | ConvertFrom-Json
$env:JAVA_HOME=$settings.JdkRoot
$env:PATH=(Join-Path $env:JAVA_HOME 'bin')+';'+$env:PATH
$tools=Join-Path $settings.SdkRoot 'build-tools/35.0.0'
$androidJar=Join-Path $settings.SdkRoot 'platforms/android-36/android.jar'
$builds=Join-Path $root 'build'
$qaBuild=Get-ChildItem -LiteralPath $builds -Directory -Filter '*-qa' | Sort-Object Name -Descending | Select-Object -First 1
$appJar=Join-Path $qaBuild.FullName 'classes.jar'
$work=Join-Path $builds ('probe-'+[DateTime]::Now.ToString('yyyyMMdd-HHmmss-fff'))
$classes=Join-Path $work 'classes'
$dex=Join-Path $work 'dex'
New-Item $classes,$dex -ItemType Directory -Force | Out-Null
$manifest=Join-Path $work 'AndroidManifest.xml'
@'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="cn.lanprint.probe" android:versionCode="1">
 <uses-sdk android:minSdkVersion="26" android:targetSdkVersion="35" />
 <application android:label="Local Print QA" android:debuggable="true" />
 <instrumentation android:name="cn.lanprint.assistant.ProtocolProbe" android:targetPackage="cn.lanprint.assistant" android:functionalTest="true" />
</manifest>
'@ | Set-Content -LiteralPath $manifest -Encoding utf8NoBOM
$unsigned=Join-Path $work 'unsigned.apk'
$jar=Join-Path $work 'probe.jar'
$aligned=Join-Path $work 'aligned.apk'
$apk=Join-Path $builds 'ProtocolProbe.apk'
function Invoke-PrintProbeBuild {
    param([string]$Tool, [string[]]$ToolArgs)
    & $Tool @ToolArgs
    if ($LASTEXITCODE -ne 0) { throw "Probe build failed at $Tool" }
}
Invoke-PrintProbeBuild (Join-Path $tools 'aapt2.exe') @('link','-o',$unsigned,'-I',$androidJar,'--manifest',$manifest)
Invoke-PrintProbeBuild 'javac.exe' @('-J-Duser.language=en','-encoding','UTF-8','-Xlint:-options','--release','8','-classpath',"$androidJar;$appJar",'-d',$classes,(Join-Path $PSScriptRoot 'ProtocolProbe.java'))
Invoke-PrintProbeBuild 'jar.exe' @('--create','--file',$jar,'-C',$classes,'.')
Invoke-PrintProbeBuild (Join-Path $tools 'd8.bat') @('--min-api','26','--lib',$androidJar,'--classpath',$appJar,'--output',$dex,$jar)
Invoke-PrintProbeBuild 'jar.exe' @('--update','--file',$unsigned,'-C',$dex,'classes.dex')
Invoke-PrintProbeBuild (Join-Path $tools 'zipalign.exe') @('-f','4',$unsigned,$aligned)
Invoke-PrintProbeBuild (Join-Path $tools 'apksigner.bat') @('sign','--ks',$settings.Keystore,'--ks-key-alias','lanprint','--ks-pass','env:LANPRINT_STORE_PASS','--key-pass','env:LANPRINT_KEY_PASS','--out',$apk,$aligned)
Write-Output "Built $apk"
