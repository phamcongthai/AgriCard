param([switch]$Open)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$backendJar=Join-Path $root 'backend\target\agricard-1.0.0.jar'

function Test-RepoBackend($owner) {
 if(!$owner -or $owner.Name -notin @('java.exe','javaw.exe') -or !$owner.CommandLine){return $false}
 # Inspect JVM arguments up to the entry point. A repo path in an application argument
 # (or a stale PID file) does not identify the JAR that Java is actually running.
 $tokens=[regex]::Matches($owner.CommandLine,'(?:[^\s"]+|"[^"]*")+')
 for($i=1;$i -lt $tokens.Count-1;$i++){
  $arg=$tokens[$i].Value.Trim('"')
  if($arg -ceq '-jar'){
   $jar=$tokens[$i+1].Value.Trim('"')
   if($jar -notmatch '^(?:[a-z]:[\\/]|[\\/]{2})'){return $false}
   return [IO.Path]::GetFullPath($jar) -ieq $backendJar
  }
  if(!$arg.StartsWith('-')){break}
 }
 return $false
}

function Get-RepoBackendListener {
 $ownerIds=@(Get-NetTCPConnection -State Listen -ErrorAction Stop |
  Where-Object LocalPort -eq 8180 | Select-Object -ExpandProperty OwningProcess -Unique)
 if(!$ownerIds.Count){return}
 $conflicts=foreach($ownerId in $ownerIds){
  $owner=Get-CimInstance Win32_Process -Filter "ProcessId=$ownerId"
  if(!(Test-RepoBackend $owner)){
   $name=if($owner){$owner.Name}else{'unknown process'}
   "$name (PID $ownerId)"
  }
 }
 if($conflicts){
  throw "Port 8180 conflict: $($conflicts -join ', '). Expected the Windows backend at '$backendJar'. If Docker publishes 8180, use the Docker stack or release its port first."
 }
 if($ownerIds.Count -ne 1){throw "Port 8180 conflict: multiple Windows backends are listening (PIDs $($ownerIds -join ', '))."}
 return $ownerIds[0]
}

# Reject a foreign listener before reading Windows config or starting PostgreSQL/Simulator.
$null=Get-RepoBackendListener
$cfg=Get-Content "$root\data\config.json" -Raw | ConvertFrom-Json
$env:AGRI_HOME=$root
$env:SMARTCARD_HOME=if(Test-Path "$root\tools\SmartCard\tools") {"$root\tools\SmartCard"} else {$cfg.smartcardHome}
$env:AGRI_DB_PASSWORD=$cfg.dbPassword
$env:AGRI_MASTER_KEY=$cfg.masterKey
$env:AGRI_ADMIN_PASSWORD=$cfg.adminPassword
$env:PGPASSWORD=$cfg.dbPassword
$env:JAVA_HOME="$env:SMARTCARD_HOME\tools\jdk-25.0.5+8"
$pg="$root\tools\pgsql\bin"
New-Item -ItemType Directory -Force "$root\logs" | Out-Null
& "$pg\pg_isready.exe" -h 127.0.0.1 -p 55432 -U agricard | Out-Null
if($LASTEXITCODE -ne 0){
 & "$pg\pg_ctl.exe" -D "$root\data\postgres" -l "$root\logs\postgres.log" -o '-p 55432 -h 127.0.0.1' start
 if($LASTEXITCODE){throw 'PostgreSQL could not start'}
}
if(!(Get-NetTCPConnection -State Listen -LocalPort 9085 -ErrorAction SilentlyContinue)){
 $args=@('-p=9085',('"-o='+$root+'\data\cards.eeprom"'))
 if(Test-Path "$root\data\cards.eeprom"){$args+=('"-i='+$root+'\data\cards.eeprom"')}
 $process=Start-Process "$env:SMARTCARD_HOME\tools\oracle-javacard-26.0\runtime\bin\jcsw.exe" -ArgumentList $args -WindowStyle Hidden -PassThru -RedirectStandardOutput "$root\logs\simulator.log" -RedirectStandardError "$root\logs\simulator.err"
 $process.Id|Set-Content "$root\data\simulator.pid"
}
$backendId=Get-RepoBackendListener
$backend=$null
if(!$backendId){
 $backend=Start-Process "$env:JAVA_HOME\bin\java.exe" -ArgumentList '-Dfile.encoding=UTF-8','-jar',('"'+$backendJar+'"'),'--debug=false','--logging.level.org.springframework.web=INFO','--logging.level.org.springframework.jdbc=INFO' -WorkingDirectory $root -WindowStyle Hidden -PassThru -RedirectStandardOutput "$root\logs\backend.log" -RedirectStandardError "$root\logs\backend.err"
 $backendId=$backend.Id
 $backendId|Set-Content -LiteralPath "$root\data\backend.pid"
}
$ready=$false
for($i=0;$i -lt 40;$i++){
 $listener=Get-RepoBackendListener
 if($listener){
  if($listener -ne $backendId){throw "Port 8180 changed owner during startup (PID $backendId to $listener). Run Start.cmd again."}
  $health=$null
  try{$health=Invoke-RestMethod http://127.0.0.1:8180/api/health -TimeoutSec 2}catch{}
  if($health.status -eq 'UP' -and (Get-RepoBackendListener) -eq $backendId){$ready=$true;break}
 }
 if($backend -and $backend.HasExited){break}
 Start-Sleep -Milliseconds 500
}
if(!$ready){throw "Backend not ready. See $root\logs\backend.log"}
$backendId|Set-Content -LiteralPath "$root\data\backend.pid"
Write-Host "AgriCard ready: http://localhost:8180 (Windows backend PID $backendId)" -ForegroundColor Green
Write-Host 'Admin: /admin | Employee: /employee | Kiosk: /kiosk'
if($Open){Start-Process 'http://localhost:8180'}
