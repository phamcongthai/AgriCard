param([string]$Device='emulator-5580')
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$adb="$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if(!$Device.StartsWith('emulator-')){throw 'Automated fingerprint injection is only for an emulator, never a physical phone'}
& $adb -s $Device reverse tcp:8443 tcp:8443
& $adb -s $Device install -r "$root/android/app/build/outputs/apk/debug/app-debug.apk"
if($LASTEXITCODE){throw 'App install failed'}
& $adb -s $Device install -r "$root/android/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
if($LASTEXITCODE){throw 'Test APK install failed'}
# Fingerprint 1 must first be ENROLLED in Android Settings. This does not bypass enrollment/Keystore.
$fingerJob=Start-Job -ArgumentList $adb,$Device -ScriptBlock {
 param($adbPath,$serial)
 1..180 | ForEach-Object {
  & $adbPath -s $serial emu finger touch 1 | Out-Null
  Start-Sleep -Milliseconds 600
  & $adbPath -s $serial emu finger remove | Out-Null
  Start-Sleep -Milliseconds 400
 }
}
try {
 $output=& $adb -s $Device shell am instrument -w -e class vn.agricard.mobile.SecurityNativeTest vn.agricard.mobile.test/androidx.test.runner.AndroidJUnitRunner
 $output | Write-Output
 [IO.File]::WriteAllText("$root/test-results/security-android.txt",($output -join "`n").TrimEnd()+"`n",[Text.UTF8Encoding]::new($false))
 if(($output -join "`n") -notmatch 'OK \(2 tests\)'){throw 'Android security tests did not pass'}
 & $adb -s $Device pull /sdcard/Android/data/vn.agricard.mobile/files/security-kotlin-area.png "$root/docs/images/security-kotlin-area.png"
 & $adb -s $Device pull /sdcard/Android/data/vn.agricard.mobile/files/security-kotlin-ack.png "$root/docs/images/security-kotlin-ack.png"
} finally { Stop-Job $fingerJob; Remove-Job $fingerJob }
