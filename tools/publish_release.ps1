<#
.SYNOPSIS
    Builds public & personal debug APKs (same debug key for in-place updates) and publishes a GitHub Release.

.EXAMPLE
    .\publish-release.bat
    .\publish-release.bat -Tag v0.2.0 -Notes "Added HV battery block monitor"
#>
[CmdletBinding()]
param(
    [string]$Tag = "",
    [string]$Notes = "HybridDash telemetry update",
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"

function Resolve-JavaHome {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME "bin\java.exe"))) {
        return
    }
    foreach ($candidate in @(
        "C:\Program Files\Java\jdk-17",
        "C:\Program Files\Android\Android Studio\jbr"
    )) {
        if (Test-Path (Join-Path $candidate "bin\java.exe")) {
            $env:JAVA_HOME = $candidate
            return
        }
    }
    throw "JDK 17 not found. Set JAVA_HOME."
}

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$GradleFile = Join-Path $RepoRoot "app\build.gradle.kts"
if (-not $Tag) {
    $content = Get-Content $GradleFile -Raw
    if ($content -match 'versionName\s*=\s*"([^"]+)"') {
        $Tag = "v$($Matches[1])"
    } else {
        throw "Could not read versionName from $GradleFile; pass -Tag explicitly."
    }
}

$pubApk = Join-Path $RepoRoot "app\build\outputs\apk\public\debug\app-public-debug.apk"
$persApk = Join-Path $RepoRoot "app\build\outputs\apk\personal\debug\app-personal-debug.apk"

if (-not $SkipBuild) {
    Resolve-JavaHome
    Write-Host "Building :app:assemblePublicDebug and :app:assemblePersonalDebug..."
    Push-Location $RepoRoot
    try {
        & (Join-Path $RepoRoot "gradlew.bat") ":app:assemblePublicDebug" ":app:assemblePersonalDebug" --no-daemon
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

if (-not (Test-Path $pubApk) -or -not (Test-Path $persApk)) {
    throw "Missing APKs. Run without -SkipBuild first."
}

$verTag = if ($Tag.StartsWith("v")) { $Tag } else { "v$Tag" }
$stageDir = Join-Path $env:TEMP "HybridDashRelease-$verTag"
New-Item -ItemType Directory -Force -Path $stageDir | Out-Null
$stagedPubApk = Join-Path $stageDir "HybridDash-public-$verTag.apk"
$stagedPersApk = Join-Path $stageDir "HybridDash-personal-$verTag.apk"
Copy-Item $pubApk $stagedPubApk -Force
Copy-Item $persApk $stagedPersApk -Force

try {
    $gh = Get-Command gh -ErrorAction SilentlyContinue
    if ($gh) {
        Write-Host "Publishing GitHub release $Tag via gh CLI..."
        & $gh.Source release create $Tag $stagedPubApk $stagedPersApk --title "HybridDash $Tag" --notes $Notes
        if ($LASTEXITCODE -ne 0) {
            Write-Warning "gh release create failed (make sure you ran 'gh auth login')."
            exit $LASTEXITCODE
        }
        Write-Host "Published release $Tag! Tap 'Check for Update' in HybridDash -> Adapter."
    } else {
        Write-Host ""
        Write-Host "GitHub CLI ('gh') is not installed. Upload these APKs manually as GitHub Release '$Tag':" -ForegroundColor Yellow
        Write-Host "  1. Open https://github.com/Pixelplanet/hybrid-dash/releases/new?tag=$Tag"
        Write-Host "  2. Drag & drop:"
        Write-Host "     - $stagedPubApk"
        Write-Host "     - $stagedPersApk"
        Write-Host "  3. Click 'Publish release', then tap 'Check for Update' in HybridDash -> Adapter."
    }
} finally {
    Remove-Item $stageDir -Recurse -Force -ErrorAction SilentlyContinue
}
