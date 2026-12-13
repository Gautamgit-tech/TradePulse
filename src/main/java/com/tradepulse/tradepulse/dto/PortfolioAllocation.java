package com.tradepulse.tradepulse.dto;

import java.math.BigDecimal;

public record PortfolioAllocation(
        String symbol,
        String productType,
        BigDecimal currentValue,
        BigDecimal allocationPercent) {
}
