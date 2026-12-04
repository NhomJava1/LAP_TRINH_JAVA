[CmdletBinding()]
param(
    [switch]$SkipDockerChecks
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$RepositoryRoot = Split-Path -Parent $PSScriptRoot

function Invoke-Check {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][string]$Directory,
        [Parameter(Mandatory = $true)][string]$Command,
        [Parameter(Mandatory = $true)][string[]]$Arguments
    )

    Write-Host "`n== $Name =="
    Push-Location (Join-Path $RepositoryRoot $Directory)
    try {
        & $Command @Arguments
        if ($LASTEXITCODE -ne 0) {
            throw "$Name failed with exit code $LASTEXITCODE"
        }
    }
    finally {
        Pop-Location
    }
}

$mavenSettings = @()
if (-not [string]::IsNullOrWhiteSpace($env:OCTAPOINT_MAVEN_SETTINGS)) {
    $mavenSettings = @('--settings', $env:OCTAPOINT_MAVEN_SETTINGS)
}
else {
    $repositorySettings = Join-Path $RepositoryRoot '.m2\settings.xml'
    if (Test-Path -LiteralPath $repositorySettings) {
        $mavenSettings = @('--settings', $repositorySettings)
        Write-Host "Using repository Maven settings: $repositorySettings"
    }
}

if ([string]::IsNullOrWhiteSpace($env:OCTAPOINT_TEST_POSTGRES_URL) -or
    [string]::IsNullOrWhiteSpace($env:OCTAPOINT_TEST_REDIS_PORT)) {
    Write-Warning 'PostgreSQL/Redis integration tests will be skipped unless OCTAPOINT_TEST_POSTGRES_* and OCTAPOINT_TEST_REDIS_* are configured.'
}

Invoke-Check 'Backend verify' 'backend' 'mvn.cmd' ($mavenSettings + @('--batch-mode', 'verify'))
Invoke-Check 'Java SDK tests' 'sdk-java' 'mvn.cmd' ($mavenSettings + @('--batch-mode', 'test'))
Invoke-Check 'TypeScript SDK tests' 'sdk-ts' 'npm.cmd' @('test')
Invoke-Check 'TypeScript SDK build' 'sdk-ts' 'npm.cmd' @('run', 'build')
Invoke-Check 'MCP tests' 'mcp-server' 'npm.cmd' @('test')
Invoke-Check 'MCP build' 'mcp-server' 'npm.cmd' @('run', 'build')
Invoke-Check 'Signer tests' 'signer' 'npm.cmd' @('test')
Invoke-Check 'Signer build' 'signer' 'npm.cmd' @('run', 'build')
Invoke-Check 'Frontend lint' 'frontend' 'npm.cmd' @('run', 'lint')
Invoke-Check 'Frontend build' 'frontend' 'npm.cmd' @('run', 'build')

$contractsPath = (Join-Path $RepositoryRoot 'contracts').Replace('\', '/')
$contractMount = "$contractsPath`:/workspace/contracts"
if ($SkipDockerChecks) {
    Write-Warning 'Sui Move and Docker Compose checks were skipped by request.'
}
else {
    Invoke-Check 'Sui CLI image build' '.' 'docker' @('build', '-f', 'docker/sui/Dockerfile', '-t', 'octapoint-sui-cli', '.')
    $moveCommands = 'sui client new-address ed25519 >/dev/null 2>&1 && sui move build && sui move test'
    Invoke-Check 'Move build and tests' '.' 'docker' @('run', '--rm', '-v', $contractMount, '-w', '/workspace/contracts/octapoint_move', '--entrypoint', 'bash', 'octapoint-sui-cli', '-lc', $moveCommands)
    Invoke-Check 'Docker Compose configuration' '.' 'docker' @('compose', '--env-file', '.env.example', 'config', '--quiet')
}

Write-Host "`nAll configured OctaPoint checks passed."
