package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.market.MarketDataProvider;
import com.tradepulse.tradepulse.model.Exchange;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

public class MarketDataSimulator implements MarketDataProvider {

    private final MarketDataProcessor marketDataProcessor;
    private final ConcurrentHashMap<String, BigDecimal> currentPrices = new ConcurrentHashMap<>();
    private final Set<String> externallyManagedSymbols = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<String, Long> lastExternalTickTimes = new ConcurrentHashMap<>();
    private ScheduledExecutorService scheduler;
    private ScheduledFuture<?> tickTask;
    private volatile boolean running;

    public MarketDataSimulator(MarketDataProcessor marketDataProcessor) {
        this.marketDataProcessor = marketDataProcessor;
        currentPrices.put("AAPL", new BigDecimal("2475.00"));
        currentPrices.put("NVDA", new BigDecimal("1180.00"));
        currentPrices.put("MSFT", new BigDecimal("820.00"));
        currentPrices.put("TSLA", new BigDecimal("245.00"));
        currentPrices.put("AMZN", new BigDecimal("185.00"));
        currentPrices.put("GOOGL", new BigDecimal("175.00"));
        currentPrices.put("BINANCE:BTCUSDT", new BigDecimal("60000.00000000"));
        currentPrices.put("BINANCE:ETHUSDT", new BigDecimal("3000.00000000"));
        currentPrices.put("BINANCE:SOLUSDT", new BigDecimal("150.00000000"));
        currentPrices.put("ZETWERK", new BigDecimal("820.00"));
        currentPrices.put("SWIGGY", new BigDecimal("410.00"));
        currentPrices.put("SUZLON", new BigDecimal("58.00"));
        currentPrices.put("TATASTEEL", new BigDecimal("158.00"));
        currentPrices.put("RELIANCE", new BigDecimal("1420.00"));
        currentPrices.put("INFY", new BigDecimal("1760.00"));
        currentPrices.put("NIFTY", new BigDecimal("24500.00"));
        currentPrices.put("SENSEX", new BigDecimal("80500.00"));
        currentPrices.put("BANKNIFTY", new BigDecimal("52000.00"));
        currentPrices.forEach((symbol, price) -> {
            Exchange exchange = symbol.startsWith("BINANCE:") ? Exchange.CRYPTO
                    : "SENSEX".equals(symbol) ? Exchange.BSE
                    : isIndianStock(symbol) || isIndex(symbol) ? Exchange.NSE : Exchange.US;
            boolean tradable = !isIndex(symbol);
            String name = instrumentName(symbol);
            marketDataProcessor.registerInstrument(symbol, name, exchange, price, tradable);
        });
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(task -> {
            Thread thread = new Thread(task, "tradepulse-market-simulator");
            thread.setDaemon(true);
            return thread;
        });
        running = true;
        tickTask = scheduler.scheduleAtFixedRate(this::sendTick, 0, 1, TimeUnit.SECONDS);
    }

    @Override
    public synchronized void stop() {
        running = false;
        if (tickTask != null) {
            tickTask.cancel(false);
            tickTask = null;
        }
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
    }

    @Override
    public boolean isConnected() {
        return running;
    }

    @Override
    public String getProviderName() {
        return "SIMULATOR";
    }

    public void sendTick() {
        Instant timestamp = Instant.now();
        currentPrices.forEach((symbol, currentPrice) -> {
            long lastExternalTick = lastExternalTickTimes.getOrDefault(symbol, 0L);
            if (externallyManagedSymbols.contains(symbol)
                    && timestamp.toEpochMilli() - lastExternalTick < 5_000) {
                return;
            }
            double volatility = symbol.startsWith("BINANCE:") ? 0.60 : 0.30;
            double secondsPerTradingYear = symbol.startsWith("BINANCE:")
                    ? 365.0 * 24 * 60 * 60
                    : 252.0 * 6.5 * 60 * 60;
            double timeStep = 1.0 / secondsPerTradingYear;
            double exponent = -0.5 * volatility * volatility * timeStep
                    + volatility * Math.sqrt(timeStep) * ThreadLocalRandom.current().nextGaussian();
            BigDecimal nextPrice = currentPrice.multiply(BigDecimal.valueOf(Math.exp(exponent)))
                    .max(BigDecimal.ONE.movePointLeft(priceScaleFor(symbol)))
                    .setScale(priceScaleFor(symbol), RoundingMode.HALF_UP);
            long tickVolume = ThreadLocalRandom.current().nextInt(50, 501);
            marketDataProcessor.processTick(symbol, nextPrice, tickVolume, timestamp);
            currentPrices.put(symbol, nextPrice);
        });
    }

    public void setExternallyManagedSymbols(Set<String> symbols) {
        externallyManagedSymbols.clear();
        externallyManagedSymbols.addAll(symbols);
    }

    public void markExternalTick(String symbol, BigDecimal price, Instant timestamp) {
        currentPrices.put(symbol, price.setScale(priceScaleFor(symbol), RoundingMode.HALF_UP));
        lastExternalTickTimes.put(symbol, timestamp.toEpochMilli());
    }

    private boolean isIndianStock(String symbol) {
        return switch (symbol) {
            case "ZETWERK", "SWIGGY", "SUZLON", "TATASTEEL", "RELIANCE", "INFY" -> true;
            default -> false;
        };
    }

    private boolean isIndex(String symbol) {
        return switch (symbol) {
            case "NIFTY", "SENSEX", "BANKNIFTY" -> true;
            default -> false;
        };
    }

    private String instrumentName(String symbol) {
        return switch (symbol) {
            case "ZETWERK" -> "Zetwerk";
            case "SWIGGY" -> "Swiggy";
            case "SUZLON" -> "Suzlon Energy";
            case "TATASTEEL" -> "Tata Steel";
            case "RELIANCE" -> "Reliance Industries";
            case "INFY" -> "Infosys";
            case "NIFTY" -> "NIFTY 50";
            case "SENSEX" -> "SENSEX";
            case "BANKNIFTY" -> "NIFTY Bank";
            case "BINANCE:BTCUSDT" -> "Bitcoin / Tether";
            case "BINANCE:ETHUSDT" -> "Ethereum / Tether";
            case "BINANCE:SOLUSDT" -> "Solana / Tether";
            case "AAPL" -> "Apple";
            case "NVDA" -> "NVIDIA";
            case "MSFT" -> "Microsoft";
            case "TSLA" -> "Tesla";
            case "AMZN" -> "Amazon";
            case "GOOGL" -> "Alphabet";
            default -> symbol;
        };
    }

    private int priceScaleFor(String symbol) {
        return symbol.startsWith("BINANCE:") ? 8 : 2;
    }
}
