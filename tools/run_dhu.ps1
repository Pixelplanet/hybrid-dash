<#
.SYNOPSIS
    One-step launcher for Google's Android Auto Desktop Head Unit (DHU) on Windows.

.EXAMPLE
    .\run-dhu.bat
    .\run-dhu.bat -Preset standard
    .\run-dhu.bat -Preset ultrawide -Install
    .\run-dhu.bat -Serial emulator-5554
#>
[CmdletBinding()]
param(
    [ValidateSet("corolla", "standard", "ultrawide")]
    [string]$Preset = "corolla",
    [string]$Serial = "",
    [string]$Config = "",
    [switch]$Install,
    [switch]$SkipBuild,
    [int]$Port = 5277
)

$ErrorActionPreference = "Stop"

function Resolve-SdkDir {
    param([string]$RepoRoot)

    $candidates = @()
    if ($env:ANDROID_HOME) { $candidates += $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $candidates += $env:ANDROID_SDK_ROOT }

    $localProps = Join-Path $RepoRoot "local.properties"
    if (Test-Path $localProps) {
        foreach ($line in Get-Content $localProps) {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+)$') {
                $raw = $Matches[1].Trim()
                $raw = $raw -replace '\\\\', '\' -replace '\\:', ':' -replace '/', '\'
                $candidates += $raw
            }
        }
    }

    if ($env:LOCALAPPDATA) {
        $candidates += (Join-Path $env:LOCALAPPDATA "Android\Sdk")
    }

    foreach ($dir in $candidates) {
        if ($dir -and (Test-Path (Join-Path $dir "platform-tools\adb.exe"))) {
            return (Resolve-Path $dir).Path
        }
    }

    throw "Android SDK not found. Set ANDROID_HOME or configure sdk.dir in local.properties."
}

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
            Write-Host "Using JAVA_HOME=$env:JAVA_HOME"
            return
        }
    }
    throw "JDK 17 not found. Set JAVA_HOME to a valid JDK 17 installation."
}

function Get-OnlineAdbDevices {
    param([string]$AdbPath)
    $devices = @()
    $output = & $AdbPath devices 2>$null
    foreach ($line in $output) {
        if ($line -match '^(\S+)\s+device\b') {
            $devices += $Matches[1]
        }
    }
    return $devices
}

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$SdkDir = Resolve-SdkDir -RepoRoot $RepoRoot
$Adb = Join-Path $SdkDir "platform-tools\adb.exe"
$Dhu = Join-Path $SdkDir "extras\google\auto\desktop-head-unit.exe"

if (-not (Test-Path $Adb)) {
    throw "adb.exe not found at $Adb"
}

if (-not (Test-Path $Dhu)) {
    Write-Host ""
    Write-Host "Android Auto Desktop Head Unit Emulator is not installed yet." -ForegroundColor Yellow
    Write-Host "Expected path: $Dhu"
    Write-Host ""
    Write-Host "To install it:"
    Write-Host "  1. Open Android Studio -> Settings -> Languages & Frameworks -> Android SDK -> SDK Tools"
    Write-Host "  2. Check 'Android Auto Desktop Head Unit Emulator' (extras;google;auto) and click Apply"
    Write-Host "  3. Re-run .\run-dhu.bat"
    exit 1
}

if ($Config) {
    $configPath = if ([System.IO.Path]::IsPathRooted($Config)) { $Config } else { Join-Path $RepoRoot $Config }
} else {
    $presetFile = switch ($Preset) {
        "corolla"   { "corolla_wide.ini" }
        "standard"  { "standard_800x480.ini" }
        "ultrawide" { "ultrawide_1080.ini" }
    }
    $configPath = Join-Path $PSScriptRoot (Join-Path "dhu" $presetFile)
}

if (-not (Test-Path $configPath)) {
    throw "DHU config file not found at $configPath"
}
$configPath = (Resolve-Path $configPath).Path

& $Adb start-server | Out-Null
$online = @(Get-OnlineAdbDevices -AdbPath $Adb)

if ($Serial) {
    if ($online -notcontains $Serial) {
        throw "Device '$Serial' is not online in 'adb devices'. Online devices: $($online -join ', ')"
    }
    $targetSerial = $Serial
} else {
    if ($online.Count -eq 0) {
        Write-Host ""
        Write-Host "No online Android device or emulator found in 'adb devices'." -ForegroundColor Yellow
        Write-Host "Connect a phone via USB (with USB debugging enabled) or run .\run-emulator.bat first."
        exit 1
    } elseif ($online.Count -eq 1) {
        $targetSerial = $online[0]
    } else {
        $physical = @($online | Where-Object { $_ -notmatch '^emulator-' })
        $targetSerial = if ($physical.Count -gt 0) { $physical[0] } else { $online[0] }
        Write-Host "Multiple devices connected ($($online -join ', ')); selected '$targetSerial' (pass -Serial to override)."
    }
}

if ($Install) {
    $apkPath = Join-Path $RepoRoot "app\build\outputs\apk\personal\debug\app-personal-debug.apk"
    if (-not $SkipBuild) {
        Resolve-JavaHome
        Write-Host "Building :app:assemblePersonalDebug..."
        Push-Location $RepoRoot
        try {
            & (Join-Path $RepoRoot "gradlew.bat") ":app:assemblePersonalDebug" --no-daemon
            if ($LASTEXITCODE -ne 0) {
                throw "Gradle build :app:assemblePersonalDebug failed with exit code $LASTEXITCODE"
            }
        } finally {
            Pop-Location
        }
    }
    if (-not (Test-Path $apkPath)) {
        throw "APK not found at $apkPath. Run without -SkipBuild to build it."
    }
    Write-Host "Installing $apkPath on $targetSerial..."
    & $Adb -s $targetSerial install -r -d $apkPath
    if ($LASTEXITCODE -ne 0) {
        throw "adb install failed with exit code $LASTEXITCODE"
    }
}

Write-Host "Forwarding tcp:$Port -> tcp:$Port on $targetSerial..."
& $Adb -s $targetSerial forward "tcp:$Port" "tcp:$Port"
if ($LASTEXITCODE -ne 0) {
    throw "adb forward failed with exit code $LASTEXITCODE"
}

Write-Host ""
Write-Host "Launching Android Auto DHU"
Write-Host "  Device : $targetSerial"
Write-Host "  Preset : $Preset ($configPath)"
Write-Host ""
Write-Host "Reminder on the phone/emulator before DHU connects:"
Write-Host "  1. Open Android Auto settings -> tap Version 10x -> menu -> Developer settings -> enable Unknown sources"
Write-Host "  2. Tap menu -> Start head unit server"
Write-Host "DHU console tips: type 'night' / 'day' to toggle theme, 'quit' to exit."
Write-Host ""

$dhuArgs = @("-c", $configPath)
if ($Port -ne 5277) {
    $dhuArgs += @("--adb-port", "$Port")
}

& $Dhu @dhuArgs
exit $LASTEXITCODE
