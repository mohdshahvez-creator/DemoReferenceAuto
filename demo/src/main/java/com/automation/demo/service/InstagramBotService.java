package com.automation.demo.service;

import com.automation.demo.appium.AppiumDriverManager;
import com.automation.demo.appium.HumanGestureHelper;
import com.automation.demo.config.AppiumProperties;
import com.automation.demo.entity.DemoDevice;
import com.automation.demo.entity.DemoTarget;
import com.automation.demo.entity.DeviceStatus;
import com.automation.demo.entity.TargetStatus;
import com.automation.demo.repository.DemoDeviceRepository;
import com.automation.demo.repository.DemoTargetRepository;
import io.appium.java_client.AppiumBy;
import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.nativekey.AndroidKey;
import io.appium.java_client.android.nativekey.KeyEvent;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.openqa.selenium.By;
import org.openqa.selenium.Point;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Slf4j
@Service
@RequiredArgsConstructor
public class InstagramBotService {

    private static final String INSTAGRAM_PACKAGE = "com.instagram.android";
    private static final int MAX_RE_CHECK_FOLLOW_RETRIES = 4;

    private static final By SEARCH_TAB_BY = AppiumBy.accessibilityId("Search and explore");
    private static final By SEARCH_TAB_ALT_BY = By.id("com.instagram.android:id/search_tab");
    private static final By SEARCH_INPUT_BY = By.id("com.instagram.android:id/action_bar_search_edit_text");
    private static final By ACCOUNTS_CHIP_BY = By.xpath(
            "//*[@resource-id='com.instagram.android:id/igds_prism_chip_label' or @resource-id='com.instagram.android:id/tab_button_name_text'][@text='Accounts']");
    private static final By SEARCH_RESULT_USERNAME_BY = By.id("com.instagram.android:id/row_search_user_username");
    private static final By FOLLOW_BUTTON_BY = By.id("com.instagram.android:id/profile_header_follow_button");
    private static final By UNFOLLOW_CONFIRM_BY = By.xpath("//*[@text='Unfollow']");
    private static final By GRID_POST_BY = By.id("com.instagram.android:id/image_button");
    private static final By LIKE_BUTTON_BY = By.id("com.instagram.android:id/row_feed_button_like");

    private final AppiumDriverManager driverManager;
    private final HumanGestureHelper gestures;
    private final AppiumProperties properties;
    private final DemoDeviceRepository deviceRepository;
    private final DemoTargetRepository targetRepository;
    private final TargetSeedService targetSeedService;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicInteger activeWorkers = new AtomicInteger(0);
    private final Set<String> activeUdids = ConcurrentHashMap.newKeySet();

    public enum BotAction {
        FOLLOW_AND_LIKE,
        UNFOLLOW
    }

    public boolean isRunning() {
        return running.get() || activeWorkers.get() > 0;
    }

    public boolean isDeviceRunning(String udid) {
        return udid != null && activeUdids.contains(udid);
    }

    public List<String> start() {
        return startWithAction(BotAction.FOLLOW_AND_LIKE);
    }

    public List<String> startUnfollow() {
        return startWithAction(BotAction.UNFOLLOW);
    }

    private List<String> startWithAction(BotAction action) {
        if (!running.compareAndSet(false, true)) {
            return List.of();
        }
        List<String> udids;
        try {
            udids = driverManager.detectAllAdbDevices();
        } catch (Exception e) {
            running.set(false);
            throw e;
        }

        activeWorkers.set(udids.size());
        for (int i = 0; i < udids.size(); i++) {
            String udid = udids.get(i);
            int systemPort = properties.getSystemPort() + i;
            activeUdids.add(udid);
            Thread.startVirtualThread(() -> runDeviceLoop(udid, systemPort, action));
        }
        return udids;
    }

    public void stop() {
        running.set(false);
        for (String udid : activeUdids) {
            updateDeviceStatus(udid, DeviceStatus.STOPPED, null);
        }
    }

