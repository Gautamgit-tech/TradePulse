package com.tradepulse.tradepulse.service;

import com.tradepulse.tradepulse.dto.PlaceOrderRequest;
import com.tradepulse.tradepulse.model.LedgerRecord;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.OrderStatus;
import com.tradepulse.tradepulse.model.OrderSide;
import com.tradepulse.tradepulse.model.OrderType;
import com.tradepulse.tradepulse.model.ProductType;
import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.repository.LedgerRecordRepository;
import com.tradepulse.tradepulse.repository.OrderRepository;
import com.tradepulse.tradepulse.repository.WalletRepository;
import com.tradepulse.tradepulse.security.DemoIdentity;
import com.mongodb.client.result.UpdateResult;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.DataAccessException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Service
public class TradingService {

    private static final Logger LOGGER = LoggerFactory.getLogger(TradingService.class);
    private static final String DEFAULT_CURRENCY = "INR";
    private static final BigDecimal INITIAL_BALANCE = new BigDecimal("100000.00");

    private final WalletRepository walletRepository;
    private final OrderRepository orderRepository;
    private final LedgerRecordRepository ledgerRecordRepository;
    private final MongoTemplate mongoTemplate;
    private final OrderMatchingService orderMatchingService;
    private final HoldingService holdingService;
    private final SimpMessagingTemplate messagingTemplate;
    private final MarketDataProcessor marketDataProcessor;
    private final DemoAccountFallback demoAccountFallback;

    @Autowired
    public TradingService(WalletRepository walletRepository,
                          OrderRepository orderRepository,
                          LedgerRecordRepository ledgerRecordRepository,
                          MongoTemplate mongoTemplate,
                          OrderMatchingService orderMatchingService,
                          HoldingService holdingService,
                          SimpMessagingTemplate messagingTemplate,
                          MarketDataProcessor marketDataProcessor,
                          DemoAccountFallback demoAccountFallback) {
        this.walletRepository = walletRepository;
        this.orderRepository = orderRepository;
        this.ledgerRecordRepository = ledgerRecordRepository;
        this.mongoTemplate = mongoTemplate;
        this.orderMatchingService = orderMatchingService;
        this.holdingService = holdingService;
        this.messagingTemplate = messagingTemplate;
        this.marketDataProcessor = marketDataProcessor;
        this.demoAccountFallback = demoAccountFallback;
    }

    public TradingService(WalletRepository walletRepository,
                          OrderRepository orderRepository,
                          LedgerRecordRepository ledgerRecordRepository,
                          MongoTemplate mongoTemplate,
                          OrderMatchingService orderMatchingService,
                          HoldingService holdingService,
                          SimpMessagingTemplate messagingTemplate,
                          MarketDataProcessor marketDataProcessor) {
        this(walletRepository, orderRepository, ledgerRecordRepository, mongoTemplate,
                orderMatchingService, holdingService, messagingTemplate, marketDataProcessor,
                new DemoAccountFallback());
    }

    public TradingService(WalletRepository walletRepository,
                          OrderRepository orderRepository,
                          LedgerRecordRepository ledgerRecordRepository,
                          MongoTemplate mongoTemplate,
                          OrderMatchingService orderMatchingService,
                          HoldingService holdingService,
                          SimpMessagingTemplate messagingTemplate) {
        this(walletRepository, orderRepository, ledgerRecordRepository, mongoTemplate,
                orderMatchingService, holdingService, messagingTemplate, null,
                new DemoAccountFallback());
    }

    public Wallet getOrCreateWallet(String userId) {
        String normalizedUserId = DemoIdentity.normalizeUserId(userId);
        if (demoAccountFallback.isActive(normalizedUserId)) {
            return demoAccountFallback.getWallet(normalizedUserId);
        }
        try {
            Wallet wallet = walletRepository.findByUserIdAndCurrency(normalizedUserId, DEFAULT_CURRENCY)
                    .orElseGet(() -> createDefaultWallet(normalizedUserId));
            demoAccountFallback.rememberWallet(normalizedUserId, wallet);
            return wallet;
        } catch (DataAccessException exception) {
            return activateDemoFallback(normalizedUserId, exception);
        }
    }

