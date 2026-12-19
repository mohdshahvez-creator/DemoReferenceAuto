# Complete End-to-End Testing Guide (Zero to Live Phone Run)

This guide walks you through testing the **Spring Boot + Appium 2 + ADB + Neon PostgreSQL** Instagram automation PoC from scratch on Windows.

---

## 1. Prerequisites Check (One-Time Setup)

Verify that all required tools are installed and available in your Windows `PATH`:

### 1.1 Java 25 & Maven Wrapper
Open PowerShell and run:
```powershell
java -version
```
Expected: Java 25.

### 1.2 Android SDK Platform-Tools (`adb`)
```powershell
adb version
```
If `adb` is not found:
1. Install Android Studio or Android SDK Platform-Tools.
2. Add `%LOCALAPPDATA%\Android\Sdk\platform-tools` to your Windows `PATH`.
3. Set `ANDROID_HOME` environment variable to `%LOCALAPPDATA%\Android\Sdk`.

### 1.3 Node.js, Appium 2 & UiAutomator2 Driver
Check Node.js and Appium:
```powershell
node -v
appium -v
```
If Appium 2 or UiAutomator2 is not installed:
```powershell
npm install -g appium
appium driver install uiautomator2
```
Verify the driver is installed:
```powershell
appium driver list --installed
```
Expected: `uiautomator2` listed as installed.

---

## 2. Prepare the Android Phone (USB Connection)

1. **Enable Developer Options** on your Android phone:
   - `Settings` -> `About phone` -> tap **Build number** 7 times.
2. **Enable USB Debugging**:
   - `Settings` -> `Developer options` -> turn on **USB debugging**.
   - (On Xiaomi/Redmi/POCO/Oppo/Vivo: also enable **USB debugging (Security settings)** / **Disable Permission Monitoring** if present, otherwise Appium cannot inject taps/keys.)
3. **Connect the phone via USB cable** (use a data-capable cable, set USB mode to **File Transfer / MTP**).
4. **Accept the RSA Debugging Prompt** on the phone screen (`Allow USB debugging` -> check *Always allow from this computer* -> **Allow**).
5. **Verify ADB sees the phone**:
   ```powershell
   adb devices
   ```
   Expected output:
   ```text
   List of devices attached
   RFCW1234567     device
   ```
   - If it says `unauthorized`, unlock your phone and accept the USB debugging popup.
   - If it says `offline` or nothing appears, run `adb kill-server` then `adb start-server` and reconnect the cable.
6. **Verify Instagram is installed & logged in**:
   - Open Instagram manually on the phone and confirm you are already logged into your test account.
   - Keep the phone screen unlocked (set screen timeout to 10+ minutes or enable **Stay awake** in Developer options).

---

## 3. Start the Appium 2 Server (Terminal 1)

Open **Terminal 1** (PowerShell) and start Appium on the default port (`4723`):

```powershell
appium --address 127.0.0.1 --port 4723
```

Verify Appium is listening:
- Look for: `Appium REST http interface listener started on http://127.0.0.1:4723`
- Quick health check in another PowerShell window:
  ```powershell
  Invoke-RestMethod http://127.0.0.1:4723/status
  ```
  Expected: `value.ready = True`.

> Keep **Terminal 1** open while testing.

---

## 4. Configure Targets & App Settings (Optional Review)

1. **Review `src/main/resources/application.yml`**:
   - `demo.appium.server-url`: `http://127.0.0.1:4723`
   - `demo.appium.udid`: `""` (leave blank to auto-detect the first `adb devices` phone, or paste your exact UDID from `adb devices`)
   - `demo.appium.system-port`: `8200`
   - `demo.appium.likes-per-user`: `5`
2. **Edit `src/main/resources/targets.json`** with public test usernames you want to test:
   ```json
   [
     "instagram",
     "natgeo",
     "nasa",
     "google"
   ]
   ```

---

## 5. Start the Spring Boot Application (Terminal 2)

Open **Terminal 2** (PowerShell), go to `d:\demo\demo`, and start the server:

```powershell
cd d:\demo\demo
.\mvnw.cmd spring-boot:run
```

### What to Verify in Startup Logs:
1. HikariCP connects to Neon PostgreSQL (`neondb`).
2. Hibernate `ddl-auto: update` creates/updates the two tables:
   - `demo_devices`
   - `demo_targets`
3. Tomcat starts on port `8080`:
   `Started DemoApplication in ... seconds`

> Keep **Terminal 2** open to watch live automation logs.

---

## 6. Step-by-Step API Testing (Terminal 3)

Open **Terminal 3** (PowerShell) to trigger and observe the PoC endpoints.

### Step 6.1 — Check Initial Status
```powershell
Invoke-RestMethod -Method Get -Uri http://localhost:8080/api/demo/status | ConvertTo-Json -Depth 5
```
Expected:
- `"running": false`
- `"devices": []` (empty before first run)
- `"targetCounts"` showing `0` for all statuses

---

