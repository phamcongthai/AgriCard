param([string]$Destination)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
if(!$Destination){$Destination="D:\AgriCard-Transfer-$(Get-Date -Format yyyyMMdd-HHmmss)"}
$Destination=[IO.Path]::GetFullPath($Destination)
if(Test-Path -LiteralPath $Destination){throw 'Destination exists. Choose a new folder; no data will be overwritten.'}
if($Destination.StartsWith($root+'\',[StringComparison]::OrdinalIgnoreCase)){throw 'Choose a destination outside the project.'}
$cfg=Get-Content "$root\data\config.json" -Raw|ConvertFrom-Json
$tools=if(Test-Path "$root\tools\SmartCard\tools") {"$root\tools\SmartCard"}else{$cfg.smartcardHome}
& "$PSScriptRoot\Stop.ps1" -KeepDatabase
$env:PGPASSWORD=$cfg.dbPassword
New-Item -ItemType Directory -Force "$Destination\data","$Destination\logs","$Destination\tools" | Out-Null
& "$root\tools\pgsql\bin\pg_dump.exe" -h 127.0.0.1 -p 55432 -U agricard -d agricard -Fc -f "$Destination\data\transfer.backup"
if($LASTEXITCODE){throw 'Backup failed. Do not use this transfer folder.'}
$folders=@('backend','frontend','card','bridge','scripts','android','licenses','database','demo','config')
if(Test-Path -LiteralPath "$root\dist" -PathType Container){$folders+='dist'}
foreach($folder in $folders){
 & robocopy.exe "$root\$folder" "$Destination\$folder" /E /XD node_modules .gradle .git .idea /XF local.properties *.log /NFL /NDL /NJH /NJS | Out-Null
 if($LASTEXITCODE -ge 8){throw "Could not copy $folder"}
}
Copy-Item "$root\tools\pgsql" "$Destination\tools\pgsql" -Recurse
New-Item -ItemType Directory -Force "$Destination\tools\SmartCard\tools","$Destination\tools\SmartCard\config" | Out-Null
foreach($folder in @('jdk-25.0.5+8','javacard-tools-26.0','oracle-javacard-26.0','apache-maven-3.9.16')){
 Copy-Item "$tools\tools\$folder" "$Destination\tools\SmartCard\tools\$folder" -Recurse
}
Copy-Item "$tools\config\oracle-client.properties" "$Destination\tools\SmartCard\config\oracle-client.properties"
Copy-Item "$root\data\config.json","$root\data\cards.eeprom" "$Destination\data"
Get-ChildItem $root -File | Where-Object {$_.Extension -in @('.cmd','.md','.json') -and $_.Name -ne 'package-lock.json'} | Copy-Item -Destination $Destination
Copy-Item "$root\test-results" "$Destination\test-results" -Recurse
& "$root\tools\pgsql\bin\pg_ctl.exe" -D "$root\data\postgres" -m fast stop
Write-Host "Transfer folder created: $Destination" -ForegroundColor Green
Write-Host 'Copy the WHOLE folder privately. It contains database backup and its encryption key.'
Write-Host 'On the other Windows machine run Restore.cmd ONCE, then Start.cmd.'
Write-Host 'The source application is stopped. Run Start.cmd to use it again.'
