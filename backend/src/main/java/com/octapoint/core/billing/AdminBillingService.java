package com.octapoint.core.billing;

import com.octapoint.core.tenant.Tenant;
import com.octapoint.core.tenant.TenantService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

@Service
public class AdminBillingService {

    private final StripeBillingProperties properties;
    private final StripeBillingAccountRepository accountRepository;
    private final StripeBillingInvoiceRepository invoiceRepository;
    private final StripeBillingPaymentRepository paymentRepository;
    private final TenantService tenantService;

    public AdminBillingService(
            StripeBillingProperties properties,
            StripeBillingAccountRepository accountRepository,
            StripeBillingInvoiceRepository invoiceRepository,
            StripeBillingPaymentRepository paymentRepository,
            TenantService tenantService) {
        this.properties = properties;
        this.accountRepository = accountRepository;
        this.invoiceRepository = invoiceRepository;
        this.paymentRepository = paymentRepository;
        this.tenantService = tenantService;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> overview() {
        List<StripeBillingPayment> payments = paymentRepository.findAll();
        Map<String, Long> collectedByCurrency = new TreeMap<>();
        long succeededCount = 0L;
        long failedCount = 0L;
        for (StripeBillingPayment p : payments) {
            if ("succeeded".equalsIgnoreCase(p.getStatus())) {
                succeededCount++;
                String cur = p.getCurrency() != null ? p.getCurrency().toLowerCase() : "usd";
                collectedByCurrency.merge(cur, p.getAmountMinor(), Long::sum);
            } else if ("failed".equalsIgnoreCase(p.getStatus())) {
                failedCount++;
            }
        }

        List<StripeBillingInvoice> invoices = invoiceRepository.findAll();
        Map<String, Long> invoiceCountsByStatus = new TreeMap<>();
        for (StripeBillingInvoice inv : invoices) {
            String st = inv.getStatus() != null ? inv.getStatus().toLowerCase() : "unknown";
            invoiceCountsByStatus.merge(st, 1L, Long::sum);
        }

        List<StripeBillingAccount> accounts = accountRepository.findAll();
        Map<String, Long> subscriptionCounts = new TreeMap<>();
        for (StripeBillingAccount acc : accounts) {
            String st = acc.getSubscriptionStatus() != null ? acc.getSubscriptionStatus() : "NOT_SUBSCRIBED";
            subscriptionCounts.merge(st, 1L, Long::sum);
        }

        Map<String, Object> res = new LinkedHashMap<>();
        res.put("provider", properties.isCheckoutConfigured() ? "STRIPE" : "UNAVAILABLE");
        res.put("collectedRevenueByCurrencyMinor", collectedByCurrency);
        res.put("succeededPaymentsCount", succeededCount);
        res.put("failedPaymentsCount", failedCount);
        res.put("invoiceCountsByStatus", invoiceCountsByStatus);
        res.put("subscriptionStatusCounts", subscriptionCounts);
        res.put("totalSubscribedAccounts", accounts.size());
        return res;
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listTenantBilling() {
        Map<String, StripeBillingAccount> accountMap = accountRepository.findAll().stream()
                .collect(Collectors.toMap(StripeBillingAccount::getTenantId, a -> a, (a, b) -> a));
        Map<String, Long> paidByTenant = paymentRepository.findAll().stream()
                .filter(p -> "succeeded".equalsIgnoreCase(p.getStatus()))
                .collect(Collectors.groupingBy(StripeBillingPayment::getTenantId,
                        Collectors.summingLong(StripeBillingPayment::getAmountMinor)));
        Map<String, String> currencyByTenant = paymentRepository.findAll().stream()
                .filter(p -> "succeeded".equalsIgnoreCase(p.getStatus()) && p.getCurrency() != null)
                .collect(Collectors.toMap(StripeBillingPayment::getTenantId,
                        p -> p.getCurrency().toLowerCase(), (a, b) -> a));

        List<Tenant> tenants = tenantService.listTenants();
        return tenants.stream().map(t -> {
            StripeBillingAccount acc = accountMap.get(t.getId());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tenantId", t.getId());
            row.put("tenantName", t.getName());
            row.put("tenantStatus", t.getStatus());
            row.put("plan", acc != null ? acc.getSubscriptionPlan() : t.getSubscriptionPlan());
            row.put("subscriptionStatus", acc != null ? acc.getSubscriptionStatus() : "NOT_SUBSCRIBED");
            row.put("latestInvoiceId", acc != null ? acc.getLatestInvoiceId() : null);
            row.put("currentPeriodEnd", acc != null && acc.getCurrentPeriodEnd() != null
                    ? acc.getCurrentPeriodEnd().toString() : null);
            row.put("collectedMinor", paidByTenant.getOrDefault(t.getId(), 0L));
            row.put("currency", currencyByTenant.getOrDefault(t.getId(), "usd"));
            return row;
        }).toList();
    }
}
