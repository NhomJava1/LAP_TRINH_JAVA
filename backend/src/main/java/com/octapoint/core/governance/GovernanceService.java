package com.octapoint.core.governance;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.ChainClient;
import com.octapoint.core.chain.ChainTenantPolicyResult;
import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.TenantDowngradeGuard;
import com.octapoint.core.tenant.TenantRule;
import com.octapoint.core.tenant.TenantService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class GovernanceService {

    public record ModuleCatalogItem(String code, String name, String version, String description, boolean defaultDeployed) {}

    private static final List<ModuleCatalogItem> CATALOG = List.of(
            new ModuleCatalogItem("CORE_LEDGER", "Core Credit Ledger & Outbox", "2.0.0",
                    "PostgreSQL ledger with idempotency and async Sui settlement.", true),
            new ModuleCatalogItem("EXPIRY_LOTS", "Credit Lot Expiry Engine", "1.0.0",
                    "FEFO lot consumption and automatic EXPIRE ledger/chain events.", true),
            new ModuleCatalogItem("CAMPAIGNS", "Loyalty Multiplier Campaigns", "1.0.0",
                    "Scheduled promotional multipliers with budget and per-customer caps.", true),
            new ModuleCatalogItem("FRAUD_HOLD", "Proactive Anti-Fraud Hold & Review", "1.0.0",
                    "Pre-commit hold queue with human release/reject/dismiss workflow.", false),
            new ModuleCatalogItem("OFFLINE_POS", "Offline POS Snapshot & Sync", "1.0.0",
                    "Signed device snapshots, spend caps, and conflict-safe batch sync.", false),
            new ModuleCatalogItem("AUDIT_WALRUS_SEAL", "Walrus + Seal Encrypted Audit Evidence", "1.0.0",
                    "Encrypted ledger/invoice evidence bundles anchored on Sui and Walrus.", false),
            new ModuleCatalogItem("ONCHAIN_POLICY", "Move TenantCap & TenantPolicy Enforcement", "2.0.0",
                    "On-chain capability and rule enforcement on Sui Move.", false),
            new ModuleCatalogItem("ONCHAIN_SETTLEMENT", "Sui On-Chain Credit Settlement", "1.0.0",
                    "Automatic Sui Move CreditAccount settlement and reconciliation.", false),
            new ModuleCatalogItem("AI_MCP", "OctaPoint MCP AI Agent Integration", "1.0.0",
                    "Model Context Protocol read/prompt and confirmed write tools.", false)
    );

    private static final Map<String, ModuleCatalogItem> CATALOG_BY_CODE = CATALOG.stream()
            .collect(Collectors.toMap(ModuleCatalogItem::code, c -> c));

    private static final List<String> ROLES = List.of("ADMIN", "MERCHANT", "STAFF");
    private static final List<String> PERMISSIONS = List.of(
            "VIEW_DASHBOARD",
            "VIEW_HISTORY",
            "CREATE_TRANSACTION",
            "MANAGE_API_KEYS",
            "MANAGE_RULES",
            "MANAGE_CAMPAIGNS",
            "MANAGE_BILLING",
            "REVIEW_FRAUD",
            "MANAGE_AUDIT_EVIDENCE",
            "MANAGE_OFFLINE",
            "MANAGE_STAFF"
    );

    private static final Set<String> STAFF_DEFAULT_PERMISSIONS = Set.of("VIEW_DASHBOARD", "VIEW_HISTORY");
    private static final Set<String> MERCHANT_DEFAULT_PERMISSIONS = Set.of(
            "VIEW_DASHBOARD", "VIEW_HISTORY", "CREATE_TRANSACTION", "MANAGE_API_KEYS",
            "MANAGE_RULES", "MANAGE_CAMPAIGNS", "MANAGE_BILLING", "REVIEW_FRAUD",
            "MANAGE_AUDIT_EVIDENCE", "MANAGE_OFFLINE", "MANAGE_STAFF");

    private final TenantModuleRepository moduleRepository;
    private final TenantRolePermissionRepository permissionRepository;
    private final TenantService tenantService;
    private final ChainClient chainClient;
    private final AuditService auditService;
    private final Optional<TenantDowngradeGuard> downgradeGuard;

    @Value("${app.settlement.plan-gating-enabled:true}")
    private boolean planGatingEnabled = true;

    public GovernanceService(
            TenantModuleRepository moduleRepository,
            TenantRolePermissionRepository permissionRepository,
            TenantService tenantService,
            ChainClient chainClient,
            AuditService auditService,
            Optional<TenantDowngradeGuard> downgradeGuard) {
        this.moduleRepository = moduleRepository;
        this.permissionRepository = permissionRepository;
        this.tenantService = tenantService;
        this.chainClient = chainClient;
        this.auditService = auditService;
        this.downgradeGuard = downgradeGuard;
    }

    public boolean isOnchainSettlementEnabled(com.octapoint.core.tenant.Tenant tenant) {
        if (tenant == null) {
            return false;
        }
        if (!planGatingEnabled) {
            return true;
        }
        return moduleRepository.findByTenantIdAndModuleCode(tenant.getId(), "ONCHAIN_SETTLEMENT")
                .map(mod -> {
                    String status = mod.getStatus();
                    if ("DEPLOYED".equalsIgnoreCase(status)) {
                        return true;
                    }
                    if ("DISABLED".equalsIgnoreCase(status)) {
                        return false;
                    }
                    return isOnchainPlanDefault(tenant.getSubscriptionPlan());
                })
                .orElseGet(() -> isOnchainPlanDefault(tenant.getSubscriptionPlan()));
    }

    private boolean isOnchainPlanDefault(String plan) {
        return "GROWTH".equalsIgnoreCase(plan) || "ENTERPRISE".equalsIgnoreCase(plan);
    }

    public List<Map<String, Object>> listTenantModules(String tenantId) {
        tenantService.getTenant(tenantId);
        Map<String, TenantModule> persisted = moduleRepository.findByTenantId(tenantId).stream()
                .collect(Collectors.toMap(TenantModule::getModuleCode, m -> m));
        return buildModuleDtos(tenantId, persisted);
    }

    public List<Map<String, Object>> listAllTenantsModules(String tenantFilter) {
        if (tenantFilter != null && !tenantFilter.isBlank()) {
            return listTenantModules(tenantFilter.trim());
        }
        Map<String, Map<String, TenantModule>> byTenant = new LinkedHashMap<>();
        for (TenantModule mod : moduleRepository.findAll()) {
            byTenant.computeIfAbsent(mod.getTenantId(), k -> new LinkedHashMap<>())
                    .put(mod.getModuleCode(), mod);
        }
        return tenantService.listTenants().stream()
                .flatMap(t -> buildModuleDtos(t.getId(), byTenant.getOrDefault(t.getId(), Map.of())).stream())
                .toList();
    }

    private List<Map<String, Object>> buildModuleDtos(String tenantId, Map<String, TenantModule> persisted) {
        return CATALOG.stream().map(item -> {
            TenantModule mod = persisted.get(item.code());
            Map<String, Object> dto = new LinkedHashMap<>();
            dto.put("tenantId", tenantId);
            dto.put("moduleCode", item.code());
            dto.put("name", item.name());
            dto.put("moduleVersion", mod != null ? mod.getModuleVersion() : item.version());
            dto.put("description", item.description());
            dto.put("status", mod != null ? mod.getStatus() : (item.defaultDeployed() ? "DEPLOYED" : "AVAILABLE"));
            dto.put("suiPolicyObjectId", mod != null ? mod.getSuiPolicyObjectId() : null);
            dto.put("suiCapObjectId", mod != null ? mod.getSuiCapObjectId() : null);
            dto.put("requestedBy", mod != null ? mod.getRequestedBy() : null);
            dto.put("approvedBy", mod != null ? mod.getApprovedBy() : null);
            dto.put("deployedAt", mod != null && mod.getDeployedAt() != null ? mod.getDeployedAt().toString() : null);
            dto.put("updatedAt", mod != null && mod.getUpdatedAt() != null ? mod.getUpdatedAt().toString() : null);
            return dto;
        }).toList();
    }

    @Transactional
    public Map<String, Object> requestModule(String tenantId, String moduleCodeRaw, String actor) {
        ModuleCatalogItem item = requireCatalogItem(moduleCodeRaw);
        tenantService.getTenant(tenantId);

        TenantModule mod = moduleRepository.findByTenantIdAndModuleCode(tenantId, item.code())
                .orElseGet(() -> newModule(tenantId, item));
        if ("DEPLOYED".equals(mod.getStatus())) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "MODULE_ALREADY_DEPLOYED",
                    "Module " + item.code() + " is already deployed for this tenant");
        }
        mod.setStatus("REQUESTED");
        mod.setRequestedBy(actor);
        moduleRepository.save(mod);

        auditService.log(tenantId, actor, "MERCHANT", "MODULE_REQUESTED", "TENANT_MODULE",
                mod.getId(), "SUCCESS", "Requested module " + item.code() + " v" + item.version(), null);
        return listTenantModules(tenantId).stream()
                .filter(m -> item.code().equals(m.get("moduleCode")))
                .findFirst().orElseThrow();
    }

    @Transactional
    public Map<String, Object> approveAndDeployModule(String tenantId, String moduleCodeRaw, String adminActor) {
        ModuleCatalogItem item = requireCatalogItem(moduleCodeRaw);
        tenantService.getTenant(tenantId);

        TenantModule mod = moduleRepository.findByTenantIdAndModuleCode(tenantId, item.code())
                .orElseGet(() -> newModule(tenantId, item));

        if ("ONCHAIN_POLICY".equals(item.code())) {
            TenantRule rule = tenantService.getOrCreateRule(tenantId);
            int silverBps = rule.getSilverMultiplier() != null
                    ? rule.getSilverMultiplier().multiply(BigDecimal.valueOf(10_000)).intValue() : 12_000;
            int goldBps = rule.getGoldMultiplier() != null
                    ? rule.getGoldMultiplier().multiply(BigDecimal.valueOf(10_000)).intValue() : 15_000;
            long maxSingleIssue = rule.getHighSingleIssueThreshold() != null ? rule.getHighSingleIssueThreshold() : 0L;
            ChainTenantPolicyResult chainRes = chainClient.provisionTenantPolicy(
                    tenantId,
                    rule.getEarnVndPerPoint(),
                    rule.getRedeemValueVndPerPoint(),
                    maxSingleIssue,
                    rule.getPointExpiryDays(),
                    rule.getSilverThresholdPoints(),
                    rule.getGoldThresholdPoints(),
                    silverBps,
                    goldBps);
            mod.setSuiCapObjectId(chainRes.capObjectId());
            mod.setSuiPolicyObjectId(chainRes.policyObjectId());
        }

        mod.setModuleVersion(item.version());
        mod.setStatus("DEPLOYED");
        mod.setApprovedBy(adminActor);
        mod.setDeployedAt(Instant.now());
        moduleRepository.save(mod);

        auditService.log(tenantId, adminActor, "ADMIN", "MODULE_DEPLOYED", "TENANT_MODULE",
                mod.getId(), "SUCCESS", "Deployed module " + item.code() + " v" + item.version(), null);
        return listTenantModules(tenantId).stream()
                .filter(m -> item.code().equals(m.get("moduleCode")))
                .findFirst().orElseThrow();
    }

    @Transactional
    public Map<String, Object> disableModule(String tenantId, String moduleCodeRaw, String adminActor) {
        ModuleCatalogItem item = requireCatalogItem(moduleCodeRaw);
        tenantService.getTenant(tenantId);
        if ("ONCHAIN_SETTLEMENT".equals(item.code())
                && downgradeGuard.map(guard -> guard.hasOnchainAccountsOrSettlements(tenantId)).orElse(false)) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "ONCHAIN_ACCOUNTS_EXIST",
                    "Cannot disable on-chain settlement while on-chain accounts or settled transactions exist");
        }

        TenantModule mod = moduleRepository.findByTenantIdAndModuleCode(tenantId, item.code())
                .orElseGet(() -> newModule(tenantId, item));
        mod.setStatus("DISABLED");
        mod.setApprovedBy(adminActor);
        moduleRepository.save(mod);

        auditService.log(tenantId, adminActor, "ADMIN", "MODULE_DISABLED", "TENANT_MODULE",
                mod.getId(), "SUCCESS", "Disabled module " + item.code(), null);
        return listTenantModules(tenantId).stream()
                .filter(m -> item.code().equals(m.get("moduleCode")))
                .findFirst().orElseThrow();
    }

    public Map<String, Object> getRbacMatrix(String tenantId) {
        String cleanTenant = tenantId != null && !tenantId.isBlank() ? tenantId.trim() : null;
        if (cleanTenant != null) {
            tenantService.getTenant(cleanTenant);
        }

        Map<String, Boolean> overrides = new LinkedHashMap<>();
        if (cleanTenant != null) {
            for (TenantRolePermission p : permissionRepository.findByTenantId(cleanTenant)) {
                overrides.put(p.getRoleName() + ":" + p.getPermissionCode(), p.isGranted());
            }
        }

        Map<String, Map<String, Boolean>> matrix = new LinkedHashMap<>();
        for (String role : ROLES) {
            Map<String, Boolean> rolePerms = new LinkedHashMap<>();
            for (String perm : PERMISSIONS) {
                boolean defaultVal = switch (role) {
                    case "ADMIN" -> true;
                    case "MERCHANT" -> MERCHANT_DEFAULT_PERMISSIONS.contains(perm);
                    default -> STAFF_DEFAULT_PERMISSIONS.contains(perm);
                };
                rolePerms.put(perm, overrides.getOrDefault(role + ":" + perm, defaultVal));
            }
            matrix.put(role, rolePerms);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("tenantId", cleanTenant);
        res.put("roles", ROLES);
        res.put("permissions", PERMISSIONS);
        res.put("matrix", matrix);
        return res;
    }

    @Transactional
    public Map<String, Object> updateRolePermission(
            String tenantId, String roleNameRaw, String permissionCodeRaw, boolean granted, String actor) {
        if (tenantId == null || tenantId.isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_TENANT_ID", "tenantId is required");
        }
        tenantService.getTenant(tenantId.trim());
        String role = roleNameRaw != null ? roleNameRaw.trim().toUpperCase() : "";
        String perm = permissionCodeRaw != null ? permissionCodeRaw.trim().toUpperCase() : "";
        if (!ROLES.contains(role) || "ADMIN".equals(role)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_ROLE",
                    "Editable roles: MERCHANT, STAFF");
        }
        if (!PERMISSIONS.contains(perm)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_PERMISSION",
                    "Unknown permission code: " + perm);
        }

        TenantRolePermission entity = permissionRepository
                .findByTenantIdAndRoleNameAndPermissionCode(tenantId.trim(), role, perm)
                .orElseGet(() -> {
                    TenantRolePermission p = new TenantRolePermission();
                    p.setId("trp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
                    p.setTenantId(tenantId.trim());
                    p.setRoleName(role);
                    p.setPermissionCode(perm);
                    return p;
                });
        entity.setGranted(granted);
        permissionRepository.save(entity);

        auditService.log(tenantId.trim(), actor, "ADMIN", "RBAC_PERMISSION_UPDATED",
                "RBAC", role + ":" + perm, "SUCCESS", "granted=" + granted, null);
        return getRbacMatrix(tenantId.trim());
    }

    private ModuleCatalogItem requireCatalogItem(String moduleCodeRaw) {
        String code = moduleCodeRaw != null ? moduleCodeRaw.trim().toUpperCase() : "";
        ModuleCatalogItem item = CATALOG_BY_CODE.get(code);
        if (item == null) {
            throw new ApiException(HttpStatus.NOT_FOUND.value(), "MODULE_NOT_FOUND",
                    "Unknown module code: " + moduleCodeRaw);
        }
        return item;
    }

    private TenantModule newModule(String tenantId, ModuleCatalogItem item) {
        TenantModule mod = new TenantModule();
        mod.setId("tmod_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        mod.setTenantId(tenantId);
        mod.setModuleCode(item.code());
        mod.setModuleVersion(item.version());
        mod.setStatus(item.defaultDeployed() ? "DEPLOYED" : "AVAILABLE");
        return mod;
    }
}
