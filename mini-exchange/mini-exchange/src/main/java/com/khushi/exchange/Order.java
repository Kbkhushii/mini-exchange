package com.khushi.exchange;

public final class Order {
    public final long id;
    public final String participant;
    public final String symbol;
    public final Side side;
    public final OrderType type;
    public final long price;      // cents; 0 for market orders
    public final long quantity;
    public final long sequence;   // arrival order, used for time priority
    public final long createdAt;  // epoch millis
    long remaining;
    boolean cancelled;
    long cancelledAt;

    Order(long id, String participant, String symbol, Side side, OrderType type, long price, long quantity,
          long sequence, long createdAt) {
        this.id = id;
        this.participant = participant;
        this.symbol = symbol;
        this.side = side;
        this.type = type;
        this.price = price;
        this.quantity = quantity;
        this.sequence = sequence;
        this.createdAt = createdAt;
        this.remaining = quantity;
    }

    public long remaining() { return remaining; }
    public long filled() { return quantity - remaining; }
    public long cancelledAt() { return cancelledAt; }

    public Status status() {
        if (cancelled) return Status.CANCELLED;
        if (remaining == 0) return Status.FILLED;
        return remaining == quantity ? Status.NEW : Status.PARTIALLY_FILLED;
    }
}
