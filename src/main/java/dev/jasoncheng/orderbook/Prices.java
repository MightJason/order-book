package dev.jasoncheng.orderbook;

import java.math.BigDecimal;

/**
 * Converts between "101.25" style strings and long cents. The book itself only
 * ever sees longs; this is just for reading CSV files and printing output.
 */
public final class Prices {

    private Prices() {
    }

    /** "101.25" -> 10125. Throws if the string has more than two decimal places. */
    public static long parse(String text) {
        BigDecimal value;
        try {
            value = new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("not a valid price: '" + text + "'");
        }
        try {
            return value.movePointRight(2).longValueExact();
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("price must have at most 2 decimal places: " + text);
        }
    }

    /** 10125 -> "101.25". */
    public static String format(long cents) {
        String sign = cents < 0 ? "-" : "";
        long abs = Math.abs(cents);
        long frac = abs % 100;
        return sign + (abs / 100) + "." + (frac < 10 ? "0" : "") + frac;
    }
}
