package com.tradepulse.tradepulse;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(webEnvironment = MOCK)
class SecurityIntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    private FilterChainProxy springSecurityFilterChain;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context)
                .addFilters(springSecurityFilterChain)
                .build();
    }

    @Test
    void unauthenticatedRequestsUseTheDemoAccount() throws Exception {
        mockMvc.perform(get("/api/wallet/ignored-user"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("demo-user"));
        mockMvc.perform(get("/api/orders/ignored-user")).andExpect(status().isOk());
        mockMvc.perform(get("/api/holdings/ignored-user")).andExpect(status().isOk());
        mockMvc.perform(get("/api/auth/me"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("demo-user"));
        mockMvc.perform(get("/api/v1/portfolio"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").exists());
        mockMvc.perform(get("/api/portfolio"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").exists());
        mockMvc.perform(get("/api/v1/watchlist")).andExpect(status().isOk());
        mockMvc.perform(get("/api/v1/analytics/summary")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/analytics/leaderboard")).andExpect(status().isNotFound());
        mockMvc.perform(get("/api/future-endpoint")).andExpect(status().isNotFound());
    }

    @Test
    void publicTradingApisFallBackToDemoForMalformedBearerTokens() throws Exception {
        mockMvc.perform(get("/api/wallet/any-user")
                        .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value("demo-user"));
        mockMvc.perform(get("/api/v1/market/candles/RELIANCE")
                        .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(200));
        mockMvc.perform(get("/api/v1/portfolio")
                        .header("Authorization", "Bearer invalid-token"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.availableBalance").exists());
    }

    @Test
    void tradingTerminalRemainsPublic() throws Exception {
        mockMvc.perform(get("/")).andExpect(status().isOk());
        mockMvc.perform(get("/ws-market/info")).andExpect(status().isOk());
        mockMvc.perform(get("/ws/info")).andExpect(status().isOk());
    }

    @Test
    void marketDataProviderStatusIsPublic() throws Exception {
        mockMvc.perform(get("/api/market-data/status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.provider").value("SIMULATOR"))
                .andExpect(jsonPath("$.connected").value(true));
    }

    @Test
    void historicalMarketCandlesArePublic() throws Exception {
        mockMvc.perform(get("/api/market/candles")
                        .param("symbol", "BINANCE:BTCUSDT")
                        .param("interval", "1m"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(200));
        mockMvc.perform(get("/api/candles/RELIANCE")
                        .param("timeframe", "1D"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(200));
    }

    @Test
    void versionedMarketQuotesAndSeededCandlesArePublic() throws Exception {
        mockMvc.perform(get("/api/v1/market/quotes"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(11));
        mockMvc.perform(get("/api/v1/market/candles/RELIANCE")
                        .param("timeframe", "1D"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(200));
    }

    @Test
    void marketSymbolCatalogMatchesTheSupportedInstruments() throws Exception {
        mockMvc.perform(get("/api/market/symbols"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(11))
                .andExpect(jsonPath("$[0].symbol").value("RELIANCE"))
                .andExpect(jsonPath("$[10].symbol").value("BINANCE:ETHUSDT"));
    }
}
