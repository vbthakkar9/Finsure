# Deploy Finsure on AWS EC2 Ubuntu (Free Tier, Dev Environment)

This guide sets up a **development** server, not production. It covers launching the instance,
building from the GitHub repo, email, the first login, copying medicine master data from a local
database, and troubleshooting.

**How it's set up:** one EC2 instance runs PostgreSQL, the Spring Boot JAR (port 8080, not reachable
from the internet) and Nginx (port 80). Nginx serves the React build and forwards `/api` to the JAR.
The code is cloned from GitHub and built on the instance.

> **Which window am I in?** Check the prompt before you run a command.
> - `D:\>` is the Windows **Command Prompt** on your PC.
> - `PS D:\>` is **PowerShell** on your PC.
> - `ubuntu@ip-...$` is the **EC2 server** over SSH.
>
> `scp` and the local database export always run on your **PC**. Everything else runs on **EC2**.

> **About placeholders:** values like `your-name@gmail.com`, `PUBLIC_IP` and `PickAStrongDevPwd1`
> are examples. Replace the **whole** value, and don't leave any `<...>` text behind. Leftover
> placeholder text caused two problems during the first setup (a broken admin email and a broken
> Gmail username).

---

## 1. Launch the EC2 instance

In the AWS Console, go to **EC2 → Launch instance**:

| Setting | Value |
|---|---|
| Name | `finsure-dev` |
| AMI | **Ubuntu Server 24.04 LTS** (or newer), 64-bit x86 |
| Instance type | **t3.small** (2 GB) if your free plan offers it. Otherwise **t3.micro** or **t2.micro** (1 GB) |
| Key pair | Create one (RSA, `.pem`) and save it, e.g. `D:\keys\finsure-dev1.pem` |
| Storage | 20–30 GB gp3 (free tier covers 30 GB) |
| Security group | SSH (22) from **My IP**, **HTTP (80) from Anywhere** (or My IP). **Don't** open 8080 or 5432 |

After launch, copy the instance's **Public IPv4 address** (written as `PUBLIC_IP` below).
It changes whenever the instance is stopped and started (see section 13).

---

## 2. Connect from Windows

Fix the key file's permissions once (PowerShell); otherwise SSH refuses to use it:

```powershell
cd D:\keys
icacls .\finsure-dev1.pem /inheritance:r
icacls .\finsure-dev1.pem /grant:r "$($env:USERNAME):(R)"
```

Connect (PowerShell or Command Prompt):

```
ssh -i D:\keys\finsure-dev1.pem ubuntu@PUBLIC_IP
```

---

## 3. Prepare the server (EC2)

### 3.1 Packages

```bash
sudo apt update && sudo apt upgrade -y
sudo apt install -y git openjdk-21-jdk-headless postgresql nginx
java -version        # should show 21.x
```

### 3.2 Node.js 22 (to build the frontend)

```bash
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo -E bash -
sudo apt install -y nodejs
node -v              # v22.x
```

### 3.3 Swap (required on 1 GB instances)

Use **4G** on t2.micro or t3.micro, and **2G** on t3.small.

```bash
sudo fallocate -l 4G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
free -h
```

---

## 4. Create the database (EC2)

```bash
sudo -u postgres psql -c "CREATE ROLE finsure LOGIN PASSWORD 'PickAStrongDevPwd1';"
sudo -u postgres psql -c "CREATE DATABASE finsure OWNER finsure ENCODING 'UTF8';"
```

Flyway creates all the tables the first time the app starts.

---

## 5. Clone and build (EC2)

```bash
cd ~
git clone https://github.com/vbthakkar9/Finsure.git

# Backend
cd ~/Finsure/backend
chmod +x gradlew
./gradlew clean bootJar --no-daemon -Dorg.gradle.jvmargs=-Xmx768m
ls -lh build/libs/finsure.jar

# Frontend
cd ~/Finsure/frontend
npm ci
NODE_OPTIONS=--max-old-space-size=1024 npm run build
ls dist
```

- `bootJar` skips the tests. The tests need a separate `finsure_test` database.
- `-Xmx768m` overrides the `-Xmx1g` in `gradle.properties` so the build fits in RAM.
- The first build downloads dependencies and can take 5–10 minutes on a micro instance.

---

## 6. Install the application (EC2)

