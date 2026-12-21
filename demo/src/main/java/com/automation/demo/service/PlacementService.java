package com.automation.demo.service;

import com.automation.demo.appium.AppiumDriverManager;
import com.automation.demo.config.AppiumProperties;
import com.automation.demo.entity.*;
import com.automation.demo.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
@RequiredArgsConstructor
public class PlacementService {

    private static final Pattern PLACEMENT_PATTERN = Pattern.compile("^([A-Za-z0-9]+)-([A-Ea-e])([1-5])$");

    private final PlacementRepository placementRepository;
    private final DemoDeviceRepository deviceRepository;
    private final IgAccountRepository accountRepository;
    private final TargetTaskRepository taskRepository;
    private final AssignmentHistoryRepository historyRepository;
    private final InstagramBotService botService;
    private final AppiumDriverManager driverManager;
    private final AppiumProperties appiumProperties;

    public record ParsedPlacement(String classCode, String rowLetter, short slotNumber, String canonicalName) {}

    public record AutoBindSlot(
            String udid,
            String deviceName,
            String placementName,
            String accountUsername,
            Integer dailyFollowLimit
    ) {}

    public record AutoBindRequest(
            String classCode,
            boolean confirm,
            List<AutoBindSlot> assignments
    ) {}

    public record AutoBindProposal(
            String udid,
            String deviceName,
            String proposedPlacement,
            String accountUsername
    ) {}

    public record AlreadyBoundInfo(
            String udid,
            String deviceName,
            String placementName
    ) {}

    public record AutoBindResponse(
            boolean confirmed,
            String classCode,
            List<AutoBindProposal> proposals,
            List<AlreadyBoundInfo> alreadyBound,
            List<String> skippedNoFreeSlots,
            List<BindPlacementResponse> boundResults
    ) {}

    public record BindPlacementRequest(
            String placementName,
            String udid,
            String deviceName,
            String accountUsername,
            Integer dailyFollowLimit,
            String reason
    ) {}

    public record UnbindPlacementRequest(
            String placementName,
            boolean unbindDevice,
            boolean unbindAccount,
            String reason
    ) {}

    public record DeviceView(Long id, String udid, String deviceName, DeviceStatus status) {}

    public record AccountView(Long id, String username, AccountHealthStatus healthStatus, int dailyFollowLimit, Instant cooldownUntil) {}

    public record BindPlacementResponse(
            String placementName,
            DeviceView device,
            AccountView account,
            int cancelledPreviousTasks
    ) {}

    public record PlacementGridSlot(
            String placementName,
            String rowLetter,
            short slotNumber,
            DeviceView device,
            AccountView account,
            Map<TaskStatus, Long> taskCounts
    ) {}

