# One-click start for the VernTrip demo stack.
# Usage: powershell -ExecutionPolicy Bypass -File scripts\start-vernflow-demo.ps1
# Starts (only when the port is free): OpenClaw gateway 18789, AI service 8000,
# backend 8080 with ASSISTANT_ENGINE=openclaw, frontend dev server 5173.

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

function Test-Port([int]$port) {
    return [bool](Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue)
}

function Import-DotEnv([string]$path) {
    if (-not (Test-Path $path)) { return }
    foreach ($line in Get-Content $path -Encoding UTF8) {
        $t = $line.Trim()
        if (-not $t -or $t.StartsWith("#") -or -not $t.Contains("=")) { continue }
        $k, $v = $t.Split("=", 2)
        $name = $k.Trim()
        if (-not [Environment]::GetEnvironmentVariable($name, "Process")) {
            [Environment]::SetEnvironmentVariable($name, $v.Trim().Trim('"').Trim("'"), "Process")
        }
    }
}

function Wait-Port([int]$port, [int]$seconds) {
    for ($i = 0; $i -lt $seconds; $i++) {
        if (Test-Port $port) { return $true }
        Start-Sleep -Seconds 1
    }
    return $false
}

Import-DotEnv (Join-Path $root ".env.local")

$stateDir = Join-Path $root "openclaw-runtime\state"
$secretsFile = Join-Path $stateDir "runtime-secrets.json"
if (Test-Path $secretsFile) {
    $secrets = Get-Content $secretsFile -Raw -Encoding UTF8 | ConvertFrom-Json
    $env:OPENCLAW_STATE_DIR = $stateDir
    $env:OPENCLAW_CONFIG_PATH = Join-Path $stateDir "openclaw.json"
    $env:OPENCLAW_GATEWAY_TOKEN = $secrets.gatewayToken
    $env:VERNTRIP_OPENCLAW_SERVICE_TOKEN = $secrets.serviceToken
}
$env:ASSISTANT_ENGINE = "openclaw"
$env:RAG_EMBEDDING_BACKEND = "hash"

$node = "D:\Aeolyn\DiagonAlley\Application\Nodejs\node.exe"
$cli = Join-Path $root "openclaw-runtime\host\node_modules\openclaw\openclaw.mjs"

if (-not (Test-Port 18789)) {
    if (-not (Test-Path $cli)) { throw "Missing openclaw CLI: $cli" }
    Start-Process -FilePath $node -ArgumentList $cli, "gateway", "run", "--port", "18789" `
        -WorkingDirectory $stateDir `
        -RedirectStandardOutput (Join-Path $root "openclaw-gw.out.log") `
        -RedirectStandardError (Join-Path $root "openclaw-gw.err.log") `
        -WindowStyle Hidden | Out-Null
    if (-not (Wait-Port 18789 120)) { throw "Gateway did not listen on 18789. Check openclaw-gw.err.log" }
    Write-Output "gateway 18789 started"
} else {
    Write-Output "gateway 18789 already running"
}

if (-not (Test-Port 8000)) {
    $aiDir = Join-Path $root "vernflow-ai"
    Start-Process -FilePath "powershell.exe" `
        -ArgumentList "-NoProfile", "-WindowStyle", "Hidden", "-Command", `
            "Set-Location '$aiDir'; `$env:RAG_EMBEDDING_BACKEND='hash'; & 'D:\Aeolyn\DiagonAlley\Application\miniconda\python.exe' -m uvicorn app.main:app --host 127.0.0.1 --port 8000 *>> '$(Join-Path $aiDir "ai-service.out.log")'" `
        -WindowStyle Hidden | Out-Null
    if (-not (Wait-Port 8000 90)) { throw "AI service did not listen on 8000. Check vernflow-ai\ai-service.out.log" }
    Write-Output "ai 8000 started"
} else {
    Write-Output "ai 8000 already running"
}

if (-not (Test-Port 8080)) {
    $jar = Get-ChildItem (Join-Path $root "vernflow-backend\build\libs\vernflow-backend-*.jar") |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $jar) { throw "Backend jar missing. Run gradlew :vernflow-backend:bootJar first." }
    Start-Process -FilePath "java.exe" `
        -ArgumentList "-Xms64m", "-Xmx512m", "-XX:MaxMetaspaceSize=256m", "-jar", $jar.FullName `
        -WorkingDirectory $root `
        -RedirectStandardOutput (Join-Path $root "vernflow-backend-dev.out.log") `
        -RedirectStandardError (Join-Path $root "vernflow-backend-dev.err.log") `
        -WindowStyle Hidden | Out-Null
    if (-not (Wait-Port 8080 90)) { throw "Backend did not listen on 8080. Check vernflow-backend-dev.err.log" }
    Write-Output "backend 8080 started"
} else {
    Write-Output "backend 8080 already running (restart it to pick up new code or ENGINE=openclaw)"
}

if (-not (Test-Port 5173)) {
    Start-Process -FilePath "powershell.exe" `
        -ArgumentList "-NoProfile", "-WindowStyle", "Hidden", "-Command", `
            "Set-Location '$(Join-Path $root "vernflow-web")'; npm run dev -- --host 127.0.0.1 *>> '$(Join-Path $root "vernflow-web\web-dev.out.log")'" `
        -WindowStyle Hidden | Out-Null
    if (-not (Wait-Port 5173 90)) { throw "Frontend did not listen on 5173. Check vernflow-web\web-dev.out.log" }
    Write-Output "web 5173 started"
} else {
    Write-Output "web 5173 already running"
}

Start-Sleep -Seconds 3
Write-Output ""
Write-Output "status:"
foreach ($port in 18789, 8000, 8080, 5173) {
    $label = switch ($port) {
        18789 { "openclaw gateway" }
        8000 { "ai service      " }
        8080 { "backend         " }
        5173 { "frontend        " }
    }
    $state = if (Test-Port $port) { "UP" } else { "DOWN" }
    Write-Output ("  {0} {1} {2}" -f $label, $port, $state)
}
Write-Output ""
Write-Output "demo: http://localhost:5173/travel  (demo/demo123)"
