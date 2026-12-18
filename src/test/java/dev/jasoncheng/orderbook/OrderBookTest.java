package dev.jasoncheng.orderbook;

import dev.jasoncheng.orderbook.ExecutionResult.Status;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.jasoncheng.orderbook.Side.BUY;
import static dev.jasoncheng.orderbook.Side.SELL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OrderBookTest {

    private OrderBook book;

    @BeforeEach
    void setUp() {
        book = new OrderBook();
    }

    private ExecutionResult limit(long id, Side side, long price, long qty) {
        return book.submit(OrderRequest.limit(id, side, price, qty));
    }

    // ------------------------------------------------------------ basic matching

    @Test
    void limitOrderRestsOnEmptyBook() {
        ExecutionResult r = limit(1, BUY, 10_000, 100);

        assertEquals(Status.RESTING, r.status());
        assertEquals(100, r.restingQuantity());
        assertTrue(r.trades().isEmpty());
        assertEquals(10_000, book.bestBid().getAsLong());
        assertTrue(book.bestAsk().isEmpty());
    }

    @Test
    void nonCrossingOrdersBothRest() {
        limit(1, BUY, 9_900, 10);
        ExecutionResult r = limit(2, SELL, 10_000, 10);

        assertEquals(Status.RESTING, r.status());
        assertEquals(2, book.restingOrderCount());
    }

    @Test
    void buyCrossingTradesAtRestingAskPrice() {
        limit(1, SELL, 10_100, 100);
        ExecutionResult r = limit(2, BUY, 10_200, 100);

        assertEquals(Status.FILLED, r.status());
        assertEquals(1, r.trades().size());
        Trade t = r.trades().get(0);
        assertEquals(10_100, t.price());
        assertEquals(100, t.quantity());
        assertEquals(2, t.buyOrderId());
        assertEquals(1, t.sellOrderId());
        assertEquals(BUY, t.takerSide());
        assertEquals(0, book.restingOrderCount());
    }

    @Test
    void sellCrossingTradesAtRestingBidPrice() {
        limit(1, BUY, 10_100, 100);
        ExecutionResult r = limit(2, SELL, 9_900, 40);

        assertEquals(1, r.trades().size());
        assertEquals(10_100, r.trades().get(0).price());
        assertEquals(60, book.find(1).orElseThrow().remainingQuantity());
    }

    @Test
    void earlierOrderAtSamePriceFillsFirst() {
        limit(1, SELL, 10_000, 50);
        limit(2, SELL, 10_000, 50);
        limit(3, SELL, 10_000, 50);

        ExecutionResult r = limit(4, BUY, 10_000, 70);

        assertEquals(List.of(1L, 2L), r.trades().stream().map(Trade::makerOrderId).toList());
        assertEquals(50, r.trades().get(0).quantity());
        assertEquals(20, r.trades().get(1).quantity());
        assertEquals(List.of(2L, 3L), book.queueAt(SELL, 10_000));
        assertEquals(30, book.find(2).orElseThrow().remainingQuantity());
    }

    @Test
    void betterPriceBeatsEarlierTime() {
        limit(1, SELL, 10_100, 50);
        limit(2, SELL, 10_000, 50);

        ExecutionResult r = limit(3, BUY, 10_100, 50);

        assertEquals(2, r.trades().get(0).makerOrderId());
        assertEquals(10_000, r.trades().get(0).price());
        assertTrue(book.find(1).isPresent());
    }

    @Test
    void partiallyFilledTakerRestsRemainder() {
        limit(1, SELL, 10_000, 30);
        ExecutionResult r = limit(2, BUY, 10_000, 100);

        assertEquals(Status.RESTING, r.status());
        assertEquals(30, r.filledQuantity());
        assertEquals(70, r.restingQuantity());
        assertEquals(10_000, book.bestBid().getAsLong());
        assertTrue(book.bestAsk().isEmpty());
    }

    @Test
    void partiallyFilledMakerKeepsItsPlace() {
        limit(1, SELL, 10_000, 100);
        limit(2, SELL, 10_000, 100);

        limit(3, BUY, 10_000, 40);

        assertEquals(List.of(1L, 2L), book.queueAt(SELL, 10_000));
        assertEquals(60, book.find(1).orElseThrow().remainingQuantity());
    }

    @Test
    void sweepsMultipleLevelsInPriceOrder() {
        limit(1, SELL, 10_000, 10);
        limit(2, SELL, 10_100, 20);
        limit(3, SELL, 10_200, 30);

        ExecutionResult r = limit(4, BUY, 10_200, 45);

        assertEquals(Status.FILLED, r.status());
        assertEquals(3, r.trades().size());
        assertEquals(List.of(10_000L, 10_100L, 10_200L), r.trades().stream().map(Trade::price).toList());
        assertEquals(List.of(10L, 20L, 15L), r.trades().stream().map(Trade::quantity).toList());
        assertEquals(15, book.find(3).orElseThrow().remainingQuantity());
        assertEquals(10_200, book.bestAsk().getAsLong());
    }

    @Test
    void limitPriceStopsTheSweep() {
        limit(1, SELL, 10_000, 10);
        limit(2, SELL, 10_100, 10);
        limit(3, SELL, 10_200, 10);

        ExecutionResult r = limit(4, BUY, 10_100, 50);

        assertEquals(20, r.filledQuantity());
        assertEquals(30, r.restingQuantity());
        assertEquals(10_100, book.bestBid().getAsLong());
        assertEquals(10_200, book.bestAsk().getAsLong());
    }

    // ------------------------------------------------------------ market orders

    @Test
    void marketOrderOnEmptyBookIsCancelled() {
        ExecutionResult r = book.submit(OrderRequest.market(1, BUY, 100));

        assertEquals(Status.CANCELLED, r.status());
        assertEquals(0, r.filledQuantity());
        assertEquals(100, r.cancelledQuantity());
        assertEquals(0, book.restingOrderCount());
    }

    @Test
    void marketOrderOnThinBookFillsWhatItCanAndNeverRests() {
        limit(1, BUY, 10_000, 30);
        limit(2, BUY, 9_000, 20);

        ExecutionResult r = book.submit(OrderRequest.market(3, SELL, 100));

        assertEquals(Status.CANCELLED, r.status());
        assertEquals(50, r.filledQuantity());
        assertEquals(50, r.cancelledQuantity());
        assertEquals(List.of(10_000L, 9_000L), r.trades().stream().map(Trade::price).toList());
        assertTrue(book.bestBid().isEmpty());
        assertTrue(book.bestAsk().isEmpty());
    }

    @Test
    void marketFokOnThinBookIsKilled() {
        limit(1, SELL, 10_000, 30);

        ExecutionResult r = book.submit(OrderRequest.market(2, BUY, 31, TimeInForce.FOK));

        assertEquals(Status.CANCELLED, r.status());
        assertTrue(r.trades().isEmpty());
        assertEquals(30, book.find(1).orElseThrow().remainingQuantity());
    }

    // ------------------------------------------------------------ IOC and FOK

    @Test
    void iocRemainderIsCancelled() {
        limit(1, SELL, 10_000, 40);

        ExecutionResult r = book.submit(OrderRequest.limit(2, BUY, 10_000, 100, TimeInForce.IOC));

        assertEquals(Status.CANCELLED, r.status());
        assertEquals(40, r.filledQuantity());
        assertEquals(60, r.cancelledQuantity());
        assertEquals(0, r.restingQuantity());
        assertTrue(book.find(2).isEmpty());
        assertTrue(book.bestBid().isEmpty());
    }

    @Test
    void iocThatDoesNotCrossDoesNothing() {
        limit(1, SELL, 10_100, 40);

        ExecutionResult r = book.submit(OrderRequest.limit(2, BUY, 10_000, 100, TimeInForce.IOC));

        assertEquals(100, r.cancelledQuantity());
        assertTrue(r.trades().isEmpty());
        assertEquals(40, book.find(1).orElseThrow().remainingQuantity());
    }

    @Test
    void fokIsKilledWhenNotEnoughLiquidityAndBookIsUntouched() {
        limit(1, SELL, 10_000, 30);
        limit(2, SELL, 10_100, 30);
        BookSnapshot before = book.snapshot(10);

        ExecutionResult r = book.submit(OrderRequest.limit(3, BUY, 10_100, 61, TimeInForce.FOK));

        assertEquals(Status.CANCELLED, r.status());
        assertEquals(61, r.cancelledQuantity());
        assertTrue(r.trades().isEmpty());
        assertEquals(before, book.snapshot(10));
    }

    @Test
    void fokFillsCompletelyAcrossLevels() {
        limit(1, SELL, 10_000, 30);
        limit(2, SELL, 10_100, 30);

        ExecutionResult r = book.submit(OrderRequest.limit(3, BUY, 10_100, 60, TimeInForce.FOK));

        assertEquals(Status.FILLED, r.status());
        assertEquals(60, r.filledQuantity());
        assertEquals(0, book.restingOrderCount());
    }

    @Test
    void fokIgnoresLiquidityBeyondItsLimit() {
        limit(1, SELL, 10_000, 30);
        limit(2, SELL, 10_500, 1_000);

        ExecutionResult r = book.submit(OrderRequest.limit(3, BUY, 10_000, 31, TimeInForce.FOK));

        assertEquals(Status.CANCELLED, r.status());
        assertEquals(30, book.find(1).orElseThrow().remainingQuantity());
    }

    // ------------------------------------------------------------ cancel

    @Test
    void cancelRemovesOrderAndEmptyLevel() {
        limit(1, BUY, 10_000, 100);
        limit(2, BUY, 9_900, 100);

        ExecutionResult r = book.cancel(1);

        assertEquals(Status.CANCELLED, r.status());
        assertEquals(100, r.cancelledQuantity());
        assertTrue(book.find(1).isEmpty());
        assertEquals(9_900, book.bestBid().getAsLong());
        assertEquals(1, book.snapshot(10).bids().size());
    }

    @Test
    void cancelFromMiddleOfQueueKeepsOthersInOrder() {
        limit(1, SELL, 10_000, 10);
        limit(2, SELL, 10_000, 10);
        limit(3, SELL, 10_000, 10);

        book.cancel(2);

        assertEquals(List.of(1L, 3L), book.queueAt(SELL, 10_000));
        assertEquals(20, book.snapshot(1).asks().get(0).quantity());
        assertEquals(2, book.snapshot(1).asks().get(0).orderCount());
    }

    @Test
    void cancelUnknownOrFilledOrderIsRejected() {
        limit(1, SELL, 10_000, 10);
        limit(2, BUY, 10_000, 10);

        assertTrue(book.cancel(1).isRejected());
        assertTrue(book.cancel(999).isRejected());
    }

    @Test
    void cancelledOrderDoesNotTrade() {
        limit(1, SELL, 10_000, 10);
        book.cancel(1);

        ExecutionResult r = limit(2, BUY, 10_000, 10);

        assertTrue(r.trades().isEmpty());
        assertEquals(Status.RESTING, r.status());
    }

    // ------------------------------------------------------------ amend

    @Test
    void amendQuantityDownKeepsPriority() {
        limit(1, SELL, 10_000, 100);
        limit(2, SELL, 10_000, 100);

        ExecutionResult r = book.amend(1, 10_000, 40);

        assertEquals(Status.RESTING, r.status());
        assertEquals(60, r.cancelledQuantity());
        assertEquals(List.of(1L, 2L), book.queueAt(SELL, 10_000));
        assertEquals(140, book.snapshot(1).asks().get(0).quantity());

        ExecutionResult fill = limit(3, BUY, 10_000, 40);
        assertEquals(1, fill.trades().get(0).makerOrderId());
    }

    @Test
    void amendQuantityUpLosesPriority() {
        limit(1, SELL, 10_000, 100);
        limit(2, SELL, 10_000, 100);

        ExecutionResult r = book.amend(1, 10_000, 150);

        assertEquals(Status.RESTING, r.status());
        assertEquals(0, r.cancelledQuantity());
        assertEquals(List.of(2L, 1L), book.queueAt(SELL, 10_000));
        assertEquals(150, book.find(1).orElseThrow().remainingQuantity());
    }

    @Test
    void amendPriceLosesPriorityAndMovesLevel() {
        limit(1, BUY, 10_000, 10);
        limit(2, BUY, 9_900, 10);

        book.amend(1, 9_900, 10);

        assertEquals(List.of(2L, 1L), book.queueAt(BUY, 9_900));
        assertTrue(book.queueAt(BUY, 10_000).isEmpty());
        assertEquals(9_900, book.bestBid().getAsLong());
    }

    @Test
    void amendToCrossingPriceTrades() {
        limit(1, SELL, 10_100, 50);
        limit(2, BUY, 10_000, 80);

        ExecutionResult r = book.amend(2, 10_100, 80);

        assertEquals(Status.RESTING, r.status());
        assertEquals(50, r.filledQuantity());
        assertEquals(30, r.restingQuantity());
        assertEquals(10_100, r.trades().get(0).price());
        assertEquals(10_100, book.bestBid().getAsLong());
        assertTrue(book.bestAsk().isEmpty());
    }

    @Test
    void amendRejectsUnknownOrderAndBadValues() {
        limit(1, BUY, 10_000, 10);

        assertTrue(book.amend(42, 10_000, 10).isRejected());
        assertTrue(book.amend(1, 10_000, 0).isRejected());
        assertTrue(book.amend(1, 0, 10).isRejected());
        assertEquals(10, book.find(1).orElseThrow().remainingQuantity());
    }

    // ------------------------------------------------------------ validation

    @Test
    void duplicateOrderIdIsRejected() {
        limit(1, BUY, 10_000, 10);

        ExecutionResult r = limit(1, BUY, 9_000, 10);

        assertTrue(r.isRejected());
        assertEquals(10_000, book.find(1).orElseThrow().price());
    }

    @Test
    void invalidRequestsThrow() {
        assertThrows(IllegalArgumentException.class, () -> OrderRequest.limit(1, BUY, 10_000, 0));
        assertThrows(IllegalArgumentException.class, () -> OrderRequest.limit(1, BUY, -5, 10));
        assertThrows(IllegalArgumentException.class, () -> OrderRequest.market(1, BUY, 10, TimeInForce.GTC));
        assertThrows(IllegalArgumentException.class,
                () -> new OrderRequest(1, BUY, OrderType.MARKET, TimeInForce.IOC, 10_000, 10));
    }

    // ------------------------------------------------------------ snapshots

    @Test
    void snapshotAggregatesLevelsBestFirstAndRespectsDepth() {
        limit(1, BUY, 10_000, 10);
        limit(2, BUY, 10_000, 15);
        limit(3, BUY, 9_900, 20);
        limit(4, BUY, 9_800, 30);
        limit(5, SELL, 10_100, 5);
        limit(6, SELL, 10_300, 7);
        limit(7, SELL, 10_200, 9);

        BookSnapshot snap = book.snapshot(2);

        assertEquals(List.of(
                new BookSnapshot.Level(10_000, 25, 2),
                new BookSnapshot.Level(9_900, 20, 1)), snap.bids());
        assertEquals(List.of(
                new BookSnapshot.Level(10_100, 5, 1),
                new BookSnapshot.Level(10_200, 9, 1)), snap.asks());

        assertEquals(3, book.snapshot(100).bids().size());
        assertTrue(book.snapshot(0).bids().isEmpty());
    }

    @Test
    void snapshotReflectsFillsAndIsNotLiveView() {
        limit(1, SELL, 10_000, 50);
        BookSnapshot before = book.snapshot(5);

        limit(2, BUY, 10_000, 20);
        BookSnapshot after = book.snapshot(5);

        assertEquals(50, before.asks().get(0).quantity());
        assertEquals(30, after.asks().get(0).quantity());
        assertFalse(after.equals(before));
    }

    @Test
    void tradeIdsIncreaseAcrossOrders() {
        limit(1, SELL, 10_000, 10);
        limit(2, SELL, 10_000, 10);
        long first = limit(3, BUY, 10_000, 10).trades().get(0).tradeId();
        long second = limit(4, BUY, 10_000, 10).trades().get(0).tradeId();

        assertTrue(second > first);
    }
}
