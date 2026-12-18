package dev.jasoncheng.orderbook;

import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParsingAndReplayTest {

    @Test
    void pricesRoundTripThroughCents() {
        assertEquals(10_125, Prices.parse("101.25"));
        assertEquals(10_100, Prices.parse("101"));
        assertEquals(10_150, Prices.parse(" 101.5 "));
        assertEquals("101.25", Prices.format(10_125));
        assertEquals("0.05", Prices.format(5));
        assertEquals("-1.50", Prices.format(-150));
    }

    @Test
    void pricesRejectSubCentPrecision() {
        assertThrows(IllegalArgumentException.class, () -> Prices.parse("101.005"));
    }

    @Test
    void parsesAllCommandKinds() {
        Command n = CommandParser.parse("NEW,1,sell,LIMIT,gtc,101.00,100");
        assertEquals(new Command.New(OrderRequest.limit(1, Side.SELL, 10_100, 100)), n);

        Command m = CommandParser.parse("NEW,2,BUY,MARKET,IOC,,50");
        assertEquals(new Command.New(OrderRequest.market(2, Side.BUY, 50)), m);

        assertEquals(new Command.Cancel(3), CommandParser.parse("CANCEL,3"));
        assertEquals(new Command.Amend(4, 9_950, 20), CommandParser.parse("AMEND,4,99.50,20"));
    }

    @Test
    void parserRejectsBadLines() {
        assertThrows(IllegalArgumentException.class, () -> CommandParser.parse("FOO,1"));
        assertThrows(IllegalArgumentException.class, () -> CommandParser.parse("CANCEL"));
        assertThrows(IllegalArgumentException.class, () -> CommandParser.parse("NEW,1,BUY,LIMIT,GTC,abc,10"));
    }

    @Test
    void replayPrintsTradesAndFinalBook() throws IOException {
        String csv = String.join("\n",
                "# comment",
                "NEW,1,SELL,LIMIT,GTC,101.00,100",
                "",
                "NEW,2,BUY,LIMIT,GTC,101.00,40",
                "NEW,3,BUY,LIMIT,GTC,100.00,10",
                "NOPE,4",
                "CANCEL,99");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, StandardCharsets.UTF_8);

        OrderBook book = Replay.run(new BufferedReader(new StringReader(csv)), out);
        String text = bytes.toString(StandardCharsets.UTF_8);

        assertTrue(text.contains("TRADE #1  40 @ 101.00  buy=2 sell=1"), text);
        assertTrue(text.contains("line 6: error"), text);
        assertTrue(text.contains("REJECTED"), text);
        assertTrue(text.contains("1 trades, 2 orders resting"), text);
        assertEquals(60, book.find(1).orElseThrow().remainingQuantity());
    }
}
