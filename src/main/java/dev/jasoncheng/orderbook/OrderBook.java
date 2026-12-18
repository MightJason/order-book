package dev.jasoncheng.orderbook;

import dev.jasoncheng.orderbook.ExecutionResult.Status;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.TreeMap;

/**
 * A single-instrument limit order book with price-time priority matching.
 *
 * <p>Bids and asks are TreeMaps keyed by price, so the best level is always the
 * first entry (bids use a reversed comparator). Each level is a FIFO queue of
 * orders. A HashMap from order id to the resting order gives O(1) lookup for
 * cancel and amend.
 *
 * <p>Not thread safe. The idea is that one thread owns the book, which is how
 * most real matching engines are built anyway.
 */
public final class OrderBook {

    private final NavigableMap<Long, PriceLevel> bids = new TreeMap<>(Collections.reverseOrder());
    private final NavigableMap<Long, PriceLevel> asks = new TreeMap<>();
    private final Map<Long, Order> ordersById = new HashMap<>();

    private long nextSequence = 1;
    private long nextTradeId = 1;

    /** Runs any command. Handy for replay files and the benchmark. */
    public ExecutionResult apply(Command command) {
        return switch (command) {
            case Command.New n -> submit(n.request());
            case Command.Cancel c -> cancel(c.orderId());
            case Command.Amend a -> amend(a.orderId(), a.newPrice(), a.newQuantity());
        };
    }

    public ExecutionResult submit(OrderRequest request) {
        Objects.requireNonNull(request, "request");
        long orderId = request.orderId();
        if (ordersById.containsKey(orderId)) {
            return ExecutionResult.rejected(orderId, "duplicate order id " + orderId);
        }

        boolean market = request.type() == OrderType.MARKET;
        long quantity = request.quantity();

        // FOK is checked up front so a kill leaves the book exactly as it was.
        if (request.timeInForce() == TimeInForce.FOK
                && !canFillCompletely(request.side(), market, request.price(), quantity)) {
            return new ExecutionResult(orderId, Status.CANCELLED, 0, 0, quantity, List.of(), null);
        }

        List<Trade> trades = new ArrayList<>();
        long remaining = match(orderId, request.side(), market, request.price(), quantity, trades);
        long filled = quantity - remaining;

        if (remaining == 0) {
            return new ExecutionResult(orderId, Status.FILLED, filled, 0, 0, trades, null);
        }
        if (!market && request.timeInForce() == TimeInForce.GTC) {
            rest(orderId, request.side(), request.price(), remaining);
            return new ExecutionResult(orderId, Status.RESTING, filled, remaining, 0, trades, null);
        }
        return new ExecutionResult(orderId, Status.CANCELLED, filled, 0, remaining, trades, null);
    }

    public ExecutionResult cancel(long orderId) {
        Order order = ordersById.get(orderId);
        if (order == null) {
            return ExecutionResult.rejected(orderId, "unknown order id " + orderId);
        }
        long remaining = order.remaining;
        removeFromBook(order);
        return new ExecutionResult(orderId, Status.CANCELLED, 0, 0, remaining, List.of(), null);
    }

    /**
     * Changes the price and/or quantity of a resting order. newQuantity is the new
     * open quantity, not a delta.
     *
     * <p>Same price and same or smaller quantity: the order is reduced in place and
     * keeps its spot in the queue. Anything else (price change or quantity increase)
     * pulls the order and re-enters it at the back of the queue, and if the new price
     * crosses the spread it matches like a fresh GTC limit order.
     */
    public ExecutionResult amend(long orderId, long newPrice, long newQuantity) {
        Order order = ordersById.get(orderId);
        if (order == null) {
            return ExecutionResult.rejected(orderId, "unknown order id " + orderId);
        }
        if (newPrice <= 0) {
            return ExecutionResult.rejected(orderId, "price must be positive");
        }
        if (newQuantity <= 0) {
            return ExecutionResult.rejected(orderId, "quantity must be positive, use cancel instead");
        }

        long oldRemaining = order.remaining;
        if (newPrice == order.price && newQuantity <= oldRemaining) {
            long reducedBy = oldRemaining - newQuantity;
            order.level.reduce(order, reducedBy);
            return new ExecutionResult(orderId, Status.RESTING, 0, newQuantity, reducedBy, List.of(), null);
        }

        Side side = order.side;
        removeFromBook(order);
        long cancelled = Math.max(0, oldRemaining - newQuantity);

        List<Trade> trades = new ArrayList<>();
        long remaining = match(orderId, side, false, newPrice, newQuantity, trades);
        long filled = newQuantity - remaining;
        if (remaining == 0) {
            return new ExecutionResult(orderId, Status.FILLED, filled, 0, cancelled, trades, null);
        }
        rest(orderId, side, newPrice, remaining);
        return new ExecutionResult(orderId, Status.RESTING, filled, remaining, cancelled, trades, null);
    }