```bash
sudo useradd --system --home /opt/finsure --shell /usr/sbin/nologin finsure
sudo mkdir -p /opt/finsure/logs /opt/finsure/data/files /etc/finsure /var/www/finsure
sudo cp ~/Finsure/backend/build/libs/finsure.jar /opt/finsure/finsure.jar
sudo cp -r ~/Finsure/frontend/dist/* /var/www/finsure/
sudo chown -R finsure:finsure /opt/finsure
```

---

## 7. Configure the environment (EC2)

```bash
sudo nano /etc/finsure/finsure.env
```

Paste this, then replace the example values. Write each line as `NAME=value`, with no quotes,
no spaces around `=` and no `<...>`.

```properties
# JVM: sized for 1-2 GB instances
JAVA_OPTS=-Xms256m -Xmx512m -XX:+UseSerialGC -Duser.timezone=UTC

# Database (password from section 4)
FINSURE_DB_URL=jdbc:postgresql://localhost:5432/finsure
FINSURE_DB_USERNAME=finsure
FINSURE_DB_PASSWORD=PickAStrongDevPwd1
FINSURE_DB_POOL_SIZE=5

# Web
FINSURE_PORT=8080
# Must be false over plain HTTP, or the browser drops the login cookie
FINSURE_COOKIE_SECURE=false
FINSURE_COOKIE_SAME_SITE=lax
FINSURE_FRONTEND_BASE_URL=http://PUBLIC_IP
FINSURE_API_DOCS_ENABLED=false

# Files and logs
FINSURE_LOG_FILE=/opt/finsure/logs/finsure.log
FINSURE_STORAGE_DIR=/opt/finsure/data/files

# Email: real Gmail (see section 10). For log-only email use FINSURE_MAIL_TRANSPORT=log instead.
FINSURE_MAIL_TRANSPORT=smtp
SPRING_MAIL_USERNAME=your-name@gmail.com
SPRING_MAIL_PASSWORD=abcdefghijklmnop
FINSURE_MAIL_FROM=your-name@gmail.com
FINSURE_MAIL_FROM_NAME=Finsure

# First platform admin: created on the first start. Remove these after the first login.
FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL=admin@example.com
FINSURE_BOOTSTRAP_PLATFORM_ADMIN_PASSWORD=Admin@12345
```

Lock the file down, and check that no placeholder text is left (the `grep` should print nothing):

```bash
sudo chown root:finsure /etc/finsure/finsure.env
sudo chmod 640 /etc/finsure/finsure.env
sudo grep -n "<" /etc/finsure/finsure.env
```

> **Why `SPRING_MAIL_*` and not `FINSURE_SMTP_*`:** `application.properties` hard-codes
> `spring.mail.*` (host `smtp.gmail.com`, port 587), so the `FINSURE_SMTP_*` variables mentioned
> in `deploy/linux/finsure.env.example` and in the app's message are **ignored**.
> `SPRING_MAIL_USERNAME` and `SPRING_MAIL_PASSWORD` override the file.

---

## 8. Run as a systemd service (EC2)

```bash
sudo cp ~/Finsure/deploy/linux/finsure.service /etc/systemd/system/
sudo systemctl daemon-reload
sudo systemctl enable --now finsure
sudo journalctl -u finsure -f
```

`journalctl -f` only *follows* the log. Wait for `Started FinsureApplication ...`, then press
**Ctrl+C**. The app keeps running in the background, even after you close SSH.

```bash
sudo systemctl status finsure            # active (running); press q to exit
curl localhost:8080/actuator/health      # {"status":"UP",...}
```

---

## 9. Configure Nginx (EC2, HTTP only, no domain)

```bash
sudo rm -f /etc/nginx/sites-enabled/default

sudo tee /etc/nginx/sites-available/finsure > /dev/null <<'EOF'
server {
    listen 80 default_server;
    server_name _;

    root /var/www/finsure;
    index index.html;
    client_max_body_size 20m;

    location /api/ {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_read_timeout 120s;
    }

    location = /actuator/health {
        proxy_pass http://127.0.0.1:8080;
    }

    location /assets/ {
        expires 1y;
        try_files $uri =404;
    }

    location / {
        add_header Cache-Control "no-cache";
        try_files $uri /index.html;
    }
}
EOF

sudo ln -s /etc/nginx/sites-available/finsure /etc/nginx/sites-enabled/finsure
sudo nginx -t && sudo systemctl reload nginx
curl -I http://localhost                 # HTTP/1.1 200 OK
```

