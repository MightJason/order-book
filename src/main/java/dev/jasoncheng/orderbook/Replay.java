package dev.jasoncheng.orderbook;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Replays a CSV file of commands through a fresh book, printing each result and
 * every trade, then the final book.
 *
 * <pre>
 * java -cp target/classes dev.jasoncheng.orderbook.Replay examples/orders.csv
 * </pre>
 *
 * Blank lines and lines starting with # are skipped. A bad line is reported and
 * skipped instead of stopping the whole replay.
 */
public final class Replay {

    private static final int BOOK_DEPTH = 10;

    private Replay() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) {
            System.err.println("usage: Replay <orders.csv>");
            System.exit(2);
        }
        try (BufferedReader in = Files.newBufferedReader(Path.of(args[0]), StandardCharsets.UTF_8)) {
            run(in, System.out);
        }
    }

    public static OrderBook run(BufferedReader in, PrintStream out) throws IOException {
        OrderBook book = new OrderBook();
        int lineNo = 0;
        int trades = 0;
        String line;
        while ((line = in.readLine()) != null) {
            lineNo++;
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                continue;
            }
            ExecutionResult result;
            try {
                result = book.apply(CommandParser.parse(trimmed));
            } catch (IllegalArgumentException e) {
                out.println("line " + lineNo + ": error: " + e.getMessage());
                continue;
            }
            out.println(trimmed + "  ->  " + describe(result));
            for (Trade t : result.trades()) {
                trades++;
                out.println("    TRADE #" + t.tradeId() + "  " + t.quantity() + " @ " + Prices.format(t.price())
                        + "  buy=" + t.buyOrderId() + " sell=" + t.sellOrderId());
            }
        }
        out.println();
        out.println(trades + " trades, " + book.restingOrderCount() + " orders resting");
        out.println();
        printBook(book.snapshot(BOOK_DEPTH), out);
        return book;
    }

    static String describe(ExecutionResult r) {
        if (r.isRejected()) {
            return "REJECTED (" + r.rejectReason() + ")";
        }
        return r.status() + " filled=" + r.filledQuantity() + " resting=" + r.restingQuantity()
                + " cancelled=" + r.cancelledQuantity();
    }

    static void printBook(BookSnapshot snap, PrintStream out) {
        out.println(String.format("%8s %10s %6s | %-10s %8s %6s", "BID QTY", "BID", "ORDERS", "ASK", "ASK QTY", "ORDERS"));
        List<BookSnapshot.Level> bids = snap.bids();
        List<BookSnapshot.Level> asks = snap.asks();
        int rows = Math.max(bids.size(), asks.size());
        if (rows == 0) {
            out.println("(empty book)");
        }
        for (int i = 0; i < rows; i++) {
            String left = i < bids.size()
                    ? String.format("%8d %10s %6d", bids.get(i).quantity(), Prices.format(bids.get(i).price()),
                    bids.get(i).orderCount())
                    : String.format("%8s %10s %6s", "", "", "");
            String right = i < asks.size()
                    ? String.format("%-10s %8d %6d", Prices.format(asks.get(i).price()), asks.get(i).quantity(),
                    asks.get(i).orderCount())
                    : "";
            out.println(left + " | " + right);
        }
    }
}
