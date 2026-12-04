param([switch]$Android, [switch]$Offline)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    if (!(Test-Path .env)) { Copy-Item .env.example .env }
    docker compose up -d --build
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose failed. Check that Docker Desktop is running.' }

    $ready = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        try {
            $ready = (Invoke-WebRequest http://127.0.0.1:8080/health/ready -TimeoutSec 2).StatusCode -eq 200
        } catch {
            Start-Sleep -Seconds 1
        }
        if ($ready) { break }
    }
    if (!$ready) { throw 'API is not ready. Run docker compose logs api proxy db.' }
    Write-Host 'API ready at http://127.0.0.1:8080'
    if (!$Android) { return }

    $sdk = Join-Path $root '.tooling/android-sdk'
    $emulator = Join-Path $sdk 'emulator/emulator.exe'
    $adb = Join-Path $sdk 'platform-tools/adb.exe'
    $device = 'emulator-5554'
    $env:ANDROID_HOME = $sdk
    $env:ANDROID_USER_HOME = Join-Path $root '.tooling/android-user'
    $env:ANDROID_AVD_HOME = Join-Path $env:ANDROID_USER_HOME 'avd'
    $env:GRADLE_USER_HOME = Join-Path $root '.tooling/gradle-cache'
    if (!$env:JAVA_HOME -and (Test-Path 'C:/Program Files/Java/latest/jdk-21/bin/java.exe')) {
        $env:JAVA_HOME = 'C:/Program Files/Java/latest/jdk-21'
    }
    if (!(Test-Path $emulator) -or !((& $emulator -list-avds) -contains 'HabitRaid_API_35')) {
        throw 'HabitRaid_API_35 is missing. See docs/setup/DEVELOPMENT.md for emulator setup.'
    }

    $devices = & $adb devices
    if (!($devices -match '^emulator-5554\s')) {
        Start-Process -FilePath $emulator -ArgumentList '-avd', 'HabitRaid_API_35', '-port', '5554' -WindowStyle Normal
    }
    $gradleArgs = @('-p', 'android', ':app:assembleDebug')
    if ($Offline) { $gradleArgs += '--offline' }
    & android/gradlew.bat @gradleArgs
    if ($LASTEXITCODE -ne 0) { throw 'Android build failed.' }

    $booted = $false
    for ($attempt = 0; $attempt -lt 90; $attempt++) {
        $boot = & $adb -s $device shell getprop sys.boot_completed 2>$null
        if ($LASTEXITCODE -eq 0 -and "$boot".Trim() -eq '1') { $booted = $true; break }
        Start-Sleep -Seconds 2
    }
    if (!$booted) { throw 'The emulator did not finish booting.' }
    & $adb -s $device install -r android/app/build/outputs/apk/debug/app-debug.apk
    if ($LASTEXITCODE -ne 0) { throw 'APK installation failed.' }
    & $adb -s $device shell am start -n com.habitraid.app/.MainActivity
    if ($LASTEXITCODE -ne 0) { throw 'HabitRaid could not start.' }
} finally {
    Pop-Location
}
