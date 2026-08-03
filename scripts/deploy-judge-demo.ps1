[CmdletBinding()]
param(
    [string]$SshTarget = 'override@127.0.0.1',
    [int]$SshPort = 2222,
    [string]$RemoteRoot = '/home/override/qilingos-safeops-agent-judge',
    [switch]$SkipBuild
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

if ($RemoteRoot -notmatch '^/home/override/[A-Za-z0-9._/-]+$') {
    throw 'RemoteRoot must be an absolute path below /home/override using safe path characters.'
}
foreach ($command in @('ssh', 'scp')) {
    if (-not (Get-Command $command -ErrorAction SilentlyContinue)) { throw "Required command not found: $command" }
}

if (-not $SkipBuild) {
    Push-Location $root
    try {
        mvn -B -DskipTests package
        if ($LASTEXITCODE -ne 0) { throw 'Backend package failed.' }
        Push-Location (Join-Path $root 'web')
        try {
            npm run build:demo
            if ($LASTEXITCODE -ne 0) { throw 'Demo frontend build failed.' }
        } finally { Pop-Location }
    } finally { Pop-Location }
}

$jar = Get-ChildItem (Join-Path $root 'target\qilingos-safeops-agent-*.jar') |
    Where-Object { $_.Name -notlike '*.original' } |
    Select-Object -First 1
if (-not $jar) { throw 'Packaged backend JAR was not found.' }
$dist = Join-Path $root 'web\dist'
if (-not (Test-Path (Join-Path $dist 'index.html'))) { throw 'Demo web build was not found.' }

Write-Host "Preparing remote judge deployment at $SshTarget`:$RemoteRoot ..."
& ssh -n -p $SshPort -o BatchMode=yes -o ConnectTimeout=10 $SshTarget `
    "mkdir -p '$RemoteRoot/target' '$RemoteRoot/web' '$RemoteRoot/scripts' '$RemoteRoot/deploy'"
if ($LASTEXITCODE -ne 0) { throw 'Failed to prepare the remote deployment directory.' }

& scp -P $SshPort -q $jar.FullName "${SshTarget}:$RemoteRoot/target/$($jar.Name)"
if ($LASTEXITCODE -ne 0) { throw 'Failed to copy the backend JAR.' }
& scp -P $SshPort -q -r $dist "${SshTarget}:$RemoteRoot/web/"
if ($LASTEXITCODE -ne 0) { throw 'Failed to copy the demo frontend.' }

$runtimeFiles = @(
    'scripts/start-demo.sh',
    'scripts/stop-demo.sh',
    'scripts/status-demo.sh',
    'scripts/vm-demo.sh',
    'scripts/demo-web-proxy.py'
)
foreach ($relativePath in $runtimeFiles) {
    $source = Join-Path $root $relativePath
    & scp -P $SshPort -q $source "${SshTarget}:$RemoteRoot/scripts/"
    if ($LASTEXITCODE -ne 0) { throw "Failed to copy $relativePath." }
}
& scp -P $SshPort -q (Join-Path $root 'deploy\safeops-judge-demo.service') "${SshTarget}:$RemoteRoot/deploy/"
if ($LASTEXITCODE -ne 0) { throw 'Failed to copy the judge demo systemd user unit.' }
& scp -P $SshPort -q (Join-Path $root 'docker-compose.milvus.yml') "${SshTarget}:$RemoteRoot/"
if ($LASTEXITCODE -ne 0) { throw 'Failed to copy the Milvus compose file.' }

& ssh -n -p $SshPort -o BatchMode=yes $SshTarget "chmod 0755 '$RemoteRoot'/scripts/*.sh '$RemoteRoot'/scripts/*.py"
if ($LASTEXITCODE -ne 0) { throw 'Failed to set remote script permissions.' }

$localHash = (Get-FileHash -Algorithm SHA256 -LiteralPath $jar.FullName).Hash.ToLowerInvariant()
$remoteHash = (& ssh -n -p $SshPort -o BatchMode=yes $SshTarget "sha256sum '$RemoteRoot/target/$($jar.Name)' | cut -d' ' -f1").Trim()
if ($LASTEXITCODE -ne 0 -or $remoteHash -ne $localHash) { throw 'Remote JAR hash verification failed.' }

Write-Host ''
Write-Host 'Judge deployment completed and SHA-256 verified.' -ForegroundColor Green
Write-Host "Remote path: $RemoteRoot"
Write-Host "JAR SHA-256: $localHash"
Write-Host 'Next: .\scripts\start-judge-demo.ps1'
