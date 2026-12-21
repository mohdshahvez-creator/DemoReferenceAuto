package com.automation.demo.security;

import com.automation.demo.config.SecurityProperties;
import com.automation.demo.entity.AppUser;
import com.automation.demo.entity.UserRole;
import com.automation.demo.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
public class AdminBootstrapRunner implements ApplicationRunner {

    private final SecurityProperties securityProperties;
    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;

    @Override
    public void run(ApplicationArguments args) {
        String username = securityProperties.getBootstrapAdminUsername();
        String password = securityProperties.getBootstrapAdminPassword();
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            return;
        }
        String normalized = username.trim().toLowerCase();
        if (userRepository.findByUsernameIgnoreCase(normalized).isPresent()) {
            return;
        }
        AppUser admin = AppUser.builder()
                .username(normalized)
                .passwordHash(passwordEncoder.encode(password))
                .role(UserRole.ADMIN)
                .active(true)
                .build();
        userRepository.save(admin);
        log.info("Bootstrapped initial ADMIN user '{}'", normalized);
    }
}
