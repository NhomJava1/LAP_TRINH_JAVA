package com.octapoint.core.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TenantModuleRepository extends JpaRepository<TenantModule, String> {
    List<TenantModule> findByTenantId(String tenantId);
    Optional<TenantModule> findByTenantIdAndModuleCode(String tenantId, String moduleCode);
}
