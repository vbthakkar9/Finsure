# Deploy Finsure on AWS EC2 Ubuntu with Apache and Prisma Postgres (Dev / UAT)

**How it's set up:** one Ubuntu EC2 instance runs the Spring Boot JAR (port 8080, not reachable from
the internet) and **Apache** (port 80). Apache serves the React build and forwards `/api` to the JAR.
The database is **Prisma Postgres** (free tier), so no PostgreSQL server runs on the instance. The
code is cloned from GitHub and built on the instance. HTTP only, no domain: for testing, not for real
users.

**Where the settings live:**

- **`backend/src/main/resources/application-uat.properties`** (in git): every non-secret setting
  (Prisma address, pool size, cookies, log and file paths, fewer background queries).
- **`/etc/finsure/finsure.properties`** (on the server only, **never in git**): passwords and
  server-specific values. The GitHub repository is public, so secrets must never be committed.
- **`deploy/linux/finsure-uat.service`** (in git): starts the app with the `prod,uat` profiles.
  There is no `.env` file.

> **Which window am I in?** Check the prompt before you run a command.
> - `D:\>` is the Windows **Command Prompt** on your PC.
> - `ubuntu@ip-...$` is the **EC2 server** over SSH.
>
> Paste **one line at a time** unless a block says otherwise.

> **About placeholders:** `PUBLIC_IP`, `your-name@gmail.com`, `paste-the-long-user-here` and so on are
> examples. Replace the **whole** value, and don't leave any `<...>` text behind.

---

## 1. Launch the EC2 instance

In the AWS Console, go to **EC2 → Launch instance**:

- **Name:** `finsure-dev`
- **AMI:** **Ubuntu Server** (24.04 LTS or newer), 64-bit (x86)
- **Instance type:** `t3.small` (2 GB) if your plan offers it, otherwise `t3.micro` / `t2.micro` (1 GB)
- **Key pair:** reuse `finsure-dev1` (`D:\keys\finsure-dev1.pem`)
- **Storage:** **20 GB** gp3. The default 8 GB is too small for the build plus swap.
- **Security group:** **SSH (22)** from **My IP**, **HTTP (80)** from **Anywhere**.
  Don't open 8080.

After launch, copy the **Public IPv4 address**. It's written as `PUBLIC_IP` below.

**Disk already 8 GB?** EC2 → instance → **Storage** → Volume ID → **Actions → Modify volume** →
20 GiB → Modify. Then on the server, after turning off any swap file (`sudo swapoff /swapfile`,
`sudo rm -f /swapfile`):

```bash
lsblk
sudo growpart /dev/xvda 1
sudo resize2fs /dev/xvda1
df -h /
```

Use the disk name `lsblk` shows for `/` (for example `nvme0n1` and `nvme0n1p1` instead of `xvda`).

## 2. Connect (PC)

If you haven't fixed the key's permissions before (PowerShell, once):

```powershell
cd D:\keys
icacls .\finsure-dev1.pem /inheritance:r
icacls .\finsure-dev1.pem /grant:r "$($env:USERNAME):(R)"
```

Connect (Command Prompt or PowerShell):

```
ssh -i D:\keys\finsure-dev1.pem ubuntu@PUBLIC_IP
```

## 3. Prepare the server (EC2)

### 3.1 Packages

`openjdk-21-jdk-headless` is Java without desktop graphics (the server has no screen); the JDK is
needed because the build runs on the server. `postgresql-client` gives `psql`, `pg_dump` and
`pg_restore` for Prisma Postgres; no database server is installed.

```bash
sudo apt update && sudo apt upgrade -y
sudo apt install -y git openjdk-21-jdk-headless postgresql-client apache2
java -version
```

`java -version` should show 21.x.

### 3.2 Node.js (to build the frontend)

Check what Ubuntu offers:

```bash
apt-cache policy nodejs
```

If **Candidate** is 20.x or higher, install it from Ubuntu:

```bash
sudo apt install -y nodejs npm
```

Otherwise use NodeSource:

```bash
curl -fsSL https://deb.nodesource.com/setup_22.x | sudo -E bash -
sudo apt install -y nodejs
```

`node -v` should show v20 or higher.

### 3.3 Swap

Use `4G` on a 1 GB instance and `2G` on `t3.small`.

```bash
sudo fallocate -l 4G /swapfile
sudo chmod 600 /swapfile
sudo mkswap /swapfile
sudo swapon /swapfile
echo '/swapfile none swap sw 0 0' | sudo tee -a /etc/fstab
free -h
grep -c swapfile /etc/fstab
```

`free -h` should show the swap size, and `grep -c` should print `1`.

---

## 4. Get the code and build (EC2)

```bash
cd ~
git clone https://github.com/vbthakkar9/Finsure.git
cd ~/Finsure && git log --oneline -3
```

Backend:

```bash
cd ~/Finsure/backend
chmod +x gradlew
./gradlew clean bootJar --no-daemon -Dorg.gradle.jvmargs=-Xmx768m
ls -lh build/libs/finsure.jar
```

Frontend:

