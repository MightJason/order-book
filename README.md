# order-book

A limit order book and matching engine in plain Java 21. No runtime dependencies, just the JDK.

I interned at DTCC on the post-trade side, so I spent a summer looking at trades after they had already happened. I wanted to understand the step before that: how an exchange actually decides who trades with whom and at what price. This is my attempt at building that piece from scratch and testing it properly.

## What it does

- Limit and market orders
- Time in force: GTC (rest whatever doesn't fill), IOC (fill what you can, cancel the rest), FOK (fill all of it right now or nothing)
- Price-time priority matching with partial fills across as many price levels as needed
- Cancel, and amend with the usual priority rules (more on that below)
- A trade event for every fill, and book snapshots showing the top N price levels on each side
- A replay tool that reads a CSV of commands and prints trades and the final book
- A small benchmark with a fixed random seed

It handles one instrument per `OrderBook` instance.

## Design

**Prices are longs, not doubles.** Every price is an integer number of ticks (cents in the examples, so 101.25 is `10125`). With doubles, `0.1 + 0.2 != 0.3`, and in a book that means two orders at "the same" price could end up as two different map keys, or a cross check could come out wrong by a tiny amount. Integer ticks make price comparison exact and also make prices cheap to use as map keys. The `Prices` class only exists to convert to and from strings at the edges (CSV in, console out), and it rejects anything with more than two decimal places instead of rounding.

**Data structures.**

- Each side is a `TreeMap<Long, PriceLevel>`. Asks are sorted ascending and bids use a reversed comparator, so on both sides the best price is `firstEntry()`. Finding the best level and inserting a new level are O(log L) where L is the number of price levels, which is usually small.
- Each `PriceLevel` is a FIFO queue of orders. I wrote it as an intrusive doubly linked list (the order object has `prev` and `next` pointers) instead of using an `ArrayDeque`, because cancelling an order in the middle of a deque means scanning it. With the linked list, removing any order is O(1) once you have it.
- A `HashMap<Long, Order>` from order id to the resting order. Cancel and amend look the order up here in O(1) and then unlink it from its level directly.
- Each level keeps a running total quantity and order count, so snapshots don't walk the queues.

The resting `Order` class is mutable and package-private. Anything returned to callers (`RestingOrder`, `Trade`, `ExecutionResult`, `BookSnapshot`) is an immutable record.

The book is single-threaded on purpose. Real matching engines usually give each book to a single thread and feed it from a queue, because locking inside the matching loop costs more than it saves.

## Matching rules

- An incoming buy matches against asks priced at or below its limit, best (lowest) price first. Sells are the mirror image.
- Within a price level, the oldest order fills first.
- **The trade price is always the resting order's price.** If the best ask is 101.00 and someone sends a buy limit at 102.00, they trade at 101.00.
- An order can sweep several levels. It keeps going until it is filled, runs out of liquidity, or the next level is past its limit.
- Whatever is left over:
  - GTC limit: rests on the book at its limit price.
  - IOC limit: cancelled.
  - Market: cancelled. Market orders never rest. A market order with GTC is rejected when you build the request, since it doesn't mean anything.
- FOK is checked before any matching happens. The engine adds up the quantity available within the limit price and, if it's not enough, kills the order without touching the book. So a killed FOK never leaves partial fills behind.
- Cancel removes the remaining quantity. Cancelling an order that is already filled or never existed is rejected.
- Amend takes a new price and a new total open quantity:
  - Same price and the same or smaller quantity: reduced in place, **keeps its place in the queue**.
  - Larger quantity, or a different price: the order is pulled and put back at the end of the queue for its (new) price, so it **loses time priority**. Otherwise you could hold a great queue position with a tiny order and then bump it up later.
  - If the new price crosses the spread, the amended order matches right away like a new GTC limit order.
- Duplicate order ids are rejected.

Every command returns an `ExecutionResult` with the status, filled / resting / cancelled quantities and the list of trades.

## Tests

There are 39 JUnit 5 tests across three classes:

- `OrderBookTest` covers the rules one at a time: crossing at the resting price, price-time priority, partial fills on both the taker and maker side, sweeping multiple levels, market orders on an empty or thin book, IOC remainder cancelled, FOK both killed and filled, cancel (including from the middle of a queue), all the amend priority cases, rejects, and snapshot contents and depth.
- `InvariantTest` replays a seeded random stream of 20,000 commands for each of 5 seeds (orders, cancels, amends, IOCs, markets) and after every single command checks that:
  - the book is not crossed (best bid is strictly below best ask),
  - quantity is conserved: total submitted = filled + resting + cancelled, where amends that increase size count as extra submitted quantity,
  - level totals and order counts match the individual resting orders.
- `ParsingAndReplayTest` covers price parsing and the CSV replay tool.

While building this I broke the amend code on purpose (reducing an order without updating the level total) to make sure the invariant test actually notices. It failed on the first seed, which is what I wanted.

## Benchmark

`Benchmark` generates 1,000,000 commands with seed 42 (60% GTC limit, 10% IOC limit, 5% market, 20% cancel, 5% amend, prices clustered around 100.00 with some overlap so plenty of orders trade). It warms up the JIT on a few separate streams first, then times every command with `System.nanoTime()`.

Measured on my machine (Intel i7-6700, Windows 10, JDK 21, default JVM flags), two runs:

| | run 1 | run 2 |
|---|---|---|
| throughput | 2.95M commands/sec | 3.05M commands/sec |
| p50 | 100 ns | 100 ns |
| p90 | 300 ns | 300 ns |
| p99 | 2.1 us | 2.0 us |
| p99.9 | 6.4 us | 4.8 us |
| max | 42 ms | 45 ms |

That run produced 316,653 trades and left about 257k orders resting on the book.

Some honest caveats about these numbers:

- On Windows `System.nanoTime()` only ticks every 100 ns, so the p50 really means "under 100 ns or so". The timer call itself is included in every sample too.
- The max is a garbage collection pause or a `HashMap` resize, not matching work. I didn't try to tune the GC or pre-size anything.
- This is a single-threaded microbenchmark with no I/O. A real engine spends most of its time on networking, risk checks and journaling, none of which are here.
- It's not JMH, so treat it as a rough number, not a rigorous one.

## Running it

You need JDK 21 and Maven.

```
mvn test
```

To try the replay tool on the example file:

```
mvn -q compile
java -cp target/classes dev.jasoncheng.orderbook.Replay examples/orders.csv
```

The CSV format is:

```
NEW,id,side,type,tif,price,qty     e.g. NEW,1,SELL,LIMIT,GTC,101.00,100
NEW,id,side,MARKET,tif,,qty        market orders leave the price empty
CANCEL,id
AMEND,id,newPrice,newQty
```

Lines starting with `#` are comments. A bad line is printed as an error and skipped. The end of the output looks like this:

```
8 trades, 2 orders resting

 BID QTY        BID ORDERS | ASK         ASK QTY ORDERS
     200      99.50      1 | 102.00          250      1
```

To run the benchmark (optional count and seed):

```
java -cp target/classes dev.jasoncheng.orderbook.Benchmark 1000000 42
```

## Using it from code

```java
OrderBook book = new OrderBook();
book.submit(OrderRequest.limit(1, Side.SELL, 10_100, 100));          // 101.00 x 100
ExecutionResult r = book.submit(OrderRequest.limit(2, Side.BUY, 10_200, 40));
// r.status() == FILLED, one trade of 40 at 10_100

book.amend(1, 10_100, 30);   // smaller, keeps priority
book.cancel(1);
BookSnapshot top = book.snapshot(5);
```

## Limitations

- Single-threaded and in-memory. Nothing is persisted, so a restart loses the book. A real system would journal every command and rebuild by replaying it.
- No networking or FIX gateway. You call it as a library or feed it a CSV.
- One instrument per book, no instrument reference data, tick size or lot size checks beyond "positive integer".
- No self-trade prevention, stop orders, iceberg orders, auctions or market data feed.
- Order ids come from the caller. The book rejects duplicates among resting orders but doesn't remember ids of orders that already finished.

## License

MIT, see [LICENSE](LICENSE).
