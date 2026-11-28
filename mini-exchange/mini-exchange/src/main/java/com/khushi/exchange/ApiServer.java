package com.khushi.exchange;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import com.khushi.exchange.ai.Investigator;
import com.khushi.exchange.surveillance.Alert;
import com.khushi.exchange.surveillance.SurveillanceEngine;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.StringJoiner;
import java.util.concurrent.Executors;

/**
 * REST API on top of the matching engine, using only the JDK's built-in HTTP server.
 *
 *   POST   /orders             submit an order
 *   DELETE /orders/{id}        cancel a resting order
 *   GET    /orders/{id}        order status
 *   GET    /book/{symbol}      order book depth (?depth=N, default 5)
 *   GET    /trades/{symbol}    recent trades (?limit=N, default 20)
 *   GET    /alerts             surveillance alerts
 *   POST   /alerts/{id}/investigate   run the AI investigator agent on an alert
 *   GET    /health
 */
public final class ApiServer {
    private final MatchingEngine engine;
    private final SurveillanceEngine surveillance;
    private final Investigator investigator;
    private final HttpServer server;
    private final java.util.concurrent.ExecutorService pool = Executors.newFixedThreadPool(8);

    public ApiServer(MatchingEngine engine, SurveillanceEngine surveillance, Investigator investigator, int port) throws IOException {
        this.engine = engine;
        this.surveillance = surveillance;
        this.investigator = investigator;
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::route);
        server.setExecutor(pool);
    }

    public void start() { server.start(); }
    public void stop() { server.stop(0); pool.shutdownNow(); }
    public int port() { return server.getAddress().getPort(); }

    private void route(HttpExchange ex) throws IOException {
        try {
            String method = ex.getRequestMethod();
            String[] parts = ex.getRequestURI().getPath().replaceAll("^/+|/+$", "").split("/");
            String query = ex.getRequestURI().getQuery();

            if (parts.length == 1 && parts[0].equals("health") && method.equals("GET")) {
                send(ex, 200, "{\"status\":\"UP\"}");
            } else if (parts[0].equals("orders") && parts.length == 1 && method.equals("POST")) {
                createOrder(ex);
            } else if (parts[0].equals("orders") && parts.length == 2 && method.equals("DELETE")) {
                boolean ok = engine.cancel(parseId(parts[1]));
                if (ok) send(ex, 200, Json.order(engine.getOrder(parseId(parts[1]))));
                else send(ex, 409, Json.error("order is not open (already filled or cancelled)"));
            } else if (parts[0].equals("orders") && parts.length == 2 && method.equals("GET")) {
                Order o = engine.getOrder(parseId(parts[1]));
                if (o == null) send(ex, 404, Json.error("unknown order"));
                else send(ex, 200, Json.order(o));
            } else if (parts[0].equals("book") && parts.length == 2 && method.equals("GET")) {
                OrderBook b = engine.book(parts[1].toUpperCase());
                int depth = intParam(query, "depth", 5);
                send(ex, 200, "{\"symbol\":\"" + parts[1].toUpperCase() + "\",\"bids\":" + Json.levels(b.depth(Side.BUY, depth))
                        + ",\"asks\":" + Json.levels(b.depth(Side.SELL, depth)) + "}");
            } else if (parts[0].equals("trades") && parts.length == 2 && method.equals("GET")) {
                OrderBook b = engine.book(parts[1].toUpperCase());
                send(ex, 200, Json.trades(b.recentTrades(intParam(query, "limit", 20))));
            } else if (parts[0].equals("alerts") && parts.length == 1 && method.equals("GET")) {
                StringJoiner j = new StringJoiner(",", "[", "]");
                surveillance.alerts().forEach(a -> j.add(a.toJson()));
                send(ex, 200, j.toString());
            } else if (parts[0].equals("alerts") && parts.length == 2 && method.equals("GET")) {
                Alert a = surveillance.alert(parseId(parts[1])).orElse(null);
                if (a == null) send(ex, 404, Json.error("unknown alert")); else send(ex, 200, a.toJson());
            } else if (parts[0].equals("alerts") && parts.length == 3 && parts[2].equals("investigate") && method.equals("POST")) {
                Alert a = surveillance.alert(parseId(parts[1])).orElse(null);
                if (a == null) send(ex, 404, Json.error("unknown alert"));
                else send(ex, 200, Json.write(investigator.investigate(a).toMap()));
            } else {
                send(ex, 404, Json.error("not found"));
            }
        } catch (IllegalArgumentException e) {
            send(ex, 400, Json.error(e.getMessage()));
        } catch (Exception e) {
            send(ex, 500, Json.error("internal error"));
        }
    }

    private void createOrder(HttpExchange ex) throws IOException {
        Map<String, Object> body = Json.parseObject(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String symbol = str(body, "symbol");
        Side side = parseEnum(Side.class, str(body, "side"));
        OrderType type = body.get("type") == null ? OrderType.LIMIT : parseEnum(OrderType.class, str(body, "type"));
        long price = type == OrderType.LIMIT ? Money.toCents(body.get("price")) : 0;
        Object q = body.get("quantity");
        if (!(q instanceof java.math.BigDecimal bd)) throw new IllegalArgumentException("quantity must be a whole number");
        long quantity;
        try { quantity = bd.longValueExact(); } catch (ArithmeticException e) { throw new IllegalArgumentException("quantity must be a whole number"); }

        Object part = body.get("participant");
        if (part != null && !(part instanceof String)) throw new IllegalArgumentException("participant must be a string");
        MatchingEngine.Result r = engine.submit(part == null ? MatchingEngine.ANONYMOUS : (String) part,
                symbol, side, type, price, quantity);
        send(ex, 201, "{\"order\":" + Json.order(r.order()) + ",\"trades\":" + Json.trades(r.trades()) + "}");
    }

    private static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        if (!(v instanceof String s)) throw new IllegalArgumentException(key + " is required");
        return s;
    }

    private static <E extends Enum<E>> E parseEnum(Class<E> c, String v) {
        try { return Enum.valueOf(c, v.toUpperCase()); }
        catch (IllegalArgumentException e) { throw new IllegalArgumentException("invalid " + c.getSimpleName().toLowerCase() + ": " + v); }
    }

    private static long parseId(String s) {
        try { return Long.parseLong(s); } catch (NumberFormatException e) { throw new IllegalArgumentException("invalid order id"); }
    }

    private static int intParam(String query, String name, int def) {
        if (query == null) return def;
        for (String kv : query.split("&")) {
            String[] p = kv.split("=");
            if (p.length == 2 && p[0].equals(name)) {
                try { return Math.max(1, Math.min(100, Integer.parseInt(p[1]))); } catch (NumberFormatException ignored) {}
            }
        }
        return def;
    }

    private static void send(HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }
}
