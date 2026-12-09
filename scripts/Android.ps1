param([string]$Device,[int]$Port=8180,[switch]$Kiosk,[uri]$KioskServerUrl,[uri]$ServerUrl)
$ErrorActionPreference='Stop'
if($KioskServerUrl){
 if(!$Kiosk -or $ServerUrl){throw 'Use -KioskServerUrl with -Kiosk, or use -ServerUrl for either app.'}
 $ServerUrl=$KioskServerUrl
}
if($ServerUrl -and (!$ServerUrl.IsAbsoluteUri -or $ServerUrl.Scheme -notin @('http','https') -or !$ServerUrl.Host -or $ServerUrl.UserInfo -or $ServerUrl.AbsolutePath -ne '/' -or $ServerUrl.Query -or $ServerUrl.Fragment)){
 throw 'Use an HTTP(S) server address such as http://192.168.1.20:8180.'
}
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
$module=if($Kiosk){'kiosk'}else{'app'}
$activity=if($Kiosk){'vn.agricard.kiosk/.KioskActivity'}else{'vn.agricard.mobile/.MainActivity'}
$apk="$root\android\$module\build\outputs\apk\debug\$module-debug.apk"
if(!(Test-Path -LiteralPath $apk)){
 $packageName=if($Kiosk){'AgriCard-Kiosk.apk'}else{'AgriCard-Employee.apk'}
 $apk=Join-Path "$root\dist" $packageName
}
if(!(Test-Path -LiteralPath $apk)){throw "Missing APK. In android run .\gradlew.bat ${module}:assembleDebug first."}
& $adb -s $Device install -r $apk
if($LASTEXITCODE){throw 'APK installation failed'}
& $adb -s $Device reverse "tcp:$Port" "tcp:$Port"
if($LASTEXITCODE){throw 'ADB port forwarding failed'}
if($ServerUrl -or $PSBoundParameters.ContainsKey('Port') -or $Device -notlike 'emulator-*'){
 $endpoint=if($ServerUrl){$ServerUrl.GetLeftPart([UriPartial]::Authority)}else{"http://127.0.0.1:$Port"}
 $package=$activity.Split('/')[0]
 $serverFile=if($Kiosk){'kiosk-server'}else{'employee-server'}
 $endpoint | & $adb -s $Device shell -T run-as $package tee "$serverFile.tmp" | Out-Null
 if($LASTEXITCODE){throw 'Could not configure the app backend'}
 & $adb -s $Device shell run-as $package mv "$serverFile.tmp" $serverFile
 if($LASTEXITCODE){throw 'Could not save the backend address'}
}
& $adb -s $Device shell am start -n $activity
if($LASTEXITCODE){throw 'Android app launch failed'}
Write-Host 'AgriCard uses its configured backend automatically.'
