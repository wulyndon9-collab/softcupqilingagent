[CmdletBinding()]
param(
    [int]$Port = 18091
)

$ErrorActionPreference = 'Stop'
$projectRoot = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$runtimePath = Join-Path $projectRoot '.real-llm-run'
$envFile = Join-Path $projectRoot '.env'
$jarPath = Join-Path $projectRoot 'target\qilingos-safeops-agent-0.1.0-SNAPSHOT.jar'

if (-not (Test-Path -LiteralPath $jarPath -PathType Leaf)) {
    throw "Runnable JAR not found: $jarPath"
}

$keyLine = Get-Content -LiteralPath $envFile -Encoding UTF8 |
    Where-Object { $_.StartsWith('SAFEOPS_LLM_API_KEY=') -or $_.StartsWith('OPS_AGENT_LLM_API_KEY=') } |
    Select-Object -First 1
if (-not $keyLine) {
    throw 'SAFEOPS_LLM_API_KEY (or legacy OPS_AGENT_LLM_API_KEY) is missing from the ignored .env file'
}

New-Item -ItemType Directory -Path $runtimePath -Force | Out-Null
$env:SAFEOPS_LLM_API_KEY = $keyLine.Substring($keyLine.IndexOf('=') + 1)
$env:SPRING_PROFILES_ACTIVE = 'demo,mcp-http'
$env:SAFEOPS_PLANNER_MODE = 'llm'
$env:SAFEOPS_LLM_PROVIDER = 'bigmodel'
$env:SAFEOPS_LLM_BASE_URL = 'https://open.bigmodel.cn/api/paas/v4'
$env:SAFEOPS_LLM_MODEL = 'glm-4.7'
$env:SAFEOPS_LLM_RESPONSE_FORMAT_JSON_OBJECT = 'true'
$env:SAFEOPS_LLM_THINKING_MODE = 'disabled'
$env:SAFEOPS_LLM_CONNECT_TIMEOUT_MS = '30000'
$env:SAFEOPS_LLM_READ_TIMEOUT_MS = '120000'
$env:SAFEOPS_LLM_MAX_OUTPUT_TOKENS = '1600'
$env:SAFEOPS_PLANNER_RUNTIME_SWITCH_ENABLED = 'true'
$env:SAFEOPS_RATE_LIMIT_ENABLED = 'false'
$env:SERVER_PORT = [string]$Port

$javaSettings = & cmd.exe /d /s /c 'java -XshowSettings:properties -version 2>&1'
$javaHomeLine = ($javaSettings |
    Where-Object { $_ -match '^\s*java\.home\s*=' } |
    Select-Object -First 1)
$javaExecutable = 'java'
if ($javaHomeLine) {
    $javaHome = (($javaHomeLine -split '=', 2)[1]).Trim()
    $resolvedJava = Join-Path $javaHome 'bin\java.exe'
    if (Test-Path -LiteralPath $resolvedJava -PathType Leaf) {
        $javaExecutable = $resolvedJava
    }
}

$process = Start-Process -FilePath $javaExecutable `
    -ArgumentList @('-jar', $jarPath) `
    -WorkingDirectory $projectRoot `
    -RedirectStandardOutput (Join-Path $runtimePath 'backend.out.log') `
    -RedirectStandardError (Join-Path $runtimePath 'backend.err.log') `
    -WindowStyle Hidden `
    -PassThru

[System.IO.File]::WriteAllText((Join-Path $runtimePath 'backend.pid'), [string]$process.Id)
Write-Output "STARTED_PID=$($process.Id)"
Write-Output "BASE_URL=http://127.0.0.1:$Port"
