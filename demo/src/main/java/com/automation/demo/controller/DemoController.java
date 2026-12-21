package com.automation.demo.controller;

import com.automation.demo.entity.DemoDevice;
import com.automation.demo.entity.DemoTarget;
import com.automation.demo.entity.TargetStatus;
import com.automation.demo.repository.DemoDeviceRepository;
import com.automation.demo.repository.DemoTargetRepository;
import com.automation.demo.service.InstagramBotService;
import com.automation.demo.service.TargetSeedService;
import com.automation.demo.service.TargetUploadService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/demo")
@RequiredArgsConstructor
public class DemoController {

    private final TargetSeedService seedService;
    private final TargetUploadService targetUploadService;
    private final InstagramBotService botService;
    private final DemoDeviceRepository deviceRepository;
    private final DemoTargetRepository targetRepository;
    private final ObjectMapper objectMapper;

    @PostMapping("/seed")
    public ResponseEntity<TargetUploadService.UploadSummary> seed(HttpEntity<String> entity) {
        String body = entity.getBody();
        if (body == null || body.isBlank() || body.trim().startsWith("[")) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Legacy round-robin seed without placementName or accountUsername is not supported. Use { \"placementName\": \"202-A1\", \"targets\": [...] }.");
        }
        TargetUploadService.ScopedSeedRequest request = objectMapper.readValue(
                body, TargetUploadService.ScopedSeedRequest.class);
        return ResponseEntity.ok(targetUploadService.seedScoped(request));
    }

    @PostMapping(value = "/targets/upload-csv", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<TargetUploadService.UploadSummary> uploadCsv(@RequestParam("file") MultipartFile file) {
        return ResponseEntity.ok(targetUploadService.uploadCsv(file));
    }

    @PostMapping("/targets/assign")
    public ResponseEntity<TargetUploadService.UploadSummary> assignManual(
            @RequestBody TargetUploadService.ManualAssignRequest request) {
        return ResponseEntity.ok(targetUploadService.assignManual(request));
    }

    @PostMapping("/targets/retry")
    public ResponseEntity<Map<String, Object>> retryFailed(@RequestBody TargetUploadService.RetryRequest request) {
        return ResponseEntity.ok(targetUploadService.retryFailed(request));
    }

    @PostMapping("/start")
    public ResponseEntity<Map<String, Object>> start() {
        List<String> startedDevices = botService.start();
        boolean started = !startedDevices.isEmpty();
        return ResponseEntity.ok(Map.of(
                "started", started,
                "running", botService.isRunning(),
                "mode", "FOLLOW_AND_LIKE",
                "devices", startedDevices,
                "message", started
                        ? "Automation started on " + startedDevices.size() + " device(s)"
                        : "Automation is already running"
        ));
    }

    @PostMapping("/unfollow/start")
    public ResponseEntity<Map<String, Object>> startUnfollow() {
        List<String> startedDevices = botService.startUnfollow();
        boolean started = !startedDevices.isEmpty();
        return ResponseEntity.ok(Map.of(
                "started", started,
                "running", botService.isRunning(),
                "mode", "UNFOLLOW",
                "devices", startedDevices,
                "message", started
                        ? "Unfollow automation started on " + startedDevices.size() + " device(s)"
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
