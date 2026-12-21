package com.automation.demo.security;

import com.automation.demo.config.SecurityProperties;
import com.automation.demo.controller.AdminUserController;
import com.automation.demo.controller.AuthController;
import com.automation.demo.controller.DemoController;
import com.automation.demo.entity.AppUser;
import com.automation.demo.entity.UserRole;
import com.automation.demo.repository.AppUserRepository;
import com.automation.demo.repository.DemoDeviceRepository;
import com.automation.demo.repository.DemoTargetRepository;
import com.automation.demo.service.InstagramBotService;
import com.automation.demo.service.TargetSeedService;
import com.automation.demo.service.TargetUploadService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest({DemoController.class, AuthController.class, AdminUserController.class})
@Import({SecurityConfig.class, JwtService.class, AuthService.class})
@EnableConfigurationProperties(SecurityProperties.class)
@TestPropertySource(properties = {
        "demo.security.jwt-secret=test-only-jwt-signing-secret-minimum-32-bytes-long",
        "demo.security.jwt-expiration-hours=8",
        "demo.security.max-failed-login-attempts=3",
        "demo.security.lockout-minutes=15"
})
class JwtSecurityTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @Autowired
    private AuthService authService;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @MockitoBean
    private AppUserRepository userRepository;

    @MockitoBean
    private TargetSeedService seedService;

    @MockitoBean
    private TargetUploadService targetUploadService;

    @MockitoBean
    private InstagramBotService botService;

    @MockitoBean
    private DemoDeviceRepository deviceRepository;

    @MockitoBean
    private DemoTargetRepository targetRepository;

    private AppUser adminUser;
    private AppUser operatorUser;

    @BeforeEach
    void setUp() {
        adminUser = AppUser.builder()
                .id(1L)
                .username("admin1")
                .passwordHash(passwordEncoder.encode("AdminPass123!"))
                .role(UserRole.ADMIN)
                .active(true)
                .build();

        operatorUser = AppUser.builder()
                .id(2L)
                .username("operator1")
                .passwordHash(passwordEncoder.encode("OpPass123!"))
                .role(UserRole.OPERATOR)
                .active(true)
                .build();

        when(botService.isRunning()).thenReturn(false);
        when(deviceRepository.findAll()).thenReturn(List.of());
        when(targetRepository.countGroupedByStatus()).thenReturn(List.of());
        when(targetRepository.findTop20ByOrderByUpdatedAtDesc()).thenReturn(List.of());
    }

    @Test
    void unauthenticatedRequestReturns401() throws Exception {
        mockMvc.perform(get("/api/demo/status"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void invalidTokenReturns401() throws Exception {
        mockMvc.perform(get("/api/demo/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer invalid.jwt.token"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void operatorCannotAccessAdminUsersReturns403() throws Exception {
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));
        String token = jwtService.generateToken(operatorUser);

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void operatorCannotCallBindEndpointReturns403() throws Exception {
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));
        String token = jwtService.generateToken(operatorUser);

        mockMvc.perform(post("/api/demo/placements/bind")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.status").value(403));
    }

    @Test
    void operatorCanAccessDemoStatusReturns200() throws Exception {
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));
        String token = jwtService.generateToken(operatorUser);

        mockMvc.perform(get("/api/demo/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false));
    }

    @Test
    void adminCanAccessAdminUsersReturns200() throws Exception {
        when(userRepository.findByUsernameIgnoreCase("admin1")).thenReturn(Optional.of(adminUser));
        when(userRepository.findAll()).thenReturn(List.of(adminUser, operatorUser));
        String token = jwtService.generateToken(adminUser);

        mockMvc.perform(get("/api/admin/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].username").value("admin1"));
    }

    @Test
    void disabledUserWithValidTokenImmediatelyReturns401() throws Exception {
        String token = jwtService.generateToken(operatorUser);

        operatorUser.setActive(false);
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));

        mockMvc.perform(get("/api/demo/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.status").value(401));
    }

    @Test
    void loginLocksOutAfterRepeatedFailedAttempts() {
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));
        when(userRepository.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));

        for (int i = 0; i < 3; i++) {
            assertThrows(ResponseStatusException.class, () -> authService.login("operator1", "wrong-password"));
        }
        assertNotNull(operatorUser.getLockedUntil());

        ResponseStatusException lockedEx = assertThrows(
                ResponseStatusException.class,
                () -> authService.login("operator1", "OpPass123!"));
        org.junit.jupiter.api.Assertions.assertEquals(423, lockedEx.getStatusCode().value());
    }

    @Test
    void loginSetsHttpOnlyCookieAndCookieAuthenticatesRequests() throws Exception {
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));
        when(userRepository.save(any(AppUser.class))).thenAnswer(inv -> inv.getArgument(0));

        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"operator1\",\"password\":\"OpPass123!\"}"))
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie()
                        .exists("ACCESS_TOKEN"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie()
                        .httpOnly("ACCESS_TOKEN", true));

        String token = jwtService.generateToken(operatorUser);
        mockMvc.perform(get("/api/demo/status")
                        .cookie(new Cookie("ACCESS_TOKEN", token)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.running").value(false));
    }

    @Test
    void legacyArraySeedIsRejectedWith400() throws Exception {
        when(userRepository.findByUsernameIgnoreCase("operator1")).thenReturn(Optional.of(operatorUser));
        String token = jwtService.generateToken(operatorUser);

        mockMvc.perform(post("/api/demo/seed")
                        .cookie(new Cookie("ACCESS_TOKEN", token))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("[\"natgeo\", \"nasa\"]"))
                .andExpect(status().isBadRequest());
    }
}
