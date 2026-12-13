package com.tradepulse.tradepulse.dto;

import java.math.BigDecimal;
import java.util.List;

public record AnalyticsSummaryResponse(
        BigDecimal portfolioReturnPercent,
        BigDecimal realizedPnl,
        BigDecimal unrealizedPnl,
        long totalTradesCount,
        BigDecimal winRatePercent,
        List<PortfolioAllocation> allocation) {
}
