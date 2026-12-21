package com.automation.demo.repository;

import com.automation.demo.entity.AssignmentEntityType;
import com.automation.demo.entity.AssignmentHistory;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AssignmentHistoryRepository extends JpaRepository<AssignmentHistory, Long> {

    List<AssignmentHistory> findByEntityTypeAndEntityIdOrderByCreatedAtDesc(
            AssignmentEntityType entityType, Long entityId);
}
