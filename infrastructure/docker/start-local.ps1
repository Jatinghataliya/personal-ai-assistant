param(
    [ValidateSet('gateway', 'identity', 'communication', 'orchestration', 'llm-gateway', 'frontend', 'ollama')]
    [string] $Service,
    [switch] $Observability
)

$ErrorActionPreference = 'Stop'
$composeFile = Join-Path $PSScriptRoot 'docker-compose.yml'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path

function Read-DotEnvFile {
    param([string] $Path)

    foreach ($line in Get-Content -LiteralPath $Path) {
        if ($line -match '^\s*([^#=\s]+)\s*=(.*)$') {
            $name = $matches[1]
            $value = $matches[2].Trim()
            if ($value.Length -ge 2 -and (($value.StartsWith('"') -and $value.EndsWith('"')) -or ($value.StartsWith("'") -and $value.EndsWith("'")))) {
                $value = $value.Substring(1, $value.Length - 2)
            }
            [Environment]::SetEnvironmentVariable($name, $value, 'Process')
        }
    }
}

function Start-ServiceWindow {
    param([string] $Name)

    $windowsPowerShell = Join-Path $PSHOME 'powershell.exe'
    $scriptPath = $PSCommandPath
    Start-Process -FilePath $windowsPowerShell -ArgumentList @(
        '-NoExit', '-ExecutionPolicy', 'Bypass', '-File', "`"$scriptPath`"", '-Service', $Name
    ) | Out-Null
}

function Wait-ForHttp {
    param(
        [string] $Name,
        [string] $Uri,
        [int] $TimeoutSeconds = 180
    )

    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        try {
            $response = Invoke-WebRequest -Uri $Uri -TimeoutSec 3 -UseBasicParsing
            if ($response.StatusCode -eq 200) {
                Write-Host "Ready: $Name ($Uri)" -ForegroundColor Green
                return $true
            }
        }
        catch {
            Start-Sleep -Seconds 2
        }
    }

    Write-Warning "$Name did not become ready within $TimeoutSeconds seconds. Check its terminal for startup errors."
    return $false
}

if ($Service) {
    Set-Location -LiteralPath $repoRoot
    switch ($Service) {
        'gateway'       { & .\mvnw.cmd -pl backend\api-gateway spring-boot:run }
        'identity'      { & .\mvnw.cmd -pl backend\identity-service spring-boot:run }
        'communication' { & .\mvnw.cmd -pl backend\communication-service spring-boot:run }
        'orchestration' { & .\mvnw.cmd -pl backend\ai-orchestration-service spring-boot:run }
        'llm-gateway'   { & .\mvnw.cmd -pl backend\llm-gateway spring-boot:run }
        'frontend' {
            Set-Location -LiteralPath (Join-Path $repoRoot 'frontend\web')
            & npm.cmd run dev -- --host 127.0.0.1
        }
        'ollama' { & ollama.exe serve }
    }
    exit $LASTEXITCODE
}

Set-Location -LiteralPath $repoRoot
$envFile = Join-Path $repoRoot '.env'
if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Missing .env. Create it from .env.example and set the local passwords/secrets first."
}

if (-not (Get-Command docker.exe -ErrorAction SilentlyContinue)) {
    throw 'Docker CLI was not found. Start Docker Desktop and ensure docker.exe is on PATH.'
}
if (-not (Get-Command java.exe -ErrorAction SilentlyContinue)) {
    throw 'Java was not found. Install JDK 21 and ensure java.exe is on PATH.'
}
if (-not (Get-Command npm.cmd -ErrorAction SilentlyContinue)) {
    throw 'npm was not found. Install Node.js and ensure npm.cmd is on PATH.'
}

Read-DotEnvFile -Path $envFile
$composeArgs = @('compose', '--env-file', $envFile, '-f', $composeFile)
if ($Observability) {
    $composeArgs += @('--profile', 'observability')
}

Write-Host 'Validating Docker Compose configuration...'
& docker.exe @composeArgs config --quiet
if ($LASTEXITCODE -ne 0) {
    throw 'Docker Compose configuration failed. Check required values in .env.'
}

Write-Host 'Starting PostgreSQL, RabbitMQ and Keycloak...'
& docker.exe @composeArgs up -d --wait --wait-timeout 240
if ($LASTEXITCODE -ne 0) {
    throw 'Infrastructure did not start successfully. Inspect `docker compose ps` and container logs.'
}

if ([string]::IsNullOrWhiteSpace($env:LLM_PROVIDER) -or $env:LLM_PROVIDER -eq 'ollama') {
    try {
        $ollamaStatus = Invoke-RestMethod -Uri 'http://localhost:11434/api/tags' -TimeoutSec 3
    }
    catch {
        if (Get-Command ollama.exe -ErrorAction SilentlyContinue) {
            Write-Host 'Starting Ollama in its own terminal...'
            Start-ServiceWindow -Name 'ollama'
            $ollamaStatus = $null
            for ($attempt = 0; $attempt -lt 20; $attempt++) {
                Start-Sleep -Seconds 2
                try {
                    $ollamaStatus = Invoke-RestMethod -Uri 'http://localhost:11434/api/tags' -TimeoutSec 3
                    break
                }
                catch { }
            }
        }
        else {
            Write-Warning 'Ollama is not installed or running. The platform will start, but AI generation needs Ollama at http://localhost:11434.'
        }
    }

    if ($ollamaStatus) {
        $modelName = if ($env:OLLAMA_MODEL) { $env:OLLAMA_MODEL } else { 'llama3.2:3b' }
        $installedModels = @($ollamaStatus.models | ForEach-Object { $_.name })
        if ($installedModels -notcontains $modelName) {
            Write-Warning "Ollama is running, but '$modelName' is not installed. Run: ollama pull $modelName"
        }
        else {
            Write-Host "Ollama is ready with $modelName." -ForegroundColor Green
        }
    }
}

$services = @('identity', 'communication', 'llm-gateway', 'orchestration', 'gateway', 'frontend')
foreach ($name in $services) {
    Start-ServiceWindow -Name $name
}

Write-Host 'Waiting for application health endpoints...'
$health = @(
    @{ Name = 'Identity Service'; Uri = 'http://localhost:8081/actuator/health' },
    @{ Name = 'Communication Service'; Uri = 'http://localhost:8082/actuator/health' },
    @{ Name = 'LLM Gateway'; Uri = 'http://localhost:8084/actuator/health' },
    @{ Name = 'AI Orchestration Service'; Uri = 'http://localhost:8083/actuator/health' },
    @{ Name = 'API Gateway'; Uri = 'http://localhost:8080/actuator/health' }
)
foreach ($item in $health) {
    [void](Wait-ForHttp -Name $item.Name -Uri $item.Uri)
}

Write-Host ''
Write-Host 'Local platform startup requested:' -ForegroundColor Cyan
Write-Host '  Web app:       http://localhost:5173'
Write-Host '  Keycloak:      http://localhost:8180'
Write-Host '  API Gateway:   http://localhost:8080'
Write-Host '  RabbitMQ UI:   http://localhost:15672'
if ($Observability) {
    Write-Host '  Grafana:       http://localhost:3000'
    Write-Host '  Prometheus:    http://localhost:9090'
}
Write-Host 'Each application runs in its own terminal. Stop an app with Ctrl+C in its terminal.'
Write-Host 'Stop infrastructure with: docker compose --env-file .env -f infrastructure/docker/docker-compose.yml down'
