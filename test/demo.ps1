[CmdletBinding()]
param(
    [string]$EnvFile = '.env',
    [switch]$SkipBuild,
    [switch]$Verify
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$RepositoryRoot = Split-Path -Parent $PSScriptRoot
Set-Location -LiteralPath $RepositoryRoot

function Invoke-DemoCommand {
    param([string]$Program, [string[]]$CommandArguments)
    & $Program @CommandArguments
    if ($LASTEXITCODE -ne 0) { throw "$Program failed with exit code $LASTEXITCODE" }
}

$configuration = & node scripts/demo-config.mjs $EnvFile
if ($LASTEXITCODE -ne 0) { throw 'Invalid demo configuration' }
$demoConfig = $configuration | ConvertFrom-Json
$Database = $demoConfig.database
$compose = @('compose', '--env-file', $EnvFile, '-f', 'docker-compose.yml', '-f', 'docker-compose.demo.yml')
$build = @()
if (-not $SkipBuild) { $build = @('--build') }
Invoke-DemoCommand docker ($compose + @('up', '-d', '--wait') + $build + @('postgres', 'redis', 'signer'))
# Database names have already been validated by demo-config.mjs. Never migrate a legacy DB implicitly.
$databaseNames = & docker @compose exec -T postgres psql -U $demoConfig.user -d postgres -tAc 'SELECT datname FROM pg_database'
if ($LASTEXITCODE -ne 0) { throw 'Cannot inspect demo database' }
if ($Database -notin @(($databaseNames -join "`n") -split '\r?\n' | ForEach-Object { $_.Trim() })) {
    Invoke-DemoCommand docker ($compose + @('exec', '-T', 'postgres', 'createdb', '-U', $demoConfig.user, $Database))
}
Invoke-DemoCommand docker ($compose + @('up', '-d', '--no-deps') + $build + @('core'))
$healthy = $false
for ($attempt = 0; $attempt -lt 90; $attempt++) {
    try {
        $health = Invoke-RestMethod 'http://localhost:8080/actuator/health' -TimeoutSec 2
        if ($health.status -eq 'UP') { $healthy = $true; break }
    } catch { }
    Start-Sleep -Seconds 2
}
if (-not $healthy) { throw 'Core not ready; inspect docker compose logs core' }

if (-not (Test-Path -LiteralPath 'frontend/node_modules')) {
    Invoke-DemoCommand npm.cmd @('--prefix', 'frontend', 'ci')
}
function Test-DemoPortal {
    try {
        $response = Invoke-WebRequest 'http://localhost:3000/login' -UseBasicParsing -TimeoutSec 3
        return $response.StatusCode -eq 200 -and $response.Content.Contains('OctaPoint')
    } catch { return $false }
}
$portalReady = Test-DemoPortal
$rebuildPortal = -not $SkipBuild -or -not (Test-Path -LiteralPath 'frontend/.next/BUILD_ID')
$frontendPath = Join-Path $RepositoryRoot 'frontend'
if ($rebuildPortal -or -not $portalReady) {
    $listener = Get-NetTCPConnection -LocalPort 3000 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
    if ($listener) {
        $runningPortal = Get-CimInstance Win32_Process -Filter "ProcessId = $($listener.OwningProcess)"
        $commandLine = [string]$runningPortal.CommandLine
        if (-not $commandLine.Replace('\', '/').Contains($frontendPath.Replace('\', '/')) -or $commandLine -notmatch 'next.+start') {
            throw 'Port 3000 is occupied by another process. Stop it before starting this demo.'
        }
        # Verify command ownership before stopping; a recycled PID must never target an unrelated process.
        $previousPortal = [System.Diagnostics.Process]::GetProcessById($listener.OwningProcess)
        $previousPortal.Kill()
        if (-not $previousPortal.WaitForExit(10000)) { throw 'Previous portal process did not stop' }
        $portalReady = $false
    }
}
if ($rebuildPortal) {
    Invoke-DemoCommand npm.cmd @('--prefix', 'frontend', 'run', 'build')
}
if (-not $portalReady) {
    New-Item -ItemType Directory -Force '.demo' | Out-Null
    $nextCli = Join-Path $frontendPath 'node_modules/next/dist/bin/next'
    $portal = Start-Process -FilePath (Get-Command node).Source -ArgumentList "`"$nextCli`"", 'start' -WorkingDirectory $frontendPath -WindowStyle Hidden -PassThru -RedirectStandardOutput (Join-Path $RepositoryRoot '.demo/portal.log') -RedirectStandardError (Join-Path $RepositoryRoot '.demo/portal-error.log')
    Set-Content '.demo/portal.pid' $portal.Id
    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        $portal.Refresh()
        if ($portal.HasExited) { throw 'Portal exited during startup; inspect .demo/portal-error.log' }
        if (Test-DemoPortal) { $portalReady = $true; break }
        Start-Sleep -Seconds 1
    }
    if (-not $portalReady) { throw 'Portal did not become ready at http://localhost:3000/login' }
}
if ($Verify) {
    if ($EnvFile -ne '.env') { throw 'Full acceptance uses the root .env; omit -EnvFile for -Verify' }
    foreach ($module in @('sdk-ts', 'mcp-server')) {
        if (-not (Test-Path -LiteralPath "$module/node_modules")) {
            Invoke-DemoCommand npm.cmd @('--prefix', $module, 'ci')
        }
    }
    Invoke-DemoCommand npm.cmd @('--prefix', 'sdk-ts', 'run', 'build')
    Invoke-DemoCommand npm.cmd @('--prefix', 'mcp-server', 'run', 'build')
    $coreId = & docker @compose ps -q core
    if ($LASTEXITCODE -ne 0 -or -not $coreId) { throw 'Cannot identify the demo Core container' }
    $signerId = & docker @compose ps -q signer
    $signerImage = & docker inspect $signerId --format '{{.Config.Image}}'
    # Share Core networking so webhook tests use loopback; private-network SSRF protection stays enabled.
    Invoke-DemoCommand docker @('run', '--rm', '--network', "container:$coreId", '-v', "${RepositoryRoot}:/workspace", '-w', '/workspace', '--entrypoint', 'node', $signerImage, 'scripts/demo-all.mjs')
}
Write-Host 'Portal: http://localhost:3000/login; demo database ready. Run .\test\demo.ps1 -SkipBuild -Verify to seed and verify all feature groups.'
