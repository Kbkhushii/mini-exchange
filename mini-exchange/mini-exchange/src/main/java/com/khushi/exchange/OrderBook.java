package com.khushi.exchange;

import java.util.*;

/**
 * Limit order book for one symbol with price-time priority.
 * Best bid = highest price, best ask = lowest price; within a price level, oldest order first.
 * Trades execute at the resting (maker) order's price.
 * All public methods are synchronized so a book is safe to use from many threads.
 */
public final class OrderBook {
    private final String symbol;
    private final TreeMap<Long, ArrayDeque<Order>> bids = new TreeMap<>(Comparator.reverseOrder());
    private final TreeMap<Long, ArrayDeque<Order>> asks = new TreeMap<>();
    private final Map<Long, Order> resting = new HashMap<>();
    private final Deque<Trade> trades = new ArrayDeque<>();
    private static final int MAX_TRADE_HISTORY = 1000;

    private final java.util.function.LongSupplier clock;

    OrderBook(String symbol, java.util.function.LongSupplier clock) { this.symbol = symbol; this.clock = clock; }

    /** Matches the order against the book, rests any unfilled LIMIT remainder, returns the trades produced. */
    synchronized List<Trade> submit(Order order, java.util.function.LongSupplier tradeIds) {
        List<Trade> result = new ArrayList<>();
        TreeMap<Long, ArrayDeque<Order>> opposite = order.side == Side.BUY ? asks : bids;

        while (order.remaining > 0 && !opposite.isEmpty()) {
            Map.Entry<Long, ArrayDeque<Order>> level = opposite.firstEntry();
            long levelPrice = level.getKey();
            if (order.type == OrderType.LIMIT && !crosses(order, levelPrice)) break;

            ArrayDeque<Order> queue = level.getValue();
            Order maker = queue.peekFirst();
            long qty = Math.min(order.remaining, maker.remaining);
            order.remaining -= qty;
            maker.remaining -= qty;

            Order buy = order.side == Side.BUY ? order : maker;
            Order sell = order.side == Side.BUY ? maker : order;
            Trade t = new Trade(tradeIds.getAsLong(), symbol, buy.id, sell.id, buy.participant, sell.participant,
                    levelPrice, qty, clock.getAsLong());
            result.add(t);
            trades.addLast(t);
            if (trades.size() > MAX_TRADE_HISTORY) trades.removeFirst();

            if (maker.remaining == 0) {
                queue.pollFirst();
                resting.remove(maker.id);
                if (queue.isEmpty()) opposite.pollFirstEntry();
            }
        }

        // Unfilled MARKET quantity is discarded (never rests on the book).
        if (order.remaining > 0 && order.type == OrderType.LIMIT) {
            (order.side == Side.BUY ? bids : asks)
                    .computeIfAbsent(order.price, p -> new ArrayDeque<>()).addLast(order);
            resting.put(order.id, order);
        } else if (order.remaining > 0) {
            order.cancelled = true;
            order.cancelledAt = clock.getAsLong();
        }
        return result;
    }

    private static boolean crosses(Order incoming, long restingPrice) {
        return incoming.side == Side.BUY ? incoming.price >= restingPrice : incoming.price <= restingPrice;
    }

    /** Cancels a resting order. Returns false if it is not (or no longer) on the book. */
    synchronized boolean cancel(long orderId) {
        Order o = resting.remove(orderId);
        if (o == null) return false;
        TreeMap<Long, ArrayDeque<Order>> side = o.side == Side.BUY ? bids : asks;
        ArrayDeque<Order> queue = side.get(o.price);
        queue.remove(o);
        if (queue.isEmpty()) side.remove(o.price);
        o.cancelled = true;
        o.cancelledAt = clock.getAsLong();
        return true;
    }

    /** Aggregated price levels: each entry is {price, totalQuantity, orderCount}. */
    public synchronized List<long[]> depth(Side side, int maxLevels) {
        List<long[]> out = new ArrayList<>();
        for (Map.Entry<Long, ArrayDeque<Order>> e : (side == Side.BUY ? bids : asks).entrySet()) {
            if (out.size() >= maxLevels) break;
            long total = 0;
            for (Order o : e.getValue()) total += o.remaining;
            out.add(new long[]{e.getKey(), total, e.getValue().size()});
        }
        return out;
    }

    public synchronized List<Trade> recentTrades(int limit) {
        List<Trade> all = new ArrayList<>(trades);
        return all.subList(Math.max(0, all.size() - limit), all.size());
    }
}
