package com.automation.demo.repository;

import com.automation.demo.entity.TargetTask;
import com.automation.demo.entity.TaskStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface TargetTaskRepository extends JpaRepository<TargetTask, Long> {

    @Query(value = """
            SELECT * FROM target_tasks
            WHERE account_id = :accountId
              AND status = 'PENDING'
            ORDER BY id ASC
            LIMIT 1
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    Optional<TargetTask> findNextPendingForUpdate(@Param("accountId") Long accountId);

    @Query("""
            SELECT COUNT(t) FROM TargetTask t
            WHERE t.account.id = :accountId
              AND t.status = com.automation.demo.entity.TaskStatus.FOLLOW_SUCCESSFULLY
              AND t.completedAt >= :startOfDay
              AND t.completedAt < :endOfDay
            """)
    long countDailyFollows(@Param("accountId") Long accountId,
                           @Param("startOfDay") Instant startOfDay,
                           @Param("endOfDay") Instant endOfDay);

    List<TargetTask> findByAccountIdAndStatusAndClaimedAtBeforeOrderByIdAsc(
            Long accountId, TaskStatus status, Instant staleBefore);

    List<TargetTask> findByAccountIdAndStatusOrderByIdAsc(Long accountId, TaskStatus status);

    List<TargetTask> findByAccountIdAndTargetUsernameIn(Long accountId, Collection<String> targetUsernames);

    @Modifying
    @Query("""
            UPDATE TargetTask t
            SET t.status = com.automation.demo.entity.TaskStatus.PENDING,
                t.errorMessage = NULL,
                t.claimedAt = NULL,
                t.completedAt = NULL,
                t.updatedAt = :now
            WHERE t.account.id = :accountId
              AND t.status = com.automation.demo.entity.TaskStatus.FAILED
            """)
    int retryFailedByAccountId(@Param("accountId") Long accountId, @Param("now") Instant now);

    @Modifying
    @Query("""
            UPDATE TargetTask t
            SET t.status = com.automation.demo.entity.TaskStatus.PENDING,
                t.errorMessage = NULL,
                t.claimedAt = NULL,
                t.completedAt = NULL,
                t.updatedAt = :now
            WHERE t.id IN :taskIds
              AND t.status = com.automation.demo.entity.TaskStatus.FAILED
            """)
    int retryFailedByTaskIds(@Param("taskIds") Collection<Long> taskIds, @Param("now") Instant now);

    @Modifying
    @Query("""
            UPDATE TargetTask t
            SET t.status = com.automation.demo.entity.TaskStatus.CANCELLED,
                t.updatedAt = :now
            WHERE t.account.id = :accountId
              AND (t.status = com.automation.demo.entity.TaskStatus.PENDING
                   OR (t.status = com.automation.demo.entity.TaskStatus.IN_PROGRESS AND t.claimedAt < :staleBefore))
            """)
    int cancelPendingAndStaleTasks(@Param("accountId") Long accountId,
                                   @Param("staleBefore") Instant staleBefore,
                                   @Param("now") Instant now);

    @Query("SELECT t.status, COUNT(t) FROM TargetTask t WHERE t.account.id = :accountId GROUP BY t.status")
    List<Object[]> countGroupedByStatusForAccount(@Param("accountId") Long accountId);

    List<TargetTask> findTop20ByOrderByUpdatedAtDesc();
}
