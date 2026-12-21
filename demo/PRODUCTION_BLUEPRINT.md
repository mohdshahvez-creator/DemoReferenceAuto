# Production Implementation & Operations Blueprint

This document is your complete, self-contained reference for taking the **Placement (`202-A1..E5`) → Device → IG Account → Scoped Target** automation platform into real production without needing external research.

---

## 1. Production Architecture Overview

```text
                HTTPS (TLS) + X-API-Key
                          │
                          ▼
            Reverse Proxy (Nginx / Caddy)
                          │
                          ▼
         Spring Boot 4.2.1 (Java 25 Virtual Threads)
          ├── Security: ApiKeyAuthFilter (X-API-Key)
          ├── Services: PlacementService, BatchUploadService, BotOrchestrator
          ├── DB Pool : HikariCP ──► Neon PostgreSQL (Pooler + reWriteBatchedInserts=true)
          └── Workers : 1 Virtual Thread per WORKING device
                          │
                          ▼
         Appium 2 Server (127.0.0.1:4723) + Free Port Pool (8200–8299)
                          │
                          ▼
         Powered USB 3.0 Hubs ──► Android Devices (25 per Class: 202-A1..E5)
```

---

## 2. Database & Migration Strategy (Neon PostgreSQL)

### 2.1 Switch Hibernate from `update` to `validate` + Flyway
In production, **never** rely on `spring.jpa.hibernate.ddl-auto: update`:
1. Add `org.flywaydb:flyway-core` and `org.flywaydb:flyway-database-postgresql`.
2. Set:
   ```yaml
   spring:
     jpa:
       hibernate:
         ddl-auto: validate
     flyway:
       enabled: true
       baseline-on-migrate: true
   ```
3. Put exact versioned SQL in `src/main/resources/db/migration/V1__init_schema.sql`:
   - `devices` (`udid` UNIQUE)
   - `placements` (`placement_name` UNIQUE, `UNIQUE(class_code, row_letter, slot_number)`, `device_id` UNIQUE FK `ON DELETE SET NULL`, `CHECK (row_letter IN ('A','B','C','D','E'))`, `CHECK (slot_number BETWEEN 1 AND 5)`)
   - `ig_accounts` (`username` UNIQUE, `placement_id` UNIQUE FK `ON DELETE SET NULL`, `health_status`, `daily_follow_limit`, `cooldown_until`)
   - `target_tasks` (`account_id` FK `ON DELETE RESTRICT`, `UNIQUE(account_id, target_username)`, `claimed_at`, `completed_at`, indexes `idx_target_tasks_claim`, `idx_target_tasks_daily_ist`, `idx_target_tasks_stale`)
   - `assignment_history` (`entity_type`, `entity_id`, `from_placement_id`, `to_placement_id`, `reason`, `changed_by`, `created_at`)

### 2.2 HikariCP & JDBC Tuning for Neon
```yaml
spring:
  datasource:
    url: ${DB_URL} # include ?sslmode=require&channel_binding=require&reWriteBatchedInserts=true
    username: ${DB_USERNAME}
    password: ${DB_PASSWORD}
    hikari:
      maximum-pool-size: 15
      minimum-idle: 3
      connection-timeout: 20000
      idle-timeout: 300000
      max-lifetime: 900000
      keepalive-time: 60000
```
- **Critical Rule:** Never hold a `@Transactional` DB connection across any Appium HTTP call (`findElement`, `tap`, `sleep`). Use short transactions only for:
  1. Claiming a task (`FOR UPDATE SKIP LOCKED` + setting `IN_PROGRESS` and `claimed_at`), and
  2. Persisting the final task state (`completed_at`, `likes_done`, `status`).

---

## 3. Security & Secrets Management

1. **Zero Hardcoded Secrets in Git:**
   - Remove plaintext DB passwords and API keys from `application.yml`.
   - Inject via environment variables or a secret manager:
     - `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`
     - `DEMO_API_KEY` (use a 32+ byte random secret, e.g. generated with `openssl rand -hex 32`)
2. **HTTPS Termination:**
   - Put Nginx or Caddy in front of Spring Boot (`8080` bound to `127.0.0.1` only: `server.address: 127.0.0.1`) so `X-API-Key` is never transmitted over plaintext HTTP on public networks.
3. **Disable Stacktraces & DevTools:**
   - Ensure `spring-boot-devtools` is excluded from production JAR (already `<optional>true</optional>` in `pom.xml`).
   - Keep `server.error.include-stacktrace: never`.

---

## 4. Hardware, USB & Appium 2 Production Setup

### 4.1 USB Topology (Scaling to 25 Devices / Class)
- **Powered USB 3.0 Hubs:** Never plug 10–25 phones into unpowered PC ports; use industrial/powered USB 3.0 hubs (external 12V/5A+ PSU) so phones do not brown-out or drop ADB during screen-on automation.
- **Keep USB Cables Short & Labeled:** Label each physical slot (`202-A1` .. `202-E5`) on the rack/cable matching its `placement_name`.

### 4.2 Android Device Prep (Per Phone)
1. Enable **Developer Options** → **USB Debugging**.
2. On Xiaomi/Redmi/OPPO/Realme/Vivo: enable **USB debugging (Security settings)** / **Disable Permission Monitoring**.
3. Set **Stay awake** (while charging) and disable auto-lock / battery optimization for `io.appium.uiautomator2.server` and `com.instagram.android`.
4. Pre-login the exact Instagram account matching `ig_accounts.username` for that placement.

