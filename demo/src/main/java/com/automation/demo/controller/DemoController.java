package com.automation.demo.controller;

import com.automation.demo.entity.DemoDevice;
import com.automation.demo.entity.DemoTarget;
import com.automation.demo.entity.TargetStatus;
import com.automation.demo.repository.DemoDeviceRepository;
import com.automation.demo.repository.DemoTargetRepository;
import com.automation.demo.service.InstagramBotService;
import com.automation.demo.service.TargetSeedService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/demo")
@RequiredArgsConstructor
public class DemoController {

    private final TargetSeedService seedService;
    private final InstagramBotService botService;
    private final DemoDeviceRepository deviceRepository;
    private final DemoTargetRepository targetRepository;
    private final ObjectMapper objectMapper;

    @PostMapping("/seed")
    public ResponseEntity<Map<String, Object>> seed(HttpEntity<String> entity) {
        String body = entity.getBody();
        List<DemoTarget> seeded;
        if (body == null || body.isBlank()) {
            seeded = seedService.seedFromResource();
        } else {
            List<String> usernames = objectMapper.readValue(body, new TypeReference<>() {});
            seeded = (usernames == null || usernames.isEmpty())
                    ? seedService.seedFromResource()
                    : seedService.upsertTargets(usernames);
        }
        return ResponseEntity.ok(Map.of(
                "seededCount", seeded.size(),
                "targets", seeded
        ));
    }

    @PostMapping("/start")
    public ResponseEntity<Map<String, Object>> start() {
        List<String> startedDevices = botService.start();
        boolean started = !startedDevices.isEmpty();
        return ResponseEntity.ok(Map.of(
                "started", started,
                "running", botService.isRunning(),
                "devices", startedDevices,
                "message", started
                        ? "Automation started on " + startedDevices.size() + " device(s)"
                        : "Automation is already running"
        ));
    }

    @PostMapping("/stop")
    public ResponseEntity<Map<String, Object>> stop() {
        botService.stop();
        return ResponseEntity.ok(Map.of(
                "running", botService.isRunning(),
                "message", "Stop signal sent; bot will halt after the current step"
        ));
    }

    @GetMapping("/status")
    public ResponseEntity<Map<String, Object>> status() {
        List<DemoDevice> devices = deviceRepository.findAll();

        Map<TargetStatus, Long> counts = new EnumMap<>(TargetStatus.class);
        for (TargetStatus s : TargetStatus.values()) {
            counts.put(s, 0L);
        }
        for (Object[] row : targetRepository.countGroupedByStatus()) {
            counts.put((TargetStatus) row[0], (Long) row[1]);
        }

        List<DemoTarget> recentTargets = targetRepository.findTop20ByOrderByUpdatedAtDesc();
        return ResponseEntity.ok(Map.of(
                "running", botService.isRunning(),
                "devices", devices,
                "targetCounts", counts,
                "recentTargets", recentTargets
        ));
    }
}
