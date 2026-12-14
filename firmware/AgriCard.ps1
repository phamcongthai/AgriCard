[CmdletBinding()]
param(
    [ValidateSet('Build', 'Ports', 'Upload', 'Monitor')]
    [string]$Action = 'Build',
    [ValidatePattern('^COM[1-9][0-9]*$')]
    [string]$Port
)

$ErrorActionPreference = 'Stop'
$toolRoot = Join-Path (Split-Path $PSScriptRoot -Parent) 'tools\agri-esp-build'
$cli = Join-Path $toolRoot 'arduino-cli.exe'
$sketch = Join-Path $PSScriptRoot 'AgriCardA'
$board = 'esp32:esp32:esp32'
$build = Join-Path $toolRoot 'build'

if ($Action -eq 'Ports') {
    [System.IO.Ports.SerialPort]::GetPortNames() | Sort-Object
    return
}
if (($Action -eq 'Upload' -or $Action -eq 'Monitor') -and !$Port) {
    throw 'Choose the board explicitly with -Port COMx. Use -Action Ports to list ports.'
}
if (!(Test-Path -LiteralPath $cli)) {
    throw 'Local Arduino CLI not found. Follow the Arduino IDE instructions in firmware/README.md.'
}
$settings = @{
    ARDUINO_DIRECTORIES_DATA = Join-Path $toolRoot 'data'
    ARDUINO_DIRECTORIES_DOWNLOADS = Join-Path $toolRoot 'staging'
    ARDUINO_DIRECTORIES_USER = Join-Path $toolRoot 'user'
    ARDUINO_BOARD_MANAGER_ADDITIONAL_URLS = 'https://espressif.github.io/arduino-esp32/package_esp32_index.json'
}
$previous = @{}
try {
    foreach ($key in $settings.Keys) {
        $previous[$key] = [Environment]::GetEnvironmentVariable($key)
        [Environment]::SetEnvironmentVariable($key, $settings[$key])
    }
    if ($Action -eq 'Monitor') {
        & $cli monitor --port $Port --config baudrate=115200
        if ($LASTEXITCODE) { throw "Monitor failed on $Port." }
        return
    }
    & $cli compile --jobs 4 --fqbn $board --build-path $build $sketch
    if ($LASTEXITCODE) { throw 'Compilation failed.' }
    if ($Action -eq 'Upload') {
        & $cli upload --port $Port --fqbn $board --build-path $build $sketch
        if ($LASTEXITCODE) { throw "Upload failed on $Port." }
    }
} finally {
    foreach ($key in $previous.Keys) {
        [Environment]::SetEnvironmentVariable($key, $previous[$key])
    }
}