---

## 10. Email with Gmail

1. Turn on 2-Step Verification at https://myaccount.google.com/security.
2. Create an **app password** at https://myaccount.google.com/apppasswords. Your normal Gmail
   password won't work.
3. Put it in `SPRING_MAIL_PASSWORD` as **16 characters with no spaces**. Google displays it as
   four groups; remove the spaces.
4. `SPRING_MAIL_USERNAME` and `FINSURE_MAIL_FROM` must be the same Gmail address.
5. Restart: `sudo systemctl restart finsure`.
6. In the app, go to **Platform console → Emails → Send test email**.

Never paste the app password into chats or commits. If it leaks, delete it in Google and create a
new one.

Check what the running app actually received (this prints no password):

```bash
sudo cat /proc/$(pgrep -f finsure.jar)/environ | tr '\0' '\n' | grep -E "SPRING_MAIL_USERNAME|FINSURE_MAIL_FROM"
sudo cat /proc/$(pgrep -f finsure.jar)/environ | tr '\0' '\n' | grep SPRING_MAIL_PASSWORD | awk -F= '{print "password length:", length($2)}'
```

The username must be the plain address, and the password length must be **16**.

Fix a line without nano:

```bash
sudo sed -i 's|^SPRING_MAIL_USERNAME=.*|SPRING_MAIL_USERNAME=your-name@gmail.com|' /etc/finsure/finsure.env
sudo sed -i 's|^SPRING_MAIL_PASSWORD=.*|SPRING_MAIL_PASSWORD=abcdefghijklmnop|' /etc/finsure/finsure.env
sudo systemctl restart finsure
```

Test the credentials outside the app:

```bash
printf "Subject: Finsure SMTP test\n\nHello from EC2\n" > /tmp/mail.txt
curl --url 'smtp://smtp.gmail.com:587' --ssl-reqd \
  --mail-from 'your-name@gmail.com' --mail-rcpt 'your-name@gmail.com' \
  --user 'your-name@gmail.com:abcdefghijklmnop' -T /tmp/mail.txt
rm /tmp/mail.txt
```

**Development alternative:** set `FINSURE_MAIL_TRANSPORT=log` to write emails, links included, to
the log instead of sending them:

```bash
sudo grep -i "http://" /opt/finsure/logs/finsure.log | tail
```

---

## 11. First login

1. Open **http://PUBLIC_IP** in the browser, with no port. Type `http://` yourself; there's no
   HTTPS yet.
2. Log in with the bootstrap admin from section 7.
3. Remove the bootstrap lines and restart:
   ```bash
   sudo sed -i '/^FINSURE_BOOTSTRAP_PLATFORM_ADMIN/d' /etc/finsure/finsure.env
   sudo systemctl restart finsure
   ```

### Fix or reset the platform admin

Check the admin account:

```bash
sudo -u postgres psql finsure -c "select email, status, is_platform_admin from users;"
```

If the email is broken (for example `x@y.com<admin@yourmail.com>`), or you've lost the password:

```bash
sudo -u postgres psql finsure -c "update users set email='admin@example.com' where is_platform_admin = true;"
sudo apt install -y apache2-utils
HASH=$(htpasswd -bnBC 12 "" 'Admin@12345' | tr -d ':\n')
sudo -u postgres psql finsure -c "update users set password_hash='$HASH', status='ACTIVE' where is_platform_admin = true;"
```

Test the login on the server:

```bash
curl -s -X POST http://localhost/api/v1/auth/login -H "Content-Type: application/json" \
  -d '{"email":"admin@example.com","password":"Admin@12345"}'
```

`"success":true` means the login works. `INVALID_CREDENTIALS` means the email or password is wrong.

---

## 12. Redeploy after pushing code (EC2)

Create the script once:

