param([ValidateSet('docx','xlsx','pptx')][string]$Type='docx')
$ErrorActionPreference='Stop'
$qaRegistry=Get-Content -LiteralPath (Join-Path $PSScriptRoot 'emulator-fixtures.json') -Raw -Encoding utf8 | ConvertFrom-Json
if ($qaRegistry.serial -ne 'emulator-5584') { throw 'Unexpected target in fixture registry.' }
$qaFixture=$qaRegistry.fixtures | Where-Object { $_.filename.EndsWith('.'+$Type) } | Select-Object -First 1
if (-not $qaFixture) { throw 'Fixture not registered. Run prepare-emulator.ps1 first.' }
# Opening/importing is allowed; this helper never presses a print/submit action.
& (Join-Path $PSScriptRoot 'qa-adb.ps1') shell am start -W -n cn.lanprint.assistant/.MainActivity -a android.intent.action.VIEW -d $qaFixture.uri -t $qaFixture.mime --grant-read-uri-permission
