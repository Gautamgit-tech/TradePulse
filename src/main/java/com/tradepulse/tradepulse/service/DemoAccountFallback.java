package com.tradepulse.tradepulse.service;

import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.security.DemoIdentity;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class DemoAccountFallback {

    private static final BigDecimal INITIAL_BALANCE = new BigDecimal("100000.00");
    private static final String CURRENCY = "INR";

    private final List<Order> orders = new CopyOnWriteArrayList<>();
    private final List<Holding> holdings = new CopyOnWriteArrayList<>();
    private Wallet wallet = new Wallet(DemoIdentity.USER_ID, CURRENCY, INITIAL_BALANCE, BigDecimal.ZERO);
    private boolean active;

    public synchronized boolean isActive(String userId) {
        return isDemoUser(userId) && active;
    }

    public synchronized void rememberWallet(String userId, Wallet currentWallet) {
        if (isDemoUser(userId) && !active && currentWallet != null) {
            wallet = copy(currentWallet);
        }
    }

    public synchronized boolean activate(String userId) {
        if (!isDemoUser(userId) || active) {
            return false;
        }
        active = true;
        return true;
    }

    public synchronized Wallet getWallet(String userId) {
        requireDemoUser(userId);
        if (!active) {
            throw new IllegalStateException("The in-memory demo account is not active.");
        }
        return copy(wallet);
    }

    public synchronized Wallet addFunds(String userId, BigDecimal amount) {
        requireDemoUser(userId);
        if (!active) {
            throw new IllegalStateException("The in-memory demo account is not active.");
        }
        wallet.setAvailableBalance(wallet.getAvailableBalance().add(amount));
        return copy(wallet);
    }

    public List<Order> getOrders(String userId) {
        requireDemoUser(userId);
        return List.copyOf(orders);
    }

    public List<Holding> getHoldings(String userId) {
        requireDemoUser(userId);
        return List.copyOf(holdings);
    }

    private Wallet copy(Wallet source) {
        Wallet copy = new Wallet(source.getUserId(), source.getCurrency(),
                source.getAvailableBalance(), source.getLockedBalance());
        copy.setId(source.getId());
        return copy;
    }

    private boolean isDemoUser(String userId) {
        return DemoIdentity.USER_ID.equals(userId);
    }

    private void requireDemoUser(String userId) {
        if (!isDemoUser(userId)) {
            throw new IllegalArgumentException("The in-memory fallback is only available to the demo account.");
        }
    }
}
