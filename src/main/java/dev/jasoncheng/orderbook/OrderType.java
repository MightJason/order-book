package dev.jasoncheng.orderbook;

public enum OrderType {
    /** Trades at the given price or better. Any remainder can rest on the book (GTC only). */
    LIMIT,
    /** Trades at whatever prices are on the other side. Never rests. */
    MARKET
}
