# Local setup on Windows without Docker

> req: S1-T03 · PM decision 2026-12-03: this PC has no Docker → PostgreSQL and Redis are installed locally.
> PostgreSQL-only tests run against a local test database `sms_test` (see the backend README).

## 1. PostgreSQL 18 (already installed)

PostgreSQL 18 is installed in `C:\Program Files\PostgreSQL\18` and runs on port **5432**.
Create the project database and roles once (pick your own local passwords):

```bat
cd src\infra\local\windows
"C:\Program Files\PostgreSQL\18\bin\psql.exe" -U postgres -h localhost ^
    -v owner_pw=YOUR_OWNER_PASSWORD -v app_pw=YOUR_APP_PASSWORD -f init-db.sql
```

This creates database `sms`, role `sms_owner` (migrations) and role `sms_app` (the app).
The tables are created by Flyway the first time the backend starts.

## 2. Redis — Windows Redis service (PM decision 2026-12-03)

Local development uses the **Windows Redis service already on this PC** (`C:\Program Files\Redis`,
version **3.0.504**, port **6379**). Checked 2026-12-03: backend health shows `redis: UP (3.0.504)`.
Nothing to configure — `application-local.yml` points to `localhost:6379`.

| Works on 3.0.504 (enough for Part B) | Not available on 3.0.504 |
|---|---|
| Counters, expiry, `SET NX` locks, Lua scripts → login lockout, rate limits, cache, idempotency keys | **Streams** (Redis 5+) → job queue of Sprint 2 (ADR-007) · **ACL users** (Redis 6+) |

Servers in the data center run **Redis 8** (ADR-002). Code must therefore only use commands that exist
in both versions until the job-queue decision for Sprint 2 (RISK-021).

> ⚠️ **Security:** this service answers **without a password** and listens on **all network interfaces**
> (`0.0.0.0:6379`). Anyone on the network can read or change it. As administrator, edit
> `C:\Program Files\Redis\redis.windows-service.conf`: set `bind 127.0.0.1` and `requirepass <password>`,
> restart the "Redis" service, then put the password in `REDIS_PASSWORD` or the untracked
> `src/backend/config/application-local.yml` (`spring.data.redis.password`).

### Later: a current Redis without Docker (optional)

If Redis 5+ features are needed locally (Sprint 2 job queue), install Redis 8 in **WSL (Ubuntu)**
from your own Ubuntu terminal:

```bash
# inside WSL Ubuntu
sudo apt-get update && sudo apt-get install -y lsb-release curl gpg
curl -fsSL https://packages.redis.io/gpg | sudo gpg --dearmor -o /usr/share/keyrings/redis-archive-keyring.gpg
echo "deb [signed-by=/usr/share/keyrings/redis-archive-keyring.gpg] https://packages.redis.io/deb $(lsb_release -cs) main" \
    | sudo tee /etc/apt/sources.list.d/redis.list
sudo apt-get update && sudo apt-get install -y redis
# port 6379 is taken by the old Windows Redis, so use 6380:
sudo sed -i 's/^port 6379/port 6380/' /etc/redis/redis.conf
echo "requirepass YOUR_REDIS_PASSWORD" | sudo tee -a /etc/redis/redis.conf
sudo service redis-server restart
```

WSL forwards `localhost:6380` to Windows; then set `REDIS_PORT=6380`. (Alternative: Memurai Developer.)

## 3. Start the backend

Set these environment variables (e.g. in your IDE run configuration), then start with the `api,local` profiles:

| Variable | Value |
|---|---|
| `SPRING_PROFILES_ACTIVE` | `api,local` |
| `JAVA_HOME` | path to JDK 25 (`C:\Users\ksg-usr\tools\jdk-25`) |
| `DB_USER` / `DB_PASSWORD` | `sms_app` / your app password |
| `DB_OWNER_USER` / `DB_OWNER_PASSWORD` | `sms_owner` / your owner password |
| `REDIS_PORT` / `REDIS_PASSWORD` | `6379` (Windows Redis, default) / its password if you set one |

```bat
cd src\backend
mvnw.cmd spring-boot:run
```

- API: `http://localhost:8080` · health / metrics: `http://localhost:8081/actuator/health`

## What runs where

| Check | Where |
|---|---|
| Unit + H2 tests (`mvnw verify`) | This PC |
| PostgreSQL tests (partitions, audit protection, scope rules) | This PC, local test database `sms_test` (env vars `SMS_TEST_PG_*`) |
| App against real PostgreSQL | This PC (local PostgreSQL 18) |
