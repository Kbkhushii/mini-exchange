package com.khushi.exchange.surveillance;

import com.khushi.exchange.*;

import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Rule-based market surveillance. Listens to the matching engine and raises alerts for:
 *  - WASH_TRADING: a participant trades with itself (buy and sell side are the same participant)
 *  - SPOOFING:     repeated large orders cancelled almost immediately without being filled
 *  - PRICE_SPIKE:  a trade price that jumps by more than X% versus recent trades in the same symbol
 * Alerts are advisory: they flag activity for a human analyst to review, they do not prove misconduct.
 */
public final class SurveillanceEngine implements EngineListener {

    public record Config(long largeOrderQty, long spoofMaxLifetimeMs, int spoofRepeat,
                         long windowMs, double spikePercent, long spikeWindowMs) {
        public static Config defaults() { return new Config(500, 2_000, 3, 30_000, 5.0, 10_000); }
    }

    /** Running per-participant counters, used by the investigation agent's tools. */
    static final class Stats {
        long orders, cancels, selfTrades, trades;
        final Deque<String> recentTrades = new ArrayDeque<>();
    }

    private record Cancelled(long orderId, long quantity, long lifetimeMs, long at) {}
    private record Px(long time, long price) {}

    private final Config cfg;
    private final AtomicLong alertIds = new AtomicLong();
    private final List<Alert> alerts = new ArrayList<>();
    private final Map<String, Stats> stats = new HashMap<>();
    private final Map<String, Deque<Cancelled>> quickCancels = new HashMap<>();
    private final Map<String, Deque<Long>> selfTradeTimes = new HashMap<>();
    private final Map<String, Deque<Px>> prices = new HashMap<>();

    public SurveillanceEngine(Config cfg) { this.cfg = cfg; }

    // ---------- event handlers ----------

    @Override public synchronized void onOrder(Order o) {
        stats(o.participant).orders++;
    }

    @Override public synchronized void onCancel(Order o) {
        stats(o.participant).cancels++;
        if (isAnon(o.participant)) return;
        long lifetime = o.cancelledAt() - o.createdAt;
        if (o.quantity < cfg.largeOrderQty() || o.filled() > 0 || lifetime > cfg.spoofMaxLifetimeMs()) return;

        Deque<Cancelled> q = quickCancels.computeIfAbsent(o.participant + "|" + o.symbol, k -> new ArrayDeque<>());
        q.addLast(new Cancelled(o.id, o.quantity, lifetime, o.cancelledAt()));
        prune(q, o.cancelledAt(), c -> c.at());
        if (q.size() >= cfg.spoofRepeat()) {
            List<String> ev = new ArrayList<>();
            for (Cancelled c : q)
                ev.add("order " + c.orderId() + ": qty " + c.quantity() + " cancelled after " + c.lifetimeMs() + " ms with 0 filled");
            raise(AlertType.SPOOFING, Severity.HIGH, o.symbol, o.participant,
                    o.participant + " placed and cancelled " + q.size() + " large orders (>= " + cfg.largeOrderQty()
                            + " shares) within " + cfg.spoofMaxLifetimeMs() + " ms each, none filled", ev, o.cancelledAt());
            q.clear();
        }
    }

    @Override public synchronized void onTrade(Trade t) {
        stats(t.buyParticipant()).trades++;
        if (!t.sellParticipant().equals(t.buyParticipant())) stats(t.sellParticipant()).trades++;
        String line = "trade " + t.tradeId() + " " + t.symbol() + " " + t.quantity() + " @ " + Money.format(t.price())
                + " (buyer " + t.buyParticipant() + ", seller " + t.sellParticipant() + ")";
        addRecent(stats(t.buyParticipant()), line);
        if (!t.sellParticipant().equals(t.buyParticipant())) addRecent(stats(t.sellParticipant()), line);

        detectWashTrading(t, line);
        detectPriceSpike(t, line);
    }

    private void detectWashTrading(Trade t, String line) {
        if (!t.buyParticipant().equals(t.sellParticipant()) || isAnon(t.buyParticipant())) return;
        String p = t.buyParticipant();
        stats(p).selfTrades++;
        Deque<Long> times = selfTradeTimes.computeIfAbsent(p + "|" + t.symbol(), k -> new ArrayDeque<>());
        times.addLast(t.timeMillis());
        prune(times, t.timeMillis(), x -> x);
        int n = times.size();
        if (n == 1 || n == 3) {
            raise(AlertType.WASH_TRADING, n >= 3 ? Severity.HIGH : Severity.MEDIUM, t.symbol(), p,
                    p + " traded with itself (" + n + " self-trade" + (n > 1 ? "s" : "") + " in the last "
                            + cfg.windowMs() / 1000 + "s)", List.of(line), t.timeMillis());
        }
    }

    private void detectPriceSpike(Trade t, String line) {
        Deque<Px> q = prices.computeIfAbsent(t.symbol(), k -> new ArrayDeque<>());
        long now = t.timeMillis();
        while (!q.isEmpty() && now - q.peekFirst().time() > cfg.spikeWindowMs()) q.pollFirst();
        if (!q.isEmpty()) {
            long ref = q.peekFirst().price();
            double pct = Math.abs(t.price() - ref) * 100.0 / ref;
            if (pct >= cfg.spikePercent()) {
                raise(AlertType.PRICE_SPIKE, pct >= 2 * cfg.spikePercent() ? Severity.HIGH : Severity.MEDIUM,
                        t.symbol(), "MARKET",
                        String.format("%s price moved %.1f%% (%s -> %s) within %ds", t.symbol(), pct,
                                Money.format(ref), Money.format(t.price()), cfg.spikeWindowMs() / 1000),
                        List.of(line), now);
                q.clear();
            }
        }
        q.addLast(new Px(now, t.price()));
    }

    // ---------- queries ----------

    public synchronized List<Alert> alerts() { return List.copyOf(alerts); }

    public synchronized Optional<Alert> alert(long id) {
        return alerts.stream().filter(a -> a.id() == id).findFirst();
    }

    /** Activity summary for one participant, as a JSON-friendly map (used as an agent tool result). */
    public synchronized Map<String, Object> participantActivity(String participant) {
        Stats s = stats.get(participant);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("participant", participant);
        if (s == null) { m.put("found", false); return m; }
        m.put("found", true);
        m.put("ordersSubmitted", s.orders);
        m.put("ordersCancelled", s.cancels);
        m.put("tradesExecuted", s.trades);
        m.put("selfTrades", s.selfTrades);
        m.put("cancelRatio", s.orders == 0 ? 0.0 : Math.round(100.0 * s.cancels / s.orders) / 100.0);
        m.put("recentTrades", new ArrayList<>(s.recentTrades));
        return m;
    }

    // ---------- helpers ----------

    private Stats stats(String p) { return stats.computeIfAbsent(p, k -> new Stats()); }

    private void addRecent(Stats s, String line) {
        s.recentTrades.addLast(line);
        if (s.recentTrades.size() > 10) s.recentTrades.removeFirst();
    }

    private static boolean isAnon(String p) { return MatchingEngine.ANONYMOUS.equals(p); }

    private <T> void prune(Deque<T> q, long now, java.util.function.ToLongFunction<T> time) {
        while (!q.isEmpty() && now - time.applyAsLong(q.peekFirst()) > cfg.windowMs()) q.pollFirst();
    }

    private void raise(AlertType type, Severity sev, String symbol, String participant, String desc,
                       List<String> evidence, long time) {
        alerts.add(new Alert(alertIds.incrementAndGet(), type, sev, symbol, participant, desc, evidence, time));
    }
}
