# Complete Codebase Guide — Instagram Appium Automation PoC

This document explains the **entire codebase** file by file: architecture, execution flow, responsibilities, and key code blocks.

---

## 1. High-Level Architecture & Flow

```text
Postman / Apidog
      │
      ▼
DemoController (/api/demo/*)
  ├── POST /seed   ──► TargetSeedService ──► Neon PostgreSQL (demo_targets: PENDING)
  ├── POST /start  ──► InstagramBotService (Java 25 Virtual Thread)
  │                         ├── AppiumDriverManager ──► ADB + Appium 2 (127.0.0.1:4723)
  │                         │                                 │
  │                         │                                 ▼
  │                         └── HumanGestureHelper ──► Android Phone (Instagram App)
  ├── GET  /status ──► DemoDeviceRepository + DemoTargetRepository
  └── POST /stop   ──► AtomicBoolean running = false (graceful halt)
```

---

## 2. Project Files Map

| Layer | File | Purpose |
|---|---|---|
| Build | `pom.xml` | Spring Boot 4.2.1, Java 25, JPA, PostgreSQL, Lombok, `io.appium:java-client:10.0.0` |
| Config | `src/main/resources/application.yml` | Virtual threads, Neon PostgreSQL + HikariCP, `demo.appium.*`, clean error config |
| Bootstrap | `DemoApplication.java` | Entry point + `@EnableConfigurationProperties(AppiumProperties.class)` |
| Config Props | `config/AppiumProperties.java` | Binds `demo.appium` (`serverUrl`, `udid`, `systemPort`, `likesPerUser`) |
| Entities | `entity/DemoDevice.java`, `entity/DemoTarget.java` | JPA entities for `demo_devices` and `demo_targets` |
| Enums | `entity/DeviceStatus.java`, `entity/TargetStatus.java` | Allowed state machine values for devices and targets |
| Repositories | `repository/DemoDeviceRepository.java`, `repository/DemoTargetRepository.java` | Spring Data JPA queries (`findByUdid`, `findByStatusOrderByIdAsc`, grouped counts) |
| Appium Driver | `appium/AppiumDriverManager.java` | ADB auto-detection + `UiAutomator2Options` + `AndroidDriver` lifecycle |
| Gestures | `appium/HumanGestureHelper.java` | W3C Actions (`PointerInput` + `Sequence`) for human-like taps, scrolls, delays |
| Seeding | `service/TargetSeedService.java` | Reads `targets.json` or API JSON array and upserts `PENDING` rows |
| Bot Engine | `service/InstagramBotService.java` | Virtual-thread loop: Search -> Accounts -> Follow -> Like -> Save per user |
| REST API | `controller/DemoController.java` | `/api/demo/seed`, `/start`, `/stop`, `/status` |
| Error Handler | `controller/GlobalExceptionHandler.java` | Clean JSON errors for 404/400/500 without stacktraces |
| Sample Data | `src/main/resources/targets.json` | Default Instagram usernames list |

---

## 3. Configuration & Bootstrap

### `pom.xml`
- Parent: `org.springframework.boot:spring-boot-starter-parent:4.2.1`
- Java: `25`
- Key dependencies:
  - `spring-boot-starter-webmvc` (Spring MVC + Tomcat + Jackson 3)
  - `spring-boot-starter-data-jpa` + `postgresql` (Hibernate + Neon PostgreSQL)
  - `lombok` (reduces boilerplate getters/setters/builders/logging)
  - `io.appium:java-client:10.0.0` (Appium 2 / Selenium 4 W3C Actions)

### `src/main/resources/application.yml`
```yaml
server:
  error:
    include-stacktrace: never

spring:
  application:
    name: demo
  threads:
    virtual:
      enabled: true
  datasource:
    url: jdbc:postgresql://ep-holy-forest-bi7trt4k-pooler.c-5.ap-southeast-1.aws.neon.tech/neondb?sslmode=require&channel_binding=require
    username: neondb_owner
    password: ...
    hikari:
      maximum-pool-size: 5
      connection-timeout: 20000
  jpa:
    hibernate:
      ddl-auto: update
    show-sql: true
    open-in-view: false

demo:
  appium:
    server-url: http://127.0.0.1:4723
    udid: ""
    system-port: 8200
    likes-per-user: 5
```
- `maximum-pool-size: 5`: Keeps connections friendly for Neon serverless pooling.
- `udid: ""`: Blank means auto-detect the first connected USB phone via `adb devices`.