```bash
cd ~/Finsure/frontend
npm ci
NODE_OPTIONS=--max-old-space-size=1024 npm run build
ls dist
```

- `bootJar` skips the tests.
- The first build downloads dependencies and can take 5–10 minutes. It ends with `BUILD SUCCESSFUL`.
- `ls dist` should show `index.html` and `assets`.

## 5. Create the user and folders (EC2)

```bash
sudo useradd --system --home /opt/finsure --shell /usr/sbin/nologin finsure
sudo mkdir -p /opt/finsure/logs /opt/finsure/data/files /etc/finsure /var/www/finsure
```

## 6. Copy the build into place (EC2)

```bash
sudo cp ~/Finsure/backend/build/libs/finsure.jar /opt/finsure/finsure.jar
sudo rm -rf /var/www/finsure/*
sudo cp -r ~/Finsure/frontend/dist/* /var/www/finsure/
sudo chown -R finsure:finsure /opt/finsure
```

## 7. Server-only settings: passwords (EC2)

All non-secret settings are already in the JAR (`application-uat.properties`). Only the values below
stay on the server. The app **won't start** without this file.

```bash
sudo nano /etc/finsure/finsure.properties
```

Paste this and replace the example values:

```properties
# Finsure UAT server: secrets and server-specific values. NEVER commit this file.

# Prisma Postgres. From the connection string postgres://USER:PASSWORD@db.prisma.io:5432/postgres
#   USER     = the long text between postgres:// and :
#   PASSWORD = the text between : and @
spring.datasource.username=paste-the-long-user-here
spring.datasource.password=paste-the-new-password-here

# Gmail: the address and a 16-letter app password (no spaces)
spring.mail.username=your-name@gmail.com
spring.mail.password=abcdefghijklmnop
finsure.mail.from=your-name@gmail.com

# This server's address, used in links inside emails
finsure.frontend.base-url=http://PUBLIC_IP
```

Save: **Ctrl+O**, **Enter**, **Ctrl+X**.

Rules: `name=value` on one line, no quotes, no spaces around `=`.

- The Prisma database already holds your data (tenants, users), so no platform-admin lines are
  needed. If you ever start with an **empty** database, add these two lines for the first start
  and remove them after the first login:

  ```properties
  finsure.bootstrap.platform-admin-email=admin@example.com
  finsure.bootstrap.platform-admin-password=Admin@12345
  ```

- Any setting from `application-uat.properties` can be overridden here too. The server file wins.

Lock the file down (only root and the `finsure` service can read it) and check for leftover
example text:

```bash
sudo chown root:finsure /etc/finsure/finsure.properties
sudo chmod 640 /etc/finsure/finsure.properties
sudo grep -n -E "<|paste-the|PUBLIC_IP|your-name|abcdefghijklmnop" /etc/finsure/finsure.properties
```

The last command should print **nothing**. If it prints a line, fix that line.

## 8. Start the backend (EC2)

```bash
sudo cp ~/Finsure/deploy/linux/finsure-uat.service /etc/systemd/system/finsure.service
sudo systemctl daemon-reload
sudo systemctl enable --now finsure
sudo journalctl -u finsure -f
```

Wait for `Successfully validated 16 migrations` (or `Schema "public" is up to date`) and
`Started FinsureApplication`, then press **Ctrl+C**. The app keeps running.

```bash
curl localhost:8080/actuator/health
```

It should print `{"status":"UP",...}`. If it doesn't, see section 12 before you continue.

## 9. Configure Apache (EC2)

### 9.1 Turn on the modules

```bash
sudo a2enmod proxy proxy_http headers
```

### 9.2 Create the site

```bash
sudo nano /etc/apache2/sites-available/finsure.conf
```

Paste this **whole block**:

```apache
<VirtualHost *:80>
    ServerName localhost
    DocumentRoot /var/www/finsure

    <Directory /var/www/finsure>
        Options -Indexes
        AllowOverride None
        Require all granted
        # Single-page app: screen addresses like /pos or /suppliers load index.html
        FallbackResource /index.html
    </Directory>

    # Backend: /api and the health check go to Spring Boot on port 8080
    ProxyPreserveHost On
    ProxyTimeout 120
    RequestHeader set X-Forwarded-Proto "http"
    ProxyPass        /api/ http://127.0.0.1:8080/api/
    ProxyPassReverse /api/ http://127.0.0.1:8080/api/
    ProxyPass        /actuator/health http://127.0.0.1:8080/actuator/health

    # Built JS/CSS have hashed names: cache them; never cache index.html
    <LocationMatch "^/assets/">
        Header set Cache-Control "public, max-age=31536000, immutable"
    </LocationMatch>
    <Files "index.html">
        Header set Cache-Control "no-cache"
    </Files>

    Header always set X-Content-Type-Options "nosniff"
    Header always set X-Frame-Options "DENY"
    Header always set Referrer-Policy "strict-origin-when-cross-origin"

    ErrorLog ${APACHE_LOG_DIR}/finsure-error.log
    CustomLog ${APACHE_LOG_DIR}/finsure-access.log combined
</VirtualHost>
```