    /** Aggregated top {@code depth} levels per side, best price first. */
    public BookSnapshot snapshot(int depth) {
        if (depth < 0) {
            throw new IllegalArgumentException("depth must be >= 0");
        }
        return new BookSnapshot(levels(bids, depth), levels(asks, depth));
    }

    public OptionalLong bestBid() {
        return bids.isEmpty() ? OptionalLong.empty() : OptionalLong.of(bids.firstKey());
    }

    public OptionalLong bestAsk() {
        return asks.isEmpty() ? OptionalLong.empty() : OptionalLong.of(asks.firstKey());
    }

    public Optional<RestingOrder> find(long orderId) {
        Order order = ordersById.get(orderId);
        return order == null ? Optional.empty() : Optional.of(order.view());
    }

    /** Order ids resting at a price, in the order they would be filled. */
    public List<Long> queueAt(Side side, long price) {
        PriceLevel level = sideOf(side).get(price);
        List<Long> ids = new ArrayList<>();
        if (level != null) {
            for (Order o = level.head; o != null; o = o.next) {
                ids.add(o.orderId);
            }
        }
        return ids;
    }

    public int restingOrderCount() {
        return ordersById.size();
    }

    // ---------------------------------------------------------------- internals

    private long match(long takerId, Side takerSide, boolean market, long limitPrice,
                       long quantity, List<Trade> trades) {
        NavigableMap<Long, PriceLevel> opposite = takerSide == Side.BUY ? asks : bids;
        long remaining = quantity;

        while (remaining > 0 && !opposite.isEmpty()) {
            PriceLevel level = opposite.firstEntry().getValue();
            if (!market && !crosses(takerSide, limitPrice, level.price)) {
                break;
            }
            Order maker = level.head;
            while (remaining > 0 && maker != null) {
                long fill = Math.min(remaining, maker.remaining);
                trades.add(new Trade(nextTradeId++, takerId, maker.orderId, takerSide, level.price, fill));
                level.reduce(maker, fill);
                remaining -= fill;

                Order next = maker.next;
                if (maker.remaining == 0) {
                    level.remove(maker);
                    ordersById.remove(maker.orderId);
                }
                maker = next;
            }
            if (level.isEmpty()) {
                opposite.pollFirstEntry();
            }
        }
        return remaining;
    }

    private boolean canFillCompletely(Side takerSide, boolean market, long limitPrice, long quantity) {
        NavigableMap<Long, PriceLevel> opposite = takerSide == Side.BUY ? asks : bids;
        long available = 0;
        for (PriceLevel level : opposite.values()) {
            if (!market && !crosses(takerSide, limitPrice, level.price)) {
                break;
            }
            available += level.totalQuantity;
            if (available >= quantity) {
                return true;
            }
        }
        return false;
    }

    private static boolean crosses(Side takerSide, long limitPrice, long restingPrice) {
        return takerSide == Side.BUY ? limitPrice >= restingPrice : limitPrice <= restingPrice;
    }

    private void rest(long orderId, Side side, long price, long quantity) {
        Order order = new Order(orderId, side, price, quantity, nextSequence++);
        sideOf(side).computeIfAbsent(price, PriceLevel::new).append(order);
        ordersById.put(orderId, order);
    }

    private void removeFromBook(Order order) {
        PriceLevel level = order.level;
        level.remove(order);
        if (level.isEmpty()) {
            sideOf(order.side).remove(level.price);
        }
        ordersById.remove(order.orderId);
    }

    private NavigableMap<Long, PriceLevel> sideOf(Side side) {
        return side == Side.BUY ? bids : asks;
    }

    private static List<BookSnapshot.Level> levels(NavigableMap<Long, PriceLevel> book, int depth) {
        List<BookSnapshot.Level> out = new ArrayList<>(Math.min(depth, book.size()));
        Iterator<PriceLevel> it = book.values().iterator();
        while (out.size() < depth && it.hasNext()) {
            PriceLevel level = it.next();
            out.add(new BookSnapshot.Level(level.price, level.totalQuantity, level.orderCount));
        }
        return out;
    }
}
