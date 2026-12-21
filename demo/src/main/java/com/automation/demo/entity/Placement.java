package com.automation.demo.entity;

import jakarta.persistence.*;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.*;

import java.time.Instant;

@Entity
@Table(
        name = "placements",
        uniqueConstraints = {
                @UniqueConstraint(name = "uq_placements_name", columnNames = "placement_name"),
                @UniqueConstraint(name = "uq_placements_grid", columnNames = {"class_code", "row_letter", "slot_number"})
        },
        indexes = {
                @Index(name = "idx_placements_class_code", columnList = "class_code")
        }
)
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Placement {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @NotBlank
    @Column(name = "placement_name", nullable = false, length = 32)
    private String placementName;

    @NotBlank
    @Column(name = "class_code", nullable = false, length = 16)
    private String classCode;

    @NotBlank
    @Pattern(regexp = "[A-E]", message = "rowLetter must be between A and E")
    @Column(name = "row_letter", nullable = false, length = 1)
    private String rowLetter;

    @Min(value = 1, message = "slotNumber must be between 1 and 5")
    @Max(value = 5, message = "slotNumber must be between 1 and 5")
    @Column(name = "slot_number", nullable = false)
    private short slotNumber;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(
            name = "device_id",
            unique = true,
            foreignKey = @ForeignKey(name = "fk_placements_device", foreignKeyDefinition = "FOREIGN KEY (device_id) REFERENCES devices(id) ON DELETE SET NULL")
    )
    private DemoDevice device;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @PrePersist
    void onCreate() {
        normalizePlacementName();
        Instant now = Instant.now();
        this.createdAt = now;
        this.updatedAt = now;
    }

    @PreUpdate
    void onUpdate() {
        normalizePlacementName();
        this.updatedAt = Instant.now();
    }

    private void normalizePlacementName() {
        if (classCode != null && rowLetter != null) {
            this.classCode = classCode.trim();
            this.rowLetter = rowLetter.trim().toUpperCase();
            this.placementName = this.classCode + "-" + this.rowLetter + this.slotNumber;
        }
    }
}
