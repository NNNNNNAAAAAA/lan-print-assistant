$ErrorActionPreference='Stop'
. (Join-Path $PSScriptRoot 'qa-sdk.ps1')
$qaAdb=Join-Path (Get-QaSdkRoot) 'platform-tools/adb.exe'
$qaArguments=@($args)
if ($qaArguments.Count -gt 0 -and $qaArguments[0] -in @('-s','-d','-e','-H','-P','connect','disconnect','kill-server')) {
 throw 'Do not override the dedicated emulator-5584 target.'
}
$env:ANDROID_USER_HOME=Join-Path $PSScriptRoot 'android-home'
& $qaAdb -s emulator-5584 @qaArguments
if ($LASTEXITCODE -ne 0) { throw ('Isolated emulator ADB failed: '+$LASTEXITCODE) }
