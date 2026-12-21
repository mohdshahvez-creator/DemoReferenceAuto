# Phase 1 Testing Guide (Schema, Validation, Auth & Migration Safety)

This guide covers how to thoroughly test and verify **Phase 1** of the revised Approach B architecture:
- Automated unit & WebMvc tests (`PlacementValidationTest`, `ApiKeyAuthFilterTest`)
- Live Neon PostgreSQL schema, foreign keys (`ON DELETE RESTRICT`), unique constraints, and indexes
- Legacy `demo_targets` preservation
- `X-API-Key` authentication across `/api/demo/**` endpoints

---

## 1. Run Automated Unit & WebMvc Tests

Open PowerShell in `d:\demo\demo` and run:

```powershell
cd d:\demo\demo
.\mvnw.cmd test "-Dtest=ApiKeyAuthFilterTest,PlacementValidationTest"
```

### Expected Output
- `PlacementValidationTest`: **3/3 passed**
  - `202-A1` (`rowLetter="A"`, `slotNumber=1`) passes Bean Validation
  - `rowLetter="F"` fails validation
  - `slotNumber=6` fails validation
- `ApiKeyAuthFilterTest`: **3/3 passed**
  - `GET /api/demo/status` without `X-API-Key` returns `401 Unauthorized`
  - `POST /api/demo/seed` with invalid `X-API-Key` returns `401 Unauthorized`
  - `GET /api/demo/status` with valid `X-API-Key` returns `200 OK`
- Total: **6/6 passed, 0 failures**.

---

## 2. Boot Spring Boot & Verify Schema Creation in Neon

Start the application (either from IntelliJ IDEA `DemoApplication` or PowerShell):

```powershell
cd d:\demo\demo
.\mvnw.cmd spring-boot:run
```

Watch the startup logs for:
1. `HikariPool-1 - Start completed.`
2. Hibernate `ddl-auto: update` creating the new tables without errors.
3. `Tomcat started on port 8080 (http)`
4. `Started DemoApplication in ... seconds`

---

## 3. Verify `X-API-Key` Authentication (PowerShell & Apidog)

Default configured key in `src/main/resources/application.yml`:
- Header name: `X-API-Key`
- Default value: `demo-local-secret-key` (or your `DEMO_API_KEY` environment variable)

### 3.1 Test Missing `X-API-Key` (Must Return `401`)
```powershell
try {
    Invoke-RestMethod -Method Get -Uri http://localhost:8080/api/demo/status
} catch {
    $_.Exception.Response.StatusCode.value__
    $reader = New-Object System.IO.StreamReader($_.Exception.Response.GetResponseStream())
    $reader.ReadToEnd()
}
```
Expected:
- HTTP Status: `401`
- Body:
  ```json
  {
    "success": false,
    "timestamp": "...",
    "status": 401,
    "error": "Unauthorized",
    "message": "Missing or invalid X-API-Key header",
    "path": "/api/demo/status"
  }
  ```

### 3.2 Test Wrong `X-API-Key` on Mutating Endpoint (Must Return `401`)
```powershell
try {
    Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/demo/seed -Headers @{ "X-API-Key" = "wrong-key" }
} catch {
    $_.Exception.Response.StatusCode.value__
}
```
Expected: `401`.

### 3.3 Test Valid `X-API-Key` (Must Return `200`)
```powershell
Invoke-RestMethod -Method Get -Uri http://localhost:8080/api/demo/status -Headers @{ "X-API-Key" = "demo-local-secret-key" } | ConvertTo-Json -Depth 5
```
Expected: `200 OK` with the JSON status payload.

### 3.4 Testing in Apidog / Postman
1. Open your collection in Apidog/Postman.
2. Add a header to all `/api/demo/*` requests (or at the Collection **Auth / Headers** level):
   - Key: `X-API-Key`
   - Value: `demo-local-secret-key`
3. Verify that removing/disabling the header returns `401 Unauthorized`, and enabling it returns `200 OK`.

---

## 4. Verify PostgreSQL Schema, Constraints & Indexes in Neon

Open the **Neon Console SQL Editor** and run these verification queries:

### 4.1 Verify All Tables Exist
```sql
SELECT table_name
FROM information_schema.tables
WHERE table_schema = 'public'
ORDER BY table_name;
```
Expected tables:
- `assignment_history`
- `demo_targets` *(legacy table, preserved untouched)*
- `devices`
- `ig_accounts`
- `placements`
- `target_tasks`

