package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.controller.PortfolioController;
import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.service.PortfolioService;
import com.tradepulse.tradepulse.service.TradingService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.math.BigDecimal;
import java.util.List;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class PortfolioControllerTest {

    private PortfolioService portfolioService;
    private TradingService tradingService;
    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        portfolioService = mock(PortfolioService.class);
        tradingService = mock(TradingService.class);
        mockMvc = MockMvcBuilders.standaloneSetup(
                new PortfolioController(portfolioService, tradingService)).build();
    }

    @Test
    void exposesLegacyPortfolioAndFundsRoutes() throws Exception {
        when(portfolioService.getPortfolio("demo-user")).thenReturn(new PortfolioResponse(
                new BigDecimal("100000.00"), BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, List.of(), List.of()));
        when(tradingService.addVirtualFunds("demo-user", new BigDecimal("10000")))
                .thenReturn(new Wallet("demo-user", "INR",
                        new BigDecimal("110000.00"), BigDecimal.ZERO));

        mockMvc.perform(get("/api/portfolio").principal(() -> "demo-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value(100000.00));
        mockMvc.perform(post("/api/portfolio/funds")
                        .principal(() -> "demo-user")
                        .contentType("application/json")
                        .content("{\"amount\":10000}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").value(110000.00));

        verify(portfolioService).getPortfolio("demo-user");
        verify(tradingService).addVirtualFunds("demo-user", new BigDecimal("10000"));
    }
}
