[CmdletBinding()]
param(
    [string]$SshTarget = 'override@127.0.0.1',
    [int]$SshPort = 2222,
    [string]$RemoteRoot = '/home/override/qilingos-safeops-agent-judge',
    [int]$BridgePort = 15175
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$runtime = Join-Path $root '.demo-runtime'
$bridgePidFile = Join-Path $runtime 'judge-bridge.pid'
$sessionPidFile = Join-Path $runtime 'judge-session.pid'

if (Test-Path $bridgePidFile) {
    $savedPid = (Get-Content -Raw $bridgePidFile).Trim()
    if ($savedPid -match '^\d+$') {
        $savedProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$savedPid" -ErrorAction SilentlyContinue
        if ($savedProcess -and $savedProcess.Name -eq 'python.exe' -and
                $savedProcess.CommandLine -like '*windows-vm-bridge.py*') {
            Stop-Process -Id ([int]$savedPid) -Force -ErrorAction SilentlyContinue
        }
    }
    Remove-Item -LiteralPath $bridgePidFile -Force
}

$listener = Get-NetTCPConnection -State Listen -LocalPort $BridgePort -ErrorAction SilentlyContinue |
    Select-Object -First 1
if ($listener) {
    $listenerProcess = Get-CimInstance Win32_Process -Filter "ProcessId=$($listener.OwningProcess)" -ErrorAction SilentlyContinue
    if ($listenerProcess -and $listenerProcess.Name -eq 'python.exe' -and
            $listenerProcess.CommandLine -like '*windows-vm-bridge.py*') {
        Stop-Process -Id $listenerProcess.ProcessId -Force -ErrorAction SilentlyContinue
    }
}

& ssh -n -p $SshPort -o BatchMode=yes -o ConnectTimeout=10 $SshTarget `
    "cd '$RemoteRoot' && ./scripts/vm-demo.sh stop"
$remoteStopFailed = $LASTEXITCODE -ne 0

if (Test-Path $sessionPidFile) {
    $savedSessionPid = (Get-Content -Raw $sessionPidFile).Trim()
    if ($savedSessionPid -match '^\d+$') {
        $savedSession = Get-CimInstance Win32_Process -Filter "ProcessId=$savedSessionPid" -ErrorAction SilentlyContinue
        if ($savedSession -and $savedSession.Name -eq 'ssh.exe' -and
                $savedSession.CommandLine -like "*$SshTarget*" -and
                $savedSession.CommandLine -like '*/usr/bin/sleep infinity*') {
            Stop-Process -Id ([int]$savedSessionPid) -Force -ErrorAction SilentlyContinue
        }
    }
    Remove-Item -LiteralPath $sessionPidFile -Force
}

if ($remoteStopFailed) { throw 'Remote demo stop command failed.' }
Write-Host 'SafeOps judge demo stopped. Milvus/PostgreSQL containers were left untouched.'
