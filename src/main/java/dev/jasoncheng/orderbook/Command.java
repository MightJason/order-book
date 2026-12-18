package dev.jasoncheng.orderbook;

/** The three things you can ask the book to do. Used by the replay tool and the benchmark. */
public sealed interface Command {

    record New(OrderRequest request) implements Command {
    }

    record Cancel(long orderId) implements Command {
    }

    record Amend(long orderId, long newPrice, long newQuantity) implements Command {
    }
}
