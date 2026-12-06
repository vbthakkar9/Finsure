# Finsure on Linux (Ubuntu 22.04/24.04, Debian 12, RHEL 9 family)

No Docker, Kubernetes, Redis or cloud services are required. A single VPS (2 vCPU, 4 GB RAM)
is enough to start.

## 1. Install prerequisites

```bash
# Ubuntu / Debian
sudo apt update
sudo apt install -y openjdk-21-jre-headless postgresql nginx
java -version            # must report 21.x

# RHEL / Rocky / Alma 9
sudo dnf install -y java-21-openjdk-headless postgresql-server nginx
sudo postgresql-setup --initdb && sudo systemctl enable --now postgresql
```

Build machine only (it can be the server or a workstation): Node.js 20+ (22 LTS recommended) and
JDK 21. Gradle is **not** installed separately: the project ships the Gradle wrapper (`./gradlew`).

```bash
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo -E bash - && sudo apt install -y nodejs   # Node
sudo apt install -y openjdk-21-jdk-headless                                                        # JDK for building
```

## 2. Create the database

```bash
sudo -u postgres psql -c "CREATE ROLE finsure LOGIN PASSWORD 'choose-a-strong-password';"
sudo -u postgres psql -c "CREATE DATABASE finsure OWNER finsure ENCODING 'UTF8';"
```

Flyway creates and upgrades the schema automatically on application start (`db/migration`).
There is no manual migration step. To run only the migrations (e.g. in a maintenance window),
start the application once and check the log line `Successfully applied N migrations`.

## 3. Build

```bash
cd backend && ./gradlew clean build          # compiles, runs all tests (needs finsure_test DB), produces build/libs/finsure.jar
# or skip tests on a build server without a test database:  ./gradlew clean bootJar
cd ../frontend && npm ci && npm run build    # produces frontend/dist
```

## 4. Install the application

```bash
sudo useradd --system --home /opt/finsure --shell /usr/sbin/nologin finsure
sudo mkdir -p /opt/finsure/logs /opt/finsure/data/files /opt/finsure/bin /etc/finsure /var/www/finsure /var/backups/finsure
sudo cp backend/build/libs/finsure.jar /opt/finsure/finsure.jar
sudo cp deploy/linux/backup.sh deploy/linux/restore.sh /opt/finsure/bin/ && sudo chmod 750 /opt/finsure/bin/*.sh
sudo cp -r frontend/dist/* /var/www/finsure/
sudo cp deploy/linux/finsure.env.example /etc/finsure/finsure.env
sudo chown -R finsure:finsure /opt/finsure /var/backups/finsure
sudo chown root:finsure /etc/finsure/finsure.env && sudo chmod 640 /etc/finsure/finsure.env
sudoedit /etc/finsure/finsure.env           # set DB password, domain, cookie settings
```

### Environment variables

| Variable | Purpose | Default |
|---|---|---|
| `FINSURE_DB_URL` / `_USERNAME` / `_PASSWORD` | PostgreSQL connection | `jdbc:postgresql://localhost:5432/finsure_dev`, `finsure`, - |
| `FINSURE_DB_POOL_SIZE` | Hikari pool size | 20 |
| `FINSURE_PORT` | HTTP port of the JAR | 8080 |
| `FINSURE_COOKIE_SECURE` | `Secure` session cookie (HTTPS) | `true` in prod |
| `FINSURE_COOKIE_SAME_SITE` | `lax` / `strict` / `none` | `lax` |
| `FINSURE_FRONTEND_BASE_URL` | public URL used in emails (password reset) | `http://localhost:5173` |
| `FINSURE_CORS_ALLOWED_ORIGINS` | only for cross-origin SPA hosting | empty |
| `FINSURE_API_DOCS_ENABLED` | Swagger UI / OpenAPI | `false` in prod |
| `FINSURE_LOG_FILE` | log file path | `logs/finsure.log` |
| `FINSURE_BCRYPT_STRENGTH` | password hashing cost | 12 |
| `FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL` / `_PASSWORD` | create the first platform admin if none exists | empty |
| `FINSURE_STORAGE_DIR` | stored files (report exports) | `./data/files` |
| `FINSURE_MAIL_TRANSPORT` | `smtp` delivers email; `log` writes emails (with their links) to the log, development only | `smtp` in prod, `log` otherwise |
| `FINSURE_SMTP_HOST` / `_PORT` / `_USERNAME` / `_PASSWORD` | SMTP server | -, 587, -, - |
| `FINSURE_SMTP_STARTTLS` / `FINSURE_SMTP_AUTH` | require STARTTLS / SMTP authentication | `true` / `true` |
| `FINSURE_MAIL_FROM` / `_FROM_NAME` / `_REPLY_TO` | sender address and name, optional reply-to | -, `Finsure`, - |

