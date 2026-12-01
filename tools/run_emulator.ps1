<#
.SYNOPSIS
    One-step launcher for HybridDash on the Android emulator (Windows PowerShell 5.1+).

.EXAMPLE
    .\run-emulator.bat
    .\run-emulator.bat -SkipBuild
    .\run-emulator.bat -Flavor public -ColdBoot
    .\run-emulator.bat -Logcat
#>
[CmdletBinding()]
param(
    [string]$Avd = "Medium_Phone_API_36.1",
    [ValidateSet("personal", "public")]
    [string]$Flavor = "personal",
    [switch]$SkipBuild,
    [switch]$ColdBoot,
    [switch]$WithSkin,
    [switch]$Logcat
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

function Get-OnlineEmulatorSerial {
    param([string]$AdbPath)
    $output = & $AdbPath devices 2>$null
    foreach ($line in $output) {
        if ($line -match '^(emulator-\d+)\s+device\b') {
            return $Matches[1]
        }
    }
    return $null
}

function Get-AnyEmulatorSerial {
    param([string]$AdbPath)
    $output = & $AdbPath devices 2>$null
    foreach ($line in $output) {
        if ($line -match '^(emulator-\d+)\s+(device|offline|unauthorized)\b') {
            return $Matches[1]
        }
    }
    return $null
}

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$SdkDir = Resolve-SdkDir -RepoRoot $RepoRoot
$Adb = Join-Path $SdkDir "platform-tools\adb.exe"
$Emulator = Join-Path $SdkDir "emulator\emulator.exe"

if (-not (Test-Path $Adb)) {
    throw "adb.exe not found at $Adb"
}
if (-not (Test-Path $Emulator)) {
    throw "emulator.exe not found at $Emulator"
}

Resolve-JavaHome

# Ensure adb server is running before checking devices
& $Adb start-server | Out-Null

$serial = Get-AnyEmulatorSerial -AdbPath $Adb
if ($serial) {
    Write-Host "Reusing running emulator: $serial"
} else {
    $avds = @(& $Emulator -list-avds | Where-Object { $_ -and $_.Trim().Length -gt 0 } | ForEach-Object { $_.Trim() })
    if ($avds.Count -eq 0) {
        throw "No Android Virtual Devices found. Create an AVD in Android Studio Device Manager."
    }
    if ($avds -notcontains $Avd) {
        Write-Warning "AVD '$Avd' not found. Falling back to '$($avds[0])'."
        $Avd = $avds[0]
    }

    $emuArgs = @("-avd", $Avd)
    if (-not $WithSkin) {
        $emuArgs += "-no-skin"
    }
    if ($ColdBoot) {
        $emuArgs += "-no-snapshot-load"
    }

    Write-Host "Starting emulator '$Avd' ($($emuArgs -join ' '))..."
    Start-Process -FilePath $Emulator -ArgumentList $emuArgs -WorkingDirectory (Split-Path $Emulator) | Out-Null
}

$flavorCap = (Get-Culture).TextInfo.ToTitleCase($Flavor)
$gradleTask = ":app:assemble${flavorCap}Debug"
$apkPath = Join-Path $RepoRoot "app\build\outputs\apk\$Flavor\debug\app-$Flavor-debug.apk"

if (-not $SkipBuild) {
    Write-Host "Building $gradleTask..."
    Push-Location $RepoRoot
    try {
        & (Join-Path $RepoRoot "gradlew.bat") $gradleTask --no-daemon
        if ($LASTEXITCODE -ne 0) {
            throw "Gradle build $gradleTask failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

if (-not (Test-Path $apkPath)) {
    throw "APK not found at $apkPath. Run without -SkipBuild to build it."
}

$deadline = (Get-Date).AddSeconds(180)
while (-not $serial) {
    if ((Get-Date) -gt $deadline) {
        throw "Timed out waiting for emulator to appear in 'adb devices'."
    }
    Start-Sleep -Milliseconds 750
    $serial = Get-AnyEmulatorSerial -AdbPath $Adb
}

Write-Host "Waiting for $serial to finish booting..."
& $Adb -s $serial wait-for-device
if ($LASTEXITCODE -ne 0) {
    throw "adb wait-for-device failed."
}

while ($true) {
    if ((Get-Date) -gt $deadline) {
        throw "Timed out waiting for $serial sys.boot_completed=1."
    }
    $booted = (& $Adb -s $serial shell getprop sys.boot_completed 2>$null)
    if ($booted -and ($booted.Trim() -eq "1")) {
        break
    }
    Start-Sleep -Seconds 1
}

while ($true) {
    if ((Get-Date) -gt $deadline) {
        throw "Timed out waiting for Android PackageManager on $serial."
    }
    & $Adb -s $serial shell pm path android 2>$null | Out-Null
    if ($LASTEXITCODE -eq 0) {
        break
    }
    Start-Sleep -Seconds 1
}

& $Adb -s $serial shell wm dismiss-keyguard 2>$null | Out-Null

Write-Host "Installing $apkPath on $serial..."
& $Adb -s $serial install -r -d $apkPath
if ($LASTEXITCODE -ne 0) {
    throw "adb install failed with exit code $LASTEXITCODE"
}

$appId = if ($Flavor -eq "public") { "com.tomwi.hybriddash.pub" } else { "com.tomwi.hybriddash" }
$activity = "$appId/com.tomwi.hybriddash.MainActivity"

Write-Host "Launching $activity..."
& $Adb -s $serial shell am start -n $activity
if ($LASTEXITCODE -ne 0) {
    throw "adb am start failed with exit code $LASTEXITCODE"
}

Write-Host ""
Write-Host "Ready on $serial!"
Write-Host "  Package : $appId"
Write-Host "  APK     : $apkPath"
Write-Host "  Tip     : Switch between Simulator and MY2022 Drive Replay on the Adapter tab."

if ($Logcat) {
    Write-Host "Attaching logcat (Ctrl+C to stop)..."
    & $Adb -s $serial logcat -v time AndroidRuntime:E HybridDash:D "*:S"
}