Save: **Ctrl+O**, **Enter**, **Ctrl+X**.

### 9.3 Switch from the default site to Finsure

```bash
sudo a2dissite 000-default
sudo a2ensite finsure
sudo apache2ctl configtest
```

`configtest` should end with `Syntax OK`. A warning about `ServerName` is harmless.

```bash
sudo systemctl restart apache2
sudo systemctl enable apache2
```

### 9.4 Check on the server

```bash
curl -I http://localhost/
curl http://localhost/actuator/health
curl -I http://localhost/pos
```

- The first should show `HTTP/1.1 200 OK`.
- The second should print `{"status":"UP",...}`.
- The third should also show `200 OK` (the single-page app fallback).

## 10. Open Finsure (PC)

In the browser go to **`http://PUBLIC_IP`**. Type `http://` yourself, or Chrome may try `https://`.
Log in with your existing users, and open the billing screen (POS) once to check it.

## 11. Redeploy after pushing code (EC2)

Create the script once:

```bash
cat > ~/redeploy.sh <<'EOF'
#!/usr/bin/env bash
set -euo pipefail
cd ~/Finsure
git pull

# Stop the app first: Gradle and the app don't fit in small instances together
sudo systemctl stop finsure

cd ~/Finsure/backend
./gradlew clean bootJar --no-daemon -Dorg.gradle.jvmargs=-Xmx768m

cd ~/Finsure/frontend
npm ci
NODE_OPTIONS=--max-old-space-size=1024 npm run build

sudo cp ~/Finsure/backend/build/libs/finsure.jar /opt/finsure/finsure.jar
sudo chown finsure:finsure /opt/finsure/finsure.jar
sudo rm -rf /var/www/finsure/*
sudo cp -r ~/Finsure/frontend/dist/* /var/www/finsure/

# Pick up changes to the service file, if any
sudo cp ~/Finsure/deploy/linux/finsure-uat.service /etc/systemd/system/finsure.service
sudo systemctl daemon-reload

sudo systemctl start finsure      # Flyway applies any new migrations
echo "Deployed $(git rev-parse --short HEAD)"
EOF
chmod +x ~/redeploy.sh
```

Each deploy after that: `git push` from your PC, then on EC2 run `~/redeploy.sh`. Apache doesn't
need a restart, and `/etc/finsure/finsure.properties` is never touched.

To change a **non-secret** setting, edit `application-uat.properties` on your PC, commit, push and
redeploy. To change a **password**, edit `/etc/finsure/finsure.properties` and run
`sudo systemctl restart finsure`.

## 12. Day-to-day and troubleshooting

**Useful commands (EC2):**

```bash
sudo systemctl status finsure             # press q to exit
sudo systemctl restart finsure
sudo journalctl -u finsure -n 100 --no-pager
tail -n 100 /opt/finsure/logs/finsure.log
sudo systemctl status apache2
sudo tail -n 50 /var/log/apache2/finsure-error.log
```

**After stopping and starting the instance** the public IP changes. Update the server file, restart
the app, and use the new IP for SSH and the browser:

```bash
sudo sed -i 's|^finsure.frontend.base-url=.*|finsure.frontend.base-url=http://NEW_PUBLIC_IP|' /etc/finsure/finsure.properties
sudo systemctl restart finsure
```

**Problems and fixes:**

- **App won't start: `Config data resource 'file [/etc/finsure/finsure.properties]' ... does not
  exist`:** the server file is missing or misnamed. Create it (section 7).
- **App won't start: `AccessDeniedException` on `/etc/finsure/finsure.properties`:** run the
  `chown root:finsure` and `chmod 640` commands from section 7.
- **Log: `password authentication failed`:** the Prisma user or password in the server file is wrong.
  Copy them again from the new connection string.
- **Log: `Connection refused` or timeout to `db.prisma.io`:** the security group's outbound rules
  were changed. The default allows all outbound.
- **Browser "site can't be reached":** the security group has no **HTTP (80)** inbound rule.
- **Apache's "It works!" page instead of Finsure:** the default site is still on. Run
  `sudo a2dissite 000-default`, then `sudo systemctl reload apache2`.
- **`503 Service Unavailable`:** Apache is fine but the backend isn't running or is still starting.
  Check `sudo journalctl -u finsure -n 100 --no-pager`.
- **`Invalid command 'ProxyPass'` or `'Header'`:** the modules are off. Run section 9.1 again.
- **Reloading `/pos` gives 404:** `FallbackResource` is missing from the site file.
- **Login works but you're sent back to the login page:** the cookie must not be secure over HTTP.
  `application-uat.properties` sets this; check the server file doesn't set
  `server.servlet.session.cookie.secure=true`.
- **Email `535 Username and Password not accepted`:** use a Gmail **app password** (16 letters,
  no spaces) in `spring.mail.password`.
- **Build killed / exit 137:** out of memory. Check swap with `free -h` and make sure the app is
  stopped while building.
- **`No space left on device`:** the disk is too small. Enlarge it to 20 GB (section 1).
- **Prisma free tier used up:** after weeks of use the log shows connection errors. Check *Usage* in
  the Prisma console.
