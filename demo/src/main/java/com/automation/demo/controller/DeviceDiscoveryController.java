package com.automation.demo.controller;

import com.automation.demo.appium.AppiumDriverManager;
import com.automation.demo.entity.DemoDevice;
import com.automation.demo.entity.DeviceStatus;
import com.automation.demo.entity.IgAccount;
import com.automation.demo.entity.Placement;
import com.automation.demo.repository.DemoDeviceRepository;
import com.automation.demo.repository.IgAccountRepository;
import com.automation.demo.repository.PlacementRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.*;

@RestController
@RequestMapping("/api/demo/devices")
@RequiredArgsConstructor
public class DeviceDiscoveryController {

    private final AppiumDriverManager driverManager;
    private final DemoDeviceRepository deviceRepository;
    private final PlacementRepository placementRepository;
    private final IgAccountRepository accountRepository;

    public record AdbDeviceInfo(
            String udid,
            String deviceName,
            boolean online,
            String boundPlacement,
            String boundAccount,
            DeviceStatus deviceStatus
    ) {}

    @GetMapping("/adb")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<List<AdbDeviceInfo>> listAdbDevices() {
        List<String> onlineUdids = driverManager.scanOnlineAdbDevices();
        Set<String> onlineSet = new LinkedHashSet<>(onlineUdids);

        Map<String, DemoDevice> dbDevicesByUdid = new LinkedHashMap<>();
        for (DemoDevice d : deviceRepository.findAll()) {
            dbDevicesByUdid.put(d.getUdid(), d);
        }

        List<AdbDeviceInfo> result = new ArrayList<>();

        for (String udid : onlineUdids) {
            DemoDevice dbDevice = dbDevicesByUdid.get(udid);
            String deviceName = (dbDevice != null && dbDevice.getDeviceName() != null && !dbDevice.getDeviceName().isBlank())
                    ? dbDevice.getDeviceName()
                    : driverManager.detectDeviceModel(udid);
            result.add(buildInfo(udid, deviceName, true, dbDevice));
        }

        for (DemoDevice dbDevice : dbDevicesByUdid.values()) {
            if (!onlineSet.contains(dbDevice.getUdid())) {
                result.add(buildInfo(dbDevice.getUdid(), dbDevice.getDeviceName(), false, dbDevice));
            }
        }

        return ResponseEntity.ok(result);
    }

    private AdbDeviceInfo buildInfo(String udid, String deviceName, boolean online, DemoDevice dbDevice) {
        String boundPlacement = null;
        String boundAccount = null;
        DeviceStatus status = dbDevice != null ? dbDevice.getStatus() : null;

        if (dbDevice != null) {
            Optional<Placement> placementOpt = placementRepository.findByDeviceId(dbDevice.getId());
            if (placementOpt.isPresent()) {
                Placement p = placementOpt.get();
                boundPlacement = p.getPlacementName();
                boundAccount = accountRepository.findByPlacementId(p.getId())
                        .map(IgAccount::getUsername)
                        .orElse(null);
            }
        }

        return new AdbDeviceInfo(udid, deviceName, online, boundPlacement, boundAccount, status);
    }
}
