package com.octapoint.core.governance;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface TenantRolePermissionRepository extends JpaRepository<TenantRolePermission, String> {
    List<TenantRolePermission> findByTenantId(String tenantId);
    Optional<TenantRolePermission> findByTenantIdAndRoleNameAndPermissionCode(
            String tenantId, String roleName, String permissionCode);
}
