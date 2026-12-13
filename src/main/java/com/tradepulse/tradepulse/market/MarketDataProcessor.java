package com.tradepulse.tradepulse.market;

import com.tradepulse.tradepulse.model.Exchange;
import com.tradepulse.tradepulse.service.OrderMatchingService;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Component
public class MarketDataProcessor {

    private static final int MAX_CANDLES_PER_SYMBOL = 200;
    private static final Map<String, Long> TIMEFRAMES = Map.of(
            "1m", 60L,
            "5m", 300L,
            "1D", 86_400L);

    private final SimpMessagingTemplate messagingTemplate;
    private final OrderMatchingService orderMatchingService;
    private final ConcurrentMap<String, Instrument> instruments = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, BigDecimal> latestPrices = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, BigDecimal> previousCloses = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Long> latestPriceTimes = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, ConcurrentMap<String, NavigableMap<Long, Candle>>> candleHistory =
            new ConcurrentHashMap<>();
    private final Random random = new Random();

    public MarketDataProcessor(SimpMessagingTemplate messagingTemplate,
                               OrderMatchingService orderMatchingService) {
        this.messagingTemplate = messagingTemplate;
        this.orderMatchingService = orderMatchingService;
    }

    public synchronized void registerInstrument(String symbol, String name, Exchange exchange,
                                                BigDecimal initialPrice, boolean tradable) {
        if (symbol == null || symbol.isBlank() || name == null || name.isBlank()
                || exchange == null || initialPrice == null || initialPrice.signum() <= 0) {
            throw new IllegalArgumentException("Instrument metadata and a positive initial price are required.");
        }
        String normalized = normalizeSymbol(symbol);
        instruments.put(normalized, new Instrument(normalized, name, exchange, tradable));
        latestPrices.putIfAbsent(normalized, normalizePrice(normalized, initialPrice));
        latestPriceTimes.putIfAbsent(normalized, Long.MIN_VALUE);
        ConcurrentMap<String, NavigableMap<Long, Candle>> histories =
                candleHistory.computeIfAbsent(normalized, ignored -> new ConcurrentHashMap<>());
        if (histories.isEmpty()) {
            seedHistory(normalized, latestPrices.get(normalized));
        }
    }

