package com.automation.demo.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.*;

import java.time.Instant;

@Entity
@Table(
        name = "ig_accounts",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_ig_accounts_username", columnNames = "username")
        },
        indexes = {
                @Index(name = "idx_ig_accounts_health", columnList = "health_status")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class IgAccount {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Column(nullable = false, length = 128)
    private String username;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "placement_id",
            unique = true,
            foreignKey = @ForeignKey(name = "fk_ig_accounts_placement", foreignKeyDefinition = "FOREIGN KEY (placement_id) REFERENCES placements(id) ON DELETE SET NULL")
    )
    private Placement placement;

    @Enumerated(EnumType.STRING)
    @Column(name = "health_status", nullable = false, length = 48)
    @Builder.Default
    private AccountHealthStatus healthStatus = AccountHealthStatus.WORKING;

    @Min(0)
    @Column(name = "daily_follow_limit", nullable = false)
    @Builder.Default
    private int dailyFollowLimit = 20;

    @Column(name = "cooldown_until")
    private Instant cooldownUntil;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        normalizeUsername();
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        normalizeUsername();
        this.updatedAt = Instant.now();
    }

    private void normalizeUsername() {
        if (this.username != null) {
            this.username = this.username.trim().replaceFirst("^@", "").toLowerCase();
        }
    }
}
