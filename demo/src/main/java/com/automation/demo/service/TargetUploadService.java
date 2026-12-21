package com.automation.demo.service;

import com.automation.demo.entity.IgAccount;
import com.automation.demo.entity.Placement;
import com.automation.demo.entity.TargetTask;
import com.automation.demo.entity.TaskStatus;
import com.automation.demo.repository.IgAccountRepository;
import com.automation.demo.repository.PlacementRepository;
import com.automation.demo.repository.TargetTaskRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
public class TargetUploadService {

    private static final String UPSERT_SQL = """
            INSERT INTO target_tasks (account_id, target_username, status, likes_done, created_at, updated_at)
            VALUES (?, ?, 'PENDING', 0, ?, ?)
            ON CONFLICT (account_id, target_username)
            DO UPDATE SET
                status = 'PENDING',
                likes_done = 0,
                claimed_at = NULL,
                completed_at = NULL,
                error_message = NULL,
                updated_at = EXCLUDED.updated_at
            WHERE target_tasks.status = 'CANCELLED'
            """;

    private final PlacementService placementService;
    private final PlacementRepository placementRepository;
    private final IgAccountRepository accountRepository;
    private final TargetTaskRepository taskRepository;
    private final JdbcTemplate jdbcTemplate;

    public record ScopedSeedRequest(String placementName, String accountUsername, List<String> targets) {}

    public record ManualAssignRequest(List<ScopedSeedRequest> allocations) {}

    public record RetryRequest(String placementName, String accountUsername, List<Long> taskIds) {}

    public record RowResult(int row, String placement, String accountUsername, String targetUsername, String reason) {}

    public record UploadSummary(
            int acceptedCount,
            int duplicateCount,
            int rejectedCount,
            List<RowResult> accepted,
            List<RowResult> duplicates,
            List<RowResult> rejected
    ) {}

    private record CandidateRow(int row, String placement, IgAccount account, String targetUsername) {}