    public synchronized void processTick(String symbol, BigDecimal price, long tickVolume, Instant timestamp) {
        if (symbol == null || symbol.isBlank() || price == null || price.signum() <= 0
                || tickVolume < 0 || timestamp == null) {
            throw new IllegalArgumentException("A market tick must include a symbol, positive price, volume, and timestamp.");
        }

        String normalizedSymbol = normalizeSymbol(symbol);
        Instrument instrument = instruments.get(normalizedSymbol);
        if (instrument == null) {
            instrument = new Instrument(normalizedSymbol, normalizedSymbol,
                    exchangeFor(normalizedSymbol), !isIndex(normalizedSymbol));
            instruments.putIfAbsent(normalizedSymbol, instrument);
            latestPrices.putIfAbsent(normalizedSymbol, normalizePrice(normalizedSymbol, price));
            latestPriceTimes.putIfAbsent(normalizedSymbol, epochSecond(timestamp));
            instrument = instruments.get(normalizedSymbol);
        }

        BigDecimal normalizedPrice = normalizePrice(normalizedSymbol, price);
        long epochSecond = timestamp.getEpochSecond();
        ConcurrentMap<String, NavigableMap<Long, Candle>> histories =
                candleHistory.computeIfAbsent(normalizedSymbol, ignored -> new ConcurrentHashMap<>());
        Map<String, Candle> activeCandles = new LinkedHashMap<>();
        for (Map.Entry<String, Long> timeframe : TIMEFRAMES.entrySet()) {
            long candleTime = epochSecond - epochSecond % timeframe.getValue();
            NavigableMap<Long, Candle> history = histories.computeIfAbsent(
                    timeframe.getKey(), ignored -> new TreeMap<>());
            Candle candle = history.get(candleTime);
            if (candle == null) {
                if ("1D".equals(timeframe.getKey())) {
                    BigDecimal lastPrice = latestPrices.get(normalizedSymbol);
                    if (lastPrice != null) {
                        previousCloses.put(normalizedSymbol, lastPrice);
                    }
                }
                candle = new Candle(candleTime, normalizedPrice, tickVolume);
                history.put(candleTime, candle);
                while (history.size() > MAX_CANDLES_PER_SYMBOL) {
                    history.pollFirstEntry();
                }
            } else {
                candle.update(normalizedPrice, tickVolume);
            }
            activeCandles.put(timeframe.getKey(), candle);
        }

        long latestTime = latestPriceTimes.getOrDefault(normalizedSymbol, Long.MIN_VALUE);
        if (epochSecond >= latestTime) {
            latestPrices.put(normalizedSymbol, normalizedPrice);
            latestPriceTimes.put(normalizedSymbol, epochSecond);
        }

        Candle candle = activeCandles.get("1m");
        Map<String, Object> tick = Map.of(
                "symbol", normalizedSymbol,
                "price", normalizedPrice,
                "open", candle.open,
                "high", candle.high,
                "low", candle.low,
                "close", candle.close,
                "volume", candle.volume,
                "tickVolume", tickVolume,
                "barTime", candle.time,
                "timestamp", timestamp.toString());
        messagingTemplate.convertAndSend("/topic/ticks/" + normalizedSymbol, (Object) tick);
        messagingTemplate.convertAndSend("/topic/depth/" + normalizedSymbol,
                (Object) generateDepth(normalizedSymbol, normalizedPrice, timestamp));
        if (isIndex(normalizedSymbol)) {
            messagingTemplate.convertAndSend("/topic/indices", (Object) getIndexQuotes());
        }
        orderMatchingService.matchPendingOrders(normalizedSymbol, normalizedPrice);
        orderMatchingService.processProtectiveOrders(normalizedSymbol, normalizedPrice, instrument.exchange);
    }

    public synchronized List<MarketCandle> getRecentCandles(String symbol) {
        return getRecentCandles(symbol, "1m");
    }

    public synchronized List<MarketCandle> getRecentCandles(String symbol, String timeframe) {
        if (!TIMEFRAMES.containsKey(timeframe)) {
            throw new IllegalArgumentException("Unsupported timeframe: " + timeframe);
        }
        ConcurrentMap<String, NavigableMap<Long, Candle>> histories = candleHistory.get(normalizeSymbol(symbol));
        if (histories == null) {
            return List.of();
        }
        NavigableMap<Long, Candle> history = histories.get(timeframe);
        if (history == null) {
            return List.of();
        }
        return history.values().stream()
                .map(candle -> new MarketCandle(candle.time, candle.open, candle.high,
                        candle.low, candle.close, candle.volume))
                .toList();
    }

    public BigDecimal getLatestPrice(String symbol) {
        return symbol == null ? null : latestPrices.get(normalizeSymbol(symbol));
    }

    public boolean isTradable(String symbol) {
        Instrument instrument = symbol == null ? null : instruments.get(normalizeSymbol(symbol));
        return instrument != null && instrument.tradable;
    }

    public Exchange getExchange(String symbol) {
        Instrument instrument = symbol == null ? null : instruments.get(normalizeSymbol(symbol));
        return instrument == null ? null : instrument.exchange;
    }

    public String getInstrumentName(String symbol) {
        Instrument instrument = symbol == null ? null : instruments.get(normalizeSymbol(symbol));
        return instrument == null ? null : instrument.name;
    }

    public List<MarketQuote> getMarketQuotes() {
        return instruments.values().stream()
                .map(this::toQuote)
                .sorted(Comparator.comparing(MarketQuote::symbol))
                .toList();
    }

    public List<MarketQuote> getIndexQuotes() {
        return instruments.values().stream()
                .filter(instrument -> isIndex(instrument.symbol))
                .map(this::toQuote)
                .sorted(Comparator.comparing(MarketQuote::symbol))
                .toList();
    }

