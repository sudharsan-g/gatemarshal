# Starts GateMarshal on Windows without Docker (T45): the backend, the dashboard and the webhook relay,
# each in its own window so its log is easy to read. Close a window to stop that part.
#   .\scripts\start.ps1              backend + dashboard + relay
#   .\scripts\start.ps1 -NoRelay     without the smee.io relay (no webhooks)
param([switch]$NoRelay)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if (-not (Test-Path "$root\.env")) {
    Write-Host "No .env yet: copy .env.example to .env and fill it in (docs\setup.md)." -ForegroundColor Red
    exit 1
}
foreach ($tool in 'java', 'node', 'npm') {
    if (-not (Get-Command $tool -ErrorAction SilentlyContinue)) {
        Write-Host "$tool is not on the PATH. GateMarshal needs Java 17+ and Node 22+ (docs\setup.md)." -ForegroundColor Red
        exit 1
    }
}

function Start-Part($title, $dir, $command) {
    Start-Process powershell -WorkingDirectory $dir -ArgumentList '-NoExit', '-Command',
        "`$Host.UI.RawUI.WindowTitle = 'GateMarshal $title'; $command"
}

Start-Part 'backend' "$root\backend" '.\mvnw.cmd spring-boot:run'
if (-not (Test-Path "$root\dashboard\node_modules")) {
    Start-Part 'dashboard' "$root\dashboard" 'npm install; npm run dev'
} else {
    Start-Part 'dashboard' "$root\dashboard" 'npm run dev'
}
if (-not $NoRelay) {
    $smee = (Get-Content "$root\.env" | Where-Object { $_ -match '^SMEE_URL=' }) -replace '^SMEE_URL=', ''
    if (-not $smee) {
        Write-Host "SMEE_URL is not set in .env, so no webhooks will arrive. Create a channel at https://smee.io/new." -ForegroundColor Yellow
    } else {
        Start-Part 'webhooks' $root "npx --yes smee-client@latest --url $smee --target http://localhost:8080/api/github/webhook"
    }
}
Write-Host "Starting. Backend http://localhost:8080 (ready when its window says 'Started GateMarshalApplication'),"
Write-Host "dashboard http://localhost:5173."
