# Finsure PostgreSQL backup for Windows. Schedule with Task Scheduler (daily), for example:
#   powershell.exe -NoProfile -ExecutionPolicy Bypass -File C:\finsure\bin\backup.ps1
# Credentials: %APPDATA%\postgresql\pgpass.conf of the account running the task
# (line: localhost:5432:finsure:finsure:the-password). Never put passwords in this script.
param(
    [string]$Database = "finsure",
    [string]$User = "finsure",
    [string]$DbHost = "localhost",
    [string]$BackupDir = "D:\finsure-backups",
    [int]$RetentionDays = 30,
    [string]$PgBin = "C:\Program Files\PostgreSQL\18\bin"
)
$ErrorActionPreference = "Stop"

New-Item -ItemType Directory -Force -Path $BackupDir | Out-Null
$stamp = Get-Date -Format "yyyyMMdd-HHmmss"
$file = Join-Path $BackupDir "$Database-$stamp.dump"

& "$PgBin\pg_dump.exe" --host=$DbHost --username=$User --format=custom --compress=9 --no-owner --file=$file $Database
if ($LASTEXITCODE -ne 0) { throw "pg_dump failed with exit code $LASTEXITCODE" }

& "$PgBin\pg_restore.exe" --list $file | Out-Null
if ($LASTEXITCODE -ne 0) { throw "Backup verification failed" }

(Get-FileHash -Algorithm SHA256 $file).Hash | Out-File -Encoding ascii "$file.sha256"

Get-ChildItem $BackupDir -Filter "$Database-*.dump*" |
    Where-Object { $_.LastWriteTime -lt (Get-Date).AddDays(-$RetentionDays) } |
    Remove-Item -Force

Write-Output "$(Get-Date -Format o) backup ok: $file"
