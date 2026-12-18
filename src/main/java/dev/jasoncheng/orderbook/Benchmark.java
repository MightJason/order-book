package dev.jasoncheng.orderbook;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Rough single-threaded benchmark. Generates a fixed-seed stream of commands up
 * front, then times each one with System.nanoTime.
 *
 * <pre>
 * java -cp target/classes dev.jasoncheng.orderbook.Benchmark [count] [seed]
 * </pre>
 *
 * Mix: 60% GTC limit, 10% IOC limit, 5% market, 20% cancel, 5% amend. Prices sit
 * around 100.00 with some overlap between bids and asks so a good share of
 * orders trade. Cancels and amends target recent order ids, so some of them hit
 * orders that already filled and get rejected, like they would in real life.
 *
 * Per-command timing includes the cost of nanoTime itself (tens of ns), so the
 * percentiles are a slight overestimate.
 */
public final class Benchmark {

    private static final long MID = 10_000; // 100.00 in cents
    private static final int RECENT_WINDOW = 2_000;

    private Benchmark() {
    }

    public static void main(String[] args) {
        int count = args.length > 0 ? Integer.parseInt(args[0]) : 1_000_000;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 42L;

        System.out.println("warming up...");
        for (int i = 0; i < 5; i++) {
            run(generate(200_000, 1000 + i));
        }

        System.out.println("generating " + count + " commands (seed " + seed + ")");
        List<Command> commands = generate(count, seed);
        Result r = run(commands);

        long[] lat = r.latenciesNanos;
        Arrays.sort(lat);
        double seconds = r.totalNanos / 1e9;
        System.out.println();
        System.out.printf("commands:     %,d%n", count);
        System.out.printf("trades:       %,d%n", r.trades);
        System.out.printf("rejected:     %,d (cancels/amends on orders that were already gone)%n", r.rejected);
        System.out.printf("resting:      %,d orders left on the book%n", r.book.restingOrderCount());
        System.out.printf("total time:   %.3f s%n", seconds);
        System.out.printf("throughput:   %,.0f commands/sec%n", count / seconds);
        System.out.printf("latency p50:   %,d ns%n", percentile(lat, 50.0));
        System.out.printf("latency p90:   %,d ns%n", percentile(lat, 90.0));
        System.out.printf("latency p99:   %,d ns%n", percentile(lat, 99.0));
        System.out.printf("latency p99.9: %,d ns%n", percentile(lat, 99.9));
        System.out.printf("latency max:   %,d ns%n", lat[lat.length - 1]);
    }

    static List<Command> generate(int count, long seed) {
        SplittableRandom rnd = new SplittableRandom(seed);
        List<Command> out = new ArrayList<>(count);
        long nextId = 1;
        for (int i = 0; i < count; i++) {
            int roll = rnd.nextInt(100);
            if ((roll < 20 || roll >= 95) && nextId > 1) {
                long lo = Math.max(1, nextId - RECENT_WINDOW);
                long target = rnd.nextLong(lo, nextId);
                if (roll < 20) {
                    out.add(new Command.Cancel(target));
                } else {
                    out.add(new Command.Amend(target, randomPrice(rnd, rnd.nextBoolean() ? Side.BUY : Side.SELL),
                            1 + rnd.nextInt(100)));
                }
                continue;
            }
            Side side = rnd.nextBoolean() ? Side.BUY : Side.SELL;
            long qty = 1 + rnd.nextInt(100);
            long id = nextId++;
            OrderRequest req;
            if (roll < 80) {
                req = OrderRequest.limit(id, side, randomPrice(rnd, side), qty);
            } else if (roll < 90) {
                req = OrderRequest.limit(id, side, randomPrice(rnd, side), qty, TimeInForce.IOC);
            } else {
                req = OrderRequest.market(id, side, qty);
            }
            out.add(new Command.New(req));
        }
        return out;
    }

    /** Buys mostly below mid, sells mostly above, with a few cents of overlap. */
    private static long randomPrice(SplittableRandom rnd, Side side) {
        return side == Side.BUY ? MID - 20 + rnd.nextInt(26) : MID - 5 + rnd.nextInt(26);
    }

    private record Result(OrderBook book, long[] latenciesNanos, long totalNanos, long trades, long rejected) {
    }

    private static Result run(List<Command> commands) {
        OrderBook book = new OrderBook();
        long[] lat = new long[commands.size()];
        long trades = 0;
        long rejected = 0;
        long start = System.nanoTime();
        for (int i = 0; i < lat.length; i++) {
            long t0 = System.nanoTime();
            ExecutionResult r = book.apply(commands.get(i));
            lat[i] = System.nanoTime() - t0;
            trades += r.trades().size();
            if (r.isRejected()) {
                rejected++;
            }
        }
        long total = System.nanoTime() - start;
        return new Result(book, lat, total, trades, rejected);
    }

    static long percentile(long[] sorted, double p) {
        int idx = (int) Math.ceil(p / 100.0 * sorted.length) - 1;
        return sorted[Math.max(0, Math.min(idx, sorted.length - 1))];
    }
}
