package com.automation.demo.controller;

import com.automation.demo.entity.UserRole;
import com.automation.demo.security.AuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/admin/users")
@PreAuthorize("hasRole('ADMIN')")
@RequiredArgsConstructor
public class AdminUserController {

    private final AuthService authService;

    public record CreateUserRequest(
            @NotBlank String username,
            @NotBlank @Size(min = 8, message = "Password must be at least 8 characters") String password,
            @NotNull UserRole role
    ) {}

    @PostMapping
    public ResponseEntity<AuthService.UserSummary> createUser(@Valid @RequestBody CreateUserRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(authService.createUser(request.username(), request.password(), request.role()));
    }

    @PatchMapping("/{id}/disable")
    public ResponseEntity<AuthService.UserSummary> disableUser(@PathVariable Long id) {
        return ResponseEntity.ok(authService.setUserActive(id, false));
    }

    @PatchMapping("/{id}/enable")
    public ResponseEntity<AuthService.UserSummary> enableUser(@PathVariable Long id) {
        return ResponseEntity.ok(authService.setUserActive(id, true));
    }

    @GetMapping
    public ResponseEntity<List<AuthService.UserSummary>> listUsers() {
        return ResponseEntity.ok(authService.listUsers());
    }
}
