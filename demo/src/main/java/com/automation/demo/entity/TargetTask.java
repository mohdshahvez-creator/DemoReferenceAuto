package com.automation.demo.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.time.Instant;

@Entity
@Table(
        name = "target_tasks",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_target_tasks_account_target", columnNames = {"account_id", "target_username"})
        },
        indexes = {
                @Index(name = "idx_target_tasks_claim", columnList = "account_id, status, id"),
                @Index(name = "idx_target_tasks_daily_ist", columnList = "account_id, status, completed_at"),
                @Index(name = "idx_target_tasks_stale", columnList = "status, claimed_at")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TargetTask {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(
            name = "account_id",
            nullable = false,
            foreignKey = @ForeignKey(name = "fk_target_tasks_account", foreignKeyDefinition = "FOREIGN KEY (account_id) REFERENCES ig_accounts(id) ON DELETE RESTRICT")
    )
    private IgAccount account;

    @NotBlank
    @Column(name = "target_username", nullable = false, length = 128)
    private String targetUsername;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    @Builder.Default
    private TaskStatus status = TaskStatus.PENDING;

    @Column(name = "likes_done", nullable = false)
    @Builder.Default
    private int likesDone = 0;

    @Column(name = "claimed_at")
    private Instant claimedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    @Column(name = "error_message", length = 1024)
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        normalizeTargetUsername();
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        normalizeTargetUsername();
        this.updatedAt = Instant.now();
    }

    private void normalizeTargetUsername() {
        if (this.targetUsername != null) {
            this.targetUsername = this.targetUsername.trim().replaceFirst("^@", "").toLowerCase();
        }
    }
}
