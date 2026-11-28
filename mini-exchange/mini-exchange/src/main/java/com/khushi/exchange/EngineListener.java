package com.khushi.exchange;

/** Receives events from the matching engine (used by market surveillance). Called outside the book lock. */
public interface EngineListener {
    default void onOrder(Order order) {}
    default void onTrade(Trade trade) {}
    default void onCancel(Order order) {}
}
