package dev.jasoncheng.orderbook;

import java.util.Locale;

/**
 * Parses one CSV line into a Command. Format:
 *
 * <pre>
 * NEW,id,side,type,tif,price,qty      e.g. NEW,1,SELL,LIMIT,GTC,101.00,100
 *                                       market orders leave price empty: NEW,7,BUY,MARKET,IOC,,50
 * CANCEL,id
 * AMEND,id,newPrice,newQty
 * </pre>
 */
public final class CommandParser {

    private CommandParser() {
    }

    public static Command parse(String line) {
        String[] f = line.split(",", -1);
        for (int i = 0; i < f.length; i++) {
            f[i] = f[i].trim();
        }
        String action = f[0].toUpperCase(Locale.ROOT);
        return switch (action) {
            case "NEW" -> {
                expectFields(f, 7, line);
                long id = Long.parseLong(f[1]);
                Side side = Side.valueOf(f[2].toUpperCase(Locale.ROOT));
                OrderType type = OrderType.valueOf(f[3].toUpperCase(Locale.ROOT));
                TimeInForce tif = TimeInForce.valueOf(f[4].toUpperCase(Locale.ROOT));
                long price = f[5].isEmpty() ? 0 : Prices.parse(f[5]);
                long qty = Long.parseLong(f[6]);
                yield new Command.New(new OrderRequest(id, side, type, tif, price, qty));
            }
            case "CANCEL" -> {
                expectFields(f, 2, line);
                yield new Command.Cancel(Long.parseLong(f[1]));
            }
            case "AMEND" -> {
                expectFields(f, 4, line);
                yield new Command.Amend(Long.parseLong(f[1]), Prices.parse(f[2]), Long.parseLong(f[3]));
            }
            default -> throw new IllegalArgumentException("unknown action '" + f[0] + "'");
        };
    }

    private static void expectFields(String[] fields, int expected, String line) {
        if (fields.length != expected) {
            throw new IllegalArgumentException(
                    "expected " + expected + " fields but got " + fields.length + ": " + line);
        }
    }
}