    public List<Order> getRecentOrders(String userId) {
        userId = DemoIdentity.normalizeUserId(userId);
        if (demoAccountFallback.isActive(userId)) {
            return demoAccountFallback.getOrders(userId);
        }
        try {
            return orderRepository.findTop100ByUserIdOrderByCreatedAtDesc(userId);
        } catch (DataAccessException exception) {
            activateDemoFallback(userId, exception);
            return demoAccountFallback.getOrders(userId);
        }
    }

    public Order cancelOrder(String orderId, String userId) {
        userId = DemoIdentity.normalizeUserId(userId);
        Order existingOrder = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderCancellationException("Order not found", true));
        if (!Objects.equals(existingOrder.getUserId(), userId)) {
            throw new OrderCancellationException("Order not found", true);
        }
        if (existingOrder.getSide() == null || existingOrder.getPrice() == null
                || existingOrder.getQuantity() == null) {
            throw new OrderCancellationException("Order cannot be cancelled", false);
        }

        Order cancelledOrder = mongoTemplate.findAndModify(
                Query.query(Criteria.where("_id").is(orderId)
                        .and("userId").is(userId)
                        .and("status").is(OrderStatus.PENDING)),
                new Update().set("status", OrderStatus.CANCELLED),
                FindAndModifyOptions.options().returnNew(true),
                Order.class);
        if (cancelledOrder == null) {
            throw new OrderCancellationException("Order cannot be cancelled", false);
        }

        if (cancelledOrder.getSide() == OrderSide.BUY) {
            unlockCancelledBuyOrder(cancelledOrder);
        } else {
            try {
                holdingService.releaseSellReservation(cancelledOrder);
            } catch (RuntimeException failure) {
                restorePendingStatus(cancelledOrder, failure);
                throw failure;
            }
        }

