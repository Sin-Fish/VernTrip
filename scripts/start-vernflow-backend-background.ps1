$root = Split-Path -Parent $PSScriptRoot
$stdout = Join-Path $root "vernflow-backend-dev.out.log"
$stderr = Join-Path $root "vernflow-backend-dev.err.log"
$jar = Get-ChildItem (Join-Path $root "vernflow-backend\build\libs\vernflow-backend-*.jar") |
    Sort-Object LastWriteTime -Descending |
    Select-Object -First 1

if (-not $jar) {
    throw "Backend JAR was not found. Run gradlew :vernflow-backend:bootJar first."
}

# Load repo-root .env.local (AMap key etc). Existing process env vars win.
$envFile = Join-Path $root ".env.local"
if (Test-Path $envFile) {
    foreach ($line in Get-Content $envFile -Encoding UTF8) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith("#") -or -not $trimmed.Contains("=")) {
            continue
        }
        $name, $value = $trimmed.Split("=", 2)
        $name = $name.Trim()
        $value = $value.Trim().Trim('"').Trim("'")
        if ($name -and -not [Environment]::GetEnvironmentVariable($name, "Process")) {
            [Environment]::SetEnvironmentVariable($name, $value, "Process")
        }
    }
}

$process = Start-Process `
    -FilePath "java.exe" `
    -ArgumentList "-jar", $jar.FullName `
    -WorkingDirectory $root `
    -RedirectStandardOutput $stdout `
    -RedirectStandardError $stderr `
    -WindowStyle Hidden `
    -PassThru

Write-Output $process.Id
