package com.automation.demo.appium;

import com.automation.demo.config.AppiumProperties;
import io.appium.java_client.android.AndroidDriver;
import io.appium.java_client.android.options.UiAutomator2Options;
import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

@Slf4j
@Component
@RequiredArgsConstructor
public class AppiumDriverManager {

    private static final String INSTAGRAM_PACKAGE = "com.instagram.android";
    private static final String INSTAGRAM_ACTIVITY = "com.instagram.mainactivity.InstagramMainActivity";

    private final AppiumProperties properties;
    private final Map<String, AndroidDriver> drivers = new ConcurrentHashMap<>();

    public synchronized AndroidDriver getOrCreateDriver(String udid, int systemPort) {
        AndroidDriver existing = drivers.get(udid);
        if (existing != null && isSessionAlive(existing)) {
            return existing;
        }
        quitDriver(udid);

        UiAutomator2Options options = new UiAutomator2Options()
                .setUdid(udid)
                .setAppPackage(INSTAGRAM_PACKAGE)
                .setAppActivity(INSTAGRAM_ACTIVITY)
                .setNoReset(true)
                .amend("appium:dontStopAppOnReset", true)
                .amend("appium:ignoreHiddenApiPolicyError", true)
                .amend("appium:uiautomator2ServerInstallTimeout", 60000)
                .amend("appium:adbExecTimeout", 60000)
                .setNewCommandTimeout(Duration.ofSeconds(120))
                .setSystemPort(systemPort);

        try {
            log.info("Creating AndroidDriver for udid={} (systemPort={}) at {}", udid, systemPort, properties.getServerUrl());
            AndroidDriver driver = new AndroidDriver(URI.create(properties.getServerUrl()).toURL(), options);
            driver.manage().timeouts().implicitlyWait(Duration.ofSeconds(3));
            drivers.put(udid, driver);
            return driver;
        } catch (Exception e) {
            throw new IllegalStateException("Failed to initialize Appium AndroidDriver for " + udid + ": " + e.getMessage(), e);
        }
    }

    public List<String> detectAllAdbDevices() {
        String configured = properties.getUdid();
        if (configured != null && !configured.isBlank()) {
            List<String> list = new ArrayList<>();
            for (String part : configured.split(",")) {
                if (!part.isBlank()) {
                    list.add(part.trim());
                }
            }
            if (!list.isEmpty()) {
                return list;
            }
        }

        List<String> found = scanOnlineAdbDevices();
        if (found.isEmpty()) {
            throw new IllegalStateException("No online USB Android device found via 'adb devices'. Set demo.appium.udid or connect a phone.");
        }
        log.info("Detected {} online ADB device(s): {}", found.size(), found);
        return found;
    }

    public List<String> scanOnlineAdbDevices() {
        List<String> found = new ArrayList<>();
        try {
            Process process = new ProcessBuilder("adb", "devices")
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.isEmpty() || trimmed.startsWith("List of devices")) {
                        continue;
                    }
                    String[] parts = trimmed.split("\\s+");
                    if (parts.length >= 2 && "device".equals(parts[1])) {
                        found.add(parts[0]);
                    }
                }
            }
            process.waitFor(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to run 'adb devices': " + e.getMessage(), e);
        }
        return found;
    }

    public String detectDeviceModel(String udid) {
        try {
            Process process = new ProcessBuilder("adb", "-s", udid, "shell", "getprop", "ro.product.model")
                    .redirectErrorStream(true)
                    .start();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line = reader.readLine();
                process.waitFor(5, TimeUnit.SECONDS);
                if (line != null && !line.isBlank()) {
                    return line.trim();
                }
            }
        } catch (Exception e) {
            log.debug("Could not detect device model for {}: {}", udid, e.getMessage());
        }
        return "Android-" + udid;
    }

    public synchronized void quitDriver(String udid) {
        AndroidDriver current = drivers.remove(udid);
        if (current != null) {
            try {
                current.quit();
            } catch (Exception e) {
                log.debug("Error quitting AndroidDriver for {}: {}", udid, e.getMessage());
            }
        }
    }

    @PreDestroy
    public synchronized void quitAllDrivers() {
        for (String udid : new ArrayList<>(drivers.keySet())) {
            quitDriver(udid);
        }
    }

    private boolean isSessionAlive(AndroidDriver current) {
        try {
            return current.getSessionId() != null && current.getCurrentPackage() != null;
        } catch (Exception e) {
            return false;
        }
    }
}
