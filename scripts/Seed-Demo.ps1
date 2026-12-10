param([string]$BaseUrl='http://127.0.0.1:8180')
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$base=$BaseUrl.TrimEnd('/')+'/api'
function Api([string]$Path,[string]$Token,$Body){
 $callArgs=@{Uri="$base$Path";Method='GET';Headers=@{}}
 if($Token){$callArgs.Headers.Authorization="Bearer $Token"}
 if($null -ne $Body){$callArgs.Method='POST';$callArgs.ContentType='application/json; charset=utf-8';$callArgs.Body=[Text.Encoding]::UTF8.GetBytes(($Body|ConvertTo-Json -Depth 12 -Compress))}
 Invoke-RestMethod @callArgs
}
$admin=Api '/auth/login' '' @{username='admin';password='AgriAdmin@2026'}
$manifest=Get-Content "$root\demo\employees.json" -Raw -Encoding UTF8|ConvertFrom-Json
$report=@()
foreach($person in $manifest){
 $user=Api '/auth/login' '' @{username=$person.username;password='NhanVien@2026'}
 $overview=Api '/employee/overview' $user.token $null
 $card=@($overview.cards|Where-Object {$_.status -in @('ACTIVE','LOCKED','PIN_BLOCKED')})
 if(!$card.Count){
  $req=@($overview.requests|Where-Object {$_.status -in @('PENDING','FAILED')})
  if(!$req.Count){
   $photo='data:image/jpeg;base64,'+[Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $root $person.photo)))
   $req=@(Api '/employee/requests' $user.token @{fullName=$person.fullName;dob=$person.dob;cccd=$person.cccd;photo=$photo;pin='123456'})
  }
  Api "/admin/requests/$($req[0].id)/issue" $admin.token @{groupId=$person.groupId}|Out-Null
  $overview=Api '/employee/overview' $user.token $null
  $card=@($overview.cards|Where-Object {$_.status -eq 'ACTIVE'})
 }
 if($card[0].status -ne 'ACTIVE'){throw "Demo card for $($person.username) is blocked/locked. It was not changed."}
 $read=Api "/admin/cards/$($card[0].id)/read" $admin.token @{}
 $expected='data:image/jpeg;base64,'+[Convert]::ToBase64String([IO.File]::ReadAllBytes((Join-Path $root $person.photo)))
 if($read.photo -cne $expected){throw "Card photo mismatch: $($person.username)"}
 $report+=@{username=$person.username;cardId=$card[0].id;status='PASS';bytes=([IO.FileInfo](Join-Path $root $person.photo)).Length}
 Write-Host "PASS $($person.username): JPEG read back from Java Card"
}
New-Item -ItemType Directory -Force "$root\test-results"|Out-Null
[IO.File]::WriteAllText("$root\test-results\demo-card-photos.json",($report|ConvertTo-Json -Depth 4),[Text.UTF8Encoding]::new($false))
