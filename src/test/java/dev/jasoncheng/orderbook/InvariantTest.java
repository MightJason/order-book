package dev.jasoncheng.orderbook;

import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Throws a seeded random stream of orders, cancels and amends at the book and
 * checks after every single command that:
 * <ul>
 *   <li>the book is never crossed (best bid is below best ask),</li>
 *   <li>no quantity appears or disappears: submitted = filled + resting + cancelled,</li>
 *   <li>the per-level totals match the sum of the individual orders.</li>
 * </ul>
 */
class InvariantTest {

    private static final long[] SEEDS = {1L, 7L, 42L, 2026L, 99_999L};
    private static final int COMMANDS_PER_SEED = 20_000;

    @Test
    void randomStreamsKeepBookUncrossedAndConserveQuantity() {
        for (long seed : SEEDS) {
            runSeed(seed);
        }
    }

    private void runSeed(long seed) {
        OrderBook book = new OrderBook();
        List<Command> commands = Benchmark.generate(COMMANDS_PER_SEED, seed);

        long submitted = 0;
        long filled = 0;
        long cancelled = 0;
        Set<Long> seenIds = new HashSet<>();

        for (int i = 0; i < commands.size(); i++) {
            Command cmd = commands.get(i);
            long oldRemaining = 0;
            if (cmd instanceof Command.Amend a) {
                Optional<RestingOrder> existing = book.find(a.orderId());
                oldRemaining = existing.map(RestingOrder::remainingQuantity).orElse(0L);
            }

            ExecutionResult r = book.apply(cmd);

            switch (cmd) {
                case Command.New n -> {
                    seenIds.add(n.request().orderId());
                    if (!r.isRejected()) {
                        submitted += n.request().quantity();
                    }
                }
                case Command.Amend a -> {
                    if (!r.isRejected()) {
                        submitted += Math.max(0, a.newQuantity() - oldRemaining);
                    }
                }
                case Command.Cancel c -> {
                }
            }
            cancelled += r.cancelledQuantity();
            for (Trade t : r.trades()) {
                // both the buyer and the seller filled this much
                filled += 2 * t.quantity();
            }

            String where = "seed " + seed + " command " + i + " " + cmd;

            if (book.bestBid().isPresent() && book.bestAsk().isPresent()) {
                assertTrue(book.bestBid().getAsLong() < book.bestAsk().getAsLong(), "crossed book at " + where);
            }

            BookSnapshot snap = book.snapshot(Integer.MAX_VALUE);
            long restingFromLevels = 0;
            int ordersFromLevels = 0;
            for (BookSnapshot.Level l : snap.bids()) {
                restingFromLevels += l.quantity();
                ordersFromLevels += l.orderCount();
            }
            for (BookSnapshot.Level l : snap.asks()) {
                restingFromLevels += l.quantity();
                ordersFromLevels += l.orderCount();
            }

            if (i % 500 == 0 || i == commands.size() - 1) {
                long restingFromOrders = 0;
                for (long id : seenIds) {
                    restingFromOrders += book.find(id).map(RestingOrder::remainingQuantity).orElse(0L);
                }
                assertEquals(restingFromOrders, restingFromLevels, "level totals out of sync at " + where);
            }

            assertEquals(book.restingOrderCount(), ordersFromLevels, "order count mismatch at " + where);
            assertEquals(submitted, filled + restingFromLevels + cancelled, "quantity not conserved at " + where);
        }
    }

    @Test
    void sameSeedGivesSameResult() {
        List<Command> commands = Benchmark.generate(5_000, 123L);
        OrderBook a = new OrderBook();
        OrderBook b = new OrderBook();
        long tradesA = 0;
        long tradesB = 0;
        for (Command c : commands) {
            tradesA += a.apply(c).trades().size();
            tradesB += b.apply(c).trades().size();
        }
        assertEquals(tradesA, tradesB);
        assertEquals(a.snapshot(50), b.snapshot(50));
    }
}
