package com.automation.demo.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;

@Data
@ConfigurationProperties(prefix = "demo.security")
public class SecurityProperties {

    private String jwtSecret = "";
    private long jwtExpirationHours = 8;
    private int maxFailedLoginAttempts = 5;
    private long lockoutMinutes = 15;
    private String bootstrapAdminUsername = "";
    private String bootstrapAdminPassword = "";
    private String cookieName = "ACCESS_TOKEN";
    private boolean cookieSecure = false;
}
