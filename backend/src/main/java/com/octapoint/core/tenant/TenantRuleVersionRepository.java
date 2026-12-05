package com.octapoint.core.tenant;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TenantRuleVersionRepository extends JpaRepository<TenantRuleVersion, String> {
    List<TenantRuleVersion> findByTenantIdOrderByVersionDesc(String tenantId);
}
