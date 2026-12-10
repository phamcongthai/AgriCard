param([string]$BaseUrl,[switch]$WithCard)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
if(!$BaseUrl){
 $line=Get-Content "$root\.env"|Where-Object {$_ -match '^WEB_PORT='}|Select-Object -First 1
 $port=if($line){($line -split '=',2)[1]}else{'8180'}
 $BaseUrl="http://127.0.0.1:$port"
}
$BaseUrl=$BaseUrl.TrimEnd('/')
function Api([string]$Path,[string]$Token,$Body){
 $options=@{Uri="$BaseUrl/api$Path";Method='GET';Headers=@{}}
 if($Token){$options.Headers.Authorization="Bearer $Token"}
 if($null -ne $Body){$options.Method='POST';$options.ContentType='application/json; charset=utf-8';$options.Body=[Text.Encoding]::UTF8.GetBytes(($Body|ConvertTo-Json -Compress))}
 Invoke-RestMethod @options
}
$health=Api '/health' '' $null
if($health.status -ne 'UP'){throw 'Backend/DB not ready'}
foreach($route in @('admin','employee','kiosk')){
 $page=Invoke-WebRequest "$BaseUrl/$route" -UseBasicParsing
 $text=[Text.Encoding]::UTF8.GetString($page.RawContentStream.ToArray())
 if($page.StatusCode -ne 200 -or $text -notmatch '<title>AgriCard'){throw "HTML failed: $route"}
 Write-Host "PASS HTML $route"
}
$admin=Api '/auth/login' '' @{username='admin';password='AgriAdmin@2026'}
$employee=Api '/auth/login' '' @{username='nv01';password='NhanVien@2026'}
if($admin.role -ne 'ADMIN' -or $employee.role -ne 'NV'){throw 'Seed credentials/roles failed'}
$areas=Api '/public/areas' '' $null
if($areas.Count -ne 3){throw 'Expected 3 seeded areas'}
Write-Host 'PASS login roles, public areas, backend and PostgreSQL'
if($WithCard){
 $overview=Api '/employee/overview' $employee.token $null
 $card=@($overview.cards|Where-Object {$_.status -eq 'ACTIVE'})|Select-Object -First 1
 if(!$card){throw 'No ACTIVE demo card. Run Seed-Demo.ps1 after card setup.'}
 $read=Api "/admin/cards/$($card.id)/read" $admin.token @{}
 if($read.photo -cne $card.photo -or !$read.photo.StartsWith('data:image/jpeg;base64,')){throw 'Actual APDU card readback mismatch'}
 Write-Host 'PASS actual Java Card profile/JPEG readback'
}
