param([int]$Port=5584, [ValidateSet('swiftshader','auto','host','software','swangle')][string]$Gpu='swiftshader')
$ErrorActionPreference='Stop'
if ($Port -ne 5584) { throw 'This QA helper is restricted to the isolated emulator-5584.' }
. (Join-Path $PSScriptRoot 'qa-sdk.ps1')
$qaSdk=Get-QaSdkRoot
$qaImage=Join-Path $qaSdk 'system-images/android-35/google_apis/x86_64'
if (-not (Test-Path -LiteralPath (Join-Path $qaImage 'system.img'))) {
 throw 'Install the Android 35 Google APIs x86_64 system image in the configured QA SDK.'
}
$qaRoot=[IO.Path]::GetFullPath($PSScriptRoot)
$qaAvdRoot=Join-Path $qaRoot 'avd'
$qaAvd=Join-Path $qaAvdRoot 'lanprint_office_35.avd'
$qaUserHome=Join-Path $qaRoot 'android-home'
$qaLogs=Join-Path $qaRoot 'logs'
foreach($qaDirectory in @($qaAvd,$qaUserHome,$qaLogs)) {
 New-Item -ItemType Directory -Path $qaDirectory -Force | Out-Null
}
if (Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue) {
 throw 'Port 5584 already has a listener. Inspect it before starting another instance.'
}
$qaConfig=@'
avd.ini.encoding=UTF-8
AvdId=lanprint_office_35
avd.ini.displayname=LAN Print Office Isolated QA
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.ramSize=2048
hw.keyboard=yes
hw.mainKeys=no
hw.lcd.width=720
hw.lcd.height=1600
hw.lcd.density=320
hw.gpu.enabled=yes
hw.gpu.mode=__QA_GPU__
hw.audioInput=no
hw.audioOutput=no
hw.camera.back=none
hw.camera.front=none
disk.dataPartition.size=3G
disk.cachePartition.size=64MB
image.sysdir.1=__QA_SYSTEM_IMAGE__
tag.id=google_apis
tag.display=Google APIs
PlayStore.enabled=false
showDeviceFrame=no
vm.heapSize=256M
fastboot.forceColdBoot=yes
'@
$qaConfig=$qaConfig.Replace('__QA_SYSTEM_IMAGE__',($qaImage.Replace('\','/')+'/')).Replace('__QA_GPU__',$Gpu)
[IO.File]::WriteAllText((Join-Path $qaAvd 'config.ini'),$qaConfig,[Text.UTF8Encoding]::new($false))
[IO.File]::WriteAllText((Join-Path $qaAvdRoot 'lanprint_office_35.ini'),('avd.ini.encoding=UTF-8'+[Environment]::NewLine+'path='+$qaAvd+[Environment]::NewLine+'target=android-35'+[Environment]::NewLine),[Text.UTF8Encoding]::new($false))
$env:ANDROID_AVD_HOME=$qaAvdRoot
$env:ANDROID_USER_HOME=$qaUserHome
$env:ANDROID_HOME=$qaSdk
$env:ANDROID_SDK_ROOT=$qaSdk
$qaArgs=@('-avd','lanprint_office_35','-port','5584','-no-window','-no-audio',
 '-no-snapshot','-no-boot-anim','-gpu',$Gpu,'-feature','-Vulkan',
 '-dns-server','127.0.0.1','-http-proxy','http://127.0.0.1:9')
$qaProcess=Start-Process -FilePath (Join-Path $qaSdk 'emulator\emulator.exe') -ArgumentList $qaArgs -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $qaLogs 'emulator.stdout.log') -RedirectStandardError (Join-Path $qaLogs 'emulator.stderr.log')
$qaProcess.Id | Set-Content -LiteralPath (Join-Path $qaLogs 'emulator-launcher.pid') -Encoding ascii
Write-Output ('Started isolated office QA emulator-5584; launcher PID '+$qaProcess.Id)
