package com.khushi.exchange;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/** Entry point of the exchange core: validates orders, routes them to the per-symbol order book, publishes events. */
public final class MatchingEngine {
    public static final String ANONYMOUS = "ANON";
    private static final Pattern SYMBOL = Pattern.compile("[A-Z]{1,6}");
    private static final Pattern PARTICIPANT = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    private final Map<String, OrderBook> books = new ConcurrentHashMap<>();
    private final Map<Long, Order> orders = new ConcurrentHashMap<>();
    private final List<EngineListener> listeners = new CopyOnWriteArrayList<>();
    private final AtomicLong orderIds = new AtomicLong();
    private final AtomicLong tradeIds = new AtomicLong();
    private final AtomicLong sequence = new AtomicLong();
    private final LongSupplier clock;

    public MatchingEngine() { this(System::currentTimeMillis); }

    /** The clock is injectable so time-based logic (surveillance) can be tested deterministically. */
    public MatchingEngine(LongSupplier clock) { this.clock = clock; }

    public record Result(Order order, List<Trade> trades) {}

    public void addListener(EngineListener l) { listeners.add(l); }

    public Result submit(String symbol, Side side, OrderType type, long priceCents, long quantity) {
        return submit(ANONYMOUS, symbol, side, type, priceCents, quantity);
    }

    public Result submit(String participant, String symbol, Side side, OrderType type, long priceCents, long quantity) {
        if (participant == null || !PARTICIPANT.matcher(participant).matches())
            throw new IllegalArgumentException("participant must be 1-20 letters, digits, '_' or '-'");
        if (symbol == null || !SYMBOL.matcher(symbol).matches())
            throw new IllegalArgumentException("symbol must be 1-6 uppercase letters");
        if (quantity <= 0) throw new IllegalArgumentException("quantity must be positive");
        if (type == OrderType.LIMIT && priceCents <= 0) throw new IllegalArgumentException("limit price must be positive");

        OrderBook book = books.computeIfAbsent(symbol, s -> new OrderBook(s, clock));
        Order order = new Order(orderIds.incrementAndGet(), participant, symbol, side, type,
                type == OrderType.MARKET ? 0 : priceCents, quantity, sequence.incrementAndGet(), clock.getAsLong());
        orders.put(order.id, order);
        List<Trade> trades = book.submit(order, tradeIds::incrementAndGet);

        for (EngineListener l : listeners) {
            l.onOrder(order);
            for (Trade t : trades) l.onTrade(t);
        }
        return new Result(order, trades);
    }

    /** @throws IllegalArgumentException if the order is unknown; returns false if it can no longer be cancelled. */
    public boolean cancel(long orderId) {
        Order o = orders.get(orderId);
        if (o == null) throw new IllegalArgumentException("unknown order " + orderId);
        boolean ok = books.get(o.symbol).cancel(orderId);
        if (ok) for (EngineListener l : listeners) l.onCancel(o);
        return ok;
    }

    public Order getOrder(long orderId) { return orders.get(orderId); }

    public OrderBook book(String symbol) {
        OrderBook b = books.get(symbol);
        if (b == null) throw new IllegalArgumentException("unknown symbol " + symbol);
        return b;
    }
}
