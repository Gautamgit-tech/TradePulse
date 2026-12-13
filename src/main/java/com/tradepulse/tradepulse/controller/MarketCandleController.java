package com.tradepulse.tradepulse.controller;

import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.market.MarketDataProcessor.MarketCandle;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Locale;
import java.util.Set;

@RestController
@RequestMapping({"/api/market/candles", "/api/candles"})
public class MarketCandleController {

    private static final Set<String> SUPPORTED_INTERVALS = Set.of("1m", "1D", "1W", "1M", "1Y");

    private final MarketDataProcessor marketDataProcessor;

    public MarketCandleController(MarketDataProcessor marketDataProcessor) {
        this.marketDataProcessor = marketDataProcessor;
    }

    @GetMapping
    public List<MarketCandle> getCandles(
            @RequestParam(required = false) String symbol,
            @RequestParam(required = false) String interval,
            @RequestParam(required = false) String timeframe) {
        return candles(symbol, timeframe == null ? interval : timeframe);
    }

    @GetMapping("/{symbol}")
    public List<MarketCandle> getCandlesBySymbol(
            @PathVariable String symbol,
            @RequestParam(defaultValue = "1m") String timeframe) {
        return candles(symbol, timeframe);
    }

    private List<MarketCandle> candles(String symbol, String timeframe) {
        if (symbol == null || symbol.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A market symbol is required.");
        }
        String normalizedTimeframe = timeframe == null || timeframe.isBlank() ? "1m" : timeframe;
        if (!SUPPORTED_INTERVALS.contains(normalizedTimeframe)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unsupported candle timeframe.");
        }
        return marketDataProcessor.getRecentCandles(
                symbol.trim().toUpperCase(Locale.ROOT), normalizedTimeframe);
    }
}
