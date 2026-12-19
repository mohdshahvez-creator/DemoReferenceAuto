package com.automation.demo.appium;

import io.appium.java_client.android.AndroidDriver;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.Point;
import org.openqa.selenium.Rectangle;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.PointerInput;
import org.openqa.selenium.interactions.Sequence;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

@Component
public class HumanGestureHelper {

    public void tap(AndroidDriver driver, WebElement element) {
        Rectangle rect = element.getRect();
        int centerX = rect.getX() + rect.getWidth() / 2;
        int centerY = rect.getY() + rect.getHeight() / 2;
        int maxJitterX = Math.max(1, Math.min(6, rect.getWidth() / 6));
        int maxJitterY = Math.max(1, Math.min(6, rect.getHeight() / 6));

        int targetX = centerX + ThreadLocalRandom.current().nextInt(-maxJitterX, maxJitterX + 1);
        int targetY = centerY + ThreadLocalRandom.current().nextInt(-maxJitterY, maxJitterY + 1);
        performTap(driver, targetX, targetY);
    }

    public void tapPoint(AndroidDriver driver, int x, int y) {
        int jitterX = ThreadLocalRandom.current().nextInt(-3, 4);
        int jitterY = ThreadLocalRandom.current().nextInt(-3, 4);
        performTap(driver, Math.max(1, x + jitterX), Math.max(1, y + jitterY));
    }

    public void scrollDown(AndroidDriver driver) {
        Dimension size = driver.manage().window().getSize();
        int x = size.getWidth() / 2 + ThreadLocalRandom.current().nextInt(-25, 26);
        int startY = (int) (size.getHeight() * 0.72);
        int endY = (int) (size.getHeight() * 0.28);
        swipe(driver, x, startY, x, endY, ThreadLocalRandom.current().nextInt(380, 650));
    }

    public void scrollUp(AndroidDriver driver) {
        Dimension size = driver.manage().window().getSize();
        int x = size.getWidth() / 2 + ThreadLocalRandom.current().nextInt(-25, 26);
        int startY = (int) (size.getHeight() * 0.30);
        int endY = (int) (size.getHeight() * 0.72);
        swipe(driver, x, startY, x, endY, ThreadLocalRandom.current().nextInt(380, 650));
    }

    public void pullToRefresh(AndroidDriver driver) {
        Dimension size = driver.manage().window().getSize();
        int x = size.getWidth() / 2 + ThreadLocalRandom.current().nextInt(-20, 21);
        int startY = (int) (size.getHeight() * 0.25);
        int endY = (int) (size.getHeight() * 0.78);
        swipe(driver, x, startY, x, endY, ThreadLocalRandom.current().nextInt(550, 800));
    }

    public void sleepRandom(long minMs, long maxMs) {
        long delay = minMs >= maxMs ? minMs : ThreadLocalRandom.current().nextLong(minMs, maxMs + 1);
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public Point safeLeftTapPoint(WebElement element, int maxX) {
        Rectangle rect = element.getRect();
        int x = Math.min(rect.getX() + Math.min(40, Math.max(10, rect.getWidth() / 4)), maxX);
        int y = rect.getY() + rect.getHeight() / 2;
        return new Point(Math.max(5, x), Math.max(5, y));
    }

    private void performTap(AndroidDriver driver, int x, int y) {
        PointerInput finger = new PointerInput(PointerInput.Kind.TOUCH, "finger");
        Sequence tap = new Sequence(finger, 1);
        tap.addAction(finger.createPointerMove(Duration.ZERO, PointerInput.Origin.viewport(), x, y));
        tap.addAction(finger.createPointerDown(PointerInput.MouseButton.LEFT.asArg()));
        tap.addAction(finger.createPointerMove(
                Duration.ofMillis(ThreadLocalRandom.current().nextInt(45, 95)),
                PointerInput.Origin.viewport(),
                x, y));
        tap.addAction(finger.createPointerUp(PointerInput.MouseButton.LEFT.asArg()));
        driver.perform(List.of(tap));
    }

    private void swipe(AndroidDriver driver, int startX, int startY, int endX, int endY, int durationMs) {
        PointerInput finger = new PointerInput(PointerInput.Kind.TOUCH, "finger");
        Sequence swipe = new Sequence(finger, 1);
        swipe.addAction(finger.createPointerMove(Duration.ZERO, PointerInput.Origin.viewport(), startX, startY));
        swipe.addAction(finger.createPointerDown(PointerInput.MouseButton.LEFT.asArg()));
        swipe.addAction(finger.createPointerMove(Duration.ofMillis(durationMs), PointerInput.Origin.viewport(), endX, endY));
        swipe.addAction(finger.createPointerUp(PointerInput.MouseButton.LEFT.asArg()));
        driver.perform(List.of(swipe));
    }
}
