package com.tradepulse.tradepulse.controller;

import com.tradepulse.tradepulse.dto.PlaceOrderRequest;
import com.tradepulse.tradepulse.dto.OrderPlacementResponse;
import com.tradepulse.tradepulse.dto.OrderCancellationResponse;
import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.security.DemoIdentity;
import com.tradepulse.tradepulse.service.HoldingService;
import com.tradepulse.tradepulse.service.TradingService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.security.Principal;

@RestController
@RequestMapping("/api")
public class TradingController {

    private final TradingService tradingService;
    private final HoldingService holdingService;

    public TradingController(TradingService tradingService, HoldingService holdingService) {
        this.tradingService = tradingService;
        this.holdingService = holdingService;
    }

    @GetMapping("/wallet/{userId}")
    public Wallet getWallet(@PathVariable String userId, Principal principal) {
        return tradingService.getOrCreateWallet(DemoIdentity.fromPrincipal(principal));
    }

    @PostMapping("/orders")
    public OrderPlacementResponse placeOrder(@Valid @RequestBody PlaceOrderRequest request,
                                             Principal principal) {
        String userId = DemoIdentity.fromPrincipal(principal);
        request.setUserId(userId);
        Order order = tradingService.placeOrder(request);
        return new OrderPlacementResponse(
                order,
                tradingService.getOrCreateWallet(userId),
                holdingService.getActiveHoldings(userId));
    }

    @GetMapping("/orders/{userId}")
    public List<Order> getOrders(@PathVariable String userId, Principal principal) {
        return tradingService.getRecentOrders(DemoIdentity.fromPrincipal(principal));
    }

    @DeleteMapping("/orders/{orderId}")
    public OrderCancellationResponse cancelOrder(@PathVariable String orderId, Principal principal) {
        String userId = DemoIdentity.fromPrincipal(principal);
        Order order = tradingService.cancelOrder(orderId, userId);
        return new OrderCancellationResponse(order, tradingService.getOrCreateWallet(userId));
    }

    @GetMapping("/holdings/{userId}")
    public List<Holding> getHoldings(@PathVariable String userId, Principal principal) {
        return holdingService.getActiveHoldings(DemoIdentity.fromPrincipal(principal));
    }
}
