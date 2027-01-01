[CmdletBinding()]
param(
    [switch] $Observability,
    [switch] $CheckServices,
    [string] $EnvironmentFile = '.env',
    [string] $ProjectName,
    [int] $TimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'
$composeFile = Join-Path $PSScriptRoot 'docker-compose.yml'
$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
Push-Location $repoRoot
try {
    if (-not (Test-Path $EnvironmentFile)) { throw 'Copy .env.example to .env and set disposable local passwords first, or pass -EnvironmentFile.' }
    $environmentPath = (Resolve-Path $EnvironmentFile).Path
    $envValues = @{}
    foreach ($line in Get-Content $environmentPath) {
        if ($line -match '^\s*([^#=\s]+)\s*=(.*)$') { $envValues[$matches[1]] = $matches[2].Trim().Trim('"').Trim("'") }
    }
    foreach ($name in @('POSTGRES_ADMIN_USER','RABBITMQ_USER','RABBITMQ_PASSWORD','RABBITMQ_VHOST','KEYCLOAK_BOOTSTRAP_ADMIN_USER','KEYCLOAK_BOOTSTRAP_ADMIN_PASSWORD')) {
        if ([string]::IsNullOrWhiteSpace($envValues[$name])) { throw "Required local .env value is empty: $name" }
    }

    $composeArgs = @('-f', $composeFile, '--env-file', $environmentPath)
    if ($ProjectName) { $composeArgs += @('-p', $ProjectName) }
    if ($Observability) { $composeArgs += @('--profile', 'observability') }
    docker compose @composeArgs config --quiet
    if ($LASTEXITCODE -ne 0) { throw 'Compose configuration validation failed.' }
    $config = (docker compose @composeArgs config --format json | ConvertFrom-Json)
    foreach ($serviceName in $config.services.PSObject.Properties.Name) {
        foreach ($port in $config.services.$serviceName.ports) {
            if ($port -and $port.host_ip -ne '127.0.0.1') { throw "Service $serviceName publishes a non-loopback port ($($port.host_ip))." }
        }
    }

    docker compose @composeArgs up -d
    if ($LASTEXITCODE -ne 0) { throw 'Compose failed to start the local infrastructure.' }
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    do {
        $state = docker compose @composeArgs ps --format json | ForEach-Object { $_ | ConvertFrom-Json }
        $unhealthy = @($state | Where-Object { $_.Health -eq 'unhealthy' })
        if ($unhealthy.Count) { throw "Unhealthy container(s): $($unhealthy.Name -join ', ')" }
        $notReady = @($state | Where-Object { $_.Service -in @('postgres','rabbitmq','keycloak') -and $_.Health -ne 'healthy' })
        if (-not $notReady.Count) { break }
        if ((Get-Date) -ge $deadline) { throw "Timed out waiting for: $($notReady.Service -join ', ')" }
        Start-Sleep -Seconds 3
    } while ($true)

    $databaseNames = docker compose @composeArgs exec -T postgres psql -U $envValues.POSTGRES_ADMIN_USER -d postgres -Atc 'SELECT datname FROM pg_database'
    if ($LASTEXITCODE -ne 0 -or $databaseNames -notcontains 'personal_assistant' -or $databaseNames -notcontains 'keycloak') {
        throw 'Expected application and Keycloak databases were not found.'
    }
    docker compose @composeArgs exec -T rabbitmq rabbitmq-diagnostics -q ping | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'RabbitMQ diagnostics ping failed.' }
    $rabbitUri = 'http://localhost:15672/api/overview'
    $basic = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes("$($envValues.RABBITMQ_USER):$($envValues.RABBITMQ_PASSWORD)"))
    Invoke-RestMethod -Uri $rabbitUri -Headers @{ Authorization = "Basic $basic" } | Out-Null
    $discovery = Invoke-RestMethod 'http://localhost:8180/realms/personal-assistant-local/.well-known/openid-configuration'
    if ($discovery.issuer -ne 'http://localhost:8180/realms/personal-assistant-local') { throw 'Keycloak discovery issuer does not match the configured local issuer.' }
    $jwks = Invoke-RestMethod $discovery.jwks_uri
    if (-not $jwks.keys.Count) { throw 'Keycloak JWKS endpoint returned no public signing keys.' }
    $adminToken = Invoke-RestMethod -Method Post -Uri 'http://localhost:8180/realms/master/protocol/openid-connect/token' `
        -ContentType 'application/x-www-form-urlencoded' `
        -Body @{ grant_type = 'password'; client_id = 'admin-cli'; username = $envValues.KEYCLOAK_BOOTSTRAP_ADMIN_USER; password = $envValues.KEYCLOAK_BOOTSTRAP_ADMIN_PASSWORD }
    $realmClients = Invoke-RestMethod -Uri 'http://localhost:8180/admin/realms/personal-assistant-local/clients?clientId=assistant-api' `
        -Headers @{ Authorization = "Bearer $($adminToken.access_token)" }
    if (-not @($realmClients | Where-Object { $_.clientId -eq 'assistant-api' }).Count) { throw 'The assistant-api client is missing from the imported local realm.' }
    $adminToken = $null

    if ($CheckServices) {
        foreach ($port in 8080..8084) {
            $health = Invoke-RestMethod "http://localhost:$port/actuator/health/readiness"
            if ($health.status -ne 'UP') { throw "Service readiness failed on port $port." }
        }
    }
    if ($Observability) {
        foreach ($uri in @('http://localhost:13133/', 'http://localhost:9090/-/ready', 'http://localhost:3000/api/health')) {
            $endpointDeadline = (Get-Date).AddSeconds($TimeoutSeconds)
            do {
                try {
                    Invoke-WebRequest -Uri $uri -UseBasicParsing -TimeoutSec 5 | Out-Null
                    break
                } catch {
                    if ((Get-Date) -ge $endpointDeadline) { throw "Observability endpoint did not become ready: $uri" }
                    Start-Sleep -Seconds 2
                }
            } while ($true)
        }
    }
    Write-Host 'Smoke checks passed: loopback bindings, Compose config, PostgreSQL DBs, RabbitMQ, Keycloak discovery/JWKS.'
    if (-not $CheckServices) { Write-Host 'Service readiness was not checked; start services and rerun with -CheckServices.' }
    if (-not $Observability) { Write-Host 'Optional observability profile was not checked; rerun with -Observability.' }
} finally {
    Pop-Location
}
