package com.automation.demo.controller;

import com.automation.demo.appium.AppiumDriverManager;
import com.automation.demo.config.SecurityProperties;
import com.automation.demo.entity.*;
import com.automation.demo.repository.AppUserRepository;
import com.automation.demo.repository.DemoDeviceRepository;
import com.automation.demo.repository.IgAccountRepository;
import com.automation.demo.repository.PlacementRepository;
import com.automation.demo.security.JwtService;
import com.automation.demo.security.SecurityConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(DeviceDiscoveryController.class)
@Import({SecurityConfig.class, JwtService.class})
@EnableConfigurationProperties(SecurityProperties.class)
@TestPropertySource(properties = {
        "demo.security.jwt-secret=test-only-jwt-signing-secret-minimum-32-bytes-long",
        "demo.security.jwt-expiration-hours=8"
})
class DeviceDiscoveryControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    @MockitoBean
    private AppUserRepository userRepository;

    @MockitoBean
    private AppiumDriverManager driverManager;

    @MockitoBean
    private DemoDeviceRepository deviceRepository;

    @MockitoBean
    private PlacementRepository placementRepository;

    @MockitoBean
    private IgAccountRepository accountRepository;

    @Test
    void operatorGets403OnDevicesAdb() throws Exception {
        AppUser op = AppUser.builder()
                .id(2L).username("op1").passwordHash("x").role(UserRole.OPERATOR).active(true).build();
        when(userRepository.findByUsernameIgnoreCase("op1")).thenReturn(Optional.of(op));

        String token = jwtService.generateToken(op);
        mockMvc.perform(get("/api/demo/devices/adb")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminGetsOnlineAndOfflineDevicesWithBoundPlacement() throws Exception {
        AppUser admin = AppUser.builder()
                .id(1L).username("admin").passwordHash("x").role(UserRole.ADMIN).active(true).build();
        when(userRepository.findByUsernameIgnoreCase("admin")).thenReturn(Optional.of(admin));

        DemoDevice onlineDev = DemoDevice.builder()
                .id(10L).udid("BQEE4DGYU8OFS8YP").deviceName("CPH2471").status(DeviceStatus.IDLE).build();
        DemoDevice offlineDev = DemoDevice.builder()
                .id(11L).udid("WWR44LQCMFTWFIJJ").deviceName("oppoa16k").status(DeviceStatus.IDLE).build();

        Placement p1 = Placement.builder()
                .id(100L).placementName("202-A1").classCode("202").rowLetter("A").slotNumber((short) 1).device(onlineDev).build();
        Placement p2 = Placement.builder()
                .id(101L).placementName("202-A2").classCode("202").rowLetter("A").slotNumber((short) 2).device(offlineDev).build();
        IgAccount acc1 = IgAccount.builder()
                .id(200L).username("mohd_shahvez").placement(p1).build();

        when(driverManager.scanOnlineAdbDevices()).thenReturn(List.of("BQEE4DGYU8OFS8YP"));
        when(deviceRepository.findAll()).thenReturn(List.of(onlineDev, offlineDev));
        when(placementRepository.findByDeviceId(10L)).thenReturn(Optional.of(p1));
        when(placementRepository.findByDeviceId(11L)).thenReturn(Optional.of(p2));
        when(accountRepository.findByPlacementId(100L)).thenReturn(Optional.of(acc1));
        when(accountRepository.findByPlacementId(101L)).thenReturn(Optional.empty());

        String token = jwtService.generateToken(admin);
        mockMvc.perform(get("/api/demo/devices/adb")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].udid").value("BQEE4DGYU8OFS8YP"))
                .andExpect(jsonPath("$[0].online").value(true))
                .andExpect(jsonPath("$[0].boundPlacement").value("202-A1"))
                .andExpect(jsonPath("$[0].boundAccount").value("mohd_shahvez"))
                .andExpect(jsonPath("$[1].udid").value("WWR44LQCMFTWFIJJ"))
                .andExpect(jsonPath("$[1].online").value(false))
                .andExpect(jsonPath("$[1].boundPlacement").value("202-A2"));
    }
}
