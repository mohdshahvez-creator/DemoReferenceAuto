package com.automation.demo.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.*;

import java.time.Instant;

@Entity
@Table(
        name = "assignment_history",
        indexes = {
                @Index(name = "idx_assignment_history_entity", columnList = "entity_type, entity_id, created_at")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class AssignmentHistory {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotNull
    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", nullable = false, length = 16)
    private AssignmentEntityType entityType;

    @NotNull
    @Column(name = "entity_id", nullable = false)
    private Long entityId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "from_placement_id",
            foreignKey = @ForeignKey(name = "fk_history_from_placement", foreignKeyDefinition = "FOREIGN KEY (from_placement_id) REFERENCES placements(id) ON DELETE SET NULL")
    )
    private Placement fromPlacement;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "to_placement_id",
            foreignKey = @ForeignKey(name = "fk_history_to_placement", foreignKeyDefinition = "FOREIGN KEY (to_placement_id) REFERENCES placements(id) ON DELETE SET NULL")
    )
    private Placement toPlacement;

    @Column(length = 256)
    private String reason;

    @NotBlank
    @Column(name = "changed_by", nullable = false, length = 128)
    private String changedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @PrePersist
    void onCreate() {
        this.createdAt = Instant.now();
    }
}
