# Restore a Finsure backup on Windows. Run as Administrator:
#   C:\finsure\finsure-service.exe stop
#   powershell -ExecutionPolicy Bypass -File restore.ps1 -File D:\finsure-backups\finsure-20261128-011500.dump
#   C:\finsure\finsure-service.exe start
param(
    [Parameter(Mandatory = $true)][string]$File,
    [string]$Database = "finsure",
    [string]$User = "finsure",
    [string]$DbHost = "localhost",
    [string]$PgBin = "C:\Program Files\PostgreSQL\18\bin"
)
$ErrorActionPreference = "Stop"

if (Test-Path "$File.sha256") {
    $expected = (Get-Content "$File.sha256").Trim()
    $actual = (Get-FileHash -Algorithm SHA256 $File).Hash
    if ($expected -ne $actual) { throw "Checksum mismatch for $File" }
}

$confirm = Read-Host "This REPLACES all data in database '$Database'. Type the database name to continue"
if ($confirm -ne $Database) { Write-Output "Aborted"; exit 1 }

& "$PgBin\pg_restore.exe" --host=$DbHost --username=$User --dbname=$Database --clean --if-exists --no-owner --single-transaction $File
if ($LASTEXITCODE -ne 0) { throw "pg_restore failed with exit code $LASTEXITCODE" }
Write-Output "Restore completed into $Database. Start the service; Flyway will validate the schema."
