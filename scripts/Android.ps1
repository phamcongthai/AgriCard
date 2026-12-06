param([string]$Device,[int]$Port=8180,[switch]$Secure)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$sdk=if($env:ANDROID_HOME){$env:ANDROID_HOME}else{"$env:LOCALAPPDATA\Android\Sdk"}
$adb=if(Test-Path "$sdk\platform-tools\adb.exe"){"$sdk\platform-tools\adb.exe"}else{"$root\tools\android-platform-tools\adb.exe"}
if(!(Test-Path $adb)){throw 'Install Android SDK Platform Tools or set ANDROID_HOME.'}
if(!$Device){
 $devices=@(& $adb devices | Select-String '^emulator-\d+\s+device$' | ForEach-Object {($_.Line -split '\s+')[0]})
 if($devices.Count -eq 1){$Device=$devices[0]}
 elseif($devices.Count -gt 1){throw 'Multiple emulators. Run scripts\Android.ps1 -Device emulator-PORT'}
 else{
  if(!(Test-Path "$sdk\emulator\emulator.exe")){throw 'Start an Android emulator or connect a phone, then specify -Device.'}
  $avd=@(& "$sdk\emulator\emulator.exe" -list-avds)[0]
  if(!$avd){throw 'Create an Android emulator in Android Studio Device Manager first.'}
  # This launcher is explicitly opened by the user to use the interactive Android app.
  Start-Process "$sdk\emulator\emulator.exe" -ArgumentList '-avd',$avd -WindowStyle Normal
  Write-Host 'Waiting for Android emulator...'
  & $adb wait-for-device
  for($i=0;$i -lt 180;$i++){
   if(((& $adb shell getprop sys.boot_completed) -join '').Trim() -eq '1'){break}
   Start-Sleep -Seconds 1
  }
  $Device=@(& $adb devices | Select-String '^emulator-\d+\s+device$' | ForEach-Object {($_.Line -split '\s+')[0]})[0]
 }
}
$apk="$root\android\app\build\outputs\apk\debug\app-debug.apk"
& $adb -s $Device install -r $apk
if($LASTEXITCODE){throw 'APK installation failed'}
& $adb -s $Device reverse "tcp:$Port" "tcp:$Port"
& $adb -s $Device shell am start -n vn.agricard.mobile/.MainActivity
$scheme=if($Secure){'https'}else{'http'}
Write-Host "In the Kotlin app choose server ${scheme}://127.0.0.1:$Port (USB reverse) or ${scheme}://10.0.2.2:$Port (emulator)."
