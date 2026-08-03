[CmdletBinding()]
param(
    [string]$SshTarget = 'override@127.0.0.1',
    [int]$SshPort = 2222,
    [string]$RemoteRoot = '/home/override/qilingos-safeops-agent-judge',
    [ValidateSet('memory', 'milvus')][string]$RagMode = 'memory',
    [int]$BridgePort = 15175,
    [switch]$NoBrowser
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root '.demo-runtime'
$bridgePidFile = Join-Path $runtime 'judge-bridge.pid'
$sessionPidFile = Join-Path $runtime 'judge-session.pid'
$bridgeScript = Join-Path $root 'scripts\windows-vm-bridge.py'
New-Item -ItemType Directory -Force -Path $runtime | Out-Null

function Get-BridgeListenerProcess {
    $listener = Get-NetTCPConnection -State Listen -LocalPort $BridgePort -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if (-not $listener) { return $null }
    return Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)" -ErrorAction SilentlyContinue
}

function Test-ExpectedBridgeProcess([object]$process) {
    return $process -and $process.Name -eq 'python.exe' -and
        $process.CommandLine -like '*windows-vm-bridge.py*' -and
        $process.CommandLine -like "*--port $BridgePort*"
}

function Test-ExpectedSessionProcess([object]$process) {
    return $process -and $process.Name -eq 'ssh.exe' -and
        $process.CommandLine -like "*$SshTarget*" -and
        $process.CommandLine -like '*/usr/bin/sleep infinity*'
}

if ($RemoteRoot -notmatch '^/home/override/[A-Za-z0-9._/-]+$') {
    throw 'RemoteRoot must be an absolute path below /home/override using safe path characters.'
}
foreach ($command in @('ssh', 'python')) {
    if (-not (Get-Command $command -ErrorAction SilentlyContinue)) { throw "Required command not found: $command" }
}

Write-Host '[1/4] Checking the Kylin VM and remote deployment ...'
& ssh -n -p $SshPort -o BatchMode=yes -o ConnectTimeout=10 $SshTarget "test -x '$RemoteRoot/scripts/vm-demo.sh'"
if ($LASTEXITCODE -ne 0) { throw 'Remote judge deployment is missing. Run scripts/deploy-judge-demo.ps1 first.' }

Write-Host '[2/4] Keeping the unprivileged demo user session active ...'
$sessionAlive = $false
if (Test-Path $sessionPidFile) {
    $savedSessionPid = (Get-Content -Raw $sessionPidFile).Trim()
    if ($savedSessionPid -match '^\d+$') {
        $savedSession = Get-CimInstance Win32_Process -Filter "ProcessId=$savedSessionPid" -ErrorAction SilentlyContinue
        $sessionAlive = Test-ExpectedSessionProcess $savedSession
    }
    if (-not $sessionAlive) { Remove-Item -LiteralPath $sessionPidFile -Force }
}
if (-not $sessionAlive) {
    $session = Start-Process ssh -ArgumentList @(
        '-n', '-T', '-p', "$SshPort", '-o', 'BatchMode=yes',
        '-o', 'ServerAliveInterval=15', '-o', 'ServerAliveCountMax=3',
        $SshTarget, '/usr/bin/sleep', 'infinity'
    ) -WorkingDirectory $root -WindowStyle Hidden -PassThru `
      -RedirectStandardOutput (Join-Path $runtime 'judge-session.log') `
      -RedirectStandardError (Join-Path $runtime 'judge-session.error.log')
    Start-Sleep -Seconds 1
    if ($session.HasExited) {
        throw "Judge SSH session keeper exited. Check $runtime\judge-session.error.log."
    }
    $session.Id | Set-Content -Encoding ascii $sessionPidFile
}

Write-Host "[3/4] Starting SafeOps in the Kylin VM (RAG=$RagMode) ..."
& ssh -n -p $SshPort -o BatchMode=yes -o ConnectTimeout=10 $SshTarget `
    "cd '$RemoteRoot' && (./scripts/vm-demo.sh status >/dev/null 2>&1 || RAG_MODE='$RagMode' ./scripts/vm-demo.sh start)"
if ($LASTEXITCODE -ne 0) {
    throw 'The remote demo failed to start. Another demo may already own ports 18088/15173; stop it before retrying.'
}

Write-Host '[4/4] Starting the Windows browser bridge ...'
$bridgeAlive = $false
$listenerProcess = Get-BridgeListenerProcess
if ($listenerProcess) {
    if (-not (Test-ExpectedBridgeProcess $listenerProcess)) {
        throw "BridgePort $BridgePort is already owned by another process (PID $($listenerProcess.ProcessId))."
    }
    $listenerProcess.ProcessId | Set-Content -Encoding ascii $bridgePidFile
    $bridgeAlive = $true
} elseif (Test-Path $bridgePidFile) {
    Remove-Item -LiteralPath $bridgePidFile -Force
}
if (-not $bridgeAlive) {
    $bridge = Start-Process python -ArgumentList @(
        $bridgeScript,
        '--directory', (Join-Path $root 'web\dist'),
        '--port', "$BridgePort",
        '--ssh-host', $SshTarget,
        '--ssh-port', "$SshPort",
        '--backend-port', '18088'
    ) -WorkingDirectory $root -WindowStyle Hidden -PassThru `
      -RedirectStandardOutput (Join-Path $runtime 'judge-bridge.log') `
      -RedirectStandardError (Join-Path $runtime 'judge-bridge.error.log')
    $ownsListener = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        Start-Sleep -Milliseconds 100
        $listenerProcess = Get-BridgeListenerProcess
        if ($listenerProcess -and $listenerProcess.ProcessId -eq $bridge.Id -and
                (Test-ExpectedBridgeProcess $listenerProcess)) {
            $ownsListener = $true
            break
        }
        if ($bridge.HasExited) { break }
    }
    if (-not $ownsListener) {
        Stop-Process -Id $bridge.Id -Force -ErrorAction SilentlyContinue
        throw "Judge bridge failed to own port $BridgePort. Check $runtime\judge-bridge.error.log."
    }
    $bridge.Id | Set-Content -Encoding ascii $bridgePidFile
}

$url = "http://127.0.0.1:$BridgePort"
$ready = $false
for ($attempt = 0; $attempt -lt 30; $attempt++) {
    try {
        if ((Invoke-RestMethod "$url/actuator/health" -TimeoutSec 3).status -eq 'UP') { $ready = $true; break }
    } catch {
    }
    Start-Sleep -Seconds 1
}
if (-not $ready) { throw "Judge bridge did not become healthy. Check $runtime\judge-bridge.error.log." }

Write-Host ''
Write-Host "SafeOps judge demo is ready: $url" -ForegroundColor Green
Write-Host "Preload knowledge: .\scripts\prepare-judge-demo.ps1 -ApiBase $url"
Write-Host 'Stop cleanly: .\scripts\stop-judge-demo.ps1'
if (-not $NoBrowser) { Start-Process $url }
