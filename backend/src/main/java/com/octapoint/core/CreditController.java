package com.octapoint.core;

import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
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
        if (principal == null || principal.tenantId() == null || principal.tenantId().isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Portal authentication required");
        }
        String effectiveTenantId = principal.tenantId().trim();
        Map<String, Object> real = ledgerService.getBalance(effectiveTenantId, customerId);
        Number bal = (Number) real.get("balance");
        String st = String.valueOf(real.get("settlementStatus"));
        Map<String, Object> dto = new LinkedHashMap<>();
        dto.put("customerId", customerId);
        dto.put("balance", bal != null ? bal.intValue() : 0);
        dto.put("settlementStatus", st);
        return ResponseEntity.ok(dto);
    }
}
