package dev.jasoncheng.orderbook;

import java.util.List;

/**
 * What happened to one command.
 *
 * <p>For a new order, filled + resting + cancelled equals the submitted quantity.
 * For an amend, cancelled is the quantity the amend took away (if it shrank the
 * order) and filled + resting is the new quantity.
 */
public record ExecutionResult(long orderId, Status status, long filledQuantity, long restingQuantity,
                              long cancelledQuantity, List<Trade> trades, String rejectReason) {

    public enum Status {
        /** Some or all of the order is sitting on the book. */
        RESTING,
        /** The order traded completely. */
        FILLED,
        /** Whatever did not trade was cancelled (IOC, FOK, market, or an explicit cancel). */
        CANCELLED,
        /** The command was not applied at all. */
        REJECTED
    }

    public ExecutionResult {
        trades = List.copyOf(trades);
    }

    static ExecutionResult rejected(long orderId, String reason) {
        return new ExecutionResult(orderId, Status.REJECTED, 0, 0, 0, List.of(), reason);
    }

    public boolean isRejected() {
        return status == Status.REJECTED;
    }
}
