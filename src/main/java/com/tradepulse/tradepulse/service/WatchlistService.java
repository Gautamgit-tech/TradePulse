package com.tradepulse.tradepulse.service;

import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.model.Watchlist;
import com.tradepulse.tradepulse.repository.WatchlistRepository;
import com.tradepulse.tradepulse.security.DemoIdentity;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

@Service
public class WatchlistService {

    private final WatchlistRepository watchlistRepository;
    private final MarketDataProcessor marketDataProcessor;

    public WatchlistService(WatchlistRepository watchlistRepository,
                            MarketDataProcessor marketDataProcessor) {
        this.watchlistRepository = watchlistRepository;
        this.marketDataProcessor = marketDataProcessor;
    }

    public Watchlist getForUser(String userId) {
        String normalizedUserId = DemoIdentity.normalizeUserId(userId);
        return watchlistRepository.findByUserId(normalizedUserId)
                .orElseGet(() -> createDefault(normalizedUserId));
    }

    public Watchlist updateForUser(String userId, List<String> requestedSymbols) {
        userId = DemoIdentity.normalizeUserId(userId);
        if (requestedSymbols == null || requestedSymbols.size() > 50) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A watchlist can contain at most 50 symbols.");
        }
        Set<String> supportedSymbols = marketDataProcessor.getMarketQuotes().stream()
                .map(MarketDataProcessor.MarketQuote::symbol)
                .collect(Collectors.toSet());
        List<String> symbols = requestedSymbols.stream()
                .map(symbol -> symbol == null ? "" : symbol.trim().toUpperCase(Locale.ROOT))
                .distinct()
                .toList();
        if (symbols.stream().anyMatch(symbol -> symbol.isBlank() || !supportedSymbols.contains(symbol))) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The watchlist contains an unsupported symbol.");
        }
        Watchlist watchlist = watchlistRepository.findByUserId(userId).orElse(null);
        if (watchlist != null) {
            watchlist.setSymbols(symbols);
            return watchlistRepository.save(watchlist);
        }
        try {
            return watchlistRepository.save(new Watchlist(userId, symbols));
        } catch (DuplicateKeyException duplicate) {
            Watchlist concurrent = watchlistRepository.findByUserId(userId)
                    .orElseThrow(() -> duplicate);
            concurrent.setSymbols(symbols);
            return watchlistRepository.save(concurrent);
        }
    }

    private Watchlist createDefault(String userId) {
        List<String> symbols = marketDataProcessor.getMarketQuotes().stream()
                .map(MarketDataProcessor.MarketQuote::symbol)
                .toList();
        try {
            return watchlistRepository.save(new Watchlist(userId, symbols));
        } catch (DuplicateKeyException duplicate) {
            return watchlistRepository.findByUserId(userId).orElseThrow(() -> duplicate);
        }
    }
}
