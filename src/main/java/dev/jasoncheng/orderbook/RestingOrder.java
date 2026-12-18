package dev.jasoncheng.orderbook;

/** Read-only copy of a resting order, so callers can't mutate book state. */
public record RestingOrder(long orderId, Side side, long price, long remainingQuantity, long sequence) {
}
