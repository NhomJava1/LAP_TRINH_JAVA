package com.octapoint.core.campaign;

import com.octapoint.core.shared.ApiException;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
class CampaignServiceTest {

    private static final Instant START = Instant.parse("2026-01-01T00:00:00Z");
    private static final Instant END = Instant.parse("2026-02-01T00:00:00Z");

    @Autowired
    private CampaignService campaignService;

    @Autowired
    private TenantService tenantService;

    private String tenantId;

    @BeforeEach
    void createTenant() {
        String suffix = UUID.randomUUID().toString();
        Tenant tenant = tenantService.registerTenant("Campaign tenant", "campaign-" + suffix + "@test.io", "0900000001");
        tenantId = tenant.getId();
    }

    @Test
    void campaignLifecycleHonorsScheduledBoundaries() {
        Campaign campaign = createCampaign(tenantId, 1_000, 500, new BigDecimal("2.0"), List.of());

        assertEquals(CampaignStatus.DRAFT, campaign.getStatus());
        assertEquals(CampaignStatus.SCHEDULED,
                campaignService.transition(tenantId, campaign.getId(), CampaignStatus.SCHEDULED, START.minusSeconds(1)).getStatus());
        assertThrows(ApiException.class,
                () -> campaignService.transition(tenantId, campaign.getId(), CampaignStatus.ACTIVE, START.minusNanos(1)));
        assertEquals(CampaignStatus.ACTIVE,
                campaignService.transition(tenantId, campaign.getId(), CampaignStatus.ACTIVE, START).getStatus());
        assertThrows(ApiException.class,
                () -> campaignService.transition(tenantId, campaign.getId(), CampaignStatus.COMPLETED, END.minusNanos(1)));
        assertEquals(CampaignStatus.COMPLETED,
                campaignService.transition(tenantId, campaign.getId(), CampaignStatus.COMPLETED, END).getStatus());
    }

    @Test
    void scheduledCampaignsAdvanceAutomaticallyAtTheirStartAndEnd() {
        Campaign campaign = createCampaign(tenantId, 1_000, 500, new BigDecimal("2.0"), List.of());
        campaignService.transition(tenantId, campaign.getId(), CampaignStatus.SCHEDULED, START.minusSeconds(1));

        CampaignService.CampaignLifecycleResult started = campaignService.advanceLifecycle(START);
        org.junit.jupiter.api.Assertions.assertTrue(started.activated() >= 1);
        assertEquals(0, started.completed());
        assertEquals(CampaignStatus.ACTIVE, campaignService.get(tenantId, campaign.getId()).getStatus());

        CampaignService.CampaignLifecycleResult ended = campaignService.advanceLifecycle(END);
        assertEquals(0, ended.activated());
        org.junit.jupiter.api.Assertions.assertTrue(ended.completed() >= 1);
        assertEquals(CampaignStatus.COMPLETED, campaignService.get(tenantId, campaign.getId()).getStatus());
    }

    @Test
    void campaignReservationsRespectAudienceCustomerAndTotalCapsAndAreIdempotent() {
        Campaign campaign = createCampaign(tenantId, 120, 80, new BigDecimal("2.0"), List.of("customer-a", "customer-b"));
        activate(campaign);

        CampaignEvaluation first = campaignService.evaluateAndReserve(
                tenantId, "customer-a", 1_000, 100, "ledger-1", "idem-1", START);
        CampaignEvaluation perCustomerCapped = campaignService.evaluateAndReserve(
                tenantId, "customer-a", 1_000, 100, "ledger-2", "idem-2", START);
        CampaignEvaluation totalBudgetCapped = campaignService.evaluateAndReserve(
                tenantId, "customer-b", 1_000, 100, "ledger-3", "idem-3", START);
        CampaignEvaluation outsideAudience = campaignService.evaluateAndReserve(
                tenantId, "customer-c", 1_000, 100, "ledger-4", "idem-4", START);
        CampaignEvaluation idempotentRetry = campaignService.evaluateAndReserve(
                tenantId, "customer-b", 1_000, 100, "ledger-3-retry", "idem-3", START);

        assertEquals(80, first.bonusPoints());
        assertEquals(0, perCustomerCapped.bonusPoints());
        assertEquals(40, totalBudgetCapped.bonusPoints());
        assertEquals(0, outsideAudience.bonusPoints());
        assertEquals(40, idempotentRetry.bonusPoints());
        assertEquals(120, campaignService.get(tenantId, campaign.getId()).getUsedBudgetPoints());
        assertEquals(1, idempotentRetry.grants().size());
        assertEquals(1, idempotentRetry.grants().getFirst().getRuleVersion());
        assertEquals("ledger-3", idempotentRetry.grants().getFirst().getLedgerEntryId());
        assertThrows(ApiException.class, () -> campaignService.evaluateAndReserve(
                tenantId, "customer-a", 1_000, 100, "ledger-duplicate", "idem-3", START));
    }

