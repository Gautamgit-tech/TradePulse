package com.tradepulse.tradepulse.controller;

import com.tradepulse.tradepulse.dto.AddFundsRequest;
import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.security.DemoIdentity;
import com.tradepulse.tradepulse.service.PortfolioService;
import com.tradepulse.tradepulse.service.TradingService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.security.Principal;

@RestController
@RequestMapping("/api/portfolio")
public class PortfolioController {

    private final PortfolioService portfolioService;
    private final TradingService tradingService;

    public PortfolioController(PortfolioService portfolioService, TradingService tradingService) {
        this.portfolioService = portfolioService;
        this.tradingService = tradingService;
    }

    @GetMapping
    public PortfolioResponse getPortfolio(Principal principal) {
        return portfolioService.getPortfolio(DemoIdentity.fromPrincipal(principal));
    }

    @PostMapping("/funds")
    public Wallet addFunds(@Valid @RequestBody AddFundsRequest request, Principal principal) {
        return tradingService.addVirtualFunds(DemoIdentity.fromPrincipal(principal), request.amount());
    }
}
