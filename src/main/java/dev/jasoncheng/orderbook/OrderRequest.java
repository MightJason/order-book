package dev.jasoncheng.orderbook;

import java.util.Objects;

/**
 * An incoming order. Prices are in ticks (cents in the examples), never doubles.
 * Market orders carry a price of 0 and cannot be GTC because they never rest.
 */
public record OrderRequest(long orderId, Side side, OrderType type, TimeInForce timeInForce,
                           long price, long quantity) {

    public OrderRequest {
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(timeInForce, "timeInForce");
        if (quantity <= 0) {
            throw new IllegalArgumentException("quantity must be positive, got " + quantity);
        }
        if (type == OrderType.LIMIT && price <= 0) {
            throw new IllegalArgumentException("limit price must be positive, got " + price);
        }
        if (type == OrderType.MARKET) {
            if (price != 0) {
                throw new IllegalArgumentException("market orders do not take a price");
            }
            if (timeInForce == TimeInForce.GTC) {
                throw new IllegalArgumentException("market orders cannot be GTC, use IOC or FOK");
            }
        }
    }

    public static OrderRequest limit(long orderId, Side side, long price, long quantity) {
        return new OrderRequest(orderId, side, OrderType.LIMIT, TimeInForce.GTC, price, quantity);
    }

    public static OrderRequest limit(long orderId, Side side, long price, long quantity, TimeInForce tif) {
        return new OrderRequest(orderId, side, OrderType.LIMIT, tif, price, quantity);
    }

    public static OrderRequest market(long orderId, Side side, long quantity) {
        return new OrderRequest(orderId, side, OrderType.MARKET, TimeInForce.IOC, 0, quantity);
    }

    public static OrderRequest market(long orderId, Side side, long quantity, TimeInForce tif) {
        return new OrderRequest(orderId, side, OrderType.MARKET, tif, 0, quantity);
    }
}
