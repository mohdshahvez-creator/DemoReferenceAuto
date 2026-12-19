# API Reference — Instagram Appium Automation PoC

This document explains every API endpoint in the project: **what it does, why it is needed, what input/headers it expects, how it works internally, and what response it returns.**

---

## Quick Summary Table

| # | Method | Full URL | Purpose | Request Body |
|---|---|---|---|---|
| 0 | `GET` | `http://127.0.0.1:4723/status` | Check Appium 2 server health | None |
| 1 | `POST` | `http://localhost:8080/api/demo/seed` | Load targets from `targets.json` | None |
| 2 | `POST` | `http://localhost:8080/api/demo/seed` | Load custom targets via JSON | `["user1", "user2"]` |
| 3 | `POST` | `http://localhost:8080/api/demo/start` | Start bot on Virtual Thread | None |
| 4 | `GET` | `http://localhost:8080/api/demo/status` | Poll device & target progress | None |
| 5 | `POST` | `http://localhost:8080/api/demo/stop` | Gracefully stop running bot | None |

---

## 0. Appium Server Health Check

- **URL:** `http://127.0.0.1:4723/status` *(Appium server port `4723`, NOT Spring Boot port `8080`)*
- **Method:** `GET`
- **Headers / Body:** None

### Why it is needed
Before starting Spring Boot automation, this confirms the local **Appium 2** server is running and ready to accept Android UiAutomator2 sessions.

### Sample Response
```json
{
  "value": {
    "ready": true,
    "message": "The server is ready to accept new connection..."
  }
}
```

---

## 1. Seed Targets (From `targets.json`)

- **URL:** `http://localhost:8080/api/demo/seed`
- **Method:** `POST`
- **Headers:** None required
- **Body:** Empty / None

### Why it is needed
The bot only processes usernames stored in the `demo_targets` table with status `PENDING`. Calling `/seed` loads your default list from `src/main/resources/targets.json` into Neon PostgreSQL (or resets existing usernames back to `PENDING` with `likesDone = 0` so you can re-test them).

### How it works internally
1. `DemoController.seed` sees an empty request body and calls `TargetSeedService.seedFromResource()`.
2. Reads `src/main/resources/targets.json`.
3. Strips any leading `@`, inserts new rows or resets existing rows in `demo_targets` to `status = PENDING`, `likesDone = 0`, `errorMessage = null`.

### Sample Response
```json
{
  "seededCount": 4,
  "targets": [
    {
      "id": 1,
      "targetUsername": "instagram",
      "status": "PENDING",
      "likesDone": 0,
      "errorMessage": null,
      "updatedAt": "2026-12-19T10:33:42.563610Z"
    }
  ]
}
```

---

## 2. Seed Custom Targets (JSON Array Body)

- **URL:** `http://localhost:8080/api/demo/seed`
- **Method:** `POST`
- **Headers:** `Content-Type: application/json`
- **Body (raw JSON):**
  ```json
  [
    "instagram",
    "natgeo",
    "nasa",
    "google"
  ]
  ```

### Why it is needed
Lets you test any custom Instagram usernames on the fly from Postman/Apidog without editing `targets.json` or restarting Spring Boot.

### How it works internally
`DemoController.seed` parses the JSON array with `ObjectMapper` and calls `TargetSeedService.upsertTargets(usernames)`.

---

## 3. Start Automation Bot

- **URL:** `http://localhost:8080/api/demo/start`
- **Method:** `POST`
- **Headers / Body:** None

### Why it is needed
Triggers the Android Instagram automation loop in the background and returns an HTTP response immediately without blocking Postman/Apidog.

### How it works internally
1. `InstagramBotService.start()` atomically flips `running` from `false` -> `true` (`AtomicBoolean`).
   - If already running, it immediately returns an empty device list (`started: false`) so duplicate loops never collide.
