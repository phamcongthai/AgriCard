param([Parameter(Mandatory)][string]$SmartCardHome)
$ErrorActionPreference='Stop'
$configured=Join-Path $SmartCardHome 'config\oracle-client.properties'
$sample=Join-Path $SmartCardHome 'tools\oracle-javacard-26.0\samples\client.config.properties'
foreach($path in @($configured,$sample)){
 if(Test-Path -LiteralPath $path -PathType Leaf){return (Get-Item -LiteralPath $path).FullName}
}
throw "Missing SCP03 client configuration. Provide $configured for this Simulator, or install the Oracle Simulator sample at $sample."
