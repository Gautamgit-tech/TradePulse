package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.controller.ApiExceptionHandler;
import com.tradepulse.tradepulse.controller.VersionedTradingController;
import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.OrderSide;
import com.tradepulse.tradepulse.model.OrderStatus;
import com.tradepulse.tradepulse.model.OrderType;
import com.tradepulse.tradepulse.service.PortfolioService;
import com.tradepulse.tradepulse.service.TradingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class VersionedTradingControllerTest {

    private MarketDataProcessor marketDataProcessor;
    private TradingService tradingService;
    private PortfolioService portfolioService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        marketDataProcessor = mock(MarketDataProcessor.class);
        tradingService = mock(TradingService.class);
        portfolioService = mock(PortfolioService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(new VersionedTradingController(
                        marketDataProcessor, tradingService, portfolioService))
                .setControllerAdvice(new ApiExceptionHandler())
                .build();
    }

    @Test
    void returnsSupportedQuotesAndChartReadyCandles() throws Exception {
        when(marketDataProcessor.getMarketQuotes()).thenReturn(List.of(
                new MarketDataProcessor.MarketQuote("INFY", "Infosys", Exchange.NSE,
                        new BigDecimal("1760.00"), new BigDecimal("1750.00"),
                        new BigDecimal("10.00"), new BigDecimal("0.57"), true)));
        when(marketDataProcessor.getRecentCandles("BINANCE:BTCUSDT", "1W")).thenReturn(List.of(
                new MarketDataProcessor.MarketCandle(1_700_000_000L,
                        new BigDecimal("1"), new BigDecimal("2"), new BigDecimal("0.5"),
                        new BigDecimal("1.5"), 100)));

        mockMvc.perform(get("/api/v1/market/quotes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].symbol").value("INFY"))
                .andExpect(jsonPath("$[0].changePercent").value(0.57));
        mockMvc.perform(get("/api/v1/market/candles/BINANCE:BTCUSDT")
                        .param("timeframe", "1W"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].time").value(1_700_000_000L))
                .andExpect(jsonPath("$[0].volume").value(100));
    }

    @Test
    void authenticatedOrderApiUsesPrincipalAndReportsExecutedStatus() throws Exception {
        Order order = new Order("trader-1", "INFY", OrderSide.BUY, OrderType.MARKET,
                new BigDecimal("1760.00"), BigDecimal.ONE, BigDecimal.ONE,
                OrderStatus.FILLED, Instant.parse("2026-12-13T10:00:00Z"));
        order.setExchange(Exchange.NSE);
        when(tradingService.placeOrder(any())).thenReturn(order);

        mockMvc.perform(post("/api/v1/orders")
                        .principal(() -> "trader-1")
                        .contentType("application/json")
                        .content("""
                                {
                                  "userId": "untrusted",
                                  "symbol": "INFY",
                                  "side": "BUY",
                                  "orderType": "MARKET",
                                  "quantity": 1
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userId").value("trader-1"))
                .andExpect(jsonPath("$.status").value("EXECUTED"))
                .andExpect(jsonPath("$.exchange").value("NSE"));
    }

    @Test
    void exposesPortfolioAndVirtualFundsEndpoints() throws Exception {
        when(portfolioService.getPortfolio("trader-1")).thenReturn(new PortfolioResponse(
                new BigDecimal("100000.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of()));

        mockMvc.perform(get("/api/v1/portfolio").principal(() -> "trader-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value(100000.00))
                .andExpect(jsonPath("$.holdings").isArray())
                .andExpect(jsonPath("$.positions").isArray());
        mockMvc.perform(post("/api/v1/account/add-funds")
                        .principal(() -> "trader-1")
                        .contentType("application/json")
                        .content("{\"amount\":2500.00}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/portfolio/funds")
                        .principal(() -> "trader-1")
                        .contentType("application/json")
                        .content("{\"amount\":2500.00}"))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/account/reset")
                        .principal(() -> "trader-1"))
                .andExpect(status().isOk());

        verify(tradingService, org.mockito.Mockito.times(2))
                .addVirtualFunds("trader-1", new BigDecimal("2500.00"));
        verify(tradingService).resetPaperTradingAccount("trader-1");
    }
}
