param(
 [Parameter(Mandatory)][string]$PreviousApk,
 [string]$CurrentApk
)
$ErrorActionPreference='Stop'
$officeAdb=Join-Path $PSScriptRoot 'qa-adb.ps1'
$officeOld=(Resolve-Path -LiteralPath $PreviousApk).Path
if ([string]::IsNullOrWhiteSpace($CurrentApk)) {
 [xml]$officeManifest=Get-Content -LiteralPath (Join-Path $PSScriptRoot '../android/AndroidManifest.xml') -Raw -Encoding utf8
 $officeVersion=$officeManifest.manifest.GetAttribute('versionName','http://schemas.android.com/apk/res/android')
 if ([string]::IsNullOrWhiteSpace($officeVersion)) { throw 'The Android manifest has no versionName.' }
 $CurrentApk=Join-Path $PSScriptRoot ('../dist/LAN-Print-Assistant-'+$officeVersion+'-qa.apk')
}
$officeNew=(Resolve-Path -LiteralPath $CurrentApk).Path
if ((& $officeAdb shell getprop ro.kernel.qemu).Trim() -ne '1') { throw 'QA emulator required' }
if ((& $officeAdb shell settings get global airplane_mode_on).Trim() -ne '1') { throw 'Offline QA emulator required' }
if ((Get-FileHash $officeOld).Hash -ne '686B77F9301CFC0D7377FCEE75121D8EA8D0EF50EC44E15B9357A56EE3CEAFC3') { throw 'Unexpected prior release' }
# Only this test AVD contains the disposable, previously installed QA build.
& $officeAdb uninstall cn.lanprint.assistant
& $officeAdb install --no-incremental $officeOld
& $officeAdb shell dumpsys package cn.lanprint.assistant | Select-String 'versionName=|versionCode='
& $officeAdb install --no-incremental -r $officeNew
& $officeAdb shell dumpsys package cn.lanprint.assistant | Select-String 'versionName=|versionCode='
