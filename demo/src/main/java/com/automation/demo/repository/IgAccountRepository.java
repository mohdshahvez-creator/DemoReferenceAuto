package com.automation.demo.repository;

import com.automation.demo.entity.AccountHealthStatus;
import com.automation.demo.entity.IgAccount;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface IgAccountRepository extends JpaRepository<IgAccount, Long> {

    Optional<IgAccount> findByUsernameIgnoreCase(String username);

    Optional<IgAccount> findByPlacementId(Long placementId);

    List<IgAccount> findByHealthStatus(AccountHealthStatus healthStatus);
}
