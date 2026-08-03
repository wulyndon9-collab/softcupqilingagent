[CmdletBinding()]
param(
    [switch]$SkipMilvus,
    [switch]$SkipInstall,
    [switch]$SkipBuild,
    [int]$BackendPort = 8088,
    [int]$FrontendPort = 5173
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root '.demo-runtime'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null

foreach ($command in @('java', 'mvn', 'node', 'npm')) {
    if (-not (Get-Command $command -ErrorAction SilentlyContinue)) {
        throw "Required command not found: $command"
    }
}
if (-not $SkipMilvus -and -not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'Required command not found: docker'
}

$javaVersionOutput = cmd /c "java -version 2>&1"
$javaMajorVersion = [int](($javaVersionOutput | Select-Object -First 1) -replace '.*?"(\d+).*', '$1')
if ($javaMajorVersion -lt 21) {
    throw 'Java 21 or newer is required.'
}

if (-not $SkipMilvus) {
    docker compose -f (Join-Path $root 'docker-compose.milvus.yml') up -d
    if ($LASTEXITCODE -ne 0) { throw 'Failed to start Milvus services.' }

    $milvusHealthy = $false
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        try {
            Invoke-WebRequest 'http://localhost:9091/healthz' -UseBasicParsing -TimeoutSec 2 | Out-Null
            $milvusHealthy = $true
            break
        } catch {
        }
        Start-Sleep -Seconds 2
    }
    if (-not $milvusHealthy) { throw 'Milvus did not become healthy within 120 seconds.' }
}
if (-not $SkipInstall) {
    Push-Location (Join-Path $root 'web')
    try { npm install } finally { Pop-Location }
}

$backend = $null
$frontend = $null
try {
    if (-not $SkipBuild) {
        Push-Location $root
        try {
            mvn -DskipTests package
            if ($LASTEXITCODE -ne 0) { throw 'Backend package failed.' }
        } finally {
            Pop-Location
        }
    }
    $jar = Get-ChildItem (Join-Path $root 'target\qilingos-safeops-agent-*.jar') |
            Where-Object { $_.Name -notlike '*.original' } |
            Select-Object -First 1
    if (-not $jar) { throw 'Packaged backend JAR was not found.' }

    $backendArguments = @(
        '-jar', ('"' + $jar.FullName + '"'),
        "--server.port=$BackendPort",
        '--ops-agent.planner.mode=rule'
    )
    if ($SkipMilvus) {
        $backendArguments += '--spring.profiles.active=demo'
    } else {
        $backendArguments += @(
            '--spring.profiles.active=demo,rag-milvus',
            '--ops-agent.rag.embedding-provider=deterministic',
            '--ops-agent.rag.embedding-model=deterministic-demo-32',
            '--ops-agent.rag.milvus-dimension=32',
            '--ops-agent.rag.milvus-collection=safeops_demo',
            '--ops-agent.rag.milvus-auto-create-collection=true',
            '--ops-agent.rag.milvus-validate-index=true'
        )
    }
    $backend = Start-Process java -ArgumentList $backendArguments -WorkingDirectory $root -PassThru -WindowStyle Hidden
    $npmCommand = if ($IsWindows -or $env:OS -eq 'Windows_NT') { 'npm.cmd' } else { 'npm' }
    $demoEnvironment = @{
        VITE_SAFEOPS_PROXY_TARGET = "http://127.0.0.1:$BackendPort"
        VITE_SAFEOPS_AUTH_MODE = 'demo'
        VITE_SAFEOPS_DEMO_ROLES = 'OPERATOR,APPROVER,EXECUTOR,AUDITOR,ADMIN'
        VITE_SAFEOPS_API_BASE_URL = ''
    }
    $previousEnvironment = @{}
    foreach ($entry in $demoEnvironment.GetEnumerator()) {
        $previousEnvironment[$entry.Key] = [Environment]::GetEnvironmentVariable($entry.Key, 'Process')
        [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value, 'Process')
    }
    try {
        $frontend = Start-Process $npmCommand -ArgumentList 'run', 'dev:demo', '--', '--host', '127.0.0.1', '--port', "$FrontendPort" -WorkingDirectory (Join-Path $root 'web') -PassThru -WindowStyle Hidden
    } finally {
        foreach ($entry in $previousEnvironment.GetEnumerator()) {
            [Environment]::SetEnvironmentVariable($entry.Key, $entry.Value, 'Process')
        }
    }
    @{ backend = $backend.Id; frontend = $frontend.Id } | ConvertTo-Json | Set-Content -Encoding UTF8 (Join-Path $runtime 'pids.json')

    $health = "http://localhost:$BackendPort/actuator/health"
    $healthy = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        try {
            if ((Invoke-RestMethod $health -TimeoutSec 2).status -eq 'UP') {
                $healthy = $true
                break
            }
        } catch {
        }
        Start-Sleep -Seconds 2
    }
    if (-not $healthy) { throw 'Backend did not become healthy within 60 seconds.' }

    $frontendReady = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        try {
            Invoke-WebRequest "http://localhost:$FrontendPort" -UseBasicParsing -TimeoutSec 2 | Out-Null
            $frontendReady = $true
            break
        } catch {
        }
        Start-Sleep -Seconds 1
    }
    if (-not $frontendReady) { throw 'Frontend did not become ready within 30 seconds.' }

    Write-Host "Frontend URL: http://localhost:$FrontendPort"
    Write-Host "Backend URL: http://localhost:$BackendPort"
    Write-Host "Actuator health URL: $health"
    Write-Host $(if ($SkipMilvus) { 'RAG mode: deterministic embeddings + in-memory vector store.' } else { 'RAG mode: deterministic embeddings + real Milvus.' })
    Write-Host 'Demo roles: OPERATOR, APPROVER, EXECUTOR, AUDITOR. Switch actor IDs in the Approval Center to demonstrate separation of duties.'
} catch {
    if ($frontend) { Stop-Process -Id $frontend.Id -Force -ErrorAction SilentlyContinue }
    if ($backend) { Stop-Process -Id $backend.Id -Force -ErrorAction SilentlyContinue }
    Remove-Item (Join-Path $runtime 'pids.json') -Force -ErrorAction SilentlyContinue
    throw
}
