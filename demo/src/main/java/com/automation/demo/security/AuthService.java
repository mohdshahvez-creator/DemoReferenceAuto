package com.automation.demo.security;

import com.automation.demo.config.SecurityProperties;
import com.automation.demo.entity.AppUser;
import com.automation.demo.entity.UserRole;
import com.automation.demo.repository.AppUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

@Service
@RequiredArgsConstructor
public class AuthService {

    private final AppUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final SecurityProperties securityProperties;

    public record LoginResult(String token, String tokenType, long expiresInSeconds, String username, UserRole role) {}

    public record UserSummary(Long id, String username, UserRole role, boolean active, Instant lockedUntil, Instant createdAt) {}

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public LoginResult login(String rawUsername, String rawPassword) {
        String username = rawUsername == null ? "" : rawUsername.trim().toLowerCase();
        AppUser user = userRepository.findByUsernameIgnoreCase(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password"));

        if (!user.isActive()) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User account is disabled");
        }

        Instant now = Instant.now();
        if (user.getLockedUntil() != null && now.isBefore(user.getLockedUntil())) {
            throw new ResponseStatusException(
                    HttpStatus.LOCKED,
                    "Account temporarily locked due to repeated failed login attempts. Try again after " + user.getLockedUntil());
        }

        if (!passwordEncoder.matches(rawPassword, user.getPasswordHash())) {
            int attempts = user.getFailedLoginAttempts() + 1;
            if (attempts >= securityProperties.getMaxFailedLoginAttempts()) {
                user.setLockedUntil(now.plus(Duration.ofMinutes(securityProperties.getLockoutMinutes())));
                user.setFailedLoginAttempts(0);
            } else {
                user.setFailedLoginAttempts(attempts);
            }
            userRepository.save(user);
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid username or password");
        }

        user.setFailedLoginAttempts(0);
        user.setLockedUntil(null);
        userRepository.save(user);

        String token = jwtService.generateToken(user);
        return new LoginResult(token, "Bearer", jwtService.getExpirationSeconds(), user.getUsername(), user.getRole());
    }

    @Transactional
    public UserSummary createUser(String rawUsername, String rawPassword, UserRole role) {
        String username = rawUsername.trim().toLowerCase();
        if (userRepository.findByUsernameIgnoreCase(username).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists: " + username);
        }
        AppUser saved = userRepository.save(AppUser.builder()
                .username(username)
                .passwordHash(passwordEncoder.encode(rawPassword))
                .role(role)
                .active(true)
                .build());
        return toSummary(saved);
    }

    @Transactional
    public UserSummary setUserActive(Long id, boolean active) {
        AppUser user = userRepository.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found: " + id));
        user.setActive(active);
        if (active) {
            user.setFailedLoginAttempts(0);
            user.setLockedUntil(null);
        }
        return toSummary(userRepository.save(user));
    }

    @Transactional(readOnly = true)
    public List<UserSummary> listUsers() {
        return userRepository.findAll().stream().map(this::toSummary).toList();
    }

    private UserSummary toSummary(AppUser user) {
        return new UserSummary(
                user.getId(),
                user.getUsername(),
                user.getRole(),
                user.isActive(),
                user.getLockedUntil(),
                user.getCreatedAt());
    }
}
