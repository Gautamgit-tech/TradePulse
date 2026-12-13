package com.tradepulse.tradepulse.dto;

import com.tradepulse.tradepulse.model.ProductType;

import java.math.BigDecimal;

public record PortfolioPosition(
        String symbol,
        String companyName,
        ProductType productType,
        BigDecimal quantity,
        BigDecimal averageBuyPrice,
        BigDecimal lastPrice,
        BigDecimal investedAmount,
        BigDecimal currentValue,
        BigDecimal totalReturns,
        BigDecimal oneDayReturns) {
}