    private MarketQuote toQuote(Instrument instrument) {
        BigDecimal price = latestPrices.getOrDefault(instrument.symbol, BigDecimal.ZERO);
        BigDecimal previousClose = previousCloses.getOrDefault(instrument.symbol, price);
        BigDecimal rawChange = price.subtract(previousClose);
        BigDecimal change = rawChange.setScale(priceScaleFor(instrument.symbol), RoundingMode.HALF_UP);
        BigDecimal changePercent = previousClose.signum() == 0
                ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : rawChange.multiply(new BigDecimal("100"))
                .divide(previousClose, 2, RoundingMode.HALF_UP);
        return new MarketQuote(instrument.symbol, instrument.name, instrument.exchange, price,
                previousClose, change, changePercent, instrument.tradable);
    }

    private void seedHistory(String symbol, BigDecimal currentPrice) {
        long now = Instant.now().getEpochSecond();
        ConcurrentMap<String, NavigableMap<Long, Candle>> histories =
                candleHistory.computeIfAbsent(symbol, ignored -> new ConcurrentHashMap<>());
        Random seedRandom = new Random(symbol.hashCode());
        for (Map.Entry<String, Long> timeframe : TIMEFRAMES.entrySet()) {
            long duration = timeframe.getValue();
            long latestCandleTime = now - now % duration;
            long candleTime = latestCandleTime - (MAX_CANDLES_PER_SYMBOL - 1L) * duration;
            BigDecimal price = currentPrice.multiply(new BigDecimal("0.94"));
            NavigableMap<Long, Candle> candles = new TreeMap<>();
            for (int index = 0; index < MAX_CANDLES_PER_SYMBOL; index++) {
                BigDecimal open = price;
                double movement = seedRandom.nextGaussian() * 0.003;
                BigDecimal close = open.multiply(BigDecimal.valueOf(Math.exp(movement)))
                        .setScale(priceScaleFor(symbol), RoundingMode.HALF_UP);
                if (index == MAX_CANDLES_PER_SYMBOL - 1) {
                    close = currentPrice.setScale(priceScaleFor(symbol), RoundingMode.HALF_UP);
                }
                BigDecimal wick = open.max(close).multiply(new BigDecimal("0.001"));
                BigDecimal high = open.max(close).add(wick).setScale(priceScaleFor(symbol), RoundingMode.HALF_UP);
                BigDecimal low = open.min(close).subtract(wick)
                        .max(BigDecimal.ONE.movePointLeft(priceScaleFor(symbol)))
                        .setScale(priceScaleFor(symbol), RoundingMode.HALF_UP);
                candles.put(candleTime, new Candle(candleTime, open, high, low, close,
                        1_000L + seedRandom.nextInt(50_000)));
                price = close;
                candleTime += duration;
            }
            histories.put(timeframe.getKey(), candles);
            if ("1D".equals(timeframe.getKey()) && candles.size() > 1) {
                previousCloses.put(symbol, candles.lowerEntry(latestCandleTime).getValue().close);
            }
        }
    }

