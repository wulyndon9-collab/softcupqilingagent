[CmdletBinding()]
param(
    [string]$Config = '',
    [string]$Server = 'safeops-kylin',
    [string]$InspectorVersion = '0.21.2'
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($Config)) {
    $Config = Join-Path $PSScriptRoot 'mcp-kylin-inspector.json'
}

if (-not (Get-Command npx -ErrorAction SilentlyContinue)) {
    throw 'npx was not found. Install Node.js 20+ before running the MCP rehearsal.'
}
if (-not (Test-Path -LiteralPath $Config -PathType Leaf)) {
    throw "MCP Inspector config was not found: $Config"
}

function Invoke-Inspector([string[]]$InspectorArguments) {
    $arguments = @(
        '--yes',
        "--package=@modelcontextprotocol/inspector@$InspectorVersion",
        '--',
        'mcp-inspector',
        '--cli',
        '--config', $Config,
        '--server', $Server
    ) + $InspectorArguments
    $output = & npx @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "MCP Inspector exited with code $LASTEXITCODE."
    }
    $text = $output -join "`n"
    try {
        return $text | ConvertFrom-Json
    } catch {
        throw "MCP Inspector returned invalid JSON: $text"
    }
}

function Assert-ToolCall(
    [string]$ToolName,
    [string[]]$ToolArguments
) {
    Write-Host "Calling $ToolName ..."
    $arguments = @('--method', 'tools/call', '--tool-name', $ToolName)
    foreach ($argument in $ToolArguments) {
        $arguments += @('--tool-arg', $argument)
    }
    $response = Invoke-Inspector $arguments
    if ($response.isError -or $response._meta.'safeops/status' -ne 'COMPLETED') {
        throw "$ToolName did not complete successfully: $($response | ConvertTo-Json -Depth 20 -Compress)"
    }
    if ($response.structuredContent.toolName -ne $ToolName) {
        throw "$ToolName returned a mismatched structuredContent.toolName."
    }
    foreach ($field in @('collectedAt', 'hostId', 'toolName', 'truncated', 'redacted', 'evidenceHash', 'data')) {
        if (-not $response.structuredContent.PSObject.Properties[$field]) {
            throw "$ToolName structuredContent is missing the declared field: $field"
        }
    }
    if ($response.structuredContent.evidenceHash -notmatch '^[0-9a-f]{64}$') {
        throw "$ToolName returned an invalid evidenceHash."
    }
    $operation = $response.structuredContent.data.operation
    $traceId = $response._meta.'safeops/traceId'
    Write-Host "  PASS  operation=$operation  trace=$traceId" -ForegroundColor Green
}

Write-Host 'Discovering MCP tools in the Kylin VM ...'
$listed = Invoke-Inspector @('--method', 'tools/list')
$actualNames = @($listed.tools | ForEach-Object { $_.name } | Sort-Object)
$expectedNames = @(
    'inspect_logs',
    'inspect_network',
    'inspect_process',
    'inspect_resources',
    'inspect_services'
) | Sort-Object
if (Compare-Object $expectedNames $actualNames) {
    throw "Unexpected MCP tool set. Expected: $($expectedNames -join ', '); actual: $($actualNames -join ', ')"
}
Write-Host "  PASS  discovered exactly $($actualNames.Count) least-privilege read-only tools" -ForegroundColor Green

Assert-ToolCall 'inspect_resources' @('operation=LOAD')
Assert-ToolCall 'inspect_process' @('operation=LIST')
Assert-ToolCall 'inspect_network' @('operation=LISTENING')
Assert-ToolCall 'inspect_services' @('operation=STATUS', 'serviceName=nginx')
Assert-ToolCall 'inspect_logs' @('operation=SERVICE', 'serviceName=nginx', 'minutes=1440', 'lines=20')

Write-Host ''
Write-Host 'MCP Kylin rehearsal passed: discovery 5/5, real tool calls 5/5.' -ForegroundColor Green
