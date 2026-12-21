package com.automation.demo.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "demo.appium")
public class AppiumProperties {

    private String serverUrl = "http://127.0.0.1:4723";
    private String udid = "";
    private int systemPort = 8200;
    private int systemPortPoolStart = 8200;
    private int systemPortPoolEnd = 8299;
    private int likesPerUser = 5;
    private int softActionCooldownHours = 24;
    private int staleThresholdMinutes = 15;
}