        messagingTemplate.convertAndSend("/topic/orders/" + userId, cancelledOrder);
        return cancelledOrder;
    }

    private void unlockCancelledBuyOrder(Order order) {
        BigDecimal amount = order.getPrice().multiply(order.getQuantity());
        Wallet wallet = walletRepository.findByUserIdAndCurrency(order.getUserId(), DEFAULT_CURRENCY)
                .orElseThrow(() -> {
                    OrderCancellationException failure =
                            new OrderCancellationException("Wallet not found for order cancellation", true);
                    restorePendingStatus(order, failure);
                    return failure;
                });
        Query walletQuery = Query.query(Criteria.where("_id").is(wallet.getId())
                .and("lockedBalance").gte(amount));
        Update unlock = new Update()
                .inc("lockedBalance", amount.negate())
                .inc("availableBalance", amount);
        Wallet updatedWallet = mongoTemplate.findAndModify(
                walletQuery, unlock, FindAndModifyOptions.options().returnNew(true), Wallet.class);
        if (updatedWallet == null) {
            OrderCancellationException failure =
                    new OrderCancellationException("Could not unlock funds for order cancellation", false);
            restorePendingStatus(order, failure);
            throw failure;
        }

        String transactionGroupId = UUID.randomUUID().toString();
        try {
            ledgerRecordRepository.save(new LedgerRecord(
                    transactionGroupId, wallet.getId(), wallet.getId(), amount,
                    "ORDER_CANCEL_UNLOCK", Instant.now()));
        } catch (RuntimeException failure) {
            try {
                UpdateResult rollback = mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(wallet.getId())
                                .and("availableBalance").gte(amount)),
                        new Update().inc("availableBalance", amount.negate())
                                .inc("lockedBalance", amount),
                        Wallet.class);
                if (rollback.getModifiedCount() != 1) {
                    throw new IllegalStateException("Could not roll back wallet unlock after ledger failure.");
                }
                restorePendingStatus(order, failure);
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    private void restorePendingStatus(Order order, RuntimeException originalFailure) {
        try {
            UpdateResult rollback = mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is(order.getId())
                            .and("status").is(OrderStatus.CANCELLED)),
                    new Update().set("status", OrderStatus.PENDING),
                    Order.class);
            if (rollback.getModifiedCount() != 1) {
                throw new IllegalStateException("Could not restore pending status for order " + order.getId());
            }
        } catch (RuntimeException rollbackFailure) {
            originalFailure.addSuppressed(rollbackFailure);
        }
    }

    private Wallet createDefaultWallet(String userId) {
        try {
            Wallet wallet = walletRepository.save(new Wallet(
                    userId, DEFAULT_CURRENCY, INITIAL_BALANCE, BigDecimal.ZERO));
            return Objects.requireNonNull(wallet, "Wallet repository returned no saved wallet.");
        } catch (DuplicateKeyException duplicateKeyException) {
            return walletRepository.findByUserIdAndCurrency(userId, DEFAULT_CURRENCY)
                    .orElseThrow(() -> duplicateKeyException);
        }
    }

    public Order placeOrder(PlaceOrderRequest request) {
        if (request == null) {
            throw new InvalidOrderException(
                    "A valid user, symbol, side, order type, and positive quantity are required.");
        }
        request.setUserId(DemoIdentity.normalizeUserId(request.getUserId()));
        if (request.getSymbol() == null || request.getSymbol().isBlank()
                || request.getSide() == null || request.getOrderType() == null
                || request.getQuantity() == null || request.getQuantity().signum() <= 0) {
            throw new InvalidOrderException("A valid user, symbol, side, order type, and positive quantity are required.");
        }
        String symbol = request.getSymbol().trim().toUpperCase(Locale.ROOT);
        Exchange exchange = request.getExchange();
        if (marketDataProcessor != null) {
            if (!marketDataProcessor.isTradable(symbol)) {
                throw new InvalidOrderException("Unknown or non-tradable instrument: " + symbol);
            }
            Exchange instrumentExchange = marketDataProcessor.getExchange(symbol);
            if (exchange != null && exchange != instrumentExchange) {
                throw new InvalidOrderException("The selected exchange does not match " + symbol + ".");
            }
            exchange = instrumentExchange;
            if (request.getOrderType() == OrderType.MARKET) {
                BigDecimal livePrice = marketDataProcessor.getLatestPrice(symbol);
                if (livePrice == null || livePrice.signum() <= 0) {
                    throw new InvalidOrderException("No live price is available for " + symbol + ".");
                }
                request.setPrice(livePrice);
            }
        }
        if (request.getPrice() == null || request.getPrice().signum() <= 0) {
            throw new InvalidOrderException(
                    request.getOrderType() == OrderType.LIMIT
                            ? "A LIMIT order requires a positive limit price."
                            : "A positive market price is not available.");
        }
        validateProtection(request);
        BigDecimal normalizedPrice = request.getPrice().setScale(
                symbol.startsWith("BINANCE:") ? 8 : 2, java.math.RoundingMode.HALF_UP);
        request.setPrice(normalizedPrice);
        BigDecimal lockAmount = normalizedPrice.multiply(request.getQuantity());
        Wallet wallet = getOrCreateWallet(request.getUserId());
        String transactionGroupId = UUID.randomUUID().toString();
        Wallet updatedWallet = null;
        boolean sharesReserved = false;

        if (request.getSide() == OrderSide.BUY) {
            updatedWallet = lockFunds(wallet, lockAmount);
        } else {
            if (request.getProductType() == ProductType.DELIVERY) {
                holdingService.reserveSellShares(request.getUserId(), symbol, request.getQuantity());
            } else {
                holdingService.reserveSellShares(request.getUserId(), symbol, request.getQuantity(),
                        request.getProductType());
            }
            sharesReserved = true;
        }

        Instant now = Instant.now();
        boolean ledgerSaved = false;
        Order savedOrder;
        try {
            if (updatedWallet != null) {
                ledgerRecordRepository.save(new LedgerRecord(
                        transactionGroupId, updatedWallet.getId(), updatedWallet.getId(),
                        lockAmount, "ORDER_FUND_LOCK", now));
                ledgerSaved = true;
            }

            Order order = new Order(
                    request.getUserId(), symbol,
                    request.getSide(),
                    request.getOrderType(),
                    request.getPrice(),
                    request.getQuantity(),
                    BigDecimal.ZERO,
                    OrderStatus.PENDING,
                    now);
            order.setProductType(request.getProductType() == null
                    ? ProductType.DELIVERY : request.getProductType());
            order.setStopLossPrice(request.getStopLossPrice());
            order.setTargetPrice(request.getTargetPrice());
            if (exchange != null) {
                order.setExchange(exchange);
            }
            savedOrder = orderRepository.save(order);
        } catch (RuntimeException failure) {
            if (updatedWallet != null) {
                rollbackLock(updatedWallet.getId(), lockAmount, transactionGroupId, ledgerSaved, failure);
            }
            if (sharesReserved) {
                try {
                    Order reservation = new Order(request.getUserId(), symbol, OrderSide.SELL,
                            request.getOrderType(), request.getPrice(), request.getQuantity(),
                            BigDecimal.ZERO, OrderStatus.PENDING, now);
                    holdingService.releaseSellReservation(reservation);
                } catch (RuntimeException releaseFailure) {
                    failure.addSuppressed(releaseFailure);
                }
            }
            throw failure;
        }
        if (savedOrder.getOrderType() == OrderType.MARKET) {
            return orderMatchingService.executeMarketOrder(savedOrder);
        }
        return savedOrder;
    }

    private void validateProtection(PlaceOrderRequest request) {
        BigDecimal stopLoss = request.getStopLossPrice();
        BigDecimal target = request.getTargetPrice();
        if (stopLoss == null && target == null) {
            return;
        }
        if (request.getSide() != OrderSide.BUY) {
            throw new InvalidOrderException("Stop-loss and target protection can only be attached to a BUY order.");
        }
        if ((stopLoss != null && stopLoss.signum() <= 0)
                || (target != null && target.signum() <= 0)) {
            throw new InvalidOrderException("Stop-loss and target prices must be positive.");
        }
        BigDecimal referencePrice = request.getPrice();
        if ((stopLoss != null && stopLoss.compareTo(referencePrice) >= 0)
                || (target != null && target.compareTo(referencePrice) <= 0)
                || (stopLoss != null && target != null && stopLoss.compareTo(target) >= 0)) {
            throw new InvalidOrderException(
                    "For a long position, stop-loss must be below and target above the order price.");
        }
    }

    public Wallet addVirtualFunds(String userId, BigDecimal amount) {
        userId = DemoIdentity.normalizeUserId(userId);
        if (amount == null || amount.signum() <= 0) {
            throw new InvalidFundsException("Virtual funds must be a positive amount.");
        }
        BigDecimal normalizedAmount = amount.setScale(2, java.math.RoundingMode.HALF_UP);
        if (normalizedAmount.signum() <= 0) {
            throw new InvalidFundsException("Virtual funds must round to at least 0.01.");
        }
        if (demoAccountFallback.isActive(userId)) {
            return demoAccountFallback.addFunds(userId, normalizedAmount);
        }
        Wallet wallet = getOrCreateWallet(userId);
        if (demoAccountFallback.isActive(userId)) {
            return demoAccountFallback.addFunds(userId, normalizedAmount);
        }
        Wallet updatedWallet;
        try {
            updatedWallet = mongoTemplate.findAndModify(
                    Query.query(Criteria.where("_id").is(wallet.getId())),
                    new Update().inc("availableBalance", normalizedAmount),
                    FindAndModifyOptions.options().returnNew(true),
                    Wallet.class);
        } catch (DataAccessException exception) {
            activateDemoFallback(userId, exception);
            return demoAccountFallback.addFunds(userId, normalizedAmount);
        }
        if (updatedWallet == null) {
            throw new IllegalStateException("Could not add virtual funds to the wallet.");
        }
        demoAccountFallback.rememberWallet(userId, updatedWallet);
        try {
            ledgerRecordRepository.save(new LedgerRecord(
                    UUID.randomUUID().toString(), wallet.getId(), wallet.getId(),
                    normalizedAmount, "VIRTUAL_FUNDS_ADD", Instant.now()));
        } catch (RuntimeException failure) {
            try {
                var rollback = mongoTemplate.updateFirst(
                        Query.query(Criteria.where("_id").is(wallet.getId())
                                .and("availableBalance").gte(normalizedAmount)),
                        new Update().inc("availableBalance", normalizedAmount.negate()),
                        Wallet.class);
                if (rollback.getModifiedCount() != 1) {
                    throw new IllegalStateException("Could not reverse virtual funds after ledger failure.");
                }
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
        return updatedWallet;
    }

    private Wallet activateDemoFallback(String userId, DataAccessException cause) {
        if (!DemoIdentity.USER_ID.equals(userId)) {
            throw cause;
        }
        if (demoAccountFallback.activate(userId)) {
            LOGGER.warn("MongoDB is unavailable; using the in-memory demo account for this process.", cause);
        }
        return demoAccountFallback.getWallet(userId);
    }

    public Wallet resetPaperTradingAccount(String userId) {
        userId = DemoIdentity.normalizeUserId(userId);
        for (Order order : orderRepository.findByUserIdAndStatus(userId, OrderStatus.PENDING)) {
            cancelOrder(order.getId(), userId);
        }

        Wallet wallet = getOrCreateWallet(userId);
        Wallet resetWallet = mongoTemplate.findAndModify(
                Query.query(Criteria.where("_id").is(wallet.getId())
                        .and("lockedBalance").is(BigDecimal.ZERO)),
                new Update().set("availableBalance", INITIAL_BALANCE),
                FindAndModifyOptions.options().returnNew(true),
                Wallet.class);
        if (resetWallet == null) {
            throw new AccountConflictException("Cannot reset the account while funds remain reserved.");
        }
        BigDecimal adjustment = INITIAL_BALANCE.subtract(wallet.getAvailableBalance());
        if (adjustment.signum() != 0) {
            try {
                ledgerRecordRepository.save(new LedgerRecord(
                        UUID.randomUUID().toString(), wallet.getId(), wallet.getId(),
                        adjustment.abs(), adjustment.signum() > 0
                                ? "PAPER_ACCOUNT_RESET_CREDIT" : "PAPER_ACCOUNT_RESET_DEBIT",
                        Instant.now()));
            } catch (RuntimeException failure) {
                try {
                    var rollback = mongoTemplate.updateFirst(
                            Query.query(Criteria.where("_id").is(wallet.getId())
                                    .and("availableBalance").is(INITIAL_BALANCE)
                                    .and("lockedBalance").is(BigDecimal.ZERO)),
                            new Update().set("availableBalance", wallet.getAvailableBalance()),
                            Wallet.class);
                    if (rollback.getModifiedCount() != 1) {
                        throw new IllegalStateException("Could not reverse account reset after ledger failure.");
                    }
                } catch (RuntimeException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }
        }
        return resetWallet;
    }

    private Wallet lockFunds(Wallet wallet, BigDecimal amount) {
        Query query = Query.query(Criteria.where("_id").is(wallet.getId())
                .and("availableBalance").gte(amount));
        Update update = new Update()
                .inc("availableBalance", amount.negate())
                .inc("lockedBalance", amount);
        Wallet updatedWallet = mongoTemplate.findAndModify(
                query, update, FindAndModifyOptions.options().returnNew(true), Wallet.class);

        if (updatedWallet == null) {
            throw new InsufficientFundsException();
        }
        return updatedWallet;
    }

    private void rollbackLock(String walletId, BigDecimal amount, String transactionGroupId,
                              boolean ledgerSaved, RuntimeException originalFailure) {
        try {
            var result = mongoTemplate.updateFirst(
                    Query.query(Criteria.where("_id").is(walletId)),
                    new Update().inc("availableBalance", amount).inc("lockedBalance", amount.negate()),
                    Wallet.class);
            if (result.getModifiedCount() != 1) {
                throw new IllegalStateException("Could not restore wallet balance after order failure.");
            }
            if (ledgerSaved) {
                ledgerRecordRepository.save(new LedgerRecord(
                        transactionGroupId, walletId, walletId, amount,
                        "ORDER_FUND_LOCK_ROLLBACK", Instant.now()));
            }
        } catch (RuntimeException rollbackFailure) {
            originalFailure.addSuppressed(rollbackFailure);
        }
    }
}
