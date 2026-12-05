package com.octapoint.core.portal;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.octapoint.core.audit.AuditService;
import com.octapoint.core.chain.TestChainClientConfiguration;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.tenant.TenantService;
import com.octapoint.core.tenant.TenantStatus;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestChainClientConfiguration.class)
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:octapoint_page_export_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1")
class TransactionPaginationExportTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private TenantService tenantService;

    @Autowired
    private LedgerService ledgerService;

    @Autowired
    private AuditService auditService;

    @Test
    void paginatesTransactionsAndSanitizesCsvFormulaExports() throws Exception {
        MvcResult reg = mockMvc.perform(post("/api/portal/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "businessName", "Export Mart",
                                "name", "Export Owner",
                                "email", "export@test.io",
                                "password", "Secret123!"
                        ))))
                .andExpect(status().isCreated())
                .andReturn();
        String tenantId = objectMapper.readTree(reg.getResponse().getContentAsString()).get("tenantId").asText();
        tenantService.updateStatus(tenantId, TenantStatus.APPROVED);

        ledgerService.issue(tenantId, "=CMD()", "ORD_1", 10_000L, "exp-1", "owner");
        ledgerService.issue(tenantId, "C_NORMAL", "ORD_2", 20_000L, "exp-2", "owner");
        ledgerService.redeem(tenantId, "C_NORMAL", "ORD_3", 5L, "exp-3", "owner");
        auditService.log(tenantId, "owner", "MERCHANT", "TEST_ACTION", "TEST", "=SUM(A1)", "SUCCESS", "+1+1", "corr");

        String token = login("export@test.io", "Secret123!");
        String adminToken = login("admin@octapoint.io", "admin123");

        mockMvc.perform(get("/api/portal/transactions/page?page=0&size=2")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.hasNext").value(true));

        mockMvc.perform(get("/api/portal/transactions/page?type=REDEEM")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(1))
                .andExpect(jsonPath("$.items[0].type").value("REDEEM"));

        MvcResult csvRes = mockMvc.perform(get("/api/portal/transactions/export?format=csv")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        String txCsv = csvRes.getResponse().getContentAsString();
        assertTrue(txCsv.contains("'=CMD()"));

        MvcResult auditCsvRes = mockMvc.perform(get("/api/admin/audit-logs/export?format=csv&tenantId=" + tenantId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andReturn();
        String auditCsv = auditCsvRes.getResponse().getContentAsString();
        assertTrue(auditCsv.contains("'=SUM(A1)"));
        assertTrue(auditCsv.contains("'+1+1"));
    }

    private String login(String email, String password) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/portal/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("email", email, "password", password))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString()).get("token").asText();
    }
}