### `config/AppiumProperties.java`
```java
@Data
@ConfigurationProperties(prefix = "demo.appium")
public class AppiumProperties {
    private String serverUrl = "http://127.0.0.1:4723";
    private String udid = "";
    private int systemPort = 8200;
    private int likesPerUser = 5;
}
```
Maps `demo.appium.*` from `application.yml` into a type-safe Spring bean.

---

## 4. Database Layer (`entity/` & `repository/`)

### `entity/DeviceStatus.java` & `entity/TargetStatus.java`
- `DeviceStatus`: `IDLE`, `RUNNING`, `STOPPED`, `ERROR`
- `TargetStatus`: `PENDING`, `IN_PROGRESS`, `FOLLOW_SUCCESSFULLY`, `ALREADY_FOLLOWED`, `NOT_FOUND`, `FAILED`

### `entity/DemoDevice.java` (`demo_devices`)
Tracks the connected Android phone:
- `id` (PK), `udid` (unique), `deviceName` (from `adb shell getprop ro.product.model`), `status`, `lastError`, `updatedAt` (auto-updated via `@PrePersist` / `@PreUpdate`).

### `entity/DemoTarget.java` (`demo_targets`)
Tracks each Instagram username to process:
- `id` (PK), `targetUsername` (unique), `status` (default `PENDING`), `likesDone` (default `0`), `errorMessage`, `updatedAt`.

### `repository/DemoDeviceRepository.java` & `repository/DemoTargetRepository.java`
- `DemoDeviceRepository`: `findByUdid(String udid)`
- `repository/DemoTargetRepository`:
  - `findByTargetUsername(String targetUsername)` — used by `TargetSeedService` for upserts
  - `findByStatusOrderByIdAsc(TargetStatus status)` — fetches `PENDING` targets in FIFO (`id` ascending) order
  - `findNextPendingForUpdate()` — native PostgreSQL query (`SELECT ... WHERE status = 'PENDING' ORDER BY id ASC LIMIT 1 FOR UPDATE SKIP LOCKED`) for safe multi-device atomic claiming
  - `findTop20ByOrderByUpdatedAtDesc()` — powers `/api/demo/status`
  - `countGroupedByStatus()` — JPQL `GROUP BY t.status` for status summary counts

---

## 5. Appium & Human Gesture Layer (`appium/`)

### `appium/AppiumDriverManager.java`
Manages a `ConcurrentHashMap<String, AndroidDriver>` so multiple USB phones can run in parallel:
- **`detectAllAdbDevices()`**: Uses comma-separated `demo.appium.udid` if configured, otherwise runs `adb devices` via `ProcessBuilder` and returns all online `device` UDIDs.
- **`detectDeviceModel(udid)`**: Runs `adb -s <udid> shell getprop ro.product.model` (e.g., `CPH2471`).
- **`getOrCreateDriver(udid, systemPort)`**: Reuses an alive session or creates a new `AndroidDriver` per `udid` with a dedicated `systemPort` (`8200`, `8201`, ...):
  ```java
  UiAutomator2Options options = new UiAutomator2Options()
          .setUdid(udid)
          .setAppPackage(INSTAGRAM_PACKAGE)
          .setAppActivity(INSTAGRAM_ACTIVITY)
          .setNoReset(true)
          .amend("appium:dontStopAppOnReset", true)
          .amend("appium:ignoreHiddenApiPolicyError", true)
          .setNewCommandTimeout(Duration.ofSeconds(120))
          .setSystemPort(systemPort);
  ```
  - `noReset=true` & `dontStopAppOnReset=true`: Keeps your Instagram login intact.
  - `ignoreHiddenApiPolicyError=true`: Prevents `WRITE_SECURE_SETTINGS` permission failures on Oppo/Realme/Xiaomi/Vivo phones.
- **`@PreDestroy quitAllDrivers()`**: Cleanly closes all active Appium sessions when Spring Boot shuts down.

