package com.automation.demo.repository;

import com.automation.demo.entity.DemoTarget;
import com.automation.demo.entity.TargetStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;
import java.util.Optional;

public interface DemoTargetRepository extends JpaRepository<DemoTarget, Long> {

    Optional<DemoTarget> findByTargetUsername(String targetUsername);

    List<DemoTarget> findByStatusOrderByIdAsc(TargetStatus status);

    List<DemoTarget> findTop20ByOrderByUpdatedAtDesc();

    @Query("SELECT t.status, COUNT(t) FROM DemoTarget t GROUP BY t.status")
    List<Object[]> countGroupedByStatus();

    @Query(value = """
            SELECT * FROM demo_targets
            WHERE status = 'PENDING'
            ORDER BY id ASC
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<DemoTarget> findNextPendingForUpdate();
}