    public ParsedPlacement parsePlacementName(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "placementName is required (e.g. 202-A1)");
        }
        Matcher m = PLACEMENT_PATTERN.matcher(raw.trim());
        if (!m.matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid placementName '" + raw + "'. Expected <classCode>-<A..E><1..5>, e.g. 202-A1");
        }
        String classCode = m.group(1);
        String rowLetter = m.group(2).toUpperCase();
        short slotNumber = Short.parseShort(m.group(3));
        return new ParsedPlacement(classCode, rowLetter, slotNumber, classCode + "-" + rowLetter + slotNumber);
    }

    @Transactional
    public BindPlacementResponse bind(BindPlacementRequest req, String changedBy) {
        ParsedPlacement parsed = parsePlacementName(req.placementName());
        boolean hasUdid = req.udid() != null && !req.udid().isBlank();
        boolean hasAccount = req.accountUsername() != null && !req.accountUsername().isBlank();
        if (!hasUdid && !hasAccount) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Provide at least udid or accountUsername");
        }

        Placement targetPlacement = placementRepository
                .findByClassCodeAndRowLetterAndSlotNumber(parsed.classCode(), parsed.rowLetter(), parsed.slotNumber())
                .orElseGet(() -> placementRepository.save(Placement.builder()
                        .placementName(parsed.canonicalName())
                        .classCode(parsed.classCode())
                        .rowLetter(parsed.rowLetter())
                        .slotNumber(parsed.slotNumber())
                        .build()));

        assertNoAffectedWorkerRunning(targetPlacement, hasUdid ? req.udid().trim() : null,
                hasAccount ? normalizeUsername(req.accountUsername()) : null);

        String reason = (req.reason() == null || req.reason().isBlank()) ? "BIND" : req.reason().trim();
        int cancelledTasks = 0;

        if (hasUdid) {
            bindDeviceToPlacement(targetPlacement, req.udid().trim(), req.deviceName(), reason, changedBy);
        }

        if (hasAccount) {
            cancelledTasks = bindAccountToPlacement(
                    targetPlacement,
                    normalizeUsername(req.accountUsername()),
                    req.dailyFollowLimit(),
                    reason,
                    changedBy);
        }

        DemoDevice boundDevice = targetPlacement.getDevice();
        IgAccount boundAccount = accountRepository.findByPlacementId(targetPlacement.getId()).orElse(null);

        return new BindPlacementResponse(
                targetPlacement.getPlacementName(),
                toDeviceView(boundDevice),
                toAccountView(boundAccount),
                cancelledTasks);
    }

    @Transactional
    public BindPlacementResponse unbind(UnbindPlacementRequest req, String changedBy) {
        ParsedPlacement parsed = parsePlacementName(req.placementName());
        if (!req.unbindDevice() && !req.unbindAccount()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify unbindDevice=true and/or unbindAccount=true");
        }

        Placement placement = placementRepository.findByPlacementNameIgnoreCase(parsed.canonicalName())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Placement not found: " + parsed.canonicalName()));

        assertPlacementWorkerNotRunning(placement);

        String reason = (req.reason() == null || req.reason().isBlank()) ? "UNBIND" : req.reason().trim();
        int cancelledTasks = 0;

        if (req.unbindDevice() && placement.getDevice() != null) {
            DemoDevice oldDevice = placement.getDevice();
            placement.setDevice(null);
            placementRepository.saveAndFlush(placement);
            recordHistory(AssignmentEntityType.DEVICE, oldDevice.getId(), placement, null, reason, changedBy);
        }

        if (req.unbindAccount()) {
            IgAccount oldAccount = accountRepository.findByPlacementId(placement.getId()).orElse(null);
            if (oldAccount != null) {
                oldAccount.setPlacement(null);
                accountRepository.saveAndFlush(oldAccount);
                recordHistory(AssignmentEntityType.IG_ACCOUNT, oldAccount.getId(), placement, null, reason, changedBy);
                cancelledTasks = cancelPendingAndStale(oldAccount.getId());
            }
        }

        IgAccount remainingAccount = accountRepository.findByPlacementId(placement.getId()).orElse(null);
        return new BindPlacementResponse(
                placement.getPlacementName(),
                toDeviceView(placement.getDevice()),
                toAccountView(remainingAccount),
                cancelledTasks);
    }

    @Transactional(readOnly = true)
    public List<PlacementGridSlot> getClassGrid(String classCode) {
        if (classCode == null || classCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "classCode is required");
        }
        List<Placement> placements = placementRepository.findByClassCodeOrderByRowLetterAscSlotNumberAsc(classCode.trim());
        return placements.stream().map(p -> {
            IgAccount account = accountRepository.findByPlacementId(p.getId()).orElse(null);
            Map<TaskStatus, Long> counts = new EnumMap<>(TaskStatus.class);
            for (TaskStatus s : TaskStatus.values()) {
                counts.put(s, 0L);
            }
            if (account != null) {
                for (Object[] row : taskRepository.countGroupedByStatusForAccount(account.getId())) {
                    counts.put((TaskStatus) row[0], (Long) row[1]);
                }
            }
            return new PlacementGridSlot(
                    p.getPlacementName(),
                    p.getRowLetter(),
                    p.getSlotNumber(),
                    toDeviceView(p.getDevice()),
                    toAccountView(account),
                    counts);
        }).toList();
    }

    @Transactional
    public AutoBindResponse autoBind(AutoBindRequest req, String changedBy) {
        if (req == null || req.classCode() == null || req.classCode().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "classCode is required (e.g. 202)");
        }
        String classCode = req.classCode().trim();

        if (req.confirm() && req.assignments() != null && !req.assignments().isEmpty()) {
            List<BindPlacementResponse> boundResults = new ArrayList<>();
            for (AutoBindSlot slot : req.assignments()) {
                BindPlacementRequest bindReq = new BindPlacementRequest(
                        slot.placementName(),
                        slot.udid(),
                        slot.deviceName(),
                        slot.accountUsername(),
                        slot.dailyFollowLimit(),
                        "AUTO_BIND");
                boundResults.add(bind(bindReq, changedBy));
            }
            return new AutoBindResponse(true, classCode, List.of(), List.of(), List.of(), boundResults);
        }

        List<String> onlineUdids = driverManager.scanOnlineAdbDevices();
        List<Placement> existingInClass = placementRepository.findByClassCodeOrderByRowLetterAscSlotNumberAsc(classCode);

        Set<String> occupiedSlots = new HashSet<>();
        for (Placement p : existingInClass) {
            if (p.getDevice() != null) {
                occupiedSlots.add(p.getPlacementName().toUpperCase());
            }
        }

        List<String> freeSlots = new ArrayList<>();
        for (char row = 'A'; row <= 'E'; row++) {
            for (int slot = 1; slot <= 5; slot++) {
                String name = classCode + "-" + row + slot;
                if (!occupiedSlots.contains(name.toUpperCase())) {
                    freeSlots.add(name);
                }
            }
        }

        List<AutoBindProposal> proposals = new ArrayList<>();
        List<AlreadyBoundInfo> alreadyBound = new ArrayList<>();
        List<String> skippedNoFreeSlots = new ArrayList<>();

        int freeIndex = 0;
        for (String udid : onlineUdids) {
            DemoDevice existingDevice = deviceRepository.findByUdid(udid).orElse(null);
            if (existingDevice != null) {
                Placement bound = placementRepository.findByDeviceId(existingDevice.getId()).orElse(null);
                if (bound != null) {
                    alreadyBound.add(new AlreadyBoundInfo(
                            udid, existingDevice.getDeviceName(), bound.getPlacementName()));
                    continue;
                }
            }

            String deviceName = (existingDevice != null && existingDevice.getDeviceName() != null && !existingDevice.getDeviceName().isBlank())
                    ? existingDevice.getDeviceName()
                    : driverManager.detectDeviceModel(udid);

            if (freeIndex >= freeSlots.size()) {
                skippedNoFreeSlots.add(udid);
                continue;
            }
            String proposedSlot = freeSlots.get(freeIndex++);
            proposals.add(new AutoBindProposal(udid, deviceName, proposedSlot, null));
        }

        if (!req.confirm()) {
            return new AutoBindResponse(false, classCode, proposals, alreadyBound, skippedNoFreeSlots, List.of());
        }

        List<BindPlacementResponse> boundResults = new ArrayList<>();
        for (AutoBindProposal proposal : proposals) {
            BindPlacementRequest bindReq = new BindPlacementRequest(
                    proposal.proposedPlacement(),
                    proposal.udid(),
                    proposal.deviceName(),
                    proposal.accountUsername(),
                    null,
                    "AUTO_BIND");
            boundResults.add(bind(bindReq, changedBy));
        }
        return new AutoBindResponse(true, classCode, proposals, alreadyBound, skippedNoFreeSlots, boundResults);
    }

    private void bindDeviceToPlacement(
            Placement targetPlacement,
            String udid,
            String deviceName,
            String reason,
            String changedBy) {

        DemoDevice incomingDevice = deviceRepository.findByUdid(udid)
                .orElseGet(() -> deviceRepository.save(DemoDevice.builder()
                        .udid(udid)
                        .deviceName(deviceName)
                        .status(DeviceStatus.IDLE)
                        .build()));

        if (deviceName != null && !deviceName.isBlank()) {
            incomingDevice.setDeviceName(deviceName.trim());
            deviceRepository.save(incomingDevice);
        }

        DemoDevice currentOnTarget = targetPlacement.getDevice();
        if (currentOnTarget != null && currentOnTarget.getId().equals(incomingDevice.getId())) {
            return;
        }

        if (currentOnTarget != null) {
            targetPlacement.setDevice(null);
            placementRepository.saveAndFlush(targetPlacement);
            recordHistory(AssignmentEntityType.DEVICE, currentOnTarget.getId(), targetPlacement, null, "DEVICE_REPLACED", changedBy);
        }

        Placement oldDevicePlacement = placementRepository.findByDeviceId(incomingDevice.getId()).orElse(null);
        if (oldDevicePlacement != null && !oldDevicePlacement.getId().equals(targetPlacement.getId())) {
            oldDevicePlacement.setDevice(null);
            placementRepository.saveAndFlush(oldDevicePlacement);
        }

        targetPlacement.setDevice(incomingDevice);
        placementRepository.saveAndFlush(targetPlacement);
        recordHistory(AssignmentEntityType.DEVICE, incomingDevice.getId(), oldDevicePlacement, targetPlacement, reason, changedBy);
    }

    private int bindAccountToPlacement(
            Placement targetPlacement,
            String username,
            Integer dailyFollowLimit,
            String reason,
            String changedBy) {

        IgAccount incomingAccount = accountRepository.findByUsernameIgnoreCase(username)
                .orElseGet(() -> accountRepository.save(IgAccount.builder()
                        .username(username)
                        .healthStatus(AccountHealthStatus.WORKING)
                        .dailyFollowLimit(dailyFollowLimit != null && dailyFollowLimit >= 0 ? dailyFollowLimit : 20)
                        .build()));

        if (dailyFollowLimit != null && dailyFollowLimit >= 0) {
            incomingAccount.setDailyFollowLimit(dailyFollowLimit);
        }

        int cancelledTasks = 0;
        IgAccount currentOnTarget = accountRepository.findByPlacementId(targetPlacement.getId()).orElse(null);

        if (currentOnTarget != null && currentOnTarget.getId().equals(incomingAccount.getId())) {
            accountRepository.save(incomingAccount);
            return 0;
        }

        // Replacing an existing account on this placement cancels the old account's PENDING & stale tasks.
        if (currentOnTarget != null) {
            currentOnTarget.setPlacement(null);
            accountRepository.saveAndFlush(currentOnTarget);
            recordHistory(AssignmentEntityType.IG_ACCOUNT, currentOnTarget.getId(), targetPlacement, null, "ACCOUNT_REPLACED", changedBy);
            cancelledTasks = cancelPendingAndStale(currentOnTarget.getId());
        }

        // Moving incomingAccount from another placement preserves its tasks.
        Placement oldAccountPlacement = incomingAccount.getPlacement();
        incomingAccount.setPlacement(targetPlacement);
        accountRepository.saveAndFlush(incomingAccount);

        String moveReason = (oldAccountPlacement != null) ? "MOVE" : reason;
        recordHistory(AssignmentEntityType.IG_ACCOUNT, incomingAccount.getId(), oldAccountPlacement, targetPlacement, moveReason, changedBy);
        return cancelledTasks;
    }

    private int cancelPendingAndStale(Long accountId) {
        Instant now = Instant.now();
        Instant staleBefore = now.minus(Duration.ofMinutes(appiumProperties.getStaleThresholdMinutes()));
        return taskRepository.cancelPendingAndStaleTasks(accountId, staleBefore, now);
    }

    private void assertNoAffectedWorkerRunning(Placement targetPlacement, String incomingUdid, String incomingUsername) {
        assertPlacementWorkerNotRunning(targetPlacement);

        if (incomingUdid != null && botService.isDeviceRunning(incomingUdid)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Worker is currently running for device " + incomingUdid);
        }
        if (incomingUsername != null) {
            accountRepository.findByUsernameIgnoreCase(incomingUsername)
                    .map(IgAccount::getPlacement)
                    .ifPresent(this::assertPlacementWorkerNotRunning);
        }
    }

    private void assertPlacementWorkerNotRunning(Placement placement) {
        if (placement != null && placement.getDevice() != null && botService.isDeviceRunning(placement.getDevice().getUdid())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Worker is currently running on placement " + placement.getPlacementName()
                            + " (device " + placement.getDevice().getUdid() + ")");
        }
    }

    private void recordHistory(
            AssignmentEntityType entityType,
            Long entityId,
            Placement fromPlacement,
            Placement toPlacement,
            String reason,
            String changedBy) {

        historyRepository.save(AssignmentHistory.builder()
                .entityType(entityType)
                .entityId(entityId)
                .fromPlacement(fromPlacement)
                .toPlacement(toPlacement)
                .reason(reason)
                .changedBy(changedBy)
                .build());
    }

    private String normalizeUsername(String raw) {
        return raw.trim().replaceFirst("^@", "").toLowerCase();
    }

    private DeviceView toDeviceView(DemoDevice d) {
        return d == null ? null : new DeviceView(d.getId(), d.getUdid(), d.getDeviceName(), d.getStatus());
    }

    private AccountView toAccountView(IgAccount a) {
        return a == null ? null : new AccountView(
                a.getId(), a.getUsername(), a.getHealthStatus(), a.getDailyFollowLimit(), a.getCooldownUntil());
    }
}
