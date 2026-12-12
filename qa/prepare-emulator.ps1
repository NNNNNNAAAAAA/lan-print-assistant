$ErrorActionPreference='Stop'
$qaAdb=Join-Path $PSScriptRoot 'qa-adb.ps1'
$qaBoot=(& $qaAdb shell getprop sys.boot_completed) -join ''
if ($qaBoot.Trim() -ne '1') { throw 'emulator-5584 is not fully booted yet. Retry after startup.' }
# Keep the dedicated test device offline. All fixtures arrive over local ADB.
& $qaAdb shell cmd connectivity airplane-mode enable
& $qaAdb shell svc wifi disable
& $qaAdb shell svc data disable
& $qaAdb shell settings put global device_provisioned 1
& $qaAdb shell settings put secure user_setup_complete 1
& $qaAdb shell settings put global window_animation_scale 0
& $qaAdb shell settings put global transition_animation_scale 0
& $qaAdb shell settings put global animator_duration_scale 0
& $qaAdb shell input keyevent KEYCODE_HOME
$qaFixtures=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'fixtures/manifest.json') -Raw -Encoding utf8 | ConvertFrom-Json
$qaRemote='/storage/emulated/0/Download/lanprint-qa'
& $qaAdb shell mkdir -p $qaRemote
$qaRegistered=@()
foreach ($qaFixture in $qaFixtures.fixtures) {
 $qaLocal=Join-Path $PSScriptRoot ('fixtures/'+$qaFixture.filename)
 $qaRemoteFile=$qaRemote+'/'+$qaFixture.filename
 & $qaAdb push $qaLocal $qaRemoteFile
 $qaExisting=(& $qaAdb shell content query --uri content://media/external/file --projection _id:_display_name:mime_type) -join "`n"
 $qaPattern='_id=(\d+), _display_name='+[regex]::Escape($qaFixture.filename)+'(?:,|$)'
 $qaMatch=[regex]::Match($qaExisting,$qaPattern)
 if ($qaMatch.Success) {
  $qaId=$qaMatch.Groups[1].Value
 } else {
  $qaInserted=(& $qaAdb shell content insert --uri content://media/external/file --bind ('_data:s:'+$qaRemoteFile) --bind ('_display_name:s:'+$qaFixture.filename) --bind ('mime_type:s:'+$qaFixture.mime)) -join "`n"
  $qaMatch=[regex]::Match($qaInserted,'content://media/external/file/(\d+)')
  if (-not $qaMatch.Success) { throw ('Cannot register synthetic fixture: '+$qaFixture.filename+'; '+$qaInserted) }
  $qaId=$qaMatch.Groups[1].Value
 }
 & $qaAdb shell content update --uri ('content://media/external/file/'+$qaId) --bind ('_size:l:'+$qaFixture.bytes)
 $qaRegistered += [pscustomobject]@{filename=$qaFixture.filename;uri=('content://media/external/file/'+$qaId);mime=$qaFixture.mime;device_path=$qaRemoteFile;sha256=$qaFixture.sha256}
}
$qaResult=[pscustomobject]@{serial='emulator-5584';synthetic_only=$true;network='airplane_mode_wifi_and_data_disabled';fixtures=$qaRegistered}
$qaResult | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $PSScriptRoot 'emulator-fixtures.json') -Encoding utf8
$qaResult | ConvertTo-Json -Depth 5
