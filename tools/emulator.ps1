param([string]$Name = 'FoxTok_API36', [int]$Port = 5556)
$ErrorActionPreference = 'Stop'
if ($Name -notmatch '^FoxTok_API36(?:_[A-Za-z0-9]+)?$' -or $Port -lt 5554 -or $Port -gt 5682 -or $Port % 2 -ne 0) { throw 'Invalid isolated emulator name or port' }
$sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
$workspace = Split-Path $PSScriptRoot -Parent
$avdRoot = Join-Path $workspace '.local\avd'
$avdPath = Join-Path $avdRoot ($Name + '.avd')
New-Item -ItemType Directory -Force -Path $avdPath | Out-Null
$env:ANDROID_AVD_HOME = $avdRoot
@"
avd.ini.encoding=UTF-8
path=$avdPath
target=android-36
"@ | Set-Content -LiteralPath (Join-Path $avdRoot ($Name + '.ini')) -Encoding ascii
@"
AvdId=$Name
avd.ini.displayname=FoxTok Android 16
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.ramSize=4096
hw.device.name=pixel_7
hw.lcd.width=1080
hw.lcd.height=2400
hw.lcd.density=420
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.keyboard=yes
hw.mainKeys=no
hw.audioInput=no
disk.dataPartition.size=6G
image.sysdir.1=system-images\android-36\google_apis_playstore\x86_64\
tag.id=google_apis_playstore
tag.display=Google Play
PlayStore.enabled=true
showDeviceFrame=no
fastboot.forceColdBoot=yes
"@ | Set-Content -LiteralPath (Join-Path $avdPath 'config.ini') -Encoding ascii
$emulatorArgs = @('-avd',$Name,'-no-window','-no-audio','-no-boot-anim','-no-snapshot','-gpu','swiftshader_indirect','-port',"$Port")
Start-Process -FilePath (Join-Path $sdk 'emulator\emulator.exe') -ArgumentList $emulatorArgs -WindowStyle Hidden -RedirectStandardOutput (Join-Path $workspace '.local\emulator.stdout.log') -RedirectStandardError (Join-Path $workspace '.local\emulator.stderr.log')
Write-Output "FoxTok emulator $Name started on port $Port"
