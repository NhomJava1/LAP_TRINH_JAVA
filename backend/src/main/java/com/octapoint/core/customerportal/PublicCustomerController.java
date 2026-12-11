package com.octapoint.core.customerportal;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/public/c")
public class PublicCustomerController {

    private final CustomerWalletService customerWalletService;

    public PublicCustomerController(CustomerWalletService customerWalletService) {
        this.customerWalletService = customerWalletService;
    }

    @GetMapping("/{slug}")
    public ResponseEntity<Map<String, Object>> getStorefront(@PathVariable String slug) {
        return ResponseEntity.ok(customerWalletService.getPublicStorefront(slug));
    }
}