## 5. Run as a systemd service

```bash
sudo cp deploy/linux/finsure.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now finsure      # start + start on boot
sudo systemctl status finsure
sudo systemctl stop finsure              # graceful shutdown (in-flight requests complete)
sudo systemctl restart finsure
journalctl -u finsure -f                 # console log
tail -f /opt/finsure/logs/finsure.log    # rolling file log (50 MB x 30 days)
```

## 5a. Email

With the prod profile Finsure sends email by SMTP and refuses to start without `FINSURE_SMTP_HOST`
and `FINSURE_MAIL_FROM`. Any SMTP provider works (Amazon SES, SendGrid, Zoho, Google Workspace
relay); use port 587 with STARTTLS.

* Publish SPF and DKIM records for the domain of `FINSURE_MAIL_FROM` (and DMARC), or the emails
  will land in spam.
* Emails are queued in the database and sent after the request completes, with retries (1 min,
  5 min, 30 min, 2 h, 6 h; failed after 6 attempts). A mail server outage never blocks sign-ups,
  invitations or password resets.
* After installing, sign in as platform administrator, open **Platform console → Emails** and use
  **Send test email**. The same screen shows failed emails and lets you send them again.
* The log records only the recipient of each email, never its content (the links are secrets).

## 6. Nginx and HTTPS

```bash
sudo cp deploy/nginx/finsure.conf /etc/nginx/conf.d/finsure.conf
sudoedit /etc/nginx/conf.d/finsure.conf  # set server_name and certificate paths
sudo apt install -y certbot python3-certbot-nginx && sudo certbot --nginx -d erp.example.com
sudo nginx -t && sudo systemctl reload nginx
```

Keep port 8080 closed to the internet (`ufw allow 'Nginx Full'`; do not open 8080).

## 7. Upgrades

```bash
/opt/finsure/bin/backup.sh                       # always back up first
sudo systemctl stop finsure
sudo cp finsure.jar /opt/finsure/finsure.jar     # new version
sudo rsync -a --delete dist/ /var/www/finsure/   # new frontend
sudo systemctl start finsure                     # Flyway applies new migrations
```

## 8. Backup and restore

* `backup.sh` makes a compressed `pg_dump` (custom format), verifies it, writes a SHA-256
  checksum and deletes backups older than 30 days. Schedule it with cron for the `finsure` user and
  store credentials in `~finsure/.pgpass`:
  ```
  localhost:5432:finsure:finsure:the-password
  ```
  ```bash
  sudo -u finsure crontab -e
  15 1 * * * FINSURE_BACKUP_DIR=/var/backups/finsure /opt/finsure/bin/backup.sh >> /opt/finsure/logs/backup.log 2>&1
  ```
* Copy backups off the server (rsync or any S3-compatible bucket).
* Stored files live in `FINSURE_STORAGE_DIR` (default `/opt/finsure/data/files`). Today these are only
  exported reports, which are deleted after `reports.export_retention_days` and can be exported again,
  so backing them up is optional; include the folder once attachments are stored there.
* Restore: `sudo systemctl stop finsure && /opt/finsure/bin/restore.sh <file.dump> finsure && sudo systemctl start finsure`.
* Test restores regularly into a scratch database (`createdb finsure_restore_test`).

## 9. Monitoring

* Liveness/readiness: `GET /actuator/health` (public, no details). Use it from your uptime monitor.
* Metrics: `GET /actuator/metrics` (platform administrators only).
* Logs include a request id (`[req:...]`) that is also returned in the `X-Request-Id` response header
  and in error responses. Use it to find the server-side log for a user-reported error.
* Security events: `login_audit_logs` (logins, failures, revocations) and `audit_logs`
  (category `SECURITY` for authorization denials).