    @Transactional
    public UploadSummary uploadCsv(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "CSV file is required and cannot be empty");
        }

        List<String> lines = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lines.add(line);
            }
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Failed to read CSV file: " + e.getMessage());
        }

        return processCsvLines(lines);
    }

    @Transactional
    public UploadSummary seedScoped(ScopedSeedRequest request) {
        if (request == null || request.targets() == null || request.targets().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "targets list is required");
        }
        IgAccount account = resolveAccount(request.placementName(), request.accountUsername());
        String placementLabel = account.getPlacement() != null ? account.getPlacement().getPlacementName() : request.placementName();

        List<CandidateRow> candidates = new ArrayList<>();
        List<RowResult> rejected = new ArrayList<>();

        for (int i = 0; i < request.targets().size(); i++) {
            int rowNum = i + 1;
            String normalizedTarget = normalizeUsername(request.targets().get(i));
            if (normalizedTarget.isEmpty()) {
                rejected.add(new RowResult(rowNum, placementLabel, account.getUsername(), "", "target_username is blank"));
                continue;
            }
            candidates.add(new CandidateRow(rowNum, placementLabel, account, normalizedTarget));
        }

        return persistCandidates(candidates, rejected);
    }

    @Transactional
    public UploadSummary assignManual(ManualAssignRequest request) {
        if (request == null || request.allocations() == null || request.allocations().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "allocations list is required");
        }
        List<CandidateRow> candidates = new ArrayList<>();
        List<RowResult> rejected = new ArrayList<>();
        int rowCounter = 0;

        for (ScopedSeedRequest alloc : request.allocations()) {
            if (alloc == null || alloc.targets() == null || alloc.targets().isEmpty()) {
                rowCounter++;
                rejected.add(new RowResult(rowCounter, alloc != null ? alloc.placementName() : null,
                        alloc != null ? alloc.accountUsername() : null, "", "targets list is empty"));
                continue;
            }
            IgAccount account;
            try {
                account = resolveAccount(alloc.placementName(), alloc.accountUsername());
            } catch (ResponseStatusException ex) {
                for (String t : alloc.targets()) {
                    rowCounter++;
                    rejected.add(new RowResult(rowCounter, alloc.placementName(), alloc.accountUsername(),
                            normalizeUsername(t), ex.getReason()));
                }
                continue;
            }
            String placementLabel = account.getPlacement() != null
                    ? account.getPlacement().getPlacementName() : alloc.placementName();
            for (String t : alloc.targets()) {
                rowCounter++;
                String normalized = normalizeUsername(t);
                if (normalized.isEmpty()) {
                    rejected.add(new RowResult(rowCounter, placementLabel, account.getUsername(), "", "target_username is blank"));
                    continue;
                }
                candidates.add(new CandidateRow(rowCounter, placementLabel, account, normalized));
            }
        }
        return persistCandidates(candidates, rejected);
    }

    @Transactional
    public Map<String, Object> retryFailed(RetryRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Retry request body is required");
        }
        Instant now = Instant.now();
        int retriedCount;

        if (request.taskIds() != null && !request.taskIds().isEmpty()) {
            retriedCount = taskRepository.retryFailedByTaskIds(request.taskIds(), now);
        } else {
            IgAccount account = resolveAccount(request.placementName(), request.accountUsername());
            retriedCount = taskRepository.retryFailedByAccountId(account.getId(), now);
        }

        return Map.of("retriedCount", retriedCount);
    }

    private UploadSummary processCsvLines(List<String> lines) {
        List<CandidateRow> candidates = new ArrayList<>();
        List<RowResult> rejected = new ArrayList<>();
        Map<String, Optional<IgAccount>> accountCache = new HashMap<>();

        for (int i = 0; i < lines.size(); i++) {
            int rowNum = i + 1;
            String rawLine = stripBom(lines.get(i)).trim();
            if (rawLine.isEmpty()) {
                continue;
            }
            String[] cols = rawLine.split(",", -1);
            if (rowNum == 1 && cols.length >= 2
                    && "placement".equalsIgnoreCase(cols[0].trim())
                    && "target_username".equalsIgnoreCase(cols[1].trim())) {
                continue;
            }
            if (cols.length < 2) {
                rejected.add(new RowResult(rowNum, rawLine, null, "", "Expected 2 columns: placement,target_username"));
                continue;
            }

            String rawPlacement = cols[0].trim();
            String normalizedTarget = normalizeUsername(cols[1]);
            if (normalizedTarget.isEmpty()) {
                rejected.add(new RowResult(rowNum, rawPlacement, null, "", "target_username is blank"));
                continue;
            }

            Optional<IgAccount> accountOpt = resolveAccountForCsvPlacement(rawPlacement, accountCache);
            if (accountOpt.isEmpty()) {
                rejected.add(new RowResult(
                        rowNum, rawPlacement, null, normalizedTarget, "Invalid placement format or unbound account"));
                continue;
            }

            IgAccount account = accountOpt.get();
            String canonicalPlacement = account.getPlacement().getPlacementName();
            candidates.add(new CandidateRow(rowNum, canonicalPlacement, account, normalizedTarget));
        }

        return persistCandidates(candidates, rejected);
    }

    private UploadSummary persistCandidates(List<CandidateRow> candidates, List<RowResult> rejected) {
        List<RowResult> accepted = new ArrayList<>();
        List<RowResult> duplicates = new ArrayList<>();

        Map<Long, List<CandidateRow>> byAccount = new LinkedHashMap<>();
        Set<String> seenInBatch = new HashSet<>();

        for (CandidateRow c : candidates) {
            String key = c.account().getId() + ":" + c.targetUsername();
            if (!seenInBatch.add(key)) {
                duplicates.add(new RowResult(
                        c.row(), c.placement(), c.account().getUsername(), c.targetUsername(), "Duplicate row in upload"));
                continue;
            }
            byAccount.computeIfAbsent(c.account().getId(), k -> new ArrayList<>()).add(c);
        }

        List<CandidateRow> toUpsert = new ArrayList<>();
        for (Map.Entry<Long, List<CandidateRow>> entry : byAccount.entrySet()) {
            Long accountId = entry.getKey();
            List<CandidateRow> rows = entry.getValue();
            List<String> usernames = rows.stream().map(CandidateRow::targetUsername).toList();

            Map<String, TaskStatus> existingStatuses = new HashMap<>();
            for (TargetTask existing : taskRepository.findByAccountIdAndTargetUsernameIn(accountId, usernames)) {
                existingStatuses.put(existing.getTargetUsername(), existing.getStatus());
            }

            for (CandidateRow c : rows) {
                TaskStatus existingStatus = existingStatuses.get(c.targetUsername());
                if (existingStatus == null) {
                    accepted.add(new RowResult(
                            c.row(), c.placement(), c.account().getUsername(), c.targetUsername(), "NEW"));
                    toUpsert.add(c);
                } else if (existingStatus == TaskStatus.CANCELLED) {
                    accepted.add(new RowResult(
                            c.row(), c.placement(), c.account().getUsername(), c.targetUsername(), "REACTIVATED_FROM_CANCELLED"));
                    toUpsert.add(c);
                } else {
                    duplicates.add(new RowResult(
                            c.row(), c.placement(), c.account().getUsername(), c.targetUsername(),
                            "Already exists with status " + existingStatus));
                }
            }
        }

        if (!toUpsert.isEmpty()) {
            Timestamp nowTs = Timestamp.from(Instant.now());
            jdbcTemplate.batchUpdate(UPSERT_SQL, toUpsert, 500, (ps, row) -> {
                ps.setLong(1, row.account().getId());
                ps.setString(2, row.targetUsername());
                ps.setTimestamp(3, nowTs);
                ps.setTimestamp(4, nowTs);
            });
        }

        return new UploadSummary(accepted.size(), duplicates.size(), rejected.size(), accepted, duplicates, rejected);
    }

    private Optional<IgAccount> resolveAccountForCsvPlacement(
            String rawPlacement,
            Map<String, Optional<IgAccount>> cache) {
        String key = rawPlacement.toUpperCase();
        if (cache.containsKey(key)) {
            return cache.get(key);
        }
        Optional<IgAccount> resolved;
        try {
            PlacementService.ParsedPlacement parsed = placementService.parsePlacementName(rawPlacement);
            resolved = placementRepository.findByPlacementNameIgnoreCase(parsed.canonicalName())
                    .flatMap(p -> accountRepository.findByPlacementId(p.getId()));
        } catch (ResponseStatusException e) {
            resolved = Optional.empty();
        }
        cache.put(key, resolved);
        return resolved;
    }

    private IgAccount resolveAccount(String placementName, String accountUsername) {
        if (placementName != null && !placementName.isBlank()) {
            PlacementService.ParsedPlacement parsed = placementService.parsePlacementName(placementName);
            Placement placement = placementRepository.findByPlacementNameIgnoreCase(parsed.canonicalName())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "Placement not found: " + parsed.canonicalName()));
            return accountRepository.findByPlacementId(placement.getId())
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.BAD_REQUEST, "No IG account bound to placement " + parsed.canonicalName()));
        }
        if (accountUsername != null && !accountUsername.isBlank()) {
            String normalized = normalizeUsername(accountUsername);
            return accountRepository.findByUsernameIgnoreCase(normalized)
                    .orElseThrow(() -> new ResponseStatusException(
                            HttpStatus.NOT_FOUND, "IG account not found: " + normalized));
        }
        throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "placementName or accountUsername is required");
    }

    private String normalizeUsername(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.trim().replaceFirst("^@", "").toLowerCase();
    }

    private String stripBom(String s) {
        if (s != null && !s.isEmpty() && s.charAt(0) == '\uFEFF') {
            return s.substring(1);
        }
        return s;
    }
}
