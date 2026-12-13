package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.service.OrderMatchingService;
import com.tradepulse.tradepulse.market.MarketDataProcessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.simp.SimpMessagingTemplate;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import org.mockito.ArgumentCaptor;

class MarketDataSimulatorTest {

    private SimpMessagingTemplate messagingTemplate;
    private OrderMatchingService orderMatchingService;
    private MarketDataProcessor marketDataProcessor;
    private MarketDataSimulator simulator;

    @BeforeEach
    void setUp() {
        messagingTemplate = mock(SimpMessagingTemplate.class);
        orderMatchingService = mock(OrderMatchingService.class);
        marketDataProcessor = new MarketDataProcessor(messagingTemplate, orderMatchingService);
        simulator = new MarketDataSimulator(marketDataProcessor);
    }

    @Test
    void publishesTicksForEverySupportedInstrument() {
        simulator.sendTick();

        ArgumentCaptor<String> topicCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> tickCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate, times(14)).convertAndSend(topicCaptor.capture(), tickCaptor.capture());
        Set<String> symbols = Set.of("RELIANCE", "TCS", "HDFCBANK", "INFY", "TATAMOTORS",
                "SUZLON", "NIFTY", "SENSEX", "BANKNIFTY", "BINANCE:BTCUSDT", "BINANCE:ETHUSDT");