```bash
cat > ~/redeploy.sh <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cd ~/Finsure
git pull

# Stop the app first: Gradle and the app don't fit in 1 GB together
sudo systemctl stop finsure

cd ~/Finsure/backend
./gradlew clean bootJar --no-daemon -Dorg.gradle.jvmargs=-Xmx768m

cd ~/Finsure/frontend
npm ci
NODE_OPTIONS=--max-old-space-size=1024 npm run build

sudo cp ~/Finsure/backend/build/libs/finsure.jar /opt/finsure/finsure.jar
sudo rm -rf /var/www/finsure/*
sudo cp -r ~/Finsure/frontend/dist/* /var/www/finsure/

sudo systemctl start finsure      # Flyway applies any new migrations
echo "Deployed $(git rev-parse --short HEAD)"
EOF
chmod +x ~/redeploy.sh
```

Each deploy after that: `git push` from your PC, then on EC2 run `~/redeploy.sh`.
If a build step fails, the app stays stopped. Fix the problem and run the script again, or run
`sudo systemctl start finsure` to start the old version.

---

## 13. Copy medicine master data from the local database to EC2

This copies **manufacturers, categories and medicines (products, with barcodes)** from one local
tenant into one EC2 tenant. Suppliers, customers, stores, users, stock and transactions are
**not** copied.

Scripts (in the repo): `deploy/sql/master-data/export-master-data.sql` and
`deploy/sql/master-data/import-master-data.sql`.

**How the import works:**
- The EC2 database gets new IDs. Units and tax categories are matched by code, manufacturers by
  name, categories by parent and name, and products by code.
- Rows that already exist in the target are skipped, so running it twice is safe.
- Everything runs in one transaction: on any error, nothing is saved.
- Add `-v dry_run=1` to check everything and roll back.

### 13.1 Export on your PC (Command Prompt, one line at a time)

```bat
mkdir D:\finsure-data
cd /d D:\finsure-data
set PGPASSWORD=finsure
"C:\Program Files\PostgreSQL\18\bin\psql.exe" -h localhost -U finsure -d finsure_dev -v src_tenant="Ramesh Patel Pharma" -f D:\Finsure\deploy\sql\master-data\export-master-data.sql
dir *.csv
```

The PowerShell equivalent:

```powershell
New-Item -ItemType Directory -Force D:\finsure-data
cd D:\finsure-data
$env:PGPASSWORD = "finsure"
& "C:\Program Files\PostgreSQL\18\bin\psql.exe" -h localhost -U finsure -d finsure_dev -v src_tenant="Ramesh Patel Pharma" -f D:\Finsure\deploy\sql\master-data\export-master-data.sql
```

This writes `manufacturers.csv`, `categories.csv`, `products.csv` and `barcodes.csv`.
Don't commit them, because the repo is public.

### 13.2 Copy the files to EC2 (on your PC)

```bat
scp -i D:\keys\finsure-dev1.pem -r D:\finsure-data ubuntu@PUBLIC_IP:~/
```

### 13.3 Import on EC2

The target tenant must already exist (create it in **Platform console → Tenants**). Find its exact
name:

```bash
PGPASSWORD='PickAStrongDevPwd1' psql -h localhost -U finsure -d finsure -c "select name, status from tenants order by name;"
```

Run the import **from the data folder**, because the script reads the CSV files from the current
directory:

```bash
cd ~/Finsure && git pull
cd ~/finsure-data && ls

# Dry run
PGPASSWORD='PickAStrongDevPwd1' psql -h localhost -U finsure -d finsure \
  -v tgt_tenant="Uday Pharma" -v dry_run=1 \
  -f ~/Finsure/deploy/sql/master-data/import-master-data.sql

# Real import (the same command without dry_run)
PGPASSWORD='PickAStrongDevPwd1' psql -h localhost -U finsure -d finsure \
  -v tgt_tenant="Uday Pharma" \
  -f ~/Finsure/deploy/sql/master-data/import-master-data.sql
```

The real import ends with `Import committed.` Log in as the tenant owner and open **Products**.
Afterwards you can delete the files: `rm -rf ~/finsure-data`.

| Message | Fix |
|---|---|
| `Target tenant not found` | Use the exact tenant name from the `select name from tenants` query |
| `manufacturers.csv: No such file or directory` | Run the command from `~/finsure-data`, not `~/Finsure` |
| `cd: ~/finsure-data: No such file or directory` | The `scp` from your PC hasn't run yet (section 13.2) |
| `Missing in target organization: unit ... / tax ...` | Create those units or tax codes in the target tenant first |

---