### 4.2 Verify Columns on Each New/Updated Table
```sql
SELECT table_name, column_name, data_type, is_nullable
FROM information_schema.columns
WHERE table_schema = 'public'
  AND table_name IN ('devices', 'placements', 'ig_accounts', 'target_tasks', 'assignment_history')
ORDER BY table_name, ordinal_position;
```

### 4.3 Verify Unique Constraints & Foreign Keys (Including `ON DELETE RESTRICT`)
```sql
SELECT tc.table_name,
       tc.constraint_name,
       tc.constraint_type,
       rc.delete_rule
FROM information_schema.table_constraints tc
LEFT JOIN information_schema.referential_constraints rc
  ON tc.constraint_name = rc.constraint_name
WHERE tc.table_schema = 'public'
  AND tc.table_name IN ('devices', 'placements', 'ig_accounts', 'target_tasks', 'assignment_history')
ORDER BY tc.table_name, tc.constraint_type, tc.constraint_name;
```
Verify:
- `placements`: `uq_placements_name`, `uq_placements_grid`, unique constraint on `device_id`, FK to `devices(id)` (`SET NULL`).
- `ig_accounts`: `uq_ig_accounts_username`, unique constraint on `placement_id`, FK to `placements(id)` (`SET NULL`).
- `target_tasks`: `uq_target_tasks_account_target`, FK `fk_target_tasks_account` to `ig_accounts(id)` with `delete_rule = RESTRICT`.

### 4.4 Verify Indexes
```sql
SELECT tablename, indexname, indexdef
FROM pg_indexes
WHERE schemaname = 'public'
  AND tablename IN ('devices', 'placements', 'ig_accounts', 'target_tasks', 'assignment_history')
ORDER BY tablename, indexname;
```
Verify:
- `idx_placements_class_code`
- `idx_ig_accounts_health`
- `idx_target_tasks_claim`
- `idx_target_tasks_daily_ist`
- `idx_target_tasks_stale`
- `idx_assignment_history_entity`

### 4.5 Verify Legacy `demo_targets` Preservation
```sql
SELECT status, COUNT(*)
FROM demo_targets
GROUP BY status;

SELECT COUNT(*) AS new_target_tasks_count
FROM target_tasks;
```
Expected:
- Existing `demo_targets` rows are untouched.
- `target_tasks` is empty (`0`) until Phase 3 CSV/JSON upload is used.

---

## 5. Optional SQL Constraint Sanity Checks (On a Scratch Row, Then Rollback)

Run inside a transaction with `ROLLBACK` so no test data stays in Neon:

```sql
BEGIN;

INSERT INTO devices (udid, device_name, status, created_at, updated_at)
VALUES ('test-udid-001', 'Oneplus12R', 'IDLE', now(), now());

INSERT INTO placements (placement_name, class_code, row_letter, slot_number, device_id, created_at, updated_at)
VALUES ('202-A1', '202', 'A', 1, currval('devices_id_seq'), now(), now());

INSERT INTO ig_accounts (username, placement_id, health_status, daily_follow_limit, created_at, updated_at)
VALUES ('mohd_shahvez', currval('placements_id_seq'), 'WORKING', 20, now(), now());

INSERT INTO target_tasks (account_id, target_username, status, likes_done, created_at, updated_at)
VALUES (currval('ig_accounts_id_seq'), 'natgeo', 'PENDING', 0, now(), now());

-- Verify ON DELETE RESTRICT blocks deleting an ig_account that has target_tasks:
-- (Uncomment the next line to confirm PostgreSQL throws a foreign key violation)
-- DELETE FROM ig_accounts WHERE username = 'mohd_shahvez';

ROLLBACK;
```

---

## 6. Troubleshooting

| Issue | Cause | Fix |
|---|---|---|
| `401 Unauthorized` in Apidog/Postman | Missing or outdated `X-API-Key` header | Add `X-API-Key: demo-local-secret-key` (or your `DEMO_API_KEY` env var) |
| `PlacementValidationTest` fails | Validation annotations missing or changed | Check `Placement.java` `@Pattern(regexp = "[A-E]")` and `@Min(1)` / `@Max(5)` |
| `fk_target_tasks_account` shows `NO ACTION` instead of `RESTRICT` if table pre-existed | Hibernate `ddl-auto: update` does not alter existing FK constraints | Phase 1 assumes `target_tasks` is newly created; if an older `target_tasks` existed, drop/recreate its FK |
