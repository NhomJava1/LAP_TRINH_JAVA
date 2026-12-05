package com.octapoint.core.audit;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Service
public class AuditService {

    private final AuditLogRepository auditLogRepository;

    public AuditService(AuditLogRepository auditLogRepository) {
        this.auditLogRepository = auditLogRepository;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void log(
            String tenantId,
            String actor,
            String actorRole,
            String action,
            String targetType,
            String targetId,
            String result,
            String details,
            String correlationId) {
        auditLogRepository.save(buildEntry(tenantId, actor, actorRole, action, targetType, targetId, result, details, correlationId));
    }

    @Async
    public void logAsync(
            String tenantId,
            String actor,
            String actorRole,
            String action,
            String targetType,
            String targetId,
            String result,
            String details,
            String correlationId) {
        auditLogRepository.save(buildEntry(tenantId, actor, actorRole, action, targetType, targetId, result, details, correlationId));
    }

    private AuditLog buildEntry(
            String tenantId,
            String actor,
            String actorRole,
            String action,
            String targetType,
            String targetId,
            String result,
            String details,
            String correlationId) {
        AuditLog entry = new AuditLog();
        entry.setId("aud_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        entry.setTenantId(tenantId);
        entry.setActor(actor != null ? actor : "system");
        entry.setActorRole(actorRole);
        entry.setAction(action);
        entry.setTargetType(targetType);
        entry.setTargetId(targetId);
        entry.setResult(result);
        entry.setDetails(details);
        entry.setCorrelationId(correlationId != null ? correlationId : UUID.randomUUID().toString());
        return entry;
    }

    public List<AuditLog> listAllRecent() {
        return auditLogRepository.findTop100ByOrderByCreatedAtDesc();
    }

    public List<AuditLog> listByTenant(String tenantId) {
        return auditLogRepository.findTop100ByTenantIdOrderByCreatedAtDesc(tenantId);
    }

    public List<AuditLog> filterForExport(String tenantId, Instant from, Instant to) {
        Specification<AuditLog> spec = (root, query, cb) -> {
            List<jakarta.persistence.criteria.Predicate> predicates = new ArrayList<>();
            if (tenantId != null && !tenantId.isBlank()) {
                predicates.add(cb.equal(root.get("tenantId"), tenantId.trim()));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("createdAt"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("createdAt"), to));
            }
            return cb.and(predicates.toArray(new jakarta.persistence.criteria.Predicate[0]));
        };
        return auditLogRepository.findAll(spec, Sort.by(Sort.Direction.DESC, "createdAt"));
    }
}
