package com.automation.demo.service;

import com.automation.demo.entity.DemoTarget;
import com.automation.demo.entity.TargetStatus;
import com.automation.demo.repository.DemoTargetRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Slf4j
@Service
@RequiredArgsConstructor
public class TargetSeedService {

    private final DemoTargetRepository targetRepository;
    private final ObjectMapper objectMapper;

    @Transactional
    public List<DemoTarget> seedFromResource() {
        ClassPathResource resource = new ClassPathResource("targets.json");
        try (InputStream is = resource.getInputStream()) {
            List<String> usernames = objectMapper.readValue(is, new TypeReference<>() {});
            return upsertTargets(usernames);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to read src/main/resources/targets.json: " + e.getMessage(), e);
        }
    }

    @Transactional
    public List<DemoTarget> upsertTargets(List<String> usernames) {
        if (usernames == null || usernames.isEmpty()) {
            return List.of();
        }
        List<DemoTarget> saved = new ArrayList<>();
        for (String raw : usernames) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String username = raw.trim().replaceFirst("^@", "");
            DemoTarget target = targetRepository.findByTargetUsername(username)
                    .orElseGet(() -> DemoTarget.builder()
                            .targetUsername(username)
                            .build());
            target.setStatus(TargetStatus.PENDING);
            target.setLikesDone(0);
            target.setErrorMessage(null);
            saved.add(targetRepository.save(target));
        }
        log.info("Seeded {} target(s) as PENDING", saved.size());
        return saved;
    }

    @Transactional
    public Optional<DemoTarget> claimNextPendingTarget() {
        Optional<DemoTarget> next = targetRepository.findNextPendingForUpdate();
        next.ifPresent(target -> {
            target.setStatus(TargetStatus.IN_PROGRESS);
            target.setErrorMessage(null);
            targetRepository.save(target);
        });
        return next;
    }
}
