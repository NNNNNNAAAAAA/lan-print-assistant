function Get-QaSdkRoot {
 $qaSdkValue=$env:QA_ANDROID_HOME
 $qaProjectRoot=Split-Path -Parent $PSScriptRoot
 $qaSdkConfig=Join-Path $qaProjectRoot '.runtime/qa-sdk.txt'
 if ([string]::IsNullOrWhiteSpace($qaSdkValue) -and (Test-Path -LiteralPath $qaSdkConfig)) {
  $qaSdkValue=Get-Content -LiteralPath $qaSdkConfig -Raw -Encoding utf8
 }
 if ([string]::IsNullOrWhiteSpace($qaSdkValue)) {
  throw 'Set QA_ANDROID_HOME or put the SDK path in .runtime/qa-sdk.txt.'
 }
 $qaSdkValue=$qaSdkValue.Trim()
 if (-not [IO.Path]::IsPathRooted($qaSdkValue)) { $qaSdkValue=Join-Path $qaProjectRoot $qaSdkValue }
 if (-not (Test-Path -LiteralPath $qaSdkValue -PathType Container)) {
  throw 'The configured QA Android SDK directory does not exist.'
 }
 return [IO.Path]::GetFullPath($qaSdkValue)
}
