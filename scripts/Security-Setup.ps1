param([string]$Python='python')
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
Push-Location $root
try {
 # Keep setup tooling patched on subsequent pulls without regenerating identities.
 if(!(Test-Path 'tools/security-venv/Scripts/python.exe')) {
  & $Python -m venv tools/security-venv
  if($LASTEXITCODE){throw 'Python 3.11+ required for PKI setup'}
 }
 & .\tools\security-venv\Scripts\python.exe -m pip install -r security/setup-requirements.txt
 if($LASTEXITCODE){throw 'Security setup dependencies failed'}
 if(!(Test-Path 'data/security/security.env')) {
  & .\tools\security-venv\Scripts\python.exe security/generate-secrets.py
  if($LASTEXITCODE){throw 'PKI generation failed'}
 }
 $composeFiles=@('-f','compose.security.yaml')
 if(Select-String -Path data/security/security.env -Pattern '^ORACLE_SIMULATOR_HOME=' -Quiet) {
  $composeFiles+=@('-f','compose.security.card.yaml')
 }
 & docker compose --env-file data/security/security.env @composeFiles up -d --build --wait --wait-timeout 240
 if($LASTEXITCODE){throw 'Security environment not ready; inspect docker compose logs'}
 Write-Host 'Security stack: https://localhost:8443. Trust data/security/ca.crt ONLY for this local demo. See docs/SECURITY.md.'
} finally {Pop-Location}