2. Detects **all online USB Android devices** via `adb devices` (or comma-separated `demo.appium.udid`).
3. Launches one **Java 25 Virtual Thread** per connected device (`Thread.startVirtualThread(...)`) with a unique `systemPort` (`8200`, `8201`, ...).
4. Inside each device's Virtual Thread:
   - Updates `demo_devices` to `RUNNING`.
   - Initializes its own `AndroidDriver` (`UiAutomator2Options`) at `http://127.0.0.1:4723`.
   - Repeatedly claims the next `PENDING` target atomically via `TargetSeedService.claimNextPendingTarget()` (`FOR UPDATE SKIP LOCKED`), marking it `IN_PROGRESS` so two phones never pick the same username:
     1. Opens Instagram (`activateApp("com.instagram.android")`).
     2. Navigates to Search tab (with automatic `back` recovery if needed), types username, presses Enter.
     3. Switches to **Accounts** tab and finds the exact username match (marks `NOT_FOUND` if missing).
     4. Opens profile, checks `profile_header_follow_button` (`ALREADY_FOLLOWED` vs taps Follow + up to 4 confirmation checks).
     5. Opens grid post and likes up to `demo.appium.likes-per-user` (default `5`) unliked posts with randomized human delays.
     6. Saves final status (`FOLLOW_SUCCESSFULLY`, `ALREADY_FOLLOWED`, or `FAILED`) and `likesDone` to Neon PostgreSQL after every single user.
   - Marks `demo_devices` as `IDLE` when no `PENDING` targets remain (or `STOPPED` / `ERROR`).

### Sample Response
```json
{
  "running": true,
  "started": true,
  "devices": [
    "BQEE4DGYU8OFS8YP",
    "SECOND_DEVICE_UDID"
  ],
  "message": "Automation started on 2 device(s)"
}
```

---

## 4. Get Live Status

- **URL:** `http://localhost:8080/api/demo/status`
- **Method:** `GET`
- **Headers / Body:** None

### Why it is needed
Because `/start` runs asynchronously in the background, `/status` is your live dashboard endpoint to monitor:
- Whether the bot is currently running (`running: true/false`)
- Connected phone state (`IDLE`, `RUNNING`, `STOPPED`, `ERROR` + `lastError`)
- Summary counts of all targets by status
- The 20 most recently updated targets (`likesDone`, `status`, `errorMessage`)

### Sample Response
```json
{
  "running": false,
  "devices": [
    {
      "id": 1,
      "udid": "BQEE4DGYU8OFS8YP",
      "deviceName": "CPH2471",
      "status": "IDLE",
      "lastError": null,
      "updatedAt": "2026-12-19T10:53:23.511952Z"
    }
  ],
  "targetCounts": {
    "PENDING": 0,
    "IN_PROGRESS": 0,
    "FOLLOW_SUCCESSFULLY": 1,
    "ALREADY_FOLLOWED": 0,
    "NOT_FOUND": 0,
    "FAILED": 3
  },
  "recentTargets": [
    {
      "id": 1,
      "targetUsername": "instagram",
      "status": "FOLLOW_SUCCESSFULLY",
      "likesDone": 4,
      "errorMessage": null,
      "updatedAt": "2026-12-19T10:52:35.353917Z"
    }
  ]
}
```

---

## 5. Stop Automation Bot

- **URL:** `http://localhost:8080/api/demo/stop`
- **Method:** `POST`
- **Headers / Body:** None

### Why it is needed
Allows you to safely halt the automation without killing the Spring Boot server or corrupting the database mid-action.

### How it works internally
1. Sets `running = false`.
2. Updates `demo_devices.status = STOPPED`.
3. The Virtual Thread finishes its current step cleanly and exits the loop; remaining `PENDING` targets stay `PENDING` so you can resume later with `/start`.

### Sample Response
```json
{
  "running": false,
  "message": "Stop signal sent; bot will halt after the current step"
}
```

---

## Status Reference

### `DeviceStatus` (`demo_devices.status`)
- `IDLE`: Ready / finished all pending targets.
- `RUNNING`: Currently executing automation on the phone.
- `STOPPED`: Halted via `/api/demo/stop`.
- `ERROR`: Driver/ADB initialization or unexpected loop failure (see `lastError`).

### `TargetStatus` (`demo_targets.status`)
- `PENDING`: Queued and waiting to be processed.
- `IN_PROGRESS`: Currently being processed on the phone.
- `FOLLOW_SUCCESSFULLY`: Followed during this run and liked posts.
- `ALREADY_FOLLOWED`: Already `Following` or `Requested`; liked posts.
- `NOT_FOUND`: Exact username not found in Accounts search results.
- `FAILED`: UI element/action failed (see `errorMessage`).

---

## Standard Error Format (`GlobalExceptionHandler`)
If an invalid path or bad request is sent, Spring Boot returns a clean JSON error without stacktraces:
```json
{
  "success": false,
  "timestamp": "2026-12-19T11:03:52.636516200Z",
  "status": 404,
  "error": "Not Found",
  "message": "Endpoint not found. Use /api/demo/seed, /api/demo/start, /api/demo/stop, or /api/demo/status.",
  "path": "/invalid-path"
}
```
