package com.khushi.exchange;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

/** Dependency-free test runner: `./build.sh test` compiles and runs this. Exits non-zero on failure. */
public class EngineTests {
    static int passed = 0, failed = 0;

    interface Body { void run() throws Exception; }

    static void test(String name, Body b) {
        try { b.run(); passed++; System.out.println("  PASS  " + name); }
        catch (Throwable t) { failed++; System.out.println("  FAIL  " + name + " -> " + t); }
    }

    static void eq(Object expected, Object actual) {
        if (!java.util.Objects.equals(expected, actual))
            throw new AssertionError("expected " + expected + " but got " + actual);
    }

    static void check(boolean cond, String msg) { if (!cond) throw new AssertionError(msg); }

    static MatchingEngine.Result limit(MatchingEngine e, Side s, String px, long qty) {
        return e.submit("NDAQ", s, OrderType.LIMIT, Money.toCents(px), qty);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("Running tests...");

        test("non-crossing orders rest on the book", () -> {
            var e = new MatchingEngine();
            check(limit(e, Side.BUY, "99.00", 10).trades().isEmpty(), "no trade expected");
            check(limit(e, Side.SELL, "101.00", 10).trades().isEmpty(), "no trade expected");
            eq(1, e.book("NDAQ").depth(Side.BUY, 5).size());
            eq(1, e.book("NDAQ").depth(Side.SELL, 5).size());
        });

        test("exact match fills both orders", () -> {
            var e = new MatchingEngine();
            var sell = limit(e, Side.SELL, "100.00", 10);
            var buy = limit(e, Side.BUY, "100.00", 10);
            eq(1, buy.trades().size());
            eq(Status.FILLED, buy.order().status());
            eq(Status.FILLED, sell.order().status());
            check(e.book("NDAQ").depth(Side.SELL, 5).isEmpty(), "book should be empty");
        });

        test("trade executes at the resting order's price", () -> {
            var e = new MatchingEngine();
            limit(e, Side.SELL, "100.00", 5);
            var buy = limit(e, Side.BUY, "105.00", 5);
            eq(10000L, buy.trades().get(0).price());
        });

        test("partial fill leaves remainder resting", () -> {
            var e = new MatchingEngine();
            limit(e, Side.SELL, "100.00", 4);
            var buy = limit(e, Side.BUY, "100.00", 10);
            eq(Status.PARTIALLY_FILLED, buy.order().status());
            eq(6L, buy.order().remaining());
            eq(6L, e.book("NDAQ").depth(Side.BUY, 5).get(0)[1]);
        });

        test("price priority: best price is matched first", () -> {
            var e = new MatchingEngine();
            limit(e, Side.SELL, "102.00", 5);
            var best = limit(e, Side.SELL, "101.00", 5);
            var buy = limit(e, Side.BUY, "102.00", 5);
            eq(best.order().id, buy.trades().get(0).sellOrderId());
            eq(10100L, buy.trades().get(0).price());
        });

        test("time priority: earlier order at same price is matched first", () -> {
            var e = new MatchingEngine();
            var first = limit(e, Side.SELL, "100.00", 5);
            var second = limit(e, Side.SELL, "100.00", 5);
            var buy = limit(e, Side.BUY, "100.00", 5);
            eq(first.order().id, buy.trades().get(0).sellOrderId());
            eq(Status.NEW, second.order().status());
        });

        test("large order sweeps multiple price levels", () -> {
            var e = new MatchingEngine();
            limit(e, Side.SELL, "100.00", 3);
            limit(e, Side.SELL, "101.00", 3);
            limit(e, Side.SELL, "102.00", 3);
            var buy = limit(e, Side.BUY, "101.00", 10);
            eq(2, buy.trades().size());
            eq(4L, buy.order().remaining());
            eq(10100L, e.book("NDAQ").depth(Side.BUY, 5).get(0)[0]);
        });

        test("market order sweeps the book and discards the unfilled rest", () -> {
            var e = new MatchingEngine();
            limit(e, Side.SELL, "100.00", 3);
            limit(e, Side.SELL, "101.00", 3);
            var m = e.submit("NDAQ", Side.BUY, OrderType.MARKET, 0, 10);
            eq(2, m.trades().size());
            eq(Status.CANCELLED, m.order().status());
            check(e.book("NDAQ").depth(Side.BUY, 5).isEmpty(), "market order must not rest");
        });

        test("cancel removes a resting order", () -> {
            var e = new MatchingEngine();
            var o = limit(e, Side.BUY, "100.00", 5);
            check(e.cancel(o.order().id), "cancel should succeed");
            eq(Status.CANCELLED, o.order().status());
            check(e.book("NDAQ").depth(Side.BUY, 5).isEmpty(), "book should be empty");
            check(!e.cancel(o.order().id), "second cancel must fail");
        });

        test("cancelled order is not matched", () -> {
            var e = new MatchingEngine();
            var s = limit(e, Side.SELL, "100.00", 5);
            e.cancel(s.order().id);
            check(limit(e, Side.BUY, "100.00", 5).trades().isEmpty(), "should not trade");
        });

        test("invalid input is rejected", () -> {
            var e = new MatchingEngine();
            for (Body b : new Body[]{
                    () -> e.submit("ndaq", Side.BUY, OrderType.LIMIT, 100, 1),
                    () -> e.submit("NDAQ", Side.BUY, OrderType.LIMIT, 100, 0),
                    () -> e.submit("NDAQ", Side.BUY, OrderType.LIMIT, 0, 1),
                    () -> Money.toCents("1.234")}) {
                try { b.run(); throw new AssertionError("expected IllegalArgumentException"); }
                catch (IllegalArgumentException expected) { /* ok */ }
            }
        });

        test("concurrent trading conserves quantity (no lost or duplicated fills)", () -> {
            var e = new MatchingEngine();
            int threads = 8, perThread = 500;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            List<Future<List<MatchingEngine.Result>>> fs = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                final int id = t;
                fs.add(pool.submit(() -> {
                    var rnd = new java.util.Random(id);
                    List<MatchingEngine.Result> rs = new ArrayList<>();
                    for (int i = 0; i < perThread; i++)
                        rs.add(e.submit("NDAQ", rnd.nextBoolean() ? Side.BUY : Side.SELL, OrderType.LIMIT,
                                9900 + rnd.nextInt(200), 1 + rnd.nextInt(20)));
                    return rs;
                }));
            }
            pool.shutdown();
            check(pool.awaitTermination(30, TimeUnit.SECONDS), "workers did not finish");
            long buyFilled = 0, sellFilled = 0;
            for (var f : fs) for (var r : f.get()) {
                if (r.order().side == Side.BUY) buyFilled += r.order().filled(); else sellFilled += r.order().filled();
            }
            eq(buyFilled, sellFilled);
            var book = e.book("NDAQ");
            var bestBid = book.depth(Side.BUY, 1);
            var bestAsk = book.depth(Side.SELL, 1);
            check(bestBid.isEmpty() || bestAsk.isEmpty() || bestBid.get(0)[0] < bestAsk.get(0)[0], "book must never be crossed");
        });

