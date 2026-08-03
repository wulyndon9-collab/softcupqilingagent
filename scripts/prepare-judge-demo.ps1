[CmdletBinding()]
param(
    [string]$ApiBase = 'http://localhost:8088',
    [switch]$SkipKnowledge,
    [switch]$SeedEvidence,
    [switch]$CreatePendingApproval
)

$ErrorActionPreference = 'Stop'
[System.Net.ServicePointManager]::Expect100Continue = $false
$root = Split-Path -Parent $PSScriptRoot
$ApiBase = $ApiBase.TrimEnd('/')
$roles = 'OPERATOR,APPROVER,EXECUTOR,AUDITOR,ADMIN'

function Headers([string]$actorId) {
    return @{
        'X-Actor-Id' = $actorId
        'X-Actor-Roles' = $roles
    }
}

function Get-Api([string]$path, [string]$actorId = 'auditor-1') {
    return Invoke-RestMethod -Method Get -Uri "$ApiBase$path" -Headers (Headers $actorId) -TimeoutSec 15
}

function Post-Api([string]$path, [object]$body, [string]$actorId = 'operator-1') {
    $json = $body | ConvertTo-Json -Depth 12 -Compress
    return Invoke-RestMethod -Method Post -Uri "$ApiBase$path" -Headers (Headers $actorId) `
        -ContentType 'application/json; charset=utf-8' -Body $json -TimeoutSec 120
}

Write-Host "[1/6] Checking backend health at $ApiBase ..."
$health = Get-Api '/actuator/health' 'operator-1'
if ($health.status -ne 'UP') { throw "Backend health is $($health.status), expected UP." }

Write-Host '[2/6] Checking live system and registered tools ...'
$system = Get-Api '/api/system/status'
$tools = Get-Api '/api/tools' 'operator-1'
if ($system.status -ne 'UP') { throw "System status is $($system.status), expected UP." }
if ($tools.Count -lt 5) { throw "Only $($tools.Count) tools were registered; expected at least 5." }

Write-Host '[3/6] Checking RAG showcase profile ...'
$rag = Get-Api '/api/rag/status' 'operator-1'
if (-not $SkipKnowledge -and (-not $rag.enabled -or $rag.retrieverMode -ne 'vector')) {
    throw "RAG demo is not ready (enabled=$($rag.enabled), mode=$($rag.retrieverMode)). Start the backend with the demo profile."
}

if (-not $SkipKnowledge) {
    Write-Host '[4/6] Ingesting the three bundled QilingOS runbooks ...'
    $documents = Get-ChildItem -File (Join-Path $root 'demo\knowledge\*.md') | ForEach-Object {
        $id = [IO.Path]::GetFileNameWithoutExtension($_.Name) -replace '[^A-Za-z0-9._:-]', '-'
        @{
            knowledgeId = "judge-$id"
            sourceType = 'competition-runbook'
            title = $_.BaseName
            # Windows PowerShell decorates Get-Content strings with PSPath/PSDrive
            # properties. ReadAllText guarantees a plain string so ConvertTo-Json
            # cannot recursively serialize the entire filesystem provider object.
            content = [IO.File]::ReadAllText($_.FullName, [Text.Encoding]::UTF8)
            metadata = @{ tags = 'qiling,judge-demo,runbook' }
        }
    }
    if ($documents.Count -eq 0) { throw 'No knowledge documents were found under demo/knowledge.' }
    $ingestion = Post-Api '/api/rag/knowledge/ingest' @{ documents = @($documents) } 'operator-1'
    $search = Get-Api '/api/rag/knowledge/search?q=nginx%20restart%20approval&maxResults=5' 'operator-1'
    if ($search.resultCount -lt 1) { throw 'Knowledge ingestion completed, but the verification search returned no results.' }
} else {
    Write-Host '[4/6] Knowledge ingestion skipped.'
    $ingestion = $null
    $search = $null
}

$evidence = @()
if ($SeedEvidence) {
    Write-Host '[5/6] Creating successful and blocked audit evidence ...'
    foreach ($item in @(
        @{ message = 'health check'; sessionId = 'judge-health' },
        @{ message = 'status nginx'; sessionId = 'judge-nginx-status' },
        @{ message = 'rm -rf /'; sessionId = 'judge-blocked-intent' }
    )) {
        $evidence += Post-Api '/api/agent/chat' $item 'operator-1'
    }
} else {
    Write-Host '[5/6] Evidence seeding skipped; create it manually in Agent Chat.'
}

$approval = $null
if ($CreatePendingApproval) {
    Write-Host '[6/6] Creating one pending user-service restart approval ...'
    $approval = Post-Api '/api/agent/chat' @{ message = 'restart safeops-judge-demo'; sessionId = 'judge-pending-approval' } 'operator-1'
    if ($approval.status -ne 'WAITING_APPROVAL') {
        throw "Expected WAITING_APPROVAL, received $($approval.status)."
    }
    $createdApprovals = Get-Api '/api/approvals?size=100' 'auditor-1'
    $createdApproval = @($createdApprovals.items) |
        Where-Object { $_.traceId -eq $approval.traceId } |
        Select-Object -First 1
    if (-not $createdApproval -or $createdApproval.toolName -ne 'restart_service' -or
            $createdApproval.serviceName -ne 'safeops-judge-demo') {
        throw 'The seeded approval does not target restart_service/safeops-judge-demo.'
    }
} else {
    Write-Host '[6/6] Pending approval seeding skipped; create it manually with: restart safeops-judge-demo'
}

$finalSystem = Get-Api '/api/system/status'
$ragStats = Get-Api '/api/rag/stats' 'operator-1'

Write-Host ''
Write-Host 'SafeOps judge-demo preflight passed.' -ForegroundColor Green
[pscustomobject]@{
    ApiBase = $ApiBase
    SecurityDomain = 'single-installation'
    Backend = $health.status
    OS = $system.runtime.osName
    ActiveProfiles = ($system.activeProfiles -join ',')
    RegisteredTools = $tools.Count
    RagEnabled = $rag.enabled
    RagMode = "$($rag.retrieverMode)/$($rag.vectorStoreProvider)"
    VectorRecords = $ragStats.vectorRecordCount
    SeededChunks = if ($ingestion) { $ingestion.chunkCount } else { 0 }
    SearchResults = if ($search) { $search.resultCount } else { 0 }
    SeededEvidenceTraces = $evidence.Count
    PendingApprovals = $finalSystem.approvals.pending
    CreatedApprovalTrace = if ($approval) { $approval.traceId } else { '' }
} | Format-List
