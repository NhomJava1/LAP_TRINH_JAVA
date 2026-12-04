package com.octapoint.core.portal;

import com.octapoint.core.audit.AuditService;
import com.octapoint.core.ledger.LedgerService;
import com.octapoint.core.security.PortalPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/portal/transactions")
public class PortalTransactionController {

    private final LedgerService ledgerService;
    private final AuditService auditService;

    public PortalTransactionController(LedgerService ledgerService, AuditService auditService) {
        this.ledgerService = ledgerService;
        this.auditService = auditService;
    }

    @PostMapping("/issue")
    public ResponseEntity<Map<String, Object>> issue(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody IssueRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        Map<String, Object> result = ledgerService.issue(
                principal.tenantId(), body.customerId(), body.orderId(), body.amountVnd(),
                idempotencyKey, principal.email());
        auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "CREDIT_ISSUE",
                "CUSTOMER", body.customerId(), "SUCCESS",
                "Issued " + result.get("pointsIssued") + " points through the portal",
                String.valueOf(result.get("transactionId")));
        return ResponseEntity.ok(result);
    }

    @PostMapping("/redeem")
    public ResponseEntity<Map<String, Object>> redeem(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody RedeemRequest body,
            HttpServletRequest request) {
        PortalPrincipal principal = requireMerchantOwner(request);
        try {
            Map<String, Object> result = ledgerService.redeem(
                    principal.tenantId(), body.customerId(), body.orderId(), body.pointsToRedeem(),
                    idempotencyKey, principal.email());
            auditService.log(principal.tenantId(), principal.email(), "MERCHANT", "CREDIT_REDEEM",
                    "CUSTOMER", body.customerId(), "SUCCESS",
                    "Redeemed " + body.pointsToRedeem() + " points through the portal",
                    String.valueOf(result.get("transactionId")));
            return ResponseEntity.ok(result);
        } catch (ApiException ex) {
            if (ex.getStatus() == HttpStatus.UNPROCESSABLE_ENTITY.value()) {
                auditService.log(principal.tenantId(), principal.email(), "MERCHANT",
                        "REDEEM_REJECTED_INSUFFICIENT_BALANCE", "CUSTOMER", body.customerId(),
                        "REJECTED", ex.getMessage(), null);
            }
            throw ex;
        }
    }

    private PortalPrincipal requireMerchantOwner(HttpServletRequest request) {
        Object attribute = request.getAttribute(PortalPrincipal.REQUEST_ATTR);
        if (!(attribute instanceof PortalPrincipal principal) || principal.tenantId() == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED", "Portal authentication required");
        }
        if (!"MERCHANT".equals(principal.role())) {
            throw new ApiException(HttpStatus.FORBIDDEN.value(), "FORBIDDEN_MERCHANT_OWNER_ONLY",
                    "Only the merchant owner can create credit transactions");
        }
        return principal;
    }

    public record IssueRequest(
            @NotBlank String customerId,
            @NotBlank String orderId,
            @NotNull @Positive Long amountVnd) {
    }

    public record RedeemRequest(
            @NotBlank String customerId,
            @NotBlank String orderId,
            @NotNull @Positive Long pointsToRedeem) {
    }
}