### 4.3 Appium 2 Server Startup & Port Pool
Start Appium 2 with explicit timeouts and clean session handling:
```powershell
appium --address 127.0.0.1 --port 4723 --relaxed-security
```
- **Free `systemPort` Pool (`8200`–`8299`):**
  - Each active session leases an unused port from `systemPortPoolStart..systemPortPoolEnd` (verifying availability before binding and releasing on worker exit).
  - Never reuse the same `systemPort` across two concurrent devices.
- **Stale ADB Forwarding Cleanup (on host startup):**
  ```powershell
  adb forward --remove-all
  ```

---

## 5. Core Operational Rules & Reliability Guardrails

1. **Pre-Action Account Verification:**
   - Before any follow/like, verify the logged-in Instagram username on the device matches `ig_accounts.username`.
   - On mismatch or login screen: abort before acting, return any `IN_PROGRESS` task to `PENDING`, mark account `LOGGED_OUT`, and stop that device's worker.
2. **Account Health & Cooldowns:**
   - `SOFT_ACTION`: Stop worker immediately, set active mid-task item to `VERIFY_NEEDED`, leave remaining tasks `PENDING`, and set `cooldown_until = now + 24h` (configurable).
   - Manual reactivation (`POST /api/demo/accounts/{id}/reactivate`) is **only** permitted once `now >= cooldown_until`.
   - `LOGGED_OUT`, `REMOVED`, `TWO_FA_1ST_ATTEMPT`, `INCORRECT_PASSWORD_1ST_ATTEMPT`: Stop worker immediately and require operator intervention before reactivation.
3. **Daily Follow Limit (`Asia/Kolkata`):**
   - Count `target_tasks` where `account_id = :id AND status = 'FOLLOW_SUCCESSFULLY' AND completed_at >= startOfDayIST AND completed_at < endOfDayIST`.
   - Stop claiming once `count >= daily_follow_limit`.
4. **Stale `IN_PROGRESS` Recovery (`15 min` configurable):**
   - Tasks stuck in `IN_PROGRESS` beyond `stale-threshold-minutes` move to `VERIFY_NEEDED`.
   - Worker opens the profile to verify the live follow button **and** completes likes before marking `FOLLOW_SUCCESSFULLY`.
5. **Placement Move vs Replace/Unbind:**
   - Moving an `ig_account` to another placement preserves its `target_tasks`.
   - Replacing or unbinding without moving cancels (`CANCELLED`) the old account's `PENDING` and stale `IN_PROGRESS` tasks.
   - `bind`/`unbind` returns `409 Conflict` if an affected worker is currently running.

---

## 6. Observability, Logging & Monitoring

1. **Structured Logging (MDC):**
   - Attach `placement`, `udid`, `account`, and `taskId` to SLF4J `MDC` inside each Virtual Thread worker so every log line is traceable per slot.
2. **Spring Boot Actuator (Internal Only):**
   - Add `spring-boot-starter-actuator` and expose `health`, `metrics`, `prometheus` only on localhost/management port.
3. **Daily Operational SQL Checks:**
   ```sql
   -- 1. Account health overview
   SELECT health_status, COUNT(*) FROM ig_accounts GROUP BY health_status;

   -- 2. Today's IST follow progress per account
   SELECT a.username, COUNT(t.id) AS follows_today_ist, a.daily_follow_limit
   FROM ig_accounts a
   LEFT JOIN target_tasks t
     ON t.account_id = a.id
    AND t.status = 'FOLLOW_SUCCESSFULLY'
    AND t.completed_at >= (date_trunc('day', now() AT TIME ZONE 'Asia/Kolkata') AT TIME ZONE 'Asia/Kolkata')
   GROUP BY a.id, a.username, a.daily_follow_limit
   ORDER BY a.username;

   -- 3. Tasks needing verification
   SELECT a.username, t.target_username, t.status, t.claimed_at
   FROM target_tasks t
   JOIN ig_accounts a ON a.id = t.account_id
   WHERE t.status IN ('VERIFY_NEEDED', 'IN_PROGRESS')
   ORDER BY t.claimed_at ASC;
   ```

---

## 7. Multi-Host Scaling Path (Future — Beyond Single PC)

If you eventually outgrow one Windows host (e.g., > 25–40 USB phones):
- Run 1 Spring Boot Worker Agent per host PC (each with its own local Appium server and USB hubs) pointing to the **same** Neon PostgreSQL database.
- Because task claiming uses `FOR UPDATE SKIP LOCKED` scoped by `account_id` and `placements` binds physical devices to slots, multiple hosts can share the same database without adding Kafka or Redis until you need centralized cross-host command dispatch.

---

## 8. Go-Live Production Checklist

- [ ] `DEMO_API_KEY`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` set via environment variables (not in `application.yml`).
- [ ] `spring.jpa.hibernate.ddl-auto` set to `validate` with Flyway migrations applied.
- [ ] `reWriteBatchedInserts=true` enabled on JDBC URL.
- [ ] Reverse proxy (Nginx/Caddy) enforcing TLS in front of port `8080` (`server.address: 127.0.0.1`).
- [ ] Powered USB 3.0 hubs connected; all phones show `device` in `adb devices`.
- [ ] Appium 2 running (`127.0.0.1:4723`) and `systemPort` pool (`8200–8299`) clear.
- [ ] All `202-A1..E5` placements bound and verified via `GET /api/demo/placements/class/202`.
- [ ] `.\mvnw.cmd test` passing 100% before deployment.
