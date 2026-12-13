package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.OrderSide;
import com.tradepulse.tradepulse.model.OrderStatus;
import com.tradepulse.tradepulse.model.OrderType;
import com.tradepulse.tradepulse.model.ProductType;
import com.tradepulse.tradepulse.repository.OrderRepository;
import com.tradepulse.tradepulse.repository.UserRepository;
import com.tradepulse.tradepulse.service.AnalyticsService;
import com.tradepulse.tradepulse.service.PortfolioService;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AnalyticsServiceTest {

    @Test
    void summaryUsesExecutedFillsForRealizedReturnAndWinRate() {
        OrderRepository orderRepository = mock(OrderRepository.class);
        PortfolioService portfolioService = mock(PortfolioService.class);
        AnalyticsService analyticsService = new AnalyticsService(
                mock(UserRepository.class), orderRepository, portfolioService);
        Order buy = order(OrderSide.BUY, new BigDecimal("100.00"), new BigDecimal("10"),
                null);
        Order sell = order(OrderSide.SELL, new BigDecimal("120.00"), new BigDecimal("5"),
                new BigDecimal("100.00"));
        when(orderRepository.findByUserIdAndStatus("trader-1", OrderStatus.FILLED))
                .thenReturn(List.of(buy, sell));
        when(portfolioService.getPortfolio("trader-1")).thenReturn(new PortfolioResponse(
                new BigDecimal("100000.00"), new BigDecimal("500.00"), new BigDecimal("550.00"),
                new BigDecimal("50.00"), BigDecimal.ZERO, List.of(), List.of()));

        var summary = analyticsService.getSummary("trader-1");

        assertEquals(new BigDecimal("15.00"), summary.portfolioReturnPercent());
        assertEquals(new BigDecimal("100.00"), summary.realizedPnl());
        assertEquals(new BigDecimal("50.00"), summary.unrealizedPnl());
        assertEquals(2, summary.totalTradesCount());
        assertEquals(new BigDecimal("100.00"), summary.winRatePercent());
    }

    private Order order(OrderSide side, BigDecimal price, BigDecimal quantity, BigDecimal realizedPnl) {
        Order order = new Order("trader-1", "INFY", side, OrderType.MARKET,
                price, quantity, quantity, OrderStatus.FILLED, Instant.now());
        order.setProductType(ProductType.DELIVERY);
        order.setExecutedPrice(price);
        order.setRealizedPnl(realizedPnl);
        return order;
    }
}
