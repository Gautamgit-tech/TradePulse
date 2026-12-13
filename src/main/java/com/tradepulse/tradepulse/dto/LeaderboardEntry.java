package com.tradepulse.tradepulse.dto;

import java.math.BigDecimal;

public record LeaderboardEntry(
        int rank,
        String traderName,
        BigDecimal portfolioReturnPercent,
        BigDecimal realizedPnl,
        BigDecimal unrealizedPnl,
        long totalTradesCount,
        BigDecimal winRatePercent,
        boolean demo) {
}
