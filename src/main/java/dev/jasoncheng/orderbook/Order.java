package dev.jasoncheng.orderbook;

/**
 * A resting order. Internal and mutable on purpose: it doubles as a node in the
 * doubly linked FIFO queue of its price level, which is what makes cancel O(1)
 * once the HashMap lookup has found it.
 */
final class Order {
    final long orderId;
    final Side side;
    final long price;
    final long sequence;
    long remaining;

    Order prev;
    Order next;
    PriceLevel level;

    Order(long orderId, Side side, long price, long remaining, long sequence) {
        this.orderId = orderId;
        this.side = side;
        this.price = price;
        this.remaining = remaining;
        this.sequence = sequence;
    }

    RestingOrder view() {
        return new RestingOrder(orderId, side, price, remaining, sequence);
    }
}
