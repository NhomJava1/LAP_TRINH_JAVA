package com.octapoint.core.evidence;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface AuditEvidenceBundleRepository extends JpaRepository<AuditEvidenceBundle, String> {
    List<AuditEvidenceBundle> findTop50ByTenantIdOrderByCreatedAtDesc(String tenantId);
    List<AuditEvidenceBundle> findTop50ByOrderByCreatedAtDesc();
}
