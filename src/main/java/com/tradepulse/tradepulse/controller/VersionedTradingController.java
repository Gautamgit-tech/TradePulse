package com.tradepulse.tradepulse.controller;

import com.tradepulse.tradepulse.dto.AddFundsRequest;
import com.tradepulse.tradepulse.dto.ApiOrderResponse;
import com.tradepulse.tradepulse.dto.PlaceOrderRequest;
import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.security.DemoIdentity;
import com.tradepulse.tradepulse.service.PortfolioService;
import com.tradepulse.tradepulse.service.TradingService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;
import java.util.List;
import java.util.Locale;

@RestController
@RequestMapping("/api/v1")
public class VersionedTradingController {

    private final MarketDataProcessor marketDataProcessor;
    private final TradingService tradingService;
    private final PortfolioService portfolioService;

    public VersionedTradingController(MarketDataProcessor marketDataProcessor,
                                      TradingService tradingService,
                                      PortfolioService portfolioService) {
        this.marketDataProcessor = marketDataProcessor;
        this.tradingService = tradingService;
        this.portfolioService = portfolioService;
    }

    @GetMapping("/market/quotes")
    public List<MarketDataProcessor.MarketQuote> getQuotes() {
        return marketDataProcessor.getMarketQuotes();
    }

    @GetMapping("/market/candles/{symbol}")
    public List<MarketDataProcessor.MarketCandle> getCandles(
            @PathVariable String symbol,
            @RequestParam(defaultValue = "1m") String timeframe) {
        return marketDataProcessor.getRecentCandles(
                symbol.trim().toUpperCase(Locale.ROOT), timeframe);
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiOrderResponse placeOrder(@Valid @RequestBody PlaceOrderRequest request, Principal principal) {
        request.setUserId(DemoIdentity.fromPrincipal(principal));
        return ApiOrderResponse.from(tradingService.placeOrder(request));
    }

    @GetMapping("/orders")
    public List<ApiOrderResponse> getOrders(Principal principal) {
        return tradingService.getRecentOrders(DemoIdentity.fromPrincipal(principal)).stream()
                .map(ApiOrderResponse::from)
                .toList();
    }

    @GetMapping("/portfolio")
    public PortfolioResponse getPortfolio(Principal principal) {
        return portfolioService.getPortfolio(DemoIdentity.fromPrincipal(principal));
    }

    @PostMapping({"/account/add-funds", "/portfolio/funds"})
    public Wallet addFunds(@Valid @RequestBody AddFundsRequest request, Principal principal) {
        return tradingService.addVirtualFunds(DemoIdentity.fromPrincipal(principal), request.amount());
    }

    @PostMapping("/account/reset")
    public Wallet resetAccount(Principal principal) {
        return tradingService.resetPaperTradingAccount(DemoIdentity.fromPrincipal(principal));
    }
}
