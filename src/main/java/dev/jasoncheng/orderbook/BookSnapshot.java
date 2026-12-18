package dev.jasoncheng.orderbook;

import java.util.List;

/** Top of book, best price first on each side. */
public record BookSnapshot(List<Level> bids, List<Level> asks) {

    public record Level(long price, long quantity, int orderCount) {
    }

    public BookSnapshot {
        bids = List.copyOf(bids);
        asks = List.copyOf(asks);
    }
}
