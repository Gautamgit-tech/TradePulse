package com.tradepulse.tradepulse.service;

import com.tradepulse.tradepulse.dto.PortfolioPosition;
import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.market.MarketDataProcessor;
import com.tradepulse.tradepulse.market.MarketDataProcessor.MarketQuote;
import com.tradepulse.tradepulse.model.Holding;
import com.tradepulse.tradepulse.model.ProductType;
import com.tradepulse.tradepulse.model.Wallet;
import com.tradepulse.tradepulse.security.DemoIdentity;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class PortfolioService {

    private static final int MONEY_SCALE = 2;

    private final TradingService tradingService;
    private final HoldingService holdingService;
    private final MarketDataProcessor marketDataProcessor;

    public PortfolioService(TradingService tradingService,
                            HoldingService holdingService,
                            MarketDataProcessor marketDataProcessor) {
        this.tradingService = tradingService;
        this.holdingService = holdingService;
        this.marketDataProcessor = marketDataProcessor;
    }

    public PortfolioResponse getPortfolio(String userId) {
        userId = DemoIdentity.normalizeUserId(userId);
        Wallet wallet = tradingService.getOrCreateWallet(userId);
        Map<String, MarketQuote> quotes = marketDataProcessor.getMarketQuotes().stream()
                .collect(Collectors.toMap(MarketQuote::symbol, Function.identity()));
        List<PortfolioPosition> allPositions = holdingService.getActiveHoldings(userId).stream()
                .map(holding -> toPosition(holding, quotes))
                .toList();
        BigDecimal invested = allPositions.stream()
                .map(PortfolioPosition::investedAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal currentValue = allPositions.stream()
                .map(PortfolioPosition::currentValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal oneDayReturns = allPositions.stream()
                .map(PortfolioPosition::oneDayReturns)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new PortfolioResponse(wallet.getAvailableBalance(), money(invested), money(currentValue),
                money(currentValue.subtract(invested)), money(oneDayReturns),
                allPositions.stream().filter(position -> position.productType() == ProductType.DELIVERY).toList(),
                allPositions.stream().filter(position -> position.productType() == ProductType.INTRADAY).toList());
    }

    private PortfolioPosition toPosition(Holding holding, Map<String, MarketQuote> quotes) {
        BigDecimal quantity = holding.getQuantity() == null ? BigDecimal.ZERO : holding.getQuantity();
        BigDecimal averagePrice = holding.getAverageBuyPrice() == null
                ? BigDecimal.ZERO : holding.getAverageBuyPrice();
        BigDecimal invested = holding.getTotalInvested() == null
                ? averagePrice.multiply(quantity) : holding.getTotalInvested();
        MarketQuote quote = quotes.get(holding.getSymbol());
        BigDecimal lastPrice = quote == null ? averagePrice : quote.price();
        BigDecimal currentValue = lastPrice.multiply(quantity);
        BigDecimal dayReturn = quote == null
                ? BigDecimal.ZERO
                : lastPrice.subtract(quote.previousClose()).multiply(quantity);
        String name = holding.getCompanyName() == null || holding.getCompanyName().isBlank()
                ? quote == null ? holding.getSymbol() : quote.name()
                : holding.getCompanyName();
        return new PortfolioPosition(holding.getSymbol(), name, holding.getProductType(), quantity,
                price(holding.getSymbol(), averagePrice), price(holding.getSymbol(), lastPrice),
                money(invested), money(currentValue),
                money(currentValue.subtract(invested)), money(dayReturn));
    }

    private BigDecimal price(String symbol, BigDecimal value) {
        return value.setScale(symbol.startsWith("BINANCE:") ? 8 : MONEY_SCALE, RoundingMode.HALF_UP);
    }

    private BigDecimal money(BigDecimal value) {
        return value.setScale(MONEY_SCALE, RoundingMode.HALF_UP);
    }
}
