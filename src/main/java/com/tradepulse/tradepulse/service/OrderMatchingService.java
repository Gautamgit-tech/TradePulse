package com.tradepulse.tradepulse.service;

import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.model.OrderSide;
import com.tradepulse.tradepulse.model.OrderStatus;
import com.tradepulse.tradepulse.model.OrderType;
import com.tradepulse.tradepulse.model.LedgerRecord;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.repository.LedgerRecordRepository;
import com.tradepulse.tradepulse.repository.OrderRepository;
import com.tradepulse.tradepulse.repository.WalletRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class OrderMatchingService {

    private static final Logger LOGGER = LoggerFactory.getLogger(OrderMatchingService.class);
    private static final String CURRENCY = "INR";

    private final OrderRepository orderRepository;
    private final WalletRepository walletRepository;
    private final LedgerRecordRepository ledgerRecordRepository;
    private final MongoTemplate mongoTemplate;
    private final SimpMessagingTemplate messagingTemplate;
    private final HoldingService holdingService;

    public OrderMatchingService(OrderRepository orderRepository,
                                WalletRepository walletRepository,
                                LedgerRecordRepository ledgerRecordRepository,
                                MongoTemplate mongoTemplate,
                                SimpMessagingTemplate messagingTemplate,
                                HoldingService holdingService) {
        this.orderRepository = orderRepository;
        this.walletRepository = walletRepository;
        this.ledgerRecordRepository = ledgerRecordRepository;
        this.mongoTemplate = mongoTemplate;
        this.messagingTemplate = messagingTemplate;
        this.holdingService = holdingService;
    }

    public void matchPendingOrders(String symbol, BigDecimal marketPrice) {
        List<Order> buyOrders = orderRepository
                .findBySymbolAndSideAndStatusAndOrderTypeAndPriceGreaterThanEqualOrderByPriceDescCreatedAtAsc(
                        symbol, OrderSide.BUY, OrderStatus.PENDING, OrderType.LIMIT, marketPrice);
        List<Order> sellOrders = orderRepository
                .findBySymbolAndSideAndStatusAndOrderTypeAndPriceLessThanEqualOrderByPriceAscCreatedAtAsc(
                        symbol, OrderSide.SELL, OrderStatus.PENDING, OrderType.LIMIT, marketPrice);

        buyOrders.forEach(order -> match(order, marketPrice));
        sellOrders.forEach(order -> match(order, marketPrice));
    }

    public void processProtectiveOrders(String symbol, BigDecimal marketPrice, Exchange exchange) {
        List<Holding> protectedHoldings = mongoTemplate.find(
                Query.query(Criteria.where("symbol").is(symbol)
                        .and("quantity").gt(BigDecimal.ZERO)
                        .orOperator(Criteria.where("stopLossPrice").exists(true),
                                Criteria.where("targetPrice").exists(true))),
                Holding.class);
        for (Holding holding : protectedHoldings) {
            boolean stopLossTriggered = holding.getStopLossPrice() != null
                    && marketPrice.compareTo(holding.getStopLossPrice()) <= 0;
            boolean targetTriggered = holding.getTargetPrice() != null
                    && marketPrice.compareTo(holding.getTargetPrice()) >= 0;
            if (!stopLossTriggered && !targetTriggered || holding.isProtectionTriggered()) {
                continue;
            }
            String trigger = stopLossTriggered ? "STOP_LOSS" : "TARGET";
            if (!claimProtection(holding)) {
                continue;
            }
            Order exit = new Order(holding.getUserId(), holding.getSymbol(), OrderSide.SELL,
                    OrderType.MARKET, marketPrice, holding.getQuantity(), BigDecimal.ZERO,
                    OrderStatus.PENDING, Instant.now());
            exit.setProductType(holding.getProductType());
            exit.setExchange(exchange);
            boolean reserved = false;
            Order savedExit = null;
            try {
                cancelOpenSellOrders(holding);
                holdingService.reserveSellShares(holding.getUserId(), holding.getSymbol(),
                        holding.getQuantity(), holding.getProductType());
                reserved = true;
                savedExit = orderRepository.save(exit);
                reserved = false;
                Order completedExit = executeMarketOrder(savedExit);
                if (completedExit.getStatus() == OrderStatus.FILLED) {
                    clearProtection(holding);
                    messagingTemplate.convertAndSend("/topic/alerts/" + holding.getUserId(),
                            (Object) Map.of("type", trigger, "symbol", symbol, "price", marketPrice,
                                    "orderId", completedExit.getId(), "timestamp", Instant.now().toString()));
                } else {
                    if (completedExit.getStatus() == OrderStatus.PENDING) {
                        releaseUnexecutedProtectionOrder(completedExit);
                    }
                    resetProtectionClaim(holding);
                }
            } catch (RuntimeException failure) {
                if (reserved) {
                    try {
                        holdingService.releaseSellReservation(exit);
                    } catch (RuntimeException releaseFailure) {
                        failure.addSuppressed(releaseFailure);
                    }
                }
                if (savedExit != null) {
                    try {
                        releaseUnexecutedProtectionOrder(savedExit);
                    } catch (RuntimeException releaseFailure) {
                        failure.addSuppressed(releaseFailure);
                    }
                }
                resetProtectionClaim(holding);
                LOGGER.error("Protective exit failed for {} / {}.", holding.getUserId(), symbol, failure);
            }
        }
    }

    private void releaseUnexecutedProtectionOrder(Order order) {
        Order cancelled = mongoTemplate.findAndModify(
                Query.query(Criteria.where("_id").is(order.getId())
                        .and("userId").is(order.getUserId())
                        .and("status").is(OrderStatus.PENDING)),
                new Update().set("status", OrderStatus.CANCELLED),
                FindAndModifyOptions.options().returnNew(true),
                Order.class);
        if (cancelled != null) {
            holdingService.releaseSellReservation(cancelled);
            messagingTemplate.convertAndSend("/topic/orders/" + order.getUserId(), cancelled);
        }
    }

    private boolean claimProtection(Holding holding) {
        Query claimQuery = Query.query(Criteria.where("_id").is(holding.getId())
                .and("userId").is(holding.getUserId())
                .and("symbol").is(holding.getSymbol())
                .and("productType").is(holding.getProductType())
                .and("protectionTriggered").ne(true));
        Update claim = new Update().set("protectionTriggered", true);
        if (holding.getStopLossPrice() == null) {
            claimQuery.addCriteria(Criteria.where("stopLossPrice").is(null));
        } else {
            claimQuery.addCriteria(Criteria.where("stopLossPrice").is(holding.getStopLossPrice()));
        }
        if (holding.getTargetPrice() == null) {
            claimQuery.addCriteria(Criteria.where("targetPrice").is(null));
        } else {
            claimQuery.addCriteria(Criteria.where("targetPrice").is(holding.getTargetPrice()));
        }
        return mongoTemplate.updateFirst(claimQuery, claim, Holding.class).getModifiedCount() == 1;
    }

    private void cancelOpenSellOrders(Holding holding) {
        List<Order> openSellOrders = orderRepository.findByUserIdAndSymbolAndProductTypeAndSideAndStatus(
                holding.getUserId(), holding.getSymbol(), holding.getProductType(),
                OrderSide.SELL, OrderStatus.PENDING);
        for (Order pending : openSellOrders) {
            Order cancelled = mongoTemplate.findAndModify(
                    Query.query(Criteria.where("_id").is(pending.getId())
                            .and("userId").is(holding.getUserId())
                            .and("status").is(OrderStatus.PENDING)),
                    new Update().set("status", OrderStatus.CANCELLED),
                    FindAndModifyOptions.options().returnNew(true),
                    Order.class);
            if (cancelled != null) {
                holdingService.releaseSellReservation(cancelled);
                messagingTemplate.convertAndSend("/topic/orders/" + holding.getUserId(), cancelled);
            }
        }
    }

    private void clearProtection(Holding holding) {
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(holding.getId())
                        .and("userId").is(holding.getUserId())),
                new Update().unset("stopLossPrice").unset("targetPrice")
                        .set("protectionTriggered", false),
                Holding.class);
    }

    private void resetProtectionClaim(Holding holding) {
        mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(holding.getId())
                        .and("userId").is(holding.getUserId())
                        .and("protectionTriggered").is(true)),
                new Update().set("protectionTriggered", false),
                Holding.class);
    }

    public Order executeMarketOrder(Order marketOrder) {
        if (marketOrder.getOrderType() != OrderType.MARKET) {
            throw new IllegalArgumentException("Only MARKET orders can use immediate execution.");
        }
        Query claimQuery = Query.query(Criteria.where("_id").is(marketOrder.getId())
                .and("status").is(OrderStatus.PENDING)
                .and("orderType").is(OrderType.MARKET));
        Order filledOrder = mongoTemplate.findAndModify(
                claimQuery,
                new Update().set("status", OrderStatus.FILLED)
                        .set("filledQuantity", marketOrder.getQuantity())
                        .set("executedPrice", marketOrder.getPrice())
                        .set("filledAt", Instant.now()),
                FindAndModifyOptions.options().returnNew(true),
                Order.class);
        if (filledOrder == null) {
            return orderRepository.findById(marketOrder.getId())
                    .orElseThrow(() -> new IllegalStateException(
                            "Market order disappeared during execution: " + marketOrder.getId()));
        }
        return settleFilledOrder(filledOrder, marketOrder.getPrice());
    }

    private void match(Order candidate, BigDecimal marketPrice) {
        Criteria criteria = Criteria.where("_id").is(candidate.getId())
                .and("symbol").is(candidate.getSymbol())
                .and("side").is(candidate.getSide())
                .and("status").is(OrderStatus.PENDING)
                .and("orderType").is(OrderType.LIMIT);
        if (candidate.getSide() == OrderSide.BUY) {
            criteria.and("price").gte(marketPrice);
        } else {
            criteria.and("price").lte(marketPrice);
        }

        Update fillOrder = new Update()
                .set("status", OrderStatus.FILLED)
                .set("filledQuantity", candidate.getQuantity())
                .set("executedPrice", marketPrice)
                .set("filledAt", Instant.now());
        Order filledOrder = mongoTemplate.findAndModify(
                Query.query(criteria),
                fillOrder,
                FindAndModifyOptions.options().returnNew(true),
                Order.class);
        if (filledOrder == null) {
            return;
        }

        settleFilledOrder(filledOrder, marketPrice);
    }

    private Order settleFilledOrder(Order filledOrder, BigDecimal executionPrice) {
        if (filledOrder.getSide() == OrderSide.BUY
                && !debitLockedFunds(filledOrder, executionPrice)) {
            rejectInconsistentBuyFill(filledOrder);
            return filledOrder;
        }

        if (filledOrder.getSide() == OrderSide.BUY) {
            holdingService.recordBuyFill(filledOrder);
        } else {
            settleSellFill(filledOrder, executionPrice);
        }

        messagingTemplate.convertAndSend("/topic/orders/" + filledOrder.getUserId(), filledOrder);
        return filledOrder;
    }

    private void settleSellFill(Order order, BigDecimal executionPrice) {
        BigDecimal quantity = order.getFilledQuantity();
        BigDecimal proceeds = executionPrice.multiply(quantity);
        Wallet wallet = null;
        boolean sharesSettled = false;
        boolean walletCredited = false;
        boolean ledgerSaved = false;
        String transactionGroupId = UUID.randomUUID().toString();
        try {
            BigDecimal realizedPnl = holdingService.recordSellFill(order, executionPrice);
            sharesSettled = true;
            wallet = walletRepository.findByUserIdAndCurrency(order.getUserId(), CURRENCY)
                    .orElseThrow(() -> new IllegalStateException(
                            "INR wallet for user " + order.getUserId() + " was not found."));
            var credit = mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is(wallet.getId())),
                    new Update().inc("availableBalance", proceeds),
                    Wallet.class);
            if (credit.getModifiedCount() != 1) {
                throw new IllegalStateException("Could not credit sale proceeds to the INR wallet.");
            }
            walletCredited = true;
            ledgerRecordRepository.save(new LedgerRecord(
                    transactionGroupId, wallet.getId(), wallet.getId(), proceeds,
                    "EQUITY_SALE_CREDIT", Instant.now()));
            ledgerSaved = true;

            var update = mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is(order.getId())
                            .and("status").is(OrderStatus.FILLED)),
                    new Update().set("realizedPnl", realizedPnl)
                            .set("averageBuyPriceAtFill", order.getAverageBuyPriceAtFill())
                            .set("executedPrice", executionPrice),
                    Order.class);
            if (update.getModifiedCount() != 1) {
                throw new IllegalStateException("Could not persist realized P&L for sale order " + order.getId());
            }
            order.setExecutedPrice(executionPrice);
            order.setRealizedPnl(realizedPnl);
            holdingService.removeEmptyHolding(order);
        } catch (RuntimeException settlementFailure) {
            if (walletCredited && wallet != null) {
                try {
                    var rollback = mongoTemplate.updateFirst(
                            Query.query(Criteria.where("_id").is(wallet.getId())
                                    .and("availableBalance").gte(proceeds)),
                            new Update().inc("availableBalance", proceeds.negate()),
                            Wallet.class);
                    if (rollback.getModifiedCount() != 1) {
                        throw new IllegalStateException("Could not reverse uncommitted sale proceeds.");
                    }
                } catch (RuntimeException rollbackFailure) {
                    settlementFailure.addSuppressed(rollbackFailure);
                }
            }
            try {
                if (sharesSettled) {
                    holdingService.rollbackSellFill(order);
                } else {
                    holdingService.releaseSellReservation(order);
                }
            } catch (RuntimeException rollbackFailure) {
                settlementFailure.addSuppressed(rollbackFailure);
            }
            if (ledgerSaved && wallet != null) {
                try {
                    ledgerRecordRepository.save(new LedgerRecord(
                            transactionGroupId, wallet.getId(), wallet.getId(), proceeds,
                            "EQUITY_SALE_CREDIT_ROLLBACK", Instant.now()));
                } catch (RuntimeException rollbackFailure) {
                    settlementFailure.addSuppressed(rollbackFailure);
                }
            }
            rejectSellOrder(order);
            LOGGER.error("Could not settle SELL order {}.", order.getId(), settlementFailure);
        }
    }

    private void rejectSellOrder(Order order) {
        var result = mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(order.getId())
                        .and("status").is(OrderStatus.FILLED)),
                new Update().set("status", OrderStatus.REJECTED)
                        .set("filledQuantity", BigDecimal.ZERO),
                Order.class);
        if (result.getModifiedCount() != 1) {
            throw new IllegalStateException("Could not reject unsettled SELL order " + order.getId());
        }
        order.setStatus(OrderStatus.REJECTED);
        order.setFilledQuantity(BigDecimal.ZERO);
    }

    private boolean debitLockedFunds(Order order, BigDecimal executionPrice) {
        Wallet wallet = walletRepository.findByUserIdAndCurrency(order.getUserId(), CURRENCY).orElse(null);
        if (wallet == null) {
            LOGGER.error("Cannot settle BUY order {}: INR wallet for user {} was not found.",
                    order.getId(), order.getUserId());
            return false;
        }

        BigDecimal lockedAmount = order.getPrice().multiply(order.getQuantity());
        BigDecimal executionAmount = executionPrice.multiply(order.getQuantity());
        BigDecimal priceImprovement = lockedAmount.subtract(executionAmount);
        if (priceImprovement.signum() < 0) {
            LOGGER.error("Cannot settle BUY order {}: execution price exceeds the locked limit.",
                    order.getId());
            return false;
        }
        var result = mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(wallet.getId())
                        .and("lockedBalance").gte(lockedAmount)),
                new Update().inc("lockedBalance", lockedAmount.negate())
                        .inc("availableBalance", priceImprovement),
                Wallet.class);
        if (result.getModifiedCount() != 1) {
            LOGGER.error("Cannot settle BUY order {}: locked INR balance is below {}.",
                    order.getId(), lockedAmount);
            return false;
        }
        return true;
    }

    private void rejectInconsistentBuyFill(Order order) {
        var result = mongoTemplate.updateFirst(
                Query.query(Criteria.where("_id").is(order.getId())
                        .and("status").is(OrderStatus.FILLED)),
                new Update().set("status", OrderStatus.REJECTED)
                        .set("filledQuantity", BigDecimal.ZERO),
                Order.class);
        if (result.getModifiedCount() != 1) {
            throw new IllegalStateException("Could not reject unsettled BUY order " + order.getId());
        }
        order.setStatus(OrderStatus.REJECTED);
        order.setFilledQuantity(BigDecimal.ZERO);
        messagingTemplate.convertAndSend("/topic/orders/" + order.getUserId(), order);
    }
}
