param([switch]$Android)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$cfg=Get-Content "$root\data\config.json" -Raw|ConvertFrom-Json
$env:SMARTCARD_HOME=if(Test-Path "$root\tools\SmartCard\tools") {"$root\tools\SmartCard"} else {$cfg.smartcardHome}
$env:JAVA_HOME="$env:SMARTCARD_HOME\tools\jdk-25.0.5+8"
if(Get-NetTCPConnection -State Listen -LocalPort 8180 -ErrorAction SilentlyContinue){throw 'Stop the application before rebuilding: Stop.cmd'}
& "$PSScriptRoot\Build-Card.ps1"
$node=Get-ChildItem "$root\tools" -Directory -Filter 'node-v*-win-x64'|Select-Object -First 1
if($node){
 $env:PATH="$($node.FullName);$env:PATH"
}
if(!(Get-Command npm.cmd -ErrorAction SilentlyContinue)){throw 'Node.js required. Run Setup.cmd or install Node 24+.'}
Push-Location "$root\frontend"
try{& npm.cmd ci --no-audit --no-fund;if($LASTEXITCODE){throw 'npm ci failed'};& npm.cmd run build;if($LASTEXITCODE){throw 'Frontend build failed'}}finally{Pop-Location}
New-Item -ItemType Directory -Force "$root\backend\src\main\resources\static"|Out-Null
Copy-Item "$root\frontend\dist\*" "$root\backend\src\main\resources\static" -Recurse -Force
& "$env:SMARTCARD_HOME\tools\apache-maven-3.9.16\bin\mvn.cmd" -q -f "$root\backend\pom.xml" package
if($LASTEXITCODE){throw 'Backend build failed'}
if($Android){
 $env:ANDROID_HOME=if($env:ANDROID_HOME){$env:ANDROID_HOME}else{"$env:LOCALAPPDATA\Android\Sdk"}
 Push-Location "$root\android"
 try{& .\gradlew.bat :app:assembleDebug :kiosk:assembleDebug --console=plain --no-daemon;if($LASTEXITCODE){throw 'Android build failed'}}finally{Pop-Location}
 New-Item -ItemType Directory -Force "$root\dist" | Out-Null
 Copy-Item "$root\android\app\build\outputs\apk\debug\app-debug.apk" "$root\dist\AgriCard-Employee.apk" -Force
 Copy-Item "$root\android\kiosk\build\outputs\apk\debug\kiosk-debug.apk" "$root\dist\AgriCard-Kiosk.apk" -Force
}
