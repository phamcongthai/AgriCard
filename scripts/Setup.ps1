param(
 [string]$SmartCardHome,
 [string]$PostgresHome,
 [string]$OracleToolsZip,
 [string]$OracleSimulatorZip,
 [switch]$SkipDemo
)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
[Net.ServicePointManager]::SecurityProtocol=[Net.SecurityProtocolType]::Tls12
if(Test-Path "$root\data\config.json"){throw 'Already initialized. Run Start.cmd. To create an independent installation use a new clone folder.'}
foreach($port in @(8180,55432,9085)){
 if(Get-NetTCPConnection -State Listen -LocalPort $port -ErrorAction SilentlyContinue){throw "Port $port is occupied. Stop the other AgriCard instance first."}
}
New-Item -ItemType Directory -Force "$root\tools\downloads","$root\data","$root\logs"|Out-Null
$downloads="$root\tools\downloads"
function Fetch([string]$Url,[string]$File,[string]$Sha256){
 if(!(Test-Path $File)){Write-Host "Downloading $([IO.Path]::GetFileName($File))";Invoke-WebRequest $Url -UseBasicParsing -OutFile $File}
 if($Sha256 -and (Get-FileHash $File -Algorithm SHA256).Hash -ne $Sha256){throw "Checksum mismatch: $File"}
}
function Unpack([string]$Archive,[string]$Destination){
 New-Item -ItemType Directory -Force $Destination|Out-Null
 & tar.exe -xf $Archive -C $Destination
 if($LASTEXITCODE){throw "Could not extract $Archive"}
}
if(!$SmartCardHome){
 foreach($candidate in @($env:SMARTCARD_HOME,'D:\SmartCard',"$root\tools\SmartCard")){
  if($candidate -and (Test-Path "$candidate\tools\oracle-javacard-26.0\runtime\bin\jcsw.exe")){$SmartCardHome=$candidate;break}
 }
}
if(!$SmartCardHome){$SmartCardHome="$root\tools\SmartCard"}
$SmartCardHome=[IO.Path]::GetFullPath($SmartCardHome)
New-Item -ItemType Directory -Force "$SmartCardHome\tools","$SmartCardHome\config"|Out-Null
if(!(Test-Path "$SmartCardHome\tools\javacard-tools-26.0\lib\api_classic-3.2.0.jar")){
 if(!$OracleToolsZip){throw 'Java Card Tools 26.0 required. Download from https://www.oracle.com/java/technologies/javacard-downloads.html after accepting its license, then rerun with -OracleToolsZip C:\path\tools.zip -OracleSimulatorZip C:\path\simulator.zip. Or specify -SmartCardHome D:\SmartCard for an existing installation.'}
 Unpack $OracleToolsZip "$downloads\oracle-tools"
 $lib=Get-ChildItem "$downloads\oracle-tools" -Recurse -Filter api_classic-3.2.0.jar|Select-Object -First 1
 if(!$lib){throw 'Tools ZIP must contain api_classic-3.2.0.jar (Java Card Tools 26.0).'}
 Copy-Item (Split-Path $lib.DirectoryName -Parent) "$SmartCardHome\tools\javacard-tools-26.0" -Recurse
}
if(!(Test-Path "$SmartCardHome\tools\oracle-javacard-26.0\runtime\bin\jcsw.exe")){
 if(!$OracleSimulatorZip){throw 'Windows Oracle Simulator 26.0 ZIP required: use -OracleSimulatorZip.'}
 Unpack $OracleSimulatorZip "$downloads\oracle-simulator"
 $exe=Get-ChildItem "$downloads\oracle-simulator" -Recurse -Filter jcsw.exe|Select-Object -First 1
 if(!$exe){throw 'Simulator ZIP must contain runtime/bin/jcsw.exe.'}
 Copy-Item (Split-Path (Split-Path $exe.DirectoryName -Parent) -Parent) "$SmartCardHome\tools\oracle-javacard-26.0" -Recurse
}
if(!(Test-Path "$SmartCardHome\tools\jdk-25.0.5+8\bin\java.exe")){
 Fetch 'https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5%2B8/OpenJDK25U-jdk_x64_windows_hotspot_25.0.5_8.zip' "$downloads\jdk.zip" '636bdc13dc649ddc7d5921c5c7d23cca6e44fd19d662b45cc9c02135a6c96c42'
 Unpack "$downloads\jdk.zip" "$SmartCardHome\tools"
}
if(!(Test-Path "$SmartCardHome\tools\apache-maven-3.9.16\bin\mvn.cmd")){
 $url='https://archive.apache.org/dist/maven/maven-3/3.9.16/binaries/apache-maven-3.9.16-bin.zip'
 Fetch $url "$downloads\maven.zip" ''
 $sha=((Invoke-WebRequest "$url.sha512" -UseBasicParsing).Content.Trim() -split '\s+')[0]
 if((Get-FileHash "$downloads\maven.zip" -Algorithm SHA512).Hash -ne $sha){throw 'Maven checksum mismatch'}
 Unpack "$downloads\maven.zip" "$SmartCardHome\tools"
}
$clientConfig=& "$PSScriptRoot\Get-CardClientConfig.ps1" -SmartCardHome $SmartCardHome
$installedConfig=Join-Path $SmartCardHome 'config\oracle-client.properties'
if($clientConfig -ne $installedConfig){
 [IO.File]::Copy($clientConfig,$installedConfig,$false)
}
if(!(Test-Path "$root\tools\pgsql\bin\pg_ctl.exe")){
 if($PostgresHome){Copy-Item $PostgresHome "$root\tools\pgsql" -Recurse}
 else{
  Fetch 'https://get.enterprisedb.com/postgresql/postgresql-17.12-3-windows-x64-binaries.zip' "$downloads\postgresql.zip" '6ae2465747d38647b156ad2465b16a3e463e88e4b22bd8e154333144c7b04ef4'
  Unpack "$downloads\postgresql.zip" "$root\tools"
 }
}
$nodeUsable=$false
if((Get-Command node.exe -ErrorAction SilentlyContinue) -and (Get-Command npm.cmd -ErrorAction SilentlyContinue)){
 $nodeVersion=[version]((& node.exe -p 'process.versions.node').Trim())
 $nodeUsable=($nodeVersion.Major -eq 20 -and $nodeVersion.Minor -ge 19) -or ($nodeVersion.Major -eq 22 -and $nodeVersion.Minor -ge 12) -or ($nodeVersion.Major -ge 24)
}
if(!$nodeUsable){
 $version='24.11.1';$name="node-v$version-win-x64"
 Fetch "https://nodejs.org/dist/v$version/$name.zip" "$downloads\node.zip" ''
 $sums=(Invoke-WebRequest "https://nodejs.org/dist/v$version/SHASUMS256.txt" -UseBasicParsing).Content
 $line=$sums -split "`n"|Where-Object {$_ -match " $([regex]::Escape($name)).zip$"}|Select-Object -First 1
 if(!$line -or (Get-FileHash "$downloads\node.zip" -Algorithm SHA256).Hash -ne ($line -split '\s+')[0]){throw 'Node checksum mismatch'}
 Unpack "$downloads\node.zip" "$root\tools"
 $env:PATH="$root\tools\$name;$env:PATH"
}
$env:JAVA_HOME="$SmartCardHome\tools\jdk-25.0.5+8"
$env:SMARTCARD_HOME=$SmartCardHome
$random=[Security.Cryptography.RandomNumberGenerator]::Create()
function RandomHex([int]$Count){$bytes=New-Object byte[] $Count;$random.GetBytes($bytes);return [BitConverter]::ToString($bytes).Replace('-','').ToLowerInvariant()}
$cfg=@{dbPassword=(RandomHex 24);masterKey=(RandomHex 32);adminPassword='AgriAdmin@2026';smartcardHome=$SmartCardHome}
$env:PGPASSWORD=$cfg.dbPassword
$pw="$root\data\pg-password.txt"
[IO.File]::WriteAllText($pw,$cfg.dbPassword,[Text.UTF8Encoding]::new($false))
$pg="$root\tools\pgsql\bin"
try{& "$pg\initdb.exe" -D "$root\data\postgres" -U agricard "--pwfile=$pw" -A scram-sha-256 -E UTF8 --locale=C;if($LASTEXITCODE){throw 'initdb failed'}}finally{Remove-Item -LiteralPath $pw -ErrorAction SilentlyContinue}
[IO.File]::WriteAllText("$root\data\config.json",($cfg|ConvertTo-Json),[Text.UTF8Encoding]::new($false))
& "$pg\pg_ctl.exe" -D "$root\data\postgres" -l "$root\logs\postgres.log" -o '-p 55432 -h 127.0.0.1' start
if($LASTEXITCODE){throw 'PostgreSQL failed'}
& "$pg\createdb.exe" -h 127.0.0.1 -p 55432 -U agricard agricard
if($LASTEXITCODE){throw 'createdb failed'}
foreach($file in @('001-schema.sql','002-demo.sql')){
 & "$pg\psql.exe" -X -h 127.0.0.1 -p 55432 -U agricard -d agricard -v ON_ERROR_STOP=1 -f "$root\database\$file"
 if($LASTEXITCODE){throw "SQL import failed: $file"}
}
& "$PSScriptRoot\Build.ps1"
& "$PSScriptRoot\Start.ps1"
if(!$SkipDemo){& "$PSScriptRoot\Seed-Demo.ps1"}
Write-Host 'Setup complete. Open http://localhost:8180/admin (admin / AgriAdmin@2026)' -ForegroundColor Green
