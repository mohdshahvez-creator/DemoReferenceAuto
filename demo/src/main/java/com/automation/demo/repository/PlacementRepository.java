package com.automation.demo.repository;

import com.automation.demo.entity.Placement;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PlacementRepository extends JpaRepository<Placement, Long> {

    Optional<Placement> findByPlacementNameIgnoreCase(String placementName);

    Optional<Placement> findByClassCodeAndRowLetterAndSlotNumber(String classCode, String rowLetter, short slotNumber);

    Optional<Placement> findByDeviceId(Long deviceId);

    List<Placement> findByClassCodeOrderByRowLetterAscSlotNumberAsc(String classCode);
}
