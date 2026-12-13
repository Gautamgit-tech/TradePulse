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
    void publishesAndMatchesTicksForEveryWatchlistSymbol() {
        simulator.sendTick();

        ArgumentCaptor<String> topicCaptor = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<Object> tickCaptor = ArgumentCaptor.forClass(Object.class);
        verify(messagingTemplate, times(39)).convertAndSend(topicCaptor.capture(), tickCaptor.capture());
        Set<String> symbols = Set.of("AAPL", "NVDA", "MSFT", "TSLA", "AMZN", "GOOGL",
                "BINANCE:BTCUSDT", "BINANCE:ETHUSDT", "BINANCE:SOLUSDT", "ZETWERK",
                "SWIGGY", "SUZLON", "TATASTEEL", "RELIANCE", "INFY", "NIFTY",
                "SENSEX", "BANKNIFTY");

        Set<String> observedTicks = new HashSet<>();
        Set<String> observedDepth = new HashSet<>();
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
                long tickVolume = (long) message.get("tickVolume");
                assertTrue(tickVolume >= 50 && tickVolume <= 500);
                assertTrue(((Number) message.get("volume")).longValue() >= tickVolume);
                assertTrue(((Number) message.get("barTime")).longValue() % 60 == 0);
                verify(orderMatchingService).matchPendingOrders(eq(symbol), any(BigDecimal.class));
            } else if (topic.startsWith("/topic/depth/")) {
                @SuppressWarnings("unchecked")
                Map<String, Object> message = (Map<String, Object>) tickCaptor.getAllValues().get(index);
                String symbol = topic.substring("/topic/depth/".length());
                observedDepth.add(topic);
                assertEquals(symbol, message.get("symbol"));
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> bids = (List<Map<String, Object>>) message.get("bids");
                @SuppressWarnings("unchecked")
                List<Map<String, Object>> asks = (List<Map<String, Object>>) message.get("asks");
                assertEquals(5, bids.size());
                assertEquals(5, asks.size());
                assertTrue(((Number) message.get("buyPercentage")).intValue()
                        + ((Number) message.get("sellPercentage")).intValue() == 100);
                long bidTotal = 0;
                long askTotal = 0;
                for (int level = 0; level < 5; level++) {
                    bidTotal += ((Number) bids.get(level).get("quantity")).longValue();
                    askTotal += ((Number) asks.get(level).get("quantity")).longValue();
                    long bidQuantity = ((Number) bids.get(level).get("quantity")).longValue();
                    long askQuantity = ((Number) asks.get(level).get("quantity")).longValue();
                    assertTrue(bidQuantity >= 50 && bidQuantity <= 1200);
                    assertTrue(askQuantity >= 50 && askQuantity <= 1200);
                    if (level > 0) {
                        assertTrue(((BigDecimal) bids.get(level - 1).get("price"))
                                .compareTo((BigDecimal) bids.get(level).get("price")) > 0);
                        assertTrue(((BigDecimal) asks.get(level - 1).get("price"))
                                .compareTo((BigDecimal) asks.get(level).get("price")) < 0);
                    }
                }
                assertEquals(bidTotal, ((Number) message.get("totalBuyQuantity")).longValue());
                assertEquals(askTotal, ((Number) message.get("totalSellQuantity")).longValue());
            } else {
                assertEquals("/topic/indices", topic);
                assertEquals(3, ((List<?>) tickCaptor.getAllValues().get(index)).size());
                indexUpdates++;
            }
        }
        assertEquals(symbols.stream().map(symbol -> "/topic/ticks/" + symbol)
                .collect(java.util.stream.Collectors.toSet()), observedTicks);
        assertEquals(symbols.stream().map(symbol -> "/topic/depth/" + symbol)
                .collect(java.util.stream.Collectors.toSet()), observedDepth);
        assertEquals(3, indexUpdates);
        assertEquals(18, marketDataProcessor.getMarketQuotes().size());
    }

    @Test
    void seedsHistoryAndRetainsLast200OneMinuteCandles() {
        assertEquals(200, marketDataProcessor.getRecentCandles("AAPL", "1m").size());
        assertEquals(200, marketDataProcessor.getRecentCandles("AAPL", "5m").size());
        assertEquals(200, marketDataProcessor.getRecentCandles("AAPL", "1D").size());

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
    void aggregatesOneMinuteFiveMinuteAndDailyBars() {
        MarketDataProcessor processor = new MarketDataProcessor(
                mock(SimpMessagingTemplate.class), mock(OrderMatchingService.class));
        Instant start = Instant.parse("2026-11-04T10:00:00Z");
        processor.processTick("TEST", new BigDecimal("100.00"), 10, start);
        processor.processTick("TEST", new BigDecimal("101.00"), 20, start.plusSeconds(60));
        processor.processTick("TEST", new BigDecimal("102.00"), 30, start.plusSeconds(300));
        processor.processTick("TEST", new BigDecimal("99.00"), 40, start.plusSeconds(86_400));

        assertEquals(4, processor.getRecentCandles("TEST", "1m").size());
        assertEquals(3, processor.getRecentCandles("TEST", "5m").size());
        var firstDailyBar = processor.getRecentCandles("TEST", "1D").get(0);
        assertEquals(2, processor.getRecentCandles("TEST", "1D").size());
        assertEquals(new BigDecimal("100.00"), firstDailyBar.open());
        assertEquals(new BigDecimal("102.00"), firstDailyBar.high());
        assertEquals(new BigDecimal("100.00"), firstDailyBar.low());
        assertEquals(new BigDecimal("102.00"), firstDailyBar.close());
        assertEquals(60, firstDailyBar.volume());
    }
}
