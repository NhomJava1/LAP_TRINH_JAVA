package com.octapoint.core;

import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.PortalPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/credits")
public class CreditController {

    private final LedgerService ledgerService;

    public CreditController(LedgerService ledgerService) {
        this.ledgerService = ledgerService;
    }

    @GetMapping("/balance")
    public ResponseEntity<Map<String, Object>> getBalance(
            @RequestParam String customerId,
            @RequestParam(required = false) String tenantId,
            HttpServletRequest request) {
        PortalPrincipal principal = (PortalPrincipal) request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        String effectiveTenantId = (principal != null && principal.tenantId() != null)
                ? principal.tenantId()
                : null;
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("customerId", customerId);
        if (effectiveTenantId != null && !effectiveTenantId.isBlank()) {
            Map<String, Object> real = ledgerService.getBalance(effectiveTenantId.trim(), customerId);
            Number bal = (Number) real.get("balance");
            dto.put("balance", bal != null ? bal.intValue() : 0);
            String st = String.valueOf(real.get("settlementStatus"));
            dto.put("settlementStatus", st);
        } else {
            dto.put("balance", 0);
            dto.put("settlementStatus", "SETTLED");
        }
        return ResponseEntity.ok(dto);
    }
}
