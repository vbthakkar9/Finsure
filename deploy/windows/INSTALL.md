# Finsure on Windows Server (2019 / 2022 / 2025) or Windows 10/11

No Docker, WSL or cloud services are required.

## 1. Install prerequisites

| Component | Where | Notes |
|---|---|---|
| Java 21 | Eclipse Temurin JDK 21 MSI (adoptium.net) | tick "Set JAVA_HOME" and "Add to PATH"; check with `java -version` |
| PostgreSQL 16+ (18 recommended) | EDB Windows installer (postgresql.org/download/windows) | installs the `postgresql-x64-<ver>` service; note the superuser password |
| Node.js 22 LTS | nodejs.org MSI | build machine only |
| Nginx for Windows | nginx.org/en/download.html (stable zip) | or IIS with URL Rewrite + ARR (see below) |
| WinSW | github.com/winsw/winsw releases (`WinSW-x64.exe`) | runs the JAR as a Windows service |

Gradle is not installed separately: use the bundled wrapper `gradlew.bat`.

## 2. Create the database

```powershell
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -h localhost `
  -v app_password=choose-a-strong-password -f deploy\sql\create-databases.sql
# Production: create a dedicated database instead of finsure_dev/finsure_test:
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -h localhost -c "CREATE DATABASE finsure OWNER finsure ENCODING 'UTF8';"
```

Schema migrations run automatically (Flyway) when the application starts.

## 3. Build

```powershell
cd backend;  .\gradlew.bat clean build     # or: .\gradlew.bat clean bootJar  (skip tests)
cd ..\frontend;  npm ci;  npm run build
```

## 4. Install

```powershell
New-Item -ItemType Directory -Force C:\finsure, C:\finsure\logs, C:\finsure\bin, C:\finsure\web | Out-Null
Copy-Item backend\build\libs\finsure.jar C:\finsure\
Copy-Item frontend\dist\* C:\finsure\web -Recurse -Force
Copy-Item deploy\windows\finsure-service.xml C:\finsure\
Copy-Item deploy\windows\*.ps1 C:\finsure\bin\
Copy-Item <download>\WinSW-x64.exe C:\finsure\finsure-service.exe
```

Set the database password as a machine-level environment variable (readable by services, not
stored in files):

```powershell
[Environment]::SetEnvironmentVariable("FINSURE_DB_PASSWORD", "choose-a-strong-password", "Machine")
[Environment]::SetEnvironmentVariable("FINSURE_SMTP_PASSWORD", "smtp-password", "Machine")
```

Email is sent by SMTP (`FINSURE_SMTP_*` and `FINSURE_MAIL_FROM` in the service XML; the service does
not start without them). See `deploy/linux/INSTALL.md` §5a for SPF/DKIM and the test email in
**Platform console → Emails**.

Edit `C:\finsure\finsure-service.xml`: the java.exe path, the `FINSURE_*` values and the
`<depend>` PostgreSQL service name (`Get-Service postgres*`). All variables are listed in
`deploy/linux/INSTALL.md` §4.

## 5. Run as a Windows service

```powershell
cd C:\finsure
.\finsure-service.exe install      # registers service "finsure" (automatic, delayed start)
.\finsure-service.exe start
.\finsure-service.exe status
.\finsure-service.exe stop         # graceful shutdown
.\finsure-service.exe restart
.\finsure-service.exe uninstall
Invoke-RestMethod http://localhost:8080/actuator/health
```

Logs: `C:\finsure\logs\finsure.log` (application, rolling) and `C:\finsure\logs\finsure.out.log` /
`.err.log` (WinSW console capture). The service restarts automatically on failure.

Running in the foreground for troubleshooting:
```powershell
java -jar C:\finsure\finsure.jar --spring.profiles.active=prod
```

## 6. Web server

**Nginx for Windows**: unzip to `C:\nginx`, copy `deploy\nginx\finsure.conf` into
`C:\nginx\conf\conf.d\`, add `include conf.d/*.conf;` inside the `http {}` block of
`C:\nginx\conf\nginx.conf`, set `root C:/finsure/web;` and the certificate paths
(e.g. from win-acme), then `C:\nginx\nginx.exe -t` and start it. Register Nginx as a service with
a second WinSW instance (`nginx-service.xml` with `<executable>C:\nginx\nginx.exe</executable>`,
`<stopexecutable>C:\nginx\nginx.exe</stopexecutable><stoparguments>-s quit</stoparguments>`).

**IIS alternative**: site root `C:\finsure\web`, install URL Rewrite + Application Request
Routing, enable the ARR proxy, add a rewrite rule `^api/(.*)` → `http://localhost:8080/api/{R:1}`
and an SPA fallback rule (non-file, non-directory requests → `/index.html`).

Firewall: open 80/443 only. Do not expose 8080.

## 7. Backup and restore

```powershell
# Daily backup task at 01:15
$action = New-ScheduledTaskAction -Execute "powershell.exe" -Argument "-NoProfile -ExecutionPolicy Bypass -File C:\finsure\bin\backup.ps1"
$trigger = New-ScheduledTaskTrigger -Daily -At 1:15am
Register-ScheduledTask -TaskName "Finsure backup" -Action $action -Trigger $trigger -User "SYSTEM" -RunLevel Highest
```

Store the credentials in the pgpass file of the account running the task
(`%APPDATA%\postgresql\pgpass.conf`; for SYSTEM: `C:\Windows\System32\config\systemprofile\AppData\Roaming\postgresql\pgpass.conf`).

Restore: stop the service, run `C:\finsure\bin\restore.ps1 -File <dump>`, start the service.

## 8. Upgrades

Back up, stop the service, replace `finsure.jar` and the contents of `C:\finsure\web`, then start
the service. Flyway applies new migrations on start.