### `appium/HumanGestureHelper.java`
Uses W3C Actions (`PointerInput(Kind.TOUCH, "finger")` + `Sequence`) instead of deprecated touch APIs:
- `tap(driver, element)`: Taps near the center with small random X/Y jitter.
- `safeLeftTapPoint(element, maxX)`: Calculates a left-side tap point (`x <= 110`) for Instagram's search bar.
- `tapPoint(driver, x, y)`: Taps exact coordinates with ±3px jitter.
- `scrollDown(driver)` / `scrollUp(driver)` / `pullToRefresh(driver)`: Randomized swipe duration and slight horizontal variance.
- `sleepRandom(minMs, maxMs)`: Human-like pause using `ThreadLocalRandom`.

---

## 6. Business Logic Layer (`service/`)

### `service/TargetSeedService.java`
- `seedFromResource()`: Reads `src/main/resources/targets.json` using Jackson 3 (`tools.jackson.databind.ObjectMapper`).
- `upsertTargets(List<String> usernames)`: Cleans `@`, finds existing `DemoTarget` or creates a new one, sets `status = PENDING`, `likesDone = 0`, `errorMessage = null`, and saves to Neon.
- `claimNextPendingTarget()`: Runs inside `@Transactional`, calls `findNextPendingForUpdate()` (`FOR UPDATE SKIP LOCKED`), marks the claimed target `IN_PROGRESS`, and commits immediately so parallel devices never pick the same username.

### `service/InstagramBotService.java`
The core multi-device automation engine:
- **Concurrency & Graceful Stop**:
  - `AtomicBoolean running` + `AtomicInteger activeWorkers` coordinate all device workers.
  - `start()` detects all online ADB devices and launches one **Java 25 Virtual Thread** per device (`systemPort = 8200 + index`).
  - `stop()` sets `running = false` and marks active devices `STOPPED`; each worker finishes its current step cleanly and exits.
- **Per-Target Workflow (`processSingleTarget`)**:
  1. Marks target `IN_PROGRESS` in Neon.
  2. `driver.activateApp("com.instagram.android")` brings Instagram to foreground.
  3. `openSearchAndQuery`: Uses `findSearchTabWithBackRecovery` (presses `navigate().back()` up to 4 times if needed to return to the bottom nav bar), taps Search, taps search input (`x <= 110`), types `targetUsername`, presses `ENTER`.
  4. `switchToAccountsTab`: Taps the `Accounts` filter chip/tab.
  5. `findExactUsernameMatch`: Matches `row_search_user_username` (case-insensitive exact match). If not found, marks `NOT_FOUND`.
  6. `handleFollow`: Checks `profile_header_follow_button`:
     - `"Following"` / `"Requested"` -> returns `ALREADY_FOLLOWED`.
     - `"Follow"` / `"Follow Back"` -> taps Follow, waits 1.5–3s, re-checks up to `MAX_RE_CHECK_FOLLOW_RETRIES = 4` times -> returns `FOLLOW_SUCCESSFULLY` or `FAILED`.
  7. `likeUserPosts`: Scrolls down, opens first grid post (`image_button`), likes up to `likes-per-user` unliked posts (`row_feed_button_like`, skipping if `content-desc` contains `"liked"`), stops early if no posts exist or 4 scrolls yield no new unliked posts, then navigates back.
  8. Saves final `status` and `likesDone` to Neon PostgreSQL after every single target.

---

## 7. Web / REST Layer (`controller/`)

### `controller/DemoController.java`
Exposes `/api/demo`:
- `POST /api/demo/seed`: Uses `HttpEntity<String>` so it works both with an empty body (`targets.json`) and with a JSON array body (`["user1", "user2"]`).
- `POST /api/demo/start`: Starts virtual-thread automation.
- `POST /api/demo/stop`: Signals graceful stop.
- `GET /api/demo/status`: Returns `running`, `devices`, `targetCounts`, and `recentTargets`.

### `controller/GlobalExceptionHandler.java`
`@RestControllerAdvice` that formats `404` (`NoResourceFoundException`), `400` (`IllegalArgumentException`), and `500` (`Exception`) into clean JSON:
```json
{
  "success": false,
  "timestamp": "...",
  "status": 404,
  "error": "Not Found",
  "message": "...",
  "path": "..."
}
```
