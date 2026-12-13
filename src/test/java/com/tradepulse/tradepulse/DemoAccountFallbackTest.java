package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.repository.HoldingRepository;
import com.tradepulse.tradepulse.repository.LedgerRecordRepository;
import com.tradepulse.tradepulse.repository.OrderRepository;
import com.tradepulse.tradepulse.repository.WalletRepository;
import com.tradepulse.tradepulse.service.DemoAccountFallback;
import com.tradepulse.tradepulse.service.HoldingService;
import com.tradepulse.tradepulse.service.OrderMatchingService;
import com.tradepulse.tradepulse.service.TradingService;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DemoAccountFallbackTest {

    @Test
    void servesAndUpdatesDemoWalletWhenMongoIsUnavailable() {
        WalletRepository wallets = mock(WalletRepository.class);
        OrderRepository orders = mock(OrderRepository.class);
        DemoAccountFallback fallback = new DemoAccountFallback();
        when(wallets.findByUserIdAndCurrency("demo-user", "INR"))
                .thenThrow(new DataAccessResourceFailureException("MongoDB unavailable"));
        TradingService tradingService = new TradingService(wallets, orders,
                mock(LedgerRecordRepository.class), mock(MongoTemplate.class),
                mock(OrderMatchingService.class), mock(HoldingService.class),
                mock(SimpMessagingTemplate.class), null, fallback);

        assertEquals(new BigDecimal("100000.00"),
                tradingService.getOrCreateWallet("demo-user").getAvailableBalance());
        assertEquals(new BigDecimal("125000.00"),
                tradingService.addVirtualFunds("demo-user", new BigDecimal("25000"))
                        .getAvailableBalance());
        assertTrue(tradingService.getRecentOrders("demo-user").isEmpty());
        verify(orders, never()).findTop100ByUserIdOrderByCreatedAtDesc("demo-user");
    }

    @Test
    void servesEmptyDemoHoldingsWhenMongoIsUnavailable() {
        HoldingRepository holdings = mock(HoldingRepository.class);
        when(holdings.findByUserIdAndQuantityGreaterThanOrderBySymbolAsc(
                "demo-user", BigDecimal.ZERO))
                .thenThrow(new DataAccessResourceFailureException("MongoDB unavailable"));
        HoldingService holdingService = new HoldingService(holdings, mock(OrderRepository.class),
                mock(MongoTemplate.class), new DemoAccountFallback());

        List<Holding> result = holdingService.getActiveHoldings("demo-user");

        assertTrue(result.isEmpty());
    }
}
