package com.octapoint.core.campaign;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

public record CreateCampaignCommand(
        String name,
        Instant startsAt,
        Instant endsAt,
        long totalBudgetPoints,
        long perCustomerCapPoints,
        BigDecimal multiplier,
        long perTransactionCapPoints,
        List<String> audienceCustomerIds) {
}
