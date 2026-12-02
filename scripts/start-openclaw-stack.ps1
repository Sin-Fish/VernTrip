# 启动 OpenClaw Gateway + 后端（openclaw 引擎）
# 用法：powershell -ExecutionPolicy Bypass -File scripts\start-openclaw-stack.ps1
# 说明：token 从 openclaw-runtime\state\runtime-secrets.json 读取，模型 key 从 .env.local 读取，不写死在脚本里。

$ErrorActionPreference = 'Stop'

$root = Split-Path -Parent $PSScriptRoot
$state = Join-Path $root 'openclaw-runtime\state'
$secretsFile = Join-Path $state 'runtime-secrets.json'
$envFile = Join-Path $root '.env.local'
$node = 'D:\Aeolyn\DiagonAlley\Application\Nodejs\node.exe'
$cli = Join-Path $root 'openclaw-runtime\host\node_modules\openclaw\openclaw.mjs'
$jar = Join-Path $root 'vernflow-backend\build\libs\vernflow-backend-0.1.0.jar'

function Read-DotEnv([string]$path, [string]$key) {
    if (-not (Test-Path $path)) { return $null }
    $line = Get-Content $path -Encoding UTF8 | Where-Object { $_ -match "^$([regex]::Escape($key))=" } | Select-Object -First 1
    if (-not $line) { return $null }
    return ($line -split '=', 2)[1].Trim()
}

function Test-Port([int]$port) {
    return [bool](Get-NetTCPConnection -LocalPort $port -State Listen -ErrorAction SilentlyContinue)
}

if (-not (Test-Path $secretsFile)) { throw "找不到 $secretsFile" }
if (-not (Test-Path $cli)) { throw "找不到 openclaw CLI：$cli。先在 openclaw-runtime\host 里执行 npm install。" }
if (-not (Test-Path $jar)) { throw "找不到后端 jar：$jar。先执行 gradlew :vernflow-backend:bootJar。" }

$secrets = Get-Content $secretsFile -Raw -Encoding UTF8 | ConvertFrom-Json
$deepseekKey = Read-DotEnv $envFile 'DEEPSEEK_API_KEY'
$amapKey = Read-DotEnv $envFile 'AMAP_WEB_SERVICE_KEY'

$env:OPENCLAW_STATE_DIR = $state
$env:OPENCLAW_CONFIG_PATH = Join-Path $state 'openclaw.json'
$env:OPENCLAW_GATEWAY_TOKEN = $secrets.gatewayToken
$env:VERNTRIP_OPENCLAW_SERVICE_TOKEN = $secrets.serviceToken
if ($deepseekKey) { $env:DEEPSEEK_API_KEY = $deepseekKey }
if ($amapKey) { $env:AMAP_WEB_SERVICE_KEY = $amapKey }

if (Test-Port 18789) {
    Write-Output 'gateway 已在 18789 运行，跳过启动'
} else {
    $gw = Start-Process -FilePath $node -ArgumentList "`"$cli`"", 'gateway', 'run', '--port', '18789' `
        -WorkingDirectory $state `
        -RedirectStandardOutput (Join-Path $root 'openclaw-gw.out.log') `
        -RedirectStandardError (Join-Path $root 'openclaw-gw.err.log') `
        -WindowStyle Hidden -PassThru
    Write-Output "gateway 启动中 pid=$($gw.Id)，等待就绪..."
    for ($i = 0; $i -lt 30; $i++) {
        Start-Sleep -Seconds 2
        if (Test-Port 18789) { break }
    }
    if (-not (Test-Port 18789)) { throw 'gateway 未能在 60 秒内监听 18789，请查看 openclaw-gw.err.log' }
    Write-Output 'gateway 就绪'
}

if (Test-Port 8080) {
    Write-Output '8080 已被占用：请先停掉现有后端，再用本脚本启动，否则引擎仍是 legacy'
} else {
    $env:ASSISTANT_ENGINE = 'openclaw'
    $be = Start-Process -FilePath 'java.exe' -ArgumentList '-jar', 'vernflow-backend\build\libs\vernflow-backend-0.1.0.jar' `
        -WorkingDirectory $root `
        -RedirectStandardOutput (Join-Path $root 'backend-openclaw.out.log') `
        -RedirectStandardError (Join-Path $root 'backend-openclaw.err.log') `
        -WindowStyle Hidden -PassThru
    Write-Output "后端启动中 pid=$($be.Id)，等待就绪..."
    for ($i = 0; $i -lt 40; $i++) {
        Start-Sleep -Seconds 2
        try {
            $health = Invoke-WebRequest 'http://localhost:8080/actuator/health' -UseBasicParsing -TimeoutSec 3
            if ($health.StatusCode -eq 200) { break }
        } catch { }
    }
    Write-Output '后端就绪'
}

Write-Output ''
Write-Output '当前状态：'
foreach ($port in 18789, 8080, 5173, 8000) {
    $label = switch ($port) { 18789 { 'OpenClaw Gateway' } 8080 { '后端' } 5173 { '前端' } 8000 { 'AI 服务' } }
    $status = if (Test-Port $port) { 'LISTENING' } else { 'DOWN' }
    Write-Output ("  {0,-18} {1,-5} {2}" -f $label, $port, $status)
}