## 14. Day-to-day operations (EC2)

| Task | Command |
|---|---|
| Status | `sudo systemctl status finsure` |
| Restart | `sudo systemctl restart finsure` |
| Live console log | `sudo journalctl -u finsure -f` (Ctrl+C to stop following) |
| Last 30 log lines | `sudo journalctl -u finsure -n 30 --no-pager` |
| App log file | `sudo tail -f /opt/finsure/logs/finsure.log` |
| Nginx errors | `sudo tail -f /var/log/nginx/error.log` |
| Memory | `free -h` |
| Database shell | `sudo -u postgres psql finsure` |
| Quick DB backup | `sudo -u postgres pg_dump -Fc finsure > ~/finsure-$(date +%F).dump` |

**After stopping and starting the instance**, the public IP changes:

```bash
sudo sed -i 's|^FINSURE_FRONTEND_BASE_URL=.*|FINSURE_FRONTEND_BASE_URL=http://NEW_PUBLIC_IP|' /etc/finsure/finsure.env
sudo systemctl restart finsure
```

If you use "My IP" rules, also update the security group whenever your home IP changes.

---

## 15. Troubleshooting

| Symptom | Likely cause and fix |
|---|---|
| Browser: "site can't be reached" / timed out | Security group has no **HTTP (80)** inbound rule, or it's limited to an old IP. Add HTTP from `0.0.0.0/0` |
| Browser switches to `https://` | Type `http://` yourself, or use an Incognito window |
| Server checks pass (`curl -I http://localhost` gives 200) but the browser fails | Network: check the security group, the IP (`curl -s http://checkip.amazonaws.com`) and `sudo ufw status` |
| `502 Bad Gateway` | The app isn't running or is still starting. Check `journalctl -u finsure` |
| Login: `INVALID_CREDENTIALS` | Wrong or broken admin email or password. See section 11 |
| Login succeeds but you're sent back to the login page | `FINSURE_COOKIE_SECURE` must be `false` over HTTP |
| Email: `535 Username and Password not accepted` | Not an app password, spaces in the password, or leftover `<...>` in the username. See section 10 |
| Message: "Emails are not delivered: they are written to the server log" | `FINSURE_MAIL_TRANSPORT=log`. Switch to `smtp` (section 10) |
| Build killed / exit 137 | Out of memory. Stop the app, check swap (`free -h`), and rebuild |
| `./gradlew: Permission denied` | `chmod +x gradlew` |
| App won't start: password authentication failed | `FINSURE_DB_PASSWORD` doesn't match the password from section 4 |
| Command Prompt: `illegal option` or `cannot find the path` | Several lines were pasted as one, or PowerShell syntax was used in cmd. Run one line at a time |

---

## 16. Staying on the free tier

- **Set a budget alert:** Billing → Budgets → *Zero spend budget*.
- **Run one instance only,** and **stop it** when you're not using it.
- **Skip the Elastic IP:** AWS charges for one while the instance is stopped.
- **Watch EBS:** total storage, including snapshots, must stay at or under 30 GB.

## 17. Before real users or real data

- Get a domain and add HTTPS with
  `sudo apt install -y certbot python3-certbot-nginx && sudo certbot --nginx -d your.domain`.
- Then set `FINSURE_COOKIE_SECURE=true` and `FINSURE_FRONTEND_BASE_URL=https://your.domain`, and
  restart.
- Change the database and admin passwords from the example values.
- Schedule backups with `deploy/linux/backup.sh` (see `deploy/linux/INSTALL.md`, section 8).

---

## 18. Move the UAT database to Prisma Postgres (free tier)

**For development and UAT only.** The free tier gives you 200,000 queries a month. When they run out,
the database stops answering until the next month, or until you use the console's one-time 24-hour
lift. Don't use it for production.

### 18.1 Create the database (browser)

1. Sign up at **https://console.prisma.io** and create a workspace on the **Free** plan.
2. **New project** → **Prisma Postgres**. Name it, for example, `finsure-uat`.
3. **Region: US East (N. Virginia), `us-east-1`.** This is the same region as the EC2 server. You
   can't change it later.
