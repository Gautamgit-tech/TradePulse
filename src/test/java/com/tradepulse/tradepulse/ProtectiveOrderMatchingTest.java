package com.tradepulse.tradepulse;

import com.mongodb.client.result.UpdateResult;
import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.LedgerRecord;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.OrderSide;
import com.tradepulse.tradepulse.model.OrderStatus;
import com.tradepulse.tradepulse.model.OrderType;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.repository.LedgerRecordRepository;
import com.tradepulse.tradepulse.repository.OrderRepository;
import com.tradepulse.tradepulse.repository.WalletRepository;
import com.tradepulse.tradepulse.service.HoldingService;
import com.tradepulse.tradepulse.service.OrderMatchingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ProtectiveOrderMatchingTest {

    private OrderRepository orderRepository;
    private WalletRepository walletRepository;
    private LedgerRecordRepository ledgerRecordRepository;
    private MongoTemplate mongoTemplate;
    private SimpMessagingTemplate messagingTemplate;
    private HoldingService holdingService;
    private OrderMatchingService service;

    @BeforeEach
    void setUp() {
        orderRepository = mock(OrderRepository.class);
        walletRepository = mock(WalletRepository.class);
        ledgerRecordRepository = mock(LedgerRecordRepository.class);
        mongoTemplate = mock(MongoTemplate.class);
        messagingTemplate = mock(SimpMessagingTemplate.class);
        holdingService = mock(HoldingService.class);
        service = new OrderMatchingService(orderRepository, walletRepository, ledgerRecordRepository,
                mongoTemplate, messagingTemplate, holdingService);
    }

    @Test
    void crossedStopLossExecutesMarketExitAndSendsPrivateAlert() {
        Holding holding = protectedHolding();
        Order filledExit = new Order("trader-1", "INFY", OrderSide.SELL, OrderType.MARKET,
                new BigDecimal("89.00"), new BigDecimal("2"), new BigDecimal("2"),
                OrderStatus.FILLED, Instant.now());
        filledExit.setId("auto-exit-1");
        filledExit.setExecutedPrice(new BigDecimal("89.00"));
        filledExit.setFilledAt(Instant.now());
        Wallet wallet = new Wallet("trader-1", "INR", new BigDecimal("1000.00"), BigDecimal.ZERO);
        wallet.setId("wallet-1");
        UpdateResult updateResult = mock(UpdateResult.class);
        when(updateResult.getModifiedCount()).thenReturn(1L);
        when(mongoTemplate.find(any(Query.class), eq(Holding.class))).thenReturn(List.of(holding));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(Holding.class)))
                .thenReturn(updateResult);
        when(orderRepository.findByUserIdAndSymbolAndProductTypeAndSideAndStatus(
                "trader-1", "INFY", holding.getProductType(), OrderSide.SELL, OrderStatus.PENDING))
                .thenReturn(List.of());
        when(orderRepository.save(any(Order.class))).thenAnswer(invocation -> {
            Order order = invocation.getArgument(0);
            order.setId("auto-exit-1");
            return order;
        });
        when(mongoTemplate.findAndModify(any(Query.class), any(Update.class),
                any(FindAndModifyOptions.class), eq(Order.class))).thenReturn(filledExit);
        when(walletRepository.findByUserIdAndCurrency("trader-1", "INR")).thenReturn(Optional.of(wallet));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(Wallet.class)))
                .thenReturn(updateResult);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(Order.class)))
                .thenReturn(updateResult);
        when(ledgerRecordRepository.save(any(LedgerRecord.class)))
                .thenAnswer(invocation -> invocation.getArgument(0));
        when(holdingService.recordSellFill(filledExit, new BigDecimal("89.00")))
                .thenReturn(new BigDecimal("-22.00"));

        service.processProtectiveOrders("INFY", new BigDecimal("89.00"), Exchange.NSE);

        verify(holdingService).reserveSellShares("trader-1", "INFY",
                new BigDecimal("2"), holding.getProductType());
        verify(messagingTemplate).convertAndSend(eq("/topic/alerts/trader-1"), any(Object.class));
        assertEquals(OrderStatus.FILLED, filledExit.getStatus());
    }

    @Test
    void stopLossDoesNotExitWhileMarketRemainsAboveTrigger() {
        when(mongoTemplate.find(any(Query.class), eq(Holding.class)))
                .thenReturn(List.of(protectedHolding()));

        service.processProtectiveOrders("INFY", new BigDecimal("91.00"), Exchange.NSE);

        verify(orderRepository, never()).save(any(Order.class));
        verify(holdingService, never()).reserveSellShares(any(), any(), any(), any());
    }

    private Holding protectedHolding() {
        Holding holding = new Holding("trader-1", "INFY", new BigDecimal("2"),
                new BigDecimal("100.00"), new BigDecimal("200.00"));
        holding.setId("holding-1");
        holding.setStopLossPrice(new BigDecimal("90.00"));
        holding.setProductType(com.tradepulse.tradepulse.model.ProductType.DELIVERY);
        return holding;
    }
}