        Set<String> observedTicks = new HashSet<>();
        int indexUpdates = 0;
        for (int index = 0; index < topicCaptor.getAllValues().size(); index++) {
            String topic = topicCaptor.getAllValues().get(index);
            if (topic.startsWith("/topic/ticks/")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> message = (Map<String, Object>) tickCaptor.getAllValues().get(index);
                String symbol = topic.substring("/topic/ticks/".length());
                observedTicks.add(topic);
                assertEquals(symbol, message.get("symbol"));
                assertTrue(((BigDecimal) message.get("price")).signum() > 0);
                assertTrue(((BigDecimal) message.get("open")).signum() > 0);
                assertTrue(((BigDecimal) message.get("high")).compareTo((BigDecimal) message.get("low")) >= 0);
                assertEquals(message.get("price"), message.get("close"));
                assertTrue(((BigDecimal) message.get("sessionOpen")).signum() > 0);
                long tickVolume = (long) message.get("tickVolume");
                assertTrue(tickVolume >= 50 && tickVolume <= 500);
                assertTrue(((Number) message.get("volume")).longValue() >= tickVolume);
                assertTrue(((Number) message.get("barTime")).longValue() % 60 == 0);
                verify(orderMatchingService).matchPendingOrders(eq(symbol), any(BigDecimal.class));
            } else {
                assertEquals("/topic/indices", topic);
                assertEquals(3, ((List<?>) tickCaptor.getAllValues().get(index)).size());
                indexUpdates++;
            }
        }
        assertEquals(symbols.stream().map(symbol -> "/topic/ticks/" + symbol)
                .collect(java.util.stream.Collectors.toSet()), observedTicks);
        assertEquals(3, indexUpdates);
        assertEquals(11, marketDataProcessor.getMarketQuotes().size());
    }

    @Test
    void registersDashboardSymbolsAndSeedsTheirCandlesBeforeTheFirstTick() {
        Set<String> requiredSymbols = Set.of(
                "NIFTY", "SENSEX", "BANKNIFTY", "BINANCE:BTCUSDT", "BINANCE:ETHUSDT",
                "TCS", "HDFCBANK", "SUZLON", "TATAMOTORS", "RELIANCE", "INFY");
        Set<String> registeredSymbols = marketDataProcessor.getMarketQuotes().stream()
                .map(MarketDataProcessor.MarketQuote::symbol)
                .collect(java.util.stream.Collectors.toSet());

        assertTrue(registeredSymbols.containsAll(requiredSymbols));
        requiredSymbols.forEach(symbol -> {
            var quote = marketDataProcessor.getMarketQuotes().stream()
                    .filter(item -> item.symbol().equals(symbol))
                    .findFirst()
                    .orElseThrow();
            assertTrue(quote.price().signum() > 0);
            assertEquals(200, marketDataProcessor.getRecentCandles(symbol, "1m").size());
        });
    }

    @Test
    void seedsHistoryAndRetainsLast200OneMinuteCandles() {
        assertEquals(200, marketDataProcessor.getRecentCandles("RELIANCE", "1m").size());
        assertEquals(200, marketDataProcessor.getRecentCandles("RELIANCE", "1D").size());
        assertEquals(200, marketDataProcessor.getRecentCandles("RELIANCE", "1W").size());
        assertEquals(200, marketDataProcessor.getRecentCandles("RELIANCE", "1M").size());
        assertEquals(200, marketDataProcessor.getRecentCandles("RELIANCE", "1Y").size());

        SimpMessagingTemplate freshMessaging = mock(SimpMessagingTemplate.class);
        OrderMatchingService freshMatching = mock(OrderMatchingService.class);
        MarketDataProcessor freshProcessor = new MarketDataProcessor(freshMessaging, freshMatching);
        Instant firstMinute = Instant.parse("2026-11-04T10:00:00Z");
        freshProcessor.processTick("AAPL", new BigDecimal("100.00"), 10, firstMinute);
        freshProcessor.processTick("AAPL", new BigDecimal("105.00"), 20, firstMinute.plusSeconds(30));
        freshProcessor.processTick("AAPL", new BigDecimal("98.00"), 30, firstMinute.plusSeconds(59));

        var firstCandle = freshProcessor.getRecentCandles("AAPL").get(0);
        assertEquals(firstMinute.getEpochSecond(), firstCandle.time());
        assertEquals(new BigDecimal("100.00"), firstCandle.open());
        assertEquals(new BigDecimal("105.00"), firstCandle.high());
        assertEquals(new BigDecimal("98.00"), firstCandle.low());
        assertEquals(new BigDecimal("98.00"), firstCandle.close());
        assertEquals(60, firstCandle.volume());

        for (int minute = 1; minute <= 250; minute++) {
            freshProcessor.processTick("AAPL", new BigDecimal("100.00"), 1,
                    firstMinute.plusSeconds(minute * 60L));
        }
        var retainedCandles = freshProcessor.getRecentCandles("AAPL");
        assertEquals(200, retainedCandles.size());
        assertEquals(firstMinute.plusSeconds(51 * 60L).getEpochSecond(), retainedCandles.get(0).time());
        assertEquals(firstMinute.plusSeconds(250 * 60L).getEpochSecond(),
                retainedCandles.get(retainedCandles.size() - 1).time());
    }

    @Test
    void aggregatesMinuteAndLongerTimeframeBars() {
        MarketDataProcessor processor = new MarketDataProcessor(
                mock(SimpMessagingTemplate.class), mock(OrderMatchingService.class));
        Instant start = Instant.parse("2026-11-04T10:00:00Z");
        processor.processTick("TEST", new BigDecimal("100.00"), 10, start);
        processor.processTick("TEST", new BigDecimal("101.00"), 20, start.plusSeconds(60));
        processor.processTick("TEST", new BigDecimal("102.00"), 30, start.plusSeconds(300));
        processor.processTick("TEST", new BigDecimal("99.00"), 40, start.plusSeconds(86_400));

        assertEquals(4, processor.getRecentCandles("TEST", "1m").size());
        var firstDailyBar = processor.getRecentCandles("TEST", "1D").get(0);
        assertEquals(2, processor.getRecentCandles("TEST", "1D").size());
        assertEquals(new BigDecimal("100.00"), firstDailyBar.open());
        assertEquals(new BigDecimal("102.00"), firstDailyBar.high());
        assertEquals(new BigDecimal("100.00"), firstDailyBar.low());
        assertEquals(new BigDecimal("102.00"), firstDailyBar.close());
        assertEquals(60, firstDailyBar.volume());
        Instant end = start.plusSeconds(86_400);
        assertEquals(expectedBucketCount(start, end, 604_800),
                processor.getRecentCandles("TEST", "1W").size());
        assertEquals(expectedBucketCount(start, end, 2_592_000),
                processor.getRecentCandles("TEST", "1M").size());
        assertEquals(expectedBucketCount(start, end, 31_536_000),
                processor.getRecentCandles("TEST", "1Y").size());
    }

    private long expectedBucketCount(Instant start, Instant end, long durationSeconds) {
        return end.getEpochSecond() / durationSeconds
                - start.getEpochSecond() / durationSeconds + 1;
    }
}