    private Map<String, Object> generateDepth(String symbol, BigDecimal lastPrice, Instant timestamp) {
        int priceScale = priceScaleFor(symbol);
        BigDecimal minimumTick = BigDecimal.ONE.movePointLeft(priceScale);
        BigDecimal step = lastPrice.multiply(new BigDecimal("0.00015"))
                .max(minimumTick)
                .setScale(priceScale, RoundingMode.HALF_UP);
        List<Map<String, Object>> bids = new ArrayList<>(5);
        List<Map<String, Object>> asks = new ArrayList<>(5);
        long totalBuyQuantity = 0;
        long totalSellQuantity = 0;

        for (int level = 1; level <= 5; level++) {
            long bidQuantity = random.nextInt(1151) + 50;
            long askQuantity = random.nextInt(1151) + 50;
            BigDecimal bidPrice = lastPrice.subtract(step.multiply(BigDecimal.valueOf(level)))
                    .max(minimumTick).setScale(priceScale, RoundingMode.HALF_UP);
            BigDecimal askPrice = lastPrice.add(step.multiply(BigDecimal.valueOf(level)))
                    .setScale(priceScale, RoundingMode.HALF_UP);
            bids.add(Map.of("price", bidPrice, "quantity", bidQuantity, "orders", random.nextInt(20) + 1));
            asks.add(Map.of("price", askPrice, "quantity", askQuantity, "orders", random.nextInt(20) + 1));
            totalBuyQuantity += bidQuantity;
            totalSellQuantity += askQuantity;
        }

        long totalQuantity = totalBuyQuantity + totalSellQuantity;
        int buyPercentage = (int) Math.round(totalBuyQuantity * 100.0 / totalQuantity);
        Map<String, Object> depth = new LinkedHashMap<>();
        depth.put("symbol", symbol);
        depth.put("bids", bids);
        depth.put("asks", asks);
        depth.put("totalBuyQuantity", totalBuyQuantity);
        depth.put("totalSellQuantity", totalSellQuantity);
        depth.put("buyPercentage", buyPercentage);
        depth.put("sellPercentage", 100 - buyPercentage);
        depth.put("timestamp", timestamp.toString());
        return depth;
    }

    private String normalizeSymbol(String symbol) {
        return symbol.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private long epochSecond(Instant timestamp) {
        return timestamp.getEpochSecond();
    }

    private BigDecimal normalizePrice(String symbol, BigDecimal price) {
        return price.setScale(priceScaleFor(symbol), RoundingMode.HALF_UP);
    }

    private static boolean isIndex(String symbol) {
        return "NIFTY".equals(symbol) || "SENSEX".equals(symbol) || "BANKNIFTY".equals(symbol);
    }

    private static Exchange exchangeFor(String symbol) {
        if (symbol.startsWith("BINANCE:")) {
            return Exchange.CRYPTO;
        }
        if ("SENSEX".equals(symbol)) {
            return Exchange.BSE;
        }
        return isIndex(symbol) || isIndianStock(symbol) ? Exchange.NSE : Exchange.US;
    }

    private static boolean isIndianStock(String symbol) {
        return switch (symbol) {
            case "ZETWERK", "SWIGGY", "SUZLON", "TATASTEEL", "RELIANCE", "INFY" -> true;
            default -> false;
        };
    }

    private int priceScaleFor(String symbol) {
        return symbol.startsWith("BINANCE:") ? 8 : 2;
    }

    private static final class Instrument {
        private final String symbol;
        private final String name;
        private final Exchange exchange;
        private final boolean tradable;

        private Instrument(String symbol, String name, Exchange exchange, boolean tradable) {
            this.symbol = symbol;
            this.name = name;
            this.exchange = exchange;
            this.tradable = tradable;
        }
    }

    private static final class Candle {
        private final long time;
        private final BigDecimal open;
        private BigDecimal high;
        private BigDecimal low;
        private BigDecimal close;
        private long volume;

        private Candle(long time, BigDecimal price, long volume) {
            this(time, price, price, price, price, volume);
        }

        private Candle(long time, BigDecimal open, BigDecimal high, BigDecimal low,
                       BigDecimal close, long volume) {
            this.time = time;
            this.open = open;
            this.high = high;
            this.low = low;
            this.close = close;
            this.volume = volume;
        }

        private void update(BigDecimal price, long tickVolume) {
            high = high.max(price);
            low = low.min(price);
            close = price;
            volume += tickVolume;
        }
    }

    public record MarketCandle(long time, BigDecimal open, BigDecimal high,
                               BigDecimal low, BigDecimal close, long volume) {
    }

    public record MarketQuote(String symbol, String name, Exchange exchange, BigDecimal price,
                              BigDecimal previousClose, BigDecimal change, BigDecimal changePercent,
                              boolean tradable) {
    }
}
