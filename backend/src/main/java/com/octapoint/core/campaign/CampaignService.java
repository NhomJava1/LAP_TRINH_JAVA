package com.octapoint.core.campaign;

import com.octapoint.core.shared.ApiException;
import com.octapoint.core.tenant.TenantRepository;
import jakarta.persistence.EntityManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class CampaignService {

    private final CampaignRepository campaignRepository;
    private final CampaignGrantRepository grantRepository;
    private final TenantRepository tenantRepository;
    private final EntityManager entityManager;

    public CampaignService(CampaignRepository campaignRepository,
                           CampaignGrantRepository grantRepository,
                           TenantRepository tenantRepository,
                           EntityManager entityManager) {
        this.campaignRepository = campaignRepository;
        this.grantRepository = grantRepository;
        this.tenantRepository = tenantRepository;
        this.entityManager = entityManager;
    }

    @Transactional
    public Campaign create(String tenantId, CreateCampaignCommand command, Instant now) {
        if (tenantId == null || tenantId.isBlank() || !tenantRepository.existsById(tenantId)) {
            throw notFound();
        }
        if (command == null || command.name() == null || command.name().isBlank()
                || now == null || command.startsAt() == null || command.endsAt() == null
                || !command.startsAt().isBefore(command.endsAt())
                || command.totalBudgetPoints() <= 0 || command.perCustomerCapPoints() <= 0
                || command.perTransactionCapPoints() <= 0
                || command.multiplier() == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CAMPAIGN", "Campaign settings are invalid");
        }
        BigDecimal scaledMultiplier = command.multiplier().setScale(4, RoundingMode.HALF_UP);
        if (scaledMultiplier.compareTo(BigDecimal.ONE) <= 0
                || scaledMultiplier.compareTo(new BigDecimal("100.0000")) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CAMPAIGN", "Campaign settings are invalid");
        }
        if (!command.startsAt().isAfter(now)) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CAMPAIGN",
                    "Campaign start time must be in the future");
        }

        Campaign campaign = new Campaign();
        campaign.setId("cmp_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24));
        campaign.setTenantId(tenantId);
        campaign.setName(command.name().trim());
        campaign.setStatus(CampaignStatus.DRAFT);
        campaign.setStartsAt(command.startsAt());
        campaign.setEndsAt(command.endsAt());
        campaign.setTotalBudgetPoints(command.totalBudgetPoints());
        campaign.setPerCustomerCapPoints(command.perCustomerCapPoints());
        campaign.setPerTransactionCapPoints(command.perTransactionCapPoints());
        campaign.setMultiplier(scaledMultiplier);
        campaign.setAudienceCustomerIds(command.audienceCustomerIds() == null ? List.of()
                : command.audienceCustomerIds().stream().filter(id -> id != null && !id.isBlank()).distinct().toList());
        campaign.setCreatedAt(now);
        campaign.setUpdatedAt(now);
        return campaignRepository.save(campaign);
    }

    @Transactional(readOnly = true)
    public Campaign get(String tenantId, String campaignId) {
        return campaignRepository.findByTenantIdAndId(tenantId, campaignId).orElseThrow(CampaignService::notFound);
    }

    @Transactional(readOnly = true)
    public List<Campaign> listByTenant(String tenantId) {
        return campaignRepository.findAllByTenantIdOrderByCreatedAtDesc(tenantId);
    }

    @Transactional
    public CampaignLifecycleResult advanceLifecycle(Instant now) {
        int completed = campaignRepository.completeExpired(now);
        int activated = campaignRepository.activateScheduled(now);
        return new CampaignLifecycleResult(activated, completed);
    }

    @Transactional
    public Campaign transition(String tenantId, String campaignId, CampaignStatus target, Instant now) {
        if (target == null || now == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CAMPAIGN_TRANSITION", "Target and time are required");
        }
        Campaign campaign = campaignRepository.findByTenantIdAndIdForUpdate(tenantId, campaignId)
                .orElseThrow(CampaignService::notFound);
        CampaignStatus current = campaign.getStatus();
        boolean valid = switch (target) {
            case SCHEDULED -> current == CampaignStatus.DRAFT && now.isBefore(campaign.getStartsAt());
            case ACTIVE -> current == CampaignStatus.SCHEDULED
                    && !now.isBefore(campaign.getStartsAt()) && now.isBefore(campaign.getEndsAt());
            case COMPLETED -> current == CampaignStatus.ACTIVE && !now.isBefore(campaign.getEndsAt());
            case CANCELLED -> current == CampaignStatus.DRAFT || current == CampaignStatus.SCHEDULED
                    || current == CampaignStatus.ACTIVE;
            case DRAFT -> false;
        };
        if (!valid) {
            throw new ApiException(HttpStatus.CONFLICT.value(), "INVALID_CAMPAIGN_TRANSITION",
                    "Campaign cannot transition from " + current + " to " + target + " at the requested time");
        }
        campaign.setStatus(target);
        campaign.setUpdatedAt(now);
        return campaignRepository.save(campaign);
    }

    @Transactional
    public CampaignEvaluation evaluateAndReserve(String tenantId, String customerId, long purchaseAmount,
                                                  long basePoints, String ledgerEntryId,
                                                  String idempotencyKey, Instant now) {
        if (tenantId == null || customerId == null || customerId.isBlank() || idempotencyKey == null
                || idempotencyKey.isBlank() || ledgerEntryId == null || ledgerEntryId.isBlank()
                || now == null || purchaseAmount < 0 || basePoints < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST.value(), "INVALID_CAMPAIGN_EVALUATION",
                    "Campaign evaluation parameters are invalid");
        }

        Campaign campaign = campaignRepository.findActiveForEvaluation(tenantId, now).stream()
                .filter(item -> item.getAudienceCustomerIds().isEmpty()
                        || item.getAudienceCustomerIds().contains(customerId))
                .findFirst().orElse(null);
        if (campaign == null) {
            return new CampaignEvaluation(0, List.of());
        }
        campaign = campaignRepository.findByTenantIdAndIdForUpdate(tenantId, campaign.getId())
                .orElseThrow(CampaignService::notFound);
        if (campaign.getStatus() != CampaignStatus.ACTIVE
                || now.isBefore(campaign.getStartsAt()) || !now.isBefore(campaign.getEndsAt())
                || (!campaign.getAudienceCustomerIds().isEmpty()
                    && !campaign.getAudienceCustomerIds().contains(customerId))) {
            return new CampaignEvaluation(0, List.of());
        }

        CampaignGrant existing = grantRepository.findByTenantIdAndIdempotencyKey(tenantId, idempotencyKey).orElse(null);
        if (existing != null) {
            if (!existing.getCampaignId().equals(campaign.getId()) || !existing.getCustomerId().equals(customerId)) {
                throw new ApiException(HttpStatus.CONFLICT.value(), "IDEMPOTENCY_KEY_REUSED",
                        "Campaign idempotency key was already used for a different operation");
            }
            return new CampaignEvaluation(existing.getBonusPoints(), List.of(existing));
        }

        long proposed = BigDecimal.valueOf(basePoints).multiply(campaign.getMultiplier().subtract(BigDecimal.ONE))
                .setScale(0, RoundingMode.DOWN).longValueExact();
        proposed = Math.min(proposed, campaign.getPerTransactionCapPoints());
        long alreadyForCustomer = grantRepository.sumBonusPointsForCustomer(tenantId, campaign.getId(), customerId);
        long customerRemaining = Math.max(0, campaign.getPerCustomerCapPoints() - alreadyForCustomer);
        long bonus = Math.min(proposed, customerRemaining);
        while (bonus > 0 && campaignRepository.reserveBudget(campaign.getId(), bonus) == 0) {
            entityManager.refresh(campaign);
            long campaignRemaining = Math.max(0, campaign.getTotalBudgetPoints() - campaign.getUsedBudgetPoints());
            bonus = Math.min(bonus, campaignRemaining);
        }

        CampaignGrant grant = new CampaignGrant();
        grant.setId("cgr_" + UUID.randomUUID().toString().replace("-", "").substring(0, 24));
        grant.setTenantId(tenantId);
        grant.setCampaignId(campaign.getId());
        grant.setCustomerId(customerId);
        grant.setLedgerEntryId(ledgerEntryId);
        grant.setIdempotencyKey(idempotencyKey);
        grant.setBasePoints(basePoints);
        grant.setBonusPoints(bonus);
        grant.setRuleVersion(campaign.getRuleVersion());
        grant.setCreatedAt(now);
        grantRepository.save(grant);

        return new CampaignEvaluation(bonus, List.of(grant));
    }

    private static ApiException notFound() {
        return new ApiException(HttpStatus.NOT_FOUND.value(), "CAMPAIGN_NOT_FOUND", "Campaign not found");
    }

    public record CampaignLifecycleResult(int activated, int completed) {
    }
}