### Step 6.2 — Seed Targets from `targets.json`
```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/demo/seed | ConvertTo-Json -Depth 5
```
Expected:
- `"seededCount": 4`
- Each username saved in `demo_targets` with `"status": "PENDING"` and `"likesDone": 0`.

*(Alternative: Seed custom usernames directly via JSON body)*
```powershell
$body = '["natgeo", "nasa"]'
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/demo/seed -ContentType "application/json" -Body $body | ConvertTo-Json -Depth 5
```

---

### Step 6.3 — Start the Automation Bot
```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/demo/start | ConvertTo-Json -Depth 5
```
Expected immediate response (non-blocking, runs on a Java 25 Virtual Thread):
```json
{
  "started": true,
  "running": true,
  "message": "Automation started on virtual thread"
}
```
If you call `/start` again while it is already running:
- `"started": false`, `"message": "Automation is already running"`.

---

### Step 6.4 — Watch What Happens on Phone + Terminal Logs

Watch **Terminal 1 (Appium)**, **Terminal 2 (Spring Boot)**, and your **Phone Screen**:
1. Appium installs/connects UiAutomator2 server on port `8200` (first time may take 10–20 seconds).
2. `demo_devices` row is created/updated with `status = RUNNING` and your phone's model name.
3. For each `PENDING` target:
   - Target status updates to `IN_PROGRESS` in Neon.
   - Instagram opens in the foreground (`activateApp("com.instagram.android")`).
   - Bot taps **Search**, taps the search input (`x < 110` safe left tap), types the username, presses `ENTER`.
   - Switches to **Accounts** tab and finds the exact username match.
     - If not found -> marks `NOT_FOUND` and moves to next target.
   - Opens profile and checks `profile_header_follow_button`:
     - If `Following` / `Requested` -> marks `ALREADY_FOLLOWED`.
     - If `Follow` / `Follow Back` -> taps Follow, waits 1.5–3s, re-checks up to 4 times.
   - Scrolls down, opens the first grid post, likes up to `likes-per-user` (5) unliked posts with 2–4s human delays, then navigates back.
   - Saves final status (`FOLLOW_SUCCESSFULLY` / `ALREADY_FOLLOWED` / `FAILED`) and `likesDone` to Neon **immediately after each user**.

---

### Step 6.5 — Poll Live Status While Running
Run this anytime during execution:
```powershell
Invoke-RestMethod -Method Get -Uri http://localhost:8080/api/demo/status | ConvertTo-Json -Depth 5
```
You will see:
- `devices`: current device state (`RUNNING`, `IDLE`, `STOPPED`, or `ERROR` + `lastError`)
- `targetCounts`: live counts per `TargetStatus`
- `recentTargets`: last 20 updated targets with `likesDone` and `errorMessage`

---

### Step 6.6 — Test Graceful Stop (`/stop`)
While the bot is processing a target:
```powershell
Invoke-RestMethod -Method Post -Uri http://localhost:8080/api/demo/stop | ConvertTo-Json -Depth 5
```
Expected:
- Immediate response: `"Stop signal sent; bot will halt after the current step"`.
- The virtual thread finishes the current step/user cleanly, updates `demo_devices.status = STOPPED`, and exits without corrupting state.
- Any unprocessed targets remain `PENDING` so calling `/start` again resumes from where it left off.

---

## 7. Verify Data in Neon PostgreSQL

You can verify persisted rows directly in the **Neon Console SQL Editor** (or any Postgres client):

```sql
SELECT id, udid, device_name, status, last_error, updated_at
FROM demo_devices
ORDER BY updated_at DESC;

SELECT id, target_username, status, likes_done, error_message, updated_at
FROM demo_targets
ORDER BY id ASC;
```

---

## 8. Troubleshooting Common Issues

| Symptom | Likely Cause | Fix |
|---|---|---|
| `No online USB Android device found via 'adb devices'` | Phone not connected, USB debugging off, or RSA prompt not accepted | Run `adb devices`, unlock phone, accept prompt, or set `demo.appium.udid` in `application.yml` |
| `Failed to initialize Appium AndroidDriver` / Connection refused `127.0.0.1:4723` | Appium server not running | Start `appium --address 127.0.0.1 --port 4723` in Terminal 1 |
| `UiAutomator2` fails to click or `INJECT_EVENTS` permission error | Xiaomi/Oppo/Vivo security block | Enable **USB debugging (Security settings)** / **Disable Permission Monitoring** in Developer Options |
| `Could not open Instagram Search input` or `FAILED` on Follow/Like | Instagram app UI/resource-id differs in your installed version | Open Appium Inspector (`http://127.0.0.1:4723`), inspect the screen, and update the `By` constants in `InstagramBotService.java` |
| Neon DB connection timeout | Network/firewall blocking port `5432` or pooler | Verify internet access to `ep-holy-forest-bi7trt4k-pooler.c-5.ap-southeast-1.aws.neon.tech:5432` |
| `systemPort 8200` already in use | Stale UiAutomator2 process from a crashed run | Run `adb forward --remove-all` and restart Appium |
