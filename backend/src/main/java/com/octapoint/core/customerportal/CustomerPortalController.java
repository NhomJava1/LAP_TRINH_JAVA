package com.octapoint.core.customerportal;

import com.octapoint.core.reward.RewardService;
import com.octapoint.core.security.CustomerPrincipal;
import com.octapoint.core.shared.ApiException;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/customer")
public class CustomerPortalController {

    private final CustomerWalletService customerWalletService;
    private final RewardService rewardService;

    public CustomerPortalController(
            CustomerWalletService customerWalletService,
            RewardService rewardService) {
        this.customerWalletService = customerWalletService;
        this.rewardService = rewardService;
    }

    @GetMapping("/wallet")
    public ResponseEntity<Map<String, Object>> getWallet(HttpServletRequest request) {
        CustomerPrincipal principal = requireCustomerPrincipal(request);
        return ResponseEntity.ok(customerWalletService.getWallet(principal));
    }

    @GetMapping("/transactions")
    public ResponseEntity<List<Map<String, Object>>> getTransactions(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size,
            HttpServletRequest request) {
        CustomerPrincipal principal = requireCustomerPrincipal(request);
        return ResponseEntity.ok(customerWalletService.getTransactions(principal, page, size));
    }

    @GetMapping("/rewards")
    public ResponseEntity<List<Map<String, Object>>> getRewards(HttpServletRequest request) {
        CustomerPrincipal principal = requireCustomerPrincipal(request);
        return ResponseEntity.ok(customerWalletService.listRewards(principal));
    }

    @GetMapping("/vouchers")
    public ResponseEntity<List<Map<String, Object>>> getVouchers(HttpServletRequest request) {
        CustomerPrincipal principal = requireCustomerPrincipal(request);
        return ResponseEntity.ok(customerWalletService.listVouchers(principal));
    }

    @PostMapping("/rewards/{rewardId}/redeem")
    public ResponseEntity<Map<String, Object>> redeemReward(
            @PathVariable String rewardId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            HttpServletRequest request) {
        CustomerPrincipal principal = requireCustomerPrincipal(request);
        return ResponseEntity.ok(rewardService.redeemReward(
                principal.tenantId(), principal.customerId(), rewardId, idempotencyKey));
    }

    private CustomerPrincipal requireCustomerPrincipal(HttpServletRequest request) {
        Object attr = request.getAttribute(CustomerPrincipal.REQUEST_ATTR);
        if (!(attr instanceof CustomerPrincipal principal)
                || principal.tenantId() == null
                || principal.tenantId().isBlank()
                || principal.customerId() == null
                || principal.customerId().isBlank()) {
            throw new ApiException(HttpStatus.UNAUTHORIZED.value(), "AUTH_REQUIRED",
                    "Customer authentication required");
        }
        return principal;
    }
}
