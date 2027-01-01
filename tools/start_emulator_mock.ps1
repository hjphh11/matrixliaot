param(
    [string]$Serial = "emulator-5554",
    [ValidateRange(1024, 65535)][int]$Port = 8008,
    [string]$Adb = "adb",
    [switch]$Legacy
)

$ErrorActionPreference = "Stop"
$endpoint = "tcp:$Port"
$base = "http://127.0.0.1:$Port"
$server = Join-Path $PSScriptRoot "mock_homeserver.py"
$mode = if ($Legacy) { "legacy" } else { "modern" }
& $Adb -s $Serial reverse --no-rebind $endpoint $endpoint
if ($LASTEXITCODE -ne 0) {
    throw "Cannot map $endpoint on $Serial. Check adb devices and adb reverse --list, or choose another -Port."
}
try {
    Write-Host "Matrix login server: $base (Ctrl+C to stop)"
    python -u $server $Port $base $mode
    if ($LASTEXITCODE -ne 0) { throw "Mock server stopped with exit code $LASTEXITCODE" }
} finally {
    & $Adb -s $Serial reverse --remove $endpoint
}
