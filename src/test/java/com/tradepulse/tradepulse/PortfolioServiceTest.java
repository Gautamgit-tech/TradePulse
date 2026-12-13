package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.service.HoldingService;
import com.tradepulse.tradepulse.service.PortfolioService;
import com.tradepulse.tradepulse.service.TradingService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PortfolioServiceTest {

    @Test
    void valuesHoldingsAgainstCurrentAndPreviousClosePrices() {
        TradingService tradingService = mock(TradingService.class);
        HoldingService holdingService = mock(HoldingService.class);
        MarketDataProcessor marketDataProcessor = mock(MarketDataProcessor.class);
        when(tradingService.getOrCreateWallet("trader-1"))
                .thenReturn(new Wallet("trader-1", "INR", new BigDecimal("90000.00"), BigDecimal.ZERO));
        when(holdingService.getActiveHoldings("trader-1")).thenReturn(List.of(
                new Holding("trader-1", "INFY", new BigDecimal("2"),
                        new BigDecimal("100.00"), new BigDecimal("200.00"))));
        when(marketDataProcessor.getMarketQuotes()).thenReturn(List.of(
                new MarketDataProcessor.MarketQuote("INFY", "Infosys", Exchange.NSE,
                        new BigDecimal("120.00"), new BigDecimal("110.00"),
                        new BigDecimal("10.00"), new BigDecimal("9.09"), true)));
        PortfolioService portfolioService = new PortfolioService(
                tradingService, holdingService, marketDataProcessor);

        var portfolio = portfolioService.getPortfolio("trader-1");

        assertEquals(new BigDecimal("200.00"), portfolio.investedAmount());
        assertEquals(new BigDecimal("240.00"), portfolio.currentValue());
        assertEquals(new BigDecimal("40.00"), portfolio.totalReturns());
        assertEquals(new BigDecimal("20.00"), portfolio.oneDayReturns());
        assertEquals(1, portfolio.holdings().size());
        assertEquals(0, portfolio.positions().size());
    }
}
