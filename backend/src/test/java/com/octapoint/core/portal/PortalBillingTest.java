package com.octapoint.core.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerEntry;
import com.octapoint.core.ledger.LedgerEntryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
class PortalBillingTest {
    @Autowired private MockMvc mvc;
    @Autowired private ObjectMapper mapper;
    @Autowired private LedgerEntryRepository entries;

    @Test
    void billingCountsEveryTransactionInTheCurrentUtcMonthForThisTenant() throws Exception {
        String email = "billing-" + UUID.randomUUID() + "@test.io";
        String password = "BillingTest123!";
        var registration = mvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("businessName", "Billing test", "name", "Owner",
                                "email", email, "password", password))))
                .andExpect(status().isCreated()).andReturn();
        String tenant = mapper.readTree(registration.getResponse().getContentAsString()).get("tenantId").asText();
        var login = mvc.perform(post("/api/portal/auth/login").contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk()).andReturn();
        String token = mapper.readTree(login.getResponse().getContentAsString()).get("token").asText();
        YearMonth month = YearMonth.now(ZoneOffset.UTC);
        Instant start = month.atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        for (int i = 0; i < 125; i++) save(tenant, start.plusSeconds(i));
        save(tenant, start.minusSeconds(1));
        save(tenant, month.plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC).toInstant());
        save("another-tenant", start);

        mvc.perform(get("/api/portal/billing").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.monthlyTransactions").value(125))
                .andExpect(jsonPath("$.usageFeeVnd").value(62500))
                .andExpect(jsonPath("$.invoicePeriod").value(month.toString()));
    }

    private void save(String tenantId, Instant createdAt) {
        LedgerEntry entry = new LedgerEntry();
        entry.setId(UUID.randomUUID().toString());
        entry.setTenantId(tenantId);
        entry.setCustomerId("C1");
        entry.setType("ISSUE");
        entry.setAmount(BigDecimal.ONE);
        entry.setCreatedAt(createdAt);
        entries.save(entry);
    }
}
