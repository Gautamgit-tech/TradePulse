package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.model.Watchlist;
import com.tradepulse.tradepulse.repository.WatchlistRepository;
import com.tradepulse.tradepulse.service.WatchlistService;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WatchlistServiceTest {

    @Test
    void updatesOnlyTheRequestedUsersSavedSymbols() {
        WatchlistRepository repository = mock(WatchlistRepository.class);
        MarketDataProcessor marketData = mock(MarketDataProcessor.class);
        when(repository.findByUserId("trader-1")).thenReturn(Optional.empty());
        when(marketData.getMarketQuotes()).thenReturn(List.of(
                new MarketDataProcessor.MarketQuote("INFY", "Infosys", Exchange.NSE,
                        new BigDecimal("1760.00"), new BigDecimal("1750.00"),
                        new BigDecimal("10.00"), new BigDecimal("0.57"), true)));
        when(repository.save(any(Watchlist.class))).thenAnswer(invocation -> invocation.getArgument(0));
        WatchlistService service = new WatchlistService(repository, marketData);

        Watchlist saved = service.updateForUser("trader-1", List.of(" infy ", "INFY"));

        assertEquals("trader-1", saved.getUserId());
        assertEquals(List.of("INFY"), saved.getSymbols());
        verify(repository).findByUserId("trader-1");
    }

    @Test
    void rejectsUnsupportedSymbolsInsteadOfPersistingThem() {
        WatchlistRepository repository = mock(WatchlistRepository.class);
        MarketDataProcessor marketData = mock(MarketDataProcessor.class);
        when(marketData.getMarketQuotes()).thenReturn(List.of());
        WatchlistService service = new WatchlistService(repository, marketData);

        assertThrows(ResponseStatusException.class,
                () -> service.updateForUser("trader-1", List.of("NOT-A-SYMBOL")));
    }
}
