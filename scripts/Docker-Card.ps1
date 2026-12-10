param([string]$SmartCardHome='D:\SmartCard',[switch]$Stop)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$data="$root\data\docker-card"
if($Stop){
 if(Test-Path "$data\simulator.pid"){
  $ownedId=[int](Get-Content "$data\simulator.pid")
  $owned=Get-CimInstance Win32_Process -Filter "ProcessId=$ownedId" -ErrorAction SilentlyContinue
  if($owned -and $owned.CommandLine.Contains($data)){Stop-Process -Id $ownedId;Wait-Process -Id $ownedId -ErrorAction SilentlyContinue}
 }
 exit
}
if(!(Test-Path "$root\.env")){throw 'Run Docker-Setup.cmd first.'}
$SmartCardHome=(Get-Item -LiteralPath $SmartCardHome).FullName
$sim="$SmartCardHome\tools\oracle-javacard-26.0"
if(!(Test-Path "$sim\runtime\bin\jcsw.exe")){throw 'Oracle Simulator 26.0 required; see Handofff.md.'}
$envFile=Join-Path $root '.env'
$text=[IO.File]::ReadAllText($envFile)
$hasClientSetting=$text -match '(?m)^ORACLE_CLIENT_PROPERTIES=[^\r\n]+'
$legacyInstall=($text -match '(?m)^ORACLE_SIMULATOR_DIR=') -and (Test-Path -LiteralPath "$data\cards.eeprom" -PathType Leaf)
if(!$hasClientSetting -and !$legacyInstall){
 $clientConfig=& "$PSScriptRoot\Get-CardClientConfig.ps1" -SmartCardHome $SmartCardHome
 $clientPath=$clientConfig.Replace('\','/').Replace("'","\'")
 $text=($text -split "`n" | Where-Object {$_ -notmatch '^ORACLE_CLIENT_PROPERTIES='}) -join "`n"
 $text=$text.TrimEnd()+"`nORACLE_CLIENT_PROPERTIES='$clientPath'"
}
$env:SMARTCARD_HOME=$SmartCardHome
& "$PSScriptRoot\Build-Card.ps1"
New-Item -ItemType Directory -Force $data,"$root\logs"|Out-Null
if(Get-NetTCPConnection -LocalPort 19085 -State Listen -ErrorAction SilentlyContinue){throw 'Port 19085 is occupied. Stop the previous Docker card simulator first.'}
$arguments=@('-p=19085',('"-o='+$data+'\cards.eeprom"'))
if(Test-Path "$data\cards.eeprom"){$arguments+=('"-i='+$data+'\cards.eeprom"')}
$process=Start-Process "$sim\runtime\bin\jcsw.exe" -ArgumentList $arguments -WindowStyle Hidden -PassThru -RedirectStandardOutput "$root\logs\docker-simulator.log" -RedirectStandardError "$root\logs\docker-simulator.err"
$process.Id|Set-Content "$data\simulator.pid"
$simPath=$sim.Replace('\','/').Replace("'","\'")
$text=($text -split "`n"|Where-Object {$_ -notmatch '^ORACLE_SIMULATOR_DIR='}) -join "`n"
[IO.File]::WriteAllText($envFile,$text.TrimEnd()+"`nORACLE_SIMULATOR_DIR='$simPath'`n",[Text.UTF8Encoding]::new($false))
Push-Location $root
try{& docker compose -f compose.yaml -f compose.card.yaml up -d --build --wait;if($LASTEXITCODE){throw 'Card-enabled backend startup failed'}}finally{Pop-Location}
Write-Host 'Card-enabled backend ready. Run Seed-Demo.ps1 to verify provisioning and APDU readback.'
