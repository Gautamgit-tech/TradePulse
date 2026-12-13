package com.tradepulse.tradepulse.service;

import com.tradepulse.tradepulse.dto.AnalyticsSummaryResponse;
import com.tradepulse.tradepulse.dto.LeaderboardEntry;
import com.tradepulse.tradepulse.dto.PortfolioAllocation;
import com.tradepulse.tradepulse.dto.PortfolioPosition;
import com.tradepulse.tradepulse.dto.PortfolioResponse;
import com.tradepulse.tradepulse.model.Order;
import com.tradepulse.tradepulse.model.OrderSide;
import com.tradepulse.tradepulse.model.OrderStatus;
import com.tradepulse.tradepulse.model.User;
import com.tradepulse.tradepulse.repository.OrderRepository;
import com.tradepulse.tradepulse.repository.UserRepository;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

@Service
public class AnalyticsService {

    private static final BigDecimal HUNDRED = new BigDecimal("100");
    private static final List<LeaderboardEntry> DEMO_TRADERS = List.of(
            new LeaderboardEntry(0, "Aanya Mehta", new BigDecimal("18.42"),
                    new BigDecimal("12450.00"), new BigDecimal("6820.00"), 84,
                    new BigDecimal("62.50"), true),
            new LeaderboardEntry(0, "Arjun Rao", new BigDecimal("12.76"),
                    new BigDecimal("9340.00"), new BigDecimal("3420.00"), 61,
                    new BigDecimal("59.02"), true),
            new LeaderboardEntry(0, "Mira Shah", new BigDecimal("8.31"),
                    new BigDecimal("5210.00"), new BigDecimal("3100.00"), 47,
                    new BigDecimal("55.32"), true));

    private final UserRepository userRepository;
    private final OrderRepository orderRepository;
    private final PortfolioService portfolioService;

    public AnalyticsService(UserRepository userRepository,
                            OrderRepository orderRepository,
                            PortfolioService portfolioService) {
        this.userRepository = userRepository;
        this.orderRepository = orderRepository;
        this.portfolioService = portfolioService;
    }

    public AnalyticsSummaryResponse getSummary(String userId) {
        List<Order> fills = orderRepository.findByUserIdAndStatus(userId, OrderStatus.FILLED);
        PortfolioResponse portfolio = portfolioService.getPortfolio(userId);
        BigDecimal realized = realizedPnl(fills);
        BigDecimal unrealized = portfolio.currentValue().subtract(portfolio.investedAmount());
        BigDecimal capitalDeployed = capitalDeployed(fills);
        List<PortfolioAllocation> allocation = allocation(portfolio);
        return new AnalyticsSummaryResponse(
                percentage(realized.add(unrealized), capitalDeployed),
                money(realized),
                money(unrealized),
                fills.size(),
                winRate(fills),
                allocation);
    }

    public List<LeaderboardEntry> getLeaderboard() {
        List<LeaderboardEntry> entries = new ArrayList<>(DEMO_TRADERS);
        for (User user : userRepository.findAll()) {
            List<Order> fills = orderRepository.findByUserIdAndStatus(user.getId(), OrderStatus.FILLED);
            PortfolioResponse portfolio = portfolioService.getPortfolio(user.getId());
            BigDecimal realized = realizedPnl(fills);
            BigDecimal unrealized = portfolio.currentValue().subtract(portfolio.investedAmount());
            entries.add(new LeaderboardEntry(0,
                    "Trader #" + user.getId().substring(Math.max(0, user.getId().length() - 6)),
                    percentage(realized.add(unrealized), capitalDeployed(fills)),
                    money(realized),
                    money(unrealized),
                    fills.size(),
                    winRate(fills),
                    user.isDemoAccount()));
        }
        entries.sort(Comparator.comparing(LeaderboardEntry::portfolioReturnPercent).reversed()
                .thenComparing(LeaderboardEntry::traderName));
        return IntStream.range(0, Math.min(20, entries.size()))
                .mapToObj(index -> {
                    LeaderboardEntry entry = entries.get(index);
                    return new LeaderboardEntry(index + 1, entry.traderName(),
                            entry.portfolioReturnPercent(), entry.realizedPnl(), entry.unrealizedPnl(),
                            entry.totalTradesCount(), entry.winRatePercent(), entry.demo());
                })
                .toList();
    }

    private List<PortfolioAllocation> allocation(PortfolioResponse portfolio) {
        List<PortfolioPosition> positions = new ArrayList<>(portfolio.holdings());
        positions.addAll(portfolio.positions());
        BigDecimal total = positions.stream().map(PortfolioPosition::currentValue)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        if (total.signum() <= 0) {
            return List.of();
        }
        return positions.stream()
                .map(position -> new PortfolioAllocation(position.symbol(), position.productType().name(),
                        money(position.currentValue()),
                        position.currentValue().multiply(HUNDRED).divide(total, 2, RoundingMode.HALF_UP)))
                .sorted(Comparator.comparing(PortfolioAllocation::currentValue).reversed())
                .toList();
    }

    private BigDecimal realizedPnl(List<Order> fills) {
        return fills.stream()
                .filter(order -> order.getSide() == OrderSide.SELL)
                .map(order -> order.getRealizedPnl() == null ? BigDecimal.ZERO : order.getRealizedPnl())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal capitalDeployed(List<Order> fills) {
        return fills.stream()
                .filter(order -> order.getSide() == OrderSide.BUY)
                .map(order -> (order.getExecutedPrice() == null ? order.getPrice() : order.getExecutedPrice())
                        .multiply(order.getFilledQuantity() == null ? order.getQuantity() : order.getFilledQuantity()))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private BigDecimal winRate(List<Order> fills) {
        List<Order> sells = fills.stream().filter(order -> order.getSide() == OrderSide.SELL).toList();
        if (sells.isEmpty()) {
            return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        }
        long wins = sells.stream().filter(order -> order.getRealizedPnl() != null
                && order.getRealizedPnl().signum() > 0).count();
        return BigDecimal.valueOf(wins).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(sells.size()), 2, RoundingMode.HALF_UP);
    }

    private BigDecimal percentage(BigDecimal value, BigDecimal capital) {
        return capital.signum() == 0 ? BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP)
                : value.multiply(HUNDRED).divide(capital, 2, RoundingMode.HALF_UP);
    }

    private BigDecimal money(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP);
    }
}