4. Open the database → **Connect** → choose the **direct connection** (TCP), not the pooled one or
   Accelerate. Copy the string. It looks like this:

   ```
   postgres://a1b2c3d4:Xy9pQr7sTu@db.prisma.io:5432/postgres?sslmode=require
   ```

   The parts are `USER` = `a1b2c3d4`, `PASSWORD` = `Xy9pQr7sTu`, `DATABASE` = `postgres`
   (after the last `/`). Keep the string private.

### 18.2 Test the connection (EC2)

```bash
psql "postgres://a1b2c3d4:Xy9pQr7sTu@db.prisma.io:5432/postgres?sslmode=require" -c "select version();"
```

It should print a PostgreSQL version. If it times out, check that the EC2 security group allows
**outbound** traffic (the default allows all).

### 18.3 Copy the existing data (EC2), or skip to start empty

**To keep the current UAT data** (tenants, users, products, bills), copy it from the EC2 database:

```bash
sudo systemctl stop finsure
PGPASSWORD='PickAStrongDevPwd1' pg_dump -h localhost -U finsure -d finsure -Fc --no-owner --no-acl -f ~/finsure-uat.dump
pg_restore --no-owner --no-acl -d "postgres://a1b2c3d4:Xy9pQr7sTu@db.prisma.io:5432/postgres?sslmode=require" ~/finsure-uat.dump
psql "postgres://a1b2c3d4:Xy9pQr7sTu@db.prisma.io:5432/postgres?sslmode=require" -c "select name, status from tenants order by name;"
```

The last command should list your tenants. The restore makes a few thousand queries, which is a
one-time cost.

**To start empty:** skip this step. Flyway creates all the tables on the first start. Put the
`FINSURE_BOOTSTRAP_PLATFORM_ADMIN_EMAIL` / `_PASSWORD` lines back in the env file (section 7), so the
platform admin is created again.

### 18.4 Point the app at Prisma Postgres (EC2)

```bash
sudo nano /etc/finsure/finsure.env
```

Replace the four `FINSURE_DB_*` lines with the lines below, using your own user, password and database
name. The JDBC URL carries no user or password: they go on their own lines.

```properties
# Database: Prisma Postgres (direct connection)
FINSURE_DB_URL=jdbc:postgresql://db.prisma.io:5432/postgres?sslmode=require
FINSURE_DB_USERNAME=a1b2c3d4
FINSURE_DB_PASSWORD=Xy9pQr7sTu
FINSURE_DB_POOL_SIZE=5
SPRING_DATASOURCE_HIKARI_MINIMUM_IDLE=1
SPRING_DATASOURCE_HIKARI_KEEPALIVE_TIME=0

# Save queries on the free tier
# Email outbox checked every 5 minutes (default 10 seconds = ~260,000 queries a month)
FINSURE_MAIL_POLL_MS=300000
# Expired login sessions removed hourly (default every 5 minutes)
SPRING_SESSION_JDBC_CLEANUP_CRON=0 0 * * * *
```

Emails such as invitations and password links can now take up to 5 minutes to go out.

### 18.5 Start and check (EC2)

```bash
sudo systemctl start finsure
sudo journalctl -u finsure -f
```

Look for `Successfully validated 16 migrations` (or `Schema "public" is up to date`) and
`Started FinsureApplication`, then press **Ctrl+C**.

```bash
curl localhost:8080/actuator/health      # {"status":"UP",...}
```

Log in from the browser and open a few screens.

### 18.6 Free up the local database (EC2, optional)

Once UAT works on Prisma Postgres, stop the local PostgreSQL to save memory on the 1 GB instance.
Keep its data in case you need to go back.

```bash
sudo systemctl disable --now postgresql
```

**To go back:** run `sudo systemctl enable --now postgresql`, put the section 7 `FINSURE_DB_*` lines
back, and run `sudo systemctl restart finsure`.

### 18.7 Watch the query count

- Check **Usage** in the Prisma console daily during the first week. Background jobs alone use about
  10,000 queries a month, which leaves about 6,000 a day for testing.
- These use the most queries: Excel product import, large reports and exports, and the e2e test suite.
- If the count climbs fast, stop the app (`sudo systemctl stop finsure`) before it runs out, and find
  the cause.
- **Redeploying** (section 12) doesn't change any of this. The settings live in the env file.
- **Backups:** `pg_dump` from section 18.3 also works as a backup. Run it with the Prisma connection
  string in place of `-h localhost ...`.
