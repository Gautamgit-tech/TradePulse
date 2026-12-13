package com.tradepulse.tradepulse.dto;

import com.tradepulse.tradepulse.model.Order;

import java.math.BigDecimal;
import java.time.Instant;

public record ApiOrderResponse(
        String id,
        String userId,
        String symbol,
        String exchange,
        String side,
        String productType,
        String orderType,
        BigDecimal quantity,
        BigDecimal price,
        BigDecimal stopLossPrice,
        BigDecimal targetPrice,
        String status,
        Instant timestamp) {

    public static ApiOrderResponse from(Order order) {
        String status = switch (order.getStatus()) {
            case PENDING -> "OPEN";
            case FILLED -> "EXECUTED";
            case CANCELLED -> "CANCELLED";
            case REJECTED -> "REJECTED";
        };
        return new ApiOrderResponse(order.getId(), order.getUserId(), order.getSymbol(),
                order.getExchange().name(), order.getSide().name(), order.getProductType().name(),
                order.getOrderType().name(), order.getQuantity(),
                order.getExecutedPrice() == null ? order.getPrice() : order.getExecutedPrice(),
                order.getStopLossPrice(), order.getTargetPrice(),
                status, order.getCreatedAt());
    }
}
