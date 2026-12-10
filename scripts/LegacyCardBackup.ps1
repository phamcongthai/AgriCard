function Get-EepromBackupHash([string]$Path) {
 $stream=[IO.File]::OpenRead($Path)
 $sha=[Security.Cryptography.SHA256]::Create()
 try { return [BitConverter]::ToString($sha.ComputeHash($stream)) }
 finally { $sha.Dispose(); $stream.Dispose() }
}

# The caller stops the application's writers and Simulator before invoking this function.
function Invoke-LegacyCardDataReset {
 param(
  [Parameter(Mandatory)][string]$DbContainer,
  [Parameter(Mandatory)][string]$Eeprom,
  [Parameter(Mandatory)][string]$BackupRoot,
  [switch]$AllCards
 )
 $ErrorActionPreference='Stop'
 $null=New-Item -ItemType Directory -Path $backupRoot -Force
 $backup=Join-Path $backupRoot (Get-Date -Format 'yyyyMMdd-HHmmss-fffffff')
 $staging="$backup.partial"
 $null=New-Item -ItemType Directory -Path $staging
 $savedImage=Join-Path $staging 'legacy-cards.eeprom'
 $dump=Join-Path $staging 'database.dump'
 $remoteDump="/tmp/agricard-$([guid]::NewGuid()).dump"
 try {
  & docker exec $DbContainer pg_dump -U agricard -d agricard -Fc -f $remoteDump
  if($LASTEXITCODE){throw 'Database backup failed; reset stopped.'}
  & docker cp "${DbContainer}:$remoteDump" $dump
  if($LASTEXITCODE -or (Get-Item -LiteralPath $dump).Length -eq 0){throw 'Database backup copy failed; reset stopped.'}
 } finally {
  & docker exec $DbContainer rm -f $remoteDump
  if($LASTEXITCODE){Write-Warning "Could not remove temporary dump $remoteDump from the DB container."}
 }

 $hasImage=Test-Path -LiteralPath $eeprom -PathType Leaf
 if($hasImage){
  if((Get-Item -LiteralPath $eeprom).Length -eq 0){throw 'EEPROM is empty; reset stopped.'}
  Copy-Item -LiteralPath $eeprom -Destination $savedImage
  if((Get-EepromBackupHash $eeprom) -ne (Get-EepromBackupHash $savedImage)){
   throw 'EEPROM backup checksum mismatch; reset stopped.'
  }
 } else {
  $hasCards=& docker exec $DbContainer psql -XAt -U agricard -d agricard -c 'SELECT EXISTS (SELECT 1 FROM cards);'
  if($LASTEXITCODE -or $hasCards -ne 'f'){throw 'Missing EEPROM for existing cards; reset stopped.'}
 }
 [IO.Directory]::Move($staging,$backup)

 Get-Content -Raw -Encoding UTF8 -LiteralPath "$PSScriptRoot\..\database\003-card-crypto.sql" |
  docker exec -i $DbContainer psql -X -v ON_ERROR_STOP=1 -U agricard -d agricard -f -
 if($LASTEXITCODE){throw 'Migration failed'}
 $modern=& docker exec $DbContainer psql -XAt -U agricard -d agricard -c 'SELECT count(*) FROM cards WHERE crypto_version>=2;'
 if($LASTEXITCODE){throw 'Version check failed'}
 $resetAll=$AllCards.IsPresent.ToString().ToLowerInvariant()
 Get-Content -Raw -Encoding UTF8 -LiteralPath "$PSScriptRoot\sql\reset-legacy-cards.sql" |
  docker exec -i $DbContainer psql -X -v ON_ERROR_STOP=1 -v "all_cards=$resetAll" -U agricard -d agricard -f -
 if($LASTEXITCODE){throw 'Legacy reset failed'}
 if($hasImage -and ($AllCards -or $modern -eq '0')){
  Remove-Item -LiteralPath $eeprom
 }
 Write-Host "Legacy cards removed; users, permissions, logs retained. Backup: $backup"
}
