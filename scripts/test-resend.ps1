# Requires PowerShell 7. Run with -To to specify a test recipient.
#Requires -Version 7.0
param(
    [Parameter(Mandatory)]
    [string]$To
)

$ErrorActionPreference = 'Stop'
$envPath = Join-Path $PSScriptRoot '../.env'
$settings = @{}
foreach ($line in Get-Content -LiteralPath $envPath) {
    if ($line -match '^\s*(RESEND_API_KEY|RESEND_FROM)\s*=\s*(.*)$') {
        $settings[$Matches[1]] = $Matches[2].Trim().Trim('"', "'")
    }
}

if (!$settings.RESEND_API_KEY -or !$settings.RESEND_FROM) {
    throw 'Set RESEND_API_KEY and RESEND_FROM in HabitRaid/.env.'
}

$body = @{
    from = $settings.RESEND_FROM
    to = @($To)
    subject = 'HabitRaid email test'
    text = 'This is a test email from HabitRaid.'
} | ConvertTo-Json -Compress

$token = ConvertTo-SecureString $settings.RESEND_API_KEY -AsPlainText -Force
$response = Invoke-WebRequest -Uri 'https://api.resend.com/emails' -Method Post `
    -Authentication Bearer -Token $token -ContentType 'application/json; charset=utf-8' `
    -Body $body -TimeoutSec 20 -SkipHttpErrorCheck
$result = $response.Content | ConvertFrom-Json
if ($response.StatusCode -notin (200..299)) {
    throw "Resend HTTP $($response.StatusCode) [$($result.name)]: $($result.message)"
}

"Resend accepted the message (HTTP $($response.StatusCode), ID $($result.id))."