        test("REST API: submit, match, book, cancel", () -> {
            var server = new ApiServer(new MatchingEngine(), new com.khushi.exchange.surveillance.SurveillanceEngine(com.khushi.exchange.surveillance.SurveillanceEngine.Config.defaults()), new com.khushi.exchange.ai.Investigator(null, null), 0);
            server.start();
            try {
                var http = HttpClient.newHttpClient();
                String base = "http://localhost:" + server.port();
                var r1 = post(http, base + "/orders", "{\"symbol\":\"NDAQ\",\"side\":\"SELL\",\"price\":150.25,\"quantity\":10}");
                eq(201, r1.statusCode());
                var r2 = post(http, base + "/orders", "{\"symbol\":\"NDAQ\",\"side\":\"BUY\",\"price\":150.25,\"quantity\":4}");
                check(r2.body().contains("\"quantity\":4") && r2.body().contains("\"price\":150.25"), "trade expected: " + r2.body());
                var book = http.send(HttpRequest.newBuilder(URI.create(base + "/book/NDAQ")).build(), HttpResponse.BodyHandlers.ofString());
                check(book.body().contains("\"asks\":[{\"price\":150.25,\"quantity\":6"), "book: " + book.body());
                var bad = post(http, base + "/orders", "{\"symbol\":\"NDAQ\",\"side\":\"BUY\",\"price\":1.234,\"quantity\":1}");
                eq(400, bad.statusCode());
                var del = http.send(HttpRequest.newBuilder(URI.create(base + "/orders/1")).DELETE().build(), HttpResponse.BodyHandlers.ofString());
                eq(200, del.statusCode());
                check(del.body().contains("CANCELLED"), del.body());
            } finally { server.stop(); }
        });

        SurveillanceTests.run();

        System.out.println("\n" + passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static HttpResponse<String> post(HttpClient http, String url, String body) throws Exception {
        return http.send(HttpRequest.newBuilder(URI.create(url)).POST(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
    }
}