    private void runDeviceLoop(String udid, int systemPort, BotAction action) {
        try {
            updateDeviceStatus(udid, DeviceStatus.RUNNING, null);
            AndroidDriver driver = driverManager.getOrCreateDriver(udid, systemPort);
            log.info("Started {} worker on device {} (systemPort={})", action, udid, systemPort);

            while (running.get()) {
                Optional<DemoTarget> claimed = targetSeedService.claimNextPendingTarget();
                if (claimed.isEmpty()) {
                    log.info("No more PENDING targets for device {}", udid);
                    break;
                }
                processSingleTarget(udid, driver, claimed.get(), action);
            }

            if (running.get()) {
                updateDeviceStatus(udid, DeviceStatus.IDLE, null);
            } else {
                updateDeviceStatus(udid, DeviceStatus.STOPPED, null);
            }
        } catch (Exception e) {
            log.error("Worker on device {} aborted with error: {}", udid, e.getMessage(), e);
            updateDeviceStatus(udid, DeviceStatus.ERROR, truncate(e.getMessage(), 1000));
        } finally {
            activeUdids.remove(udid);
            if (activeWorkers.decrementAndGet() <= 0) {
                running.set(false);
            }
        }
    }

    private void processSingleTarget(String udid, AndroidDriver driver, DemoTarget target, BotAction action) {
        String username = target.getTargetUsername();
        log.info("[{}] Processing target @{} ({})", udid, username, action);

        try {
            // 1. Ensure Instagram is in foreground
            driver.activateApp(INSTAGRAM_PACKAGE);
            gestures.sleepRandom(600, 1000);

            if (!running.get()) {
                resetToPending(target);
                return;
            }

            // 2. Tap Search tab -> Search input -> type username -> Enter
            if (!openSearchAndQuery(driver, username)) {
                markFailed(target, "Could not open Instagram Search input");
                return;
            }

            // 3. Switch to Accounts tab
            switchToAccountsTab(driver);

            // 4. Find exact username match and open profile
            Optional<WebElement> match = findExactUsernameMatch(driver, username);
            if (match.isEmpty()) {
                target.setStatus(TargetStatus.NOT_FOUND);
                target.setLikesDone(0);
                targetRepository.save(target);
                log.info("[{}] Target @{} not found in Accounts search results", udid, username);
                return;
            }

            gestures.tap(driver, match.get());
            gestures.sleepRandom(1100, 1700);

            if (action == BotAction.UNFOLLOW) {
                TargetStatus unfollowOutcome = handleUnfollow(driver, udid, username);
                if (unfollowOutcome == TargetStatus.FAILED) {
                    markFailed(target, "Unfollow button state did not update to Follow after retries");
                    return;
                }
                target.setStatus(unfollowOutcome);
                target.setLikesDone(0);
                target.setErrorMessage(null);
                targetRepository.save(target);
                log.info("[{}] Finished unfollow @{}: status={}", udid, username, unfollowOutcome);
                return;
            }

            // 5. Check / perform Follow
            TargetStatus followOutcome = handleFollow(driver, udid, username);
            if (followOutcome == TargetStatus.FAILED) {
                markFailed(target, "Follow button state did not update to Following/Requested after retries");
                return;
            }

            // 6. Like up to likesPerUser posts
            int likesDone = likeUserPosts(driver, properties.getLikesPerUser());

            // 7. Persist final status & likesDone
            target.setStatus(followOutcome);
            target.setLikesDone(likesDone);
            target.setErrorMessage(null);
            targetRepository.save(target);
            log.info("[{}] Finished @{}: status={}, likesDone={}", udid, username, followOutcome, likesDone);
        } catch (Exception e) {
            log.warn("[{}] Failed processing @{}: {}", udid, username, e.getMessage(), e);
            markFailed(target, truncate(e.getMessage(), 1000));
        }
    }

    private boolean openSearchAndQuery(AndroidDriver driver, String username) {
        WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(10));
        WebElement searchTab = findSearchTabWithBackRecovery(driver, wait);
        gestures.tap(driver, searchTab);
        gestures.sleepRandom(500, 850);

        WebElement searchInput = wait.until(ExpectedConditions.presenceOfElementLocated(SEARCH_INPUT_BY));
        Point safePoint = gestures.safeLeftTapPoint(searchInput, 110);
        gestures.tapPoint(driver, safePoint.getX(), safePoint.getY());
        gestures.sleepRandom(350, 600);

