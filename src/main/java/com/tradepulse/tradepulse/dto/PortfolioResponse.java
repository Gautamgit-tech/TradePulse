package com.tradepulse.tradepulse.dto;

import java.math.BigDecimal;
import java.util.List;

public record PortfolioResponse(
        BigDecimal availableBalance,
        BigDecimal investedAmount,
        BigDecimal currentValue,
        BigDecimal totalReturns,
        BigDecimal oneDayReturns,
        List<PortfolioPosition> holdings,
        List<PortfolioPosition> positions) {
}
