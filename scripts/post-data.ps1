#Requires -Version 7
<#
Posts the five member pages, then the claims file, to the ingest API.

    $env:INGEST_KEY = '...'; ./scripts/post-data.ps1 -BaseUrl https://your-host

The key is read from INGEST_KEY, never from a parameter, so it stays out of history.
Ingest is idempotent, so re-running or retrying cannot double-count. Stops at the first error.
#>
param(
    [Parameter(Mandatory)][string]$BaseUrl,
    [string]$DataDir = 'data',
    [string]$MemberSource = 'export',
    [string]$ClaimsSource = 'claims'
)
$ErrorActionPreference = 'Stop'
if (-not $env:INGEST_KEY) { throw 'Set INGEST_KEY to an ingest API key.' }
$base = $BaseUrl.TrimEnd('/')
$headers = @{ Authorization = "Bearer $($env:INGEST_KEY)" }

function Send-DataFile([string]$File, [string]$Path) {
    $r = Invoke-WebRequest -Method Post -Uri "$base$Path" -Headers $headers -ContentType 'application/json' `
        -InFile $File -MaximumRetryCount 3 -RetryIntervalSec 5 -TimeoutSec 120 -SkipHttpErrorCheck
    Write-Output ('{0}: HTTP {1} {2}' -f (Split-Path $File -Leaf), [int]$r.StatusCode, $r.Content)
    if ([int]$r.StatusCode -ne 200) { exit 1 }
}

foreach ($i in 1..5) {
    Send-DataFile (Join-Path $DataDir "members_page_$i.json") "/v1/ingest/members?source=$MemberSource"
}
Send-DataFile (Join-Path $DataDir 'recent_claims.json') "/v1/ingest/claims?source=$ClaimsSource"
