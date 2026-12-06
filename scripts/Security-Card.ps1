param([string]$SmartCardHome='D:\SmartCard',[switch]$Stop)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$store=Join-Path $root 'data/security-card'
$sim=Join-Path $SmartCardHome 'tools/oracle-javacard-26.0/runtime/bin/jcsw.exe'
New-Item -ItemType Directory -Force $store | Out-Null
if($Stop) {
 if(Test-Path "$store/simulator.pid") {
  $simProcessId=[int](Get-Content "$store/simulator.pid")
  $process=Get-CimInstance Win32_Process -Filter "ProcessId=$simProcessId"
  if($process -and $process.ExecutablePath -eq $sim -and $process.CommandLine.Contains('19095')) { Stop-Process -Id $simProcessId }
 }
 return
}
$env:SMARTCARD_HOME=$SmartCardHome
& "$PSScriptRoot/Build-Card.ps1"
if(Get-NetTCPConnection -State Listen -LocalPort 19095 -ErrorAction SilentlyContinue) {
 if(!(Test-Path "$store/simulator.pid")){throw 'Port 19095 occupied by an unknown process'}
 $owner=(Get-NetTCPConnection -State Listen -LocalPort 19095).OwningProcess
 if($owner -ne [int](Get-Content "$store/simulator.pid")){throw 'Port 19095 occupied by another process'}
} else {
 $arguments=@('-p=19095',('"-o='+$store+'\cards.eeprom"'))
 if(Test-Path "$store/cards.eeprom"){$arguments+=('"-i='+$store+'\cards.eeprom"')}
 $process=Start-Process $sim -ArgumentList $arguments -WindowStyle Hidden -PassThru -RedirectStandardOutput "$store/simulator.log" -RedirectStandardError "$store/simulator.err"
 $process.Id | Set-Content "$store/simulator.pid"
}
$env:ORACLE_SIMULATOR_HOME=(Join-Path $SmartCardHome 'tools/oracle-javacard-26.0').Replace('\','/')
$environmentFile=Join-Path $root 'data/security/security.env'
if(!(Test-Path $environmentFile)){throw 'Run Security-Setup.ps1 before Security-Card.ps1'}
$environmentText=Get-Content $environmentFile -Raw -Encoding UTF8
$oracleLine='ORACLE_SIMULATOR_HOME='+$env:ORACLE_SIMULATOR_HOME
if($environmentText -match '(?m)^ORACLE_SIMULATOR_HOME=') {
 $environmentText=[regex]::Replace($environmentText,'(?m)^ORACLE_SIMULATOR_HOME=.*$',$oracleLine)
} else {$environmentText=$environmentText.TrimEnd()+"`n"+$oracleLine+"`n"}
[IO.File]::WriteAllText($environmentFile,$environmentText,[Text.UTF8Encoding]::new($false))
Push-Location $root
try {
 & docker compose --env-file data/security/security.env -f compose.security.yaml -f compose.security.card.yaml up -d --build --wait --wait-timeout 240
 if($LASTEXITCODE){throw 'Security card integration did not start'}
} finally {Pop-Location}
