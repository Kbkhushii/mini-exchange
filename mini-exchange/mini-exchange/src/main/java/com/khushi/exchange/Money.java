package com.khushi.exchange;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Prices are stored as long cents internally to avoid floating point errors. */
public final class Money {
    private Money() {}

    public static long toCents(Object value) {
        if (!(value instanceof Number) && !(value instanceof String)) {
            throw new IllegalArgumentException("price must be a number");
        }
        BigDecimal bd = new BigDecimal(value.toString());
        if (bd.scale() > 2) {
            throw new IllegalArgumentException("price supports at most 2 decimal places");
        }
        return bd.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact();
    }

    public static String format(long cents) {
        return String.format("%d.%02d", cents / 100, cents % 100);
    }
}