    @Test
    void concurrentCampaignReservationsCannotExceedGlobalBudget() throws Exception {
        Campaign campaign = createCampaign(tenantId, 100, 100, new BigDecimal("2.0"), List.of());
        activate(campaign);

        int requests = 12;
        ExecutorService executor = Executors.newFixedThreadPool(requests);
        CountDownLatch ready = new CountDownLatch(requests);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<CampaignEvaluation>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < requests; i++) {
                int index = i;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    start.await();
                    return campaignService.evaluateAndReserve(
                            tenantId, "customer-" + index, 1_000, 100,
                            "ledger-concurrent-" + index, "idem-concurrent-" + index, START);
                }));
            }
            ready.await();
            start.countDown();

            long granted = 0;
            for (Future<CampaignEvaluation> future : futures) {
                granted += future.get().bonusPoints();
            }

            assertEquals(100, granted);
            assertEquals(100, campaignService.get(tenantId, campaign.getId()).getUsedBudgetPoints());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void creatingCampaignWithPastOrCurrentStartTimeIsRejected() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");

        ApiException past = assertThrows(ApiException.class, () -> campaignService.create(
                tenantId,
                new CreateCampaignCommand(
                        "Past start",
                        now.minusSeconds(1),
                        now.plusSeconds(3600),
                        1_000,
                        500,
                        new BigDecimal("2.0"),
                        100,
                        List.of()),
                now));
        assertEquals(400, past.getStatus());
        assertEquals("INVALID_CAMPAIGN", past.getErrorCode());

        ApiException current = assertThrows(ApiException.class, () -> campaignService.create(
                tenantId,
                new CreateCampaignCommand(
                        "Current start",
                        now,
                        now.plusSeconds(3600),
                        1_000,
                        500,
                        new BigDecimal("2.0"),
                        100,
                        List.of()),
                now));
        assertEquals(400, current.getStatus());
        assertEquals("INVALID_CAMPAIGN", current.getErrorCode());

        Campaign future = campaignService.create(
                tenantId,
                new CreateCampaignCommand(
                        "Future start",
                        now.plusSeconds(1),
                        now.plusSeconds(3600),
                        1_000,
                        500,
                        new BigDecimal("2.0"),
                        100,
                        List.of()),
                now);
        assertEquals(CampaignStatus.DRAFT, future.getStatus());
    }

    @Test
    void creatingCampaignRejectsMultiplierThatRoundsToOneAndAcceptsValidScale4Multiplier() {
        Instant now = Instant.parse("2026-06-01T12:00:00Z");

        ApiException roundsToOne = assertThrows(ApiException.class, () -> campaignService.create(
                tenantId,
                new CreateCampaignCommand(
                        "Rounds to one",
                        now.plusSeconds(60),
                        now.plusSeconds(3600),
                        1_000,
                        500,
                        new BigDecimal("1.00001"),
                        100,
                        List.of()),
                now));
        assertEquals(400, roundsToOne.getStatus());
        assertEquals("INVALID_CAMPAIGN", roundsToOne.getErrorCode());

        Campaign accepted = campaignService.create(
                tenantId,
                new CreateCampaignCommand(
                        "Valid scale 4",
                        now.plusSeconds(60),
                        now.plusSeconds(3600),
                        1_000,
                        500,
                        new BigDecimal("1.0001"),
                        100,
                        List.of()),
                now);
        assertEquals(CampaignStatus.DRAFT, accepted.getStatus());
        assertEquals(new BigDecimal("1.0001"), accepted.getMultiplier());
    }

    @Test
    void campaignReadsAndReservationsAreTenantScoped() {
        Campaign campaign = createCampaign(tenantId, 1_000, 500, new BigDecimal("2.0"), List.of());
        activate(campaign);
        String otherTenant = tenantService.registerTenant(
                "Other tenant", "other-" + UUID.randomUUID() + "@test.io", "0900000002").getId();

        assertThrows(ApiException.class, () -> campaignService.get(otherTenant, campaign.getId()));
        assertEquals(0, campaignService.evaluateAndReserve(
                otherTenant, "customer-a", 1_000, 100, "other-ledger-1", "other-idem-1", START).bonusPoints());
        assertEquals(0, campaignService.get(tenantId, campaign.getId()).getUsedBudgetPoints());
    }

    private Campaign createCampaign(
            String ownerTenantId,
            long totalBudget,
            long perCustomerCap,
            BigDecimal multiplier,
            List<String> audience) {
        return campaignService.create(ownerTenantId, new CreateCampaignCommand(
                "Summer multiplier",
                START,
                END,
                totalBudget,
                perCustomerCap,
                multiplier,
                100,
                audience), START.minusSeconds(10));
    }

    private void activate(Campaign campaign) {
        campaignService.transition(tenantId, campaign.getId(), CampaignStatus.SCHEDULED, START.minusSeconds(1));
        campaignService.transition(tenantId, campaign.getId(), CampaignStatus.ACTIVE, START);
    }
}
