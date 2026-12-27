param([string]$ApiBaseUrl = 'http://127.0.0.1:8080')

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Push-Location $root
try {
    docker compose up -d --build
    if ($LASTEXITCODE -ne 0) { throw 'Docker Compose failed. Check that Docker Desktop is running.' }

    $ready = $false
    for ($attempt = 0; $attempt -lt 30; $attempt++) {
        try {
            $ready = (Invoke-WebRequest "$ApiBaseUrl/health/ready" -UseBasicParsing -TimeoutSec 2).StatusCode -eq 200
        } catch {
            Start-Sleep -Seconds 2
        }
        if ($ready) { break }
    }
    if (!$ready) { throw 'API is not ready. Check docker compose logs api proxy db.' }

    $email = Read-Host 'Account email'
    $securePassword = Read-Host 'Account password' -AsSecureString
    $password = [System.Net.NetworkCredential]::new('', $securePassword).Password
    $loginBody = [System.Text.Encoding]::UTF8.GetBytes(
        (@{ email = $email; password = $password } | ConvertTo-Json -Compress))
    $api = "$ApiBaseUrl/api/v1"
    try {
        try {
            $login = Invoke-RestMethod "$api/auth/login" -Method Post `
                -ContentType 'application/json; charset=utf-8' -Body $loginBody
        } catch {
            $status = if ($_.Exception.Response) { [int]$_.Exception.Response.StatusCode } else { 0 }
            if ($status -ne 401) { throw }
            Write-Host 'Login failed. This review stack uses a separate local database.'
            $register = Read-Host 'Register this email in this database? Enter y to send a verification code'
            if ($register -ne 'y') { throw 'Login stopped. Check the password or register an account in this local database.' }
            $emailBody = [System.Text.Encoding]::UTF8.GetBytes(
                (@{ email = $email } | ConvertTo-Json -Compress))
            [void](Invoke-RestMethod "$api/auth/registration-codes" -Method Post `
                -ContentType 'application/json; charset=utf-8' -Body $emailBody)
            $code = Read-Host 'Six-digit verification code from email'
            $registerBody = [System.Text.Encoding]::UTF8.GetBytes(
                (@{ email = $email; password = $password; code = $code } | ConvertTo-Json -Compress))
            [void](Invoke-RestMethod "$api/auth/register" -Method Post `
                -ContentType 'application/json; charset=utf-8' -Body $registerBody)
            $login = Invoke-RestMethod "$api/auth/login" -Method Post `
                -ContentType 'application/json; charset=utf-8' -Body $loginBody
        }
    } finally {
        Remove-Variable password, securePassword, loginBody, registerBody -ErrorAction SilentlyContinue
    }
    $auth = @{ Authorization = "Bearer $($login.accessToken)" }
    $settings = Invoke-RestMethod "$api/agent-settings" -Headers $auth
    if (-not $settings.hasPersonalKey) {
        throw 'Configure your gateway, model and personal API key in the app before using this account.'
    }


    $habitsResponse = Invoke-RestMethod "$api/habits" -Headers $auth
    $habits = @($habitsResponse | ForEach-Object { $_ })
    if ($habits.Count -eq 0) {
        Write-Host 'This account has no habits in this database.'
        $habitName = Read-Host 'Name for a new habit'
        if ([string]::IsNullOrWhiteSpace($habitName)) { throw 'Habit name cannot be empty.' }
        $habitBody = [System.Text.Encoding]::UTF8.GetBytes((@{
            name = $habitName
            requestId = [guid]::NewGuid().ToString()
        } | ConvertTo-Json -Compress))
        $habits = @(Invoke-RestMethod "$api/habits" -Method Post -Headers $auth `
            -ContentType 'application/json; charset=utf-8' -Body $habitBody)
    }
    if ($habits.Count -eq 1) {
        $habitId = $habits[0].id
        Write-Host "Using your only habit: $($habits[0].name)"
    } else {
        for ($index = 0; $index -lt $habits.Count; $index++) {
            Write-Host "$($index + 1). $($habits[$index].name)"
        }
        $selection = Read-Host 'Habit number (1, 2, ...)'
        $number = 0
        if (![int]::TryParse($selection, [ref]$number) -or
            $number -lt 1 -or $number -gt $habits.Count) {
            throw 'Choose a number from the list.'
        }
        $habitId = $habits[$number - 1].id
    }

    $draftBody = [System.Text.Encoding]::UTF8.GetBytes((@{
        requestId = [guid]::NewGuid().ToString()
        preferences = (Read-Host 'Preferences (blank is allowed)')
        preferredMethod = 'count'
    } | ConvertTo-Json -Compress))
    $draft = Invoke-RestMethod "$api/habits/$habitId/agent-drafts" -Method Post `
        -Headers $auth -ContentType 'application/json; charset=utf-8' -Body $draftBody
    $draft | ConvertTo-Json -Depth 10
} catch {
    [Console]::Error.WriteLine($_.Exception.Message)
    if ($_.Exception.Response) {
        $stream = $_.Exception.Response.GetResponseStream()
        if ($stream) {
            $reader = New-Object System.IO.StreamReader($stream)
            [Console]::Error.WriteLine($reader.ReadToEnd())
            $reader.Dispose()
        }
    }
    exit 1
} finally {
    Pop-Location
}