        WebElement activeInput = wait.until(ExpectedConditions.presenceOfElementLocated(SEARCH_INPUT_BY));
        activeInput.clear();
        activeInput.sendKeys(username);
        gestures.sleepRandom(300, 550);
        driver.pressKey(new KeyEvent(AndroidKey.ENTER));
        gestures.sleepRandom(1100, 1700);
        return true;
    }

    private WebElement findSearchTabWithBackRecovery(AndroidDriver driver, WebDriverWait wait) {
        for (int attempt = 0; attempt < 4; attempt++) {
            List<WebElement> primary = driver.findElements(SEARCH_TAB_BY);
            if (!primary.isEmpty()) {
                return primary.getFirst();
            }
            List<WebElement> alt = driver.findElements(SEARCH_TAB_ALT_BY);
            if (!alt.isEmpty()) {
                return alt.getFirst();
            }
            driver.navigate().back();
            gestures.sleepRandom(600, 1000);
        }
        return wait.until(ExpectedConditions.presenceOfElementLocated(SEARCH_TAB_BY));
    }

    private void switchToAccountsTab(AndroidDriver driver) {
        List<WebElement> tabs = driver.findElements(ACCOUNTS_CHIP_BY);
        if (!tabs.isEmpty()) {
            gestures.tap(driver, tabs.getFirst());
            gestures.sleepRandom(900, 1400);
        }
    }

    private Optional<WebElement> findExactUsernameMatch(AndroidDriver driver, String username) {
        for (int attempt = 0; attempt < 2; attempt++) {
            List<WebElement> results = driver.findElements(SEARCH_RESULT_USERNAME_BY);
            for (WebElement el : results) {
                String text = el.getText();
                if (text != null && text.trim().equalsIgnoreCase(username)) {
                    return Optional.of(el);
                }
            }
            gestures.sleepRandom(500, 800);
        }
        return Optional.empty();
    }

    private TargetStatus handleFollow(AndroidDriver driver, String udid, String username) {
        WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(8));
        WebElement followBtn = wait.until(ExpectedConditions.presenceOfElementLocated(FOLLOW_BUTTON_BY));
        String btnText = safeText(followBtn);

        if ("Following".equalsIgnoreCase(btnText) || "Requested".equalsIgnoreCase(btnText)) {
            log.info("[{}] @{} is already {}", udid, username, btnText);
            return TargetStatus.ALREADY_FOLLOWED;
        }

        if ("Follow".equalsIgnoreCase(btnText) || "Follow Back".equalsIgnoreCase(btnText)) {
            gestures.tap(driver, followBtn);
            for (int retry = 1; retry <= MAX_RE_CHECK_FOLLOW_RETRIES; retry++) {
                gestures.sleepRandom(1000, 1800);
                List<WebElement> refreshed = driver.findElements(FOLLOW_BUTTON_BY);
                if (!refreshed.isEmpty()) {
                    String updated = safeText(refreshed.getFirst());
                    if ("Following".equalsIgnoreCase(updated) || "Requested".equalsIgnoreCase(updated)) {
                        log.info("[{}] @{} follow confirmed ({}) on check {}", udid, username, updated, retry);
                        return TargetStatus.FOLLOW_SUCCESSFULLY;
                    }
                }
            }
            return TargetStatus.FAILED;
        }

        log.warn("[{}] Unexpected follow button text '{}' for @{}", udid, btnText, username);
        return TargetStatus.FAILED;
    }

    private TargetStatus handleUnfollow(AndroidDriver driver, String udid, String username) {
        WebDriverWait wait = new WebDriverWait(driver, Duration.ofSeconds(8));
        WebElement followBtn = wait.until(ExpectedConditions.presenceOfElementLocated(FOLLOW_BUTTON_BY));
        String btnText = safeText(followBtn);

        if ("Follow".equalsIgnoreCase(btnText) || "Follow Back".equalsIgnoreCase(btnText)) {
            log.info("[{}] @{} is already not followed ({})", udid, username, btnText);
            return TargetStatus.NOT_FOLLOWING;
        }

        if ("Following".equalsIgnoreCase(btnText) || "Requested".equalsIgnoreCase(btnText)) {
            gestures.tap(driver, followBtn);
            gestures.sleepRandom(700, 1200);

            List<WebElement> confirmBtns = driver.findElements(UNFOLLOW_CONFIRM_BY);
            if (!confirmBtns.isEmpty()) {
                gestures.tap(driver, confirmBtns.getFirst());
            }

            for (int retry = 1; retry <= MAX_RE_CHECK_FOLLOW_RETRIES; retry++) {
                gestures.sleepRandom(900, 1600);
                List<WebElement> refreshed = driver.findElements(FOLLOW_BUTTON_BY);
                if (!refreshed.isEmpty()) {
                    String updated = safeText(refreshed.getFirst());
                    if ("Follow".equalsIgnoreCase(updated) || "Follow Back".equalsIgnoreCase(updated)) {
                        log.info("[{}] @{} unfollow confirmed ({}) on check {}", udid, username, updated, retry);
                        return TargetStatus.UNFOLLOW_SUCCESSFULLY;
                    }
                }
            }
            return TargetStatus.FAILED;
        }

        log.warn("[{}] Unexpected follow/unfollow button text '{}' for @{}", udid, btnText, username);
        return TargetStatus.FAILED;
    }

    private int likeUserPosts(AndroidDriver driver, int maxLikes) {
        if (maxLikes <= 0) {
            return 0;
        }
        gestures.scrollDown(driver);
        gestures.sleepRandom(500, 850);

        List<WebElement> gridPosts = driver.findElements(GRID_POST_BY);
        if (gridPosts.isEmpty()) {
            log.info("No grid posts found to like");
            return 0;
        }

        gestures.tap(driver, gridPosts.getFirst());
        gestures.sleepRandom(900, 1400);

        int likesDone = 0;
        int scrollsWithoutNewLike = 0;

        while (running.get() && likesDone < maxLikes && scrollsWithoutNewLike < 4) {
            List<WebElement> likeButtons = driver.findElements(LIKE_BUTTON_BY);
            boolean likedThisView = false;

            for (WebElement likeBtn : likeButtons) {
                if (likesDone >= maxLikes || !running.get()) {
                    break;
                }
                String contentDesc = likeBtn.getAttribute("content-desc");
                if (contentDesc != null && contentDesc.toLowerCase().contains("liked")) {
                    continue;
                }
                gestures.tap(driver, likeBtn);
                likesDone++;
                likedThisView = true;
                gestures.sleepRandom(1100, 2100);
            }

            if (likesDone >= maxLikes || !running.get()) {
                break;
            }

            scrollsWithoutNewLike = likedThisView ? 0 : scrollsWithoutNewLike + 1;
            gestures.scrollDown(driver);
            gestures.sleepRandom(700, 1200);
        }

        driver.navigate().back();
        gestures.sleepRandom(450, 750);
        return likesDone;
    }

    private synchronized void updateDeviceStatus(String udid, DeviceStatus status, String lastError) {
        DemoDevice device = deviceRepository.findByUdid(udid)
                .orElseGet(() -> DemoDevice.builder()
                        .udid(udid)
                        .deviceName(driverManager.detectDeviceModel(udid))
                        .build());
        if (device.getDeviceName() == null || device.getDeviceName().isBlank()) {
            device.setDeviceName(driverManager.detectDeviceModel(udid));
        }
        device.setStatus(status);
        device.setLastError(lastError);
        deviceRepository.save(device);
    }

    private void resetToPending(DemoTarget target) {
        target.setStatus(TargetStatus.PENDING);
        targetRepository.save(target);
    }

    private void markFailed(DemoTarget target, String message) {
        target.setStatus(TargetStatus.FAILED);
        target.setErrorMessage(message);
        targetRepository.save(target);
    }

    private String safeText(WebElement element) {
        String text = element.getText();
        return text == null ? "" : text.trim();
    }

    private String truncate(String s, int maxLen) {
        if (s == null) {
            return null;
        }
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }
}
