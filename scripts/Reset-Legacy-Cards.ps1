param([switch]$ConfirmReset,[switch]$AllCards)
$ErrorActionPreference='Stop'
if(!$ConfirmReset){throw 'This removes main v1 card rows and archives its EEPROM. Run with -ConfirmReset only when reissuing legacy cards is intended.'}
$root=Split-Path $PSScriptRoot -Parent
. "$PSScriptRoot\LegacyCardBackup.ps1"
$resetLock=$null
Push-Location $root
try{
 $db='agricard-db-1'
 $inspect=& docker inspect $db | ConvertFrom-Json
 $label=$inspect[0].Config.Labels.'com.docker.compose.project'
 if($LASTEXITCODE -or $label -ne 'agricard'){throw 'Expected main Docker project agricard, not security. No reset performed.'}
 $null=New-Item -ItemType Directory -Path "$root\data" -Force
 # Keep concurrent resets from pairing one run's DB with the other run's EEPROM.
 $resetLock=[IO.FileStream]::new("$root\data\card-crypto-reset.lock",[IO.FileMode]::OpenOrCreate,
  [IO.FileAccess]::ReadWrite,[IO.FileShare]::None,4096,[IO.FileOptions]::DeleteOnClose)
 & docker compose -p agricard -f compose.yaml -f compose.card.yaml stop backend frontend
 if($LASTEXITCODE){throw 'Cannot stop main application'}
 & "$PSScriptRoot\Docker-Card.ps1" -Stop
 Invoke-LegacyCardDataReset -DbContainer $db -Eeprom "$root\data\docker-card\cards.eeprom" `
  -BackupRoot "$root\data\card-crypto-backup" -AllCards:$AllCards
 Write-Host 'Next: scripts/Docker-Card.ps1, then scripts/Seed-Demo.ps1 -BaseUrl http://localhost:<WEB_PORT>'
}finally{
 if($resetLock){$resetLock.Dispose()}
 Pop-Location
}
