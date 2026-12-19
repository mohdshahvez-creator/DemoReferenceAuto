package com.automation.demo.repository;

import com.automation.demo.entity.DemoDevice;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface DemoDeviceRepository extends JpaRepository<DemoDevice, Long> {

    Optional<DemoDevice> findByUdid(String udid);
}
