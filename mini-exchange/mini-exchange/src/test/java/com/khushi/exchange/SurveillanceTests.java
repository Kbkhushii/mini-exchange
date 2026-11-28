package com.khushi.exchange;

import com.khushi.exchange.EngineTests.Body;
import com.khushi.exchange.ai.*;
import com.khushi.exchange.surveillance.*;
import com.sun.net.httpserver.HttpServer;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static com.khushi.exchange.EngineTests.*;

/** Surveillance detector, AI-agent and alert-API tests. Run from EngineTests.main. */
final class SurveillanceTests {
    private SurveillanceTests() {}

    /** An engine with a controllable clock and surveillance attached. */
    static final class Rig {
        final AtomicLong now = new AtomicLong(1_000_000);
        final MatchingEngine engine = new MatchingEngine(now::get);
        final SurveillanceEngine surveillance = new SurveillanceEngine(SurveillanceEngine.Config.defaults());
        Rig() { engine.addListener(surveillance); }

        MatchingEngine.Result lim(String who, String sym, Side side, String px, long qty) {
            return engine.submit(who, sym, side, OrderType.LIMIT, Money.toCents(px), qty);
        }
    }

    static void run() {
        System.out.println("Surveillance + AI agent tests...");

        test("wash trading: self-trade raises MEDIUM, third raises HIGH", () -> {
            var r = new Rig();
            for (int i = 0; i < 3; i++) {
                r.lim("SHADY", "ACME", Side.SELL, "100.00", 10);
                r.lim("SHADY", "ACME", Side.BUY, "100.00", 10);
                r.now.addAndGet(1000);
            }
            var alerts = r.surveillance.alerts();
            eq(2, alerts.size());
            eq(Severity.MEDIUM, alerts.get(0).severity());
            eq(Severity.HIGH, alerts.get(1).severity());
            eq(AlertType.WASH_TRADING, alerts.get(0).type());
            eq("SHADY", alerts.get(0).participant());
        });

        test("no wash-trading alert for different participants or anonymous orders", () -> {
            var r = new Rig();
            r.lim("ALICE", "ACME", Side.SELL, "100.00", 10);
            r.lim("BOB", "ACME", Side.BUY, "100.00", 10);
            r.engine.submit("ACME", Side.SELL, OrderType.LIMIT, 10000, 10);
            r.engine.submit("ACME", Side.BUY, OrderType.LIMIT, 10000, 10);
            check(r.surveillance.alerts().isEmpty(), "unexpected alerts: " + r.surveillance.alerts());
        });

        test("spoofing: 3 large orders cancelled within 2s raises HIGH alert", () -> {
            var r = new Rig();
            for (int i = 0; i < 3; i++) {
                var o = r.lim("GHOST", "ZETA", Side.BUY, "99.00", 1000);
                r.now.addAndGet(200);
                check(r.engine.cancel(o.order().id), "cancel failed");
            }
            var alerts = r.surveillance.alerts();
            eq(1, alerts.size());
            eq(AlertType.SPOOFING, alerts.get(0).type());
            eq(Severity.HIGH, alerts.get(0).severity());
            eq(3, alerts.get(0).evidence().size());
        });

        test("no spoofing alert for slow cancels, small orders or filled orders", () -> {
            var r = new Rig();
            for (int i = 0; i < 4; i++) {                       // cancelled after 10s: too slow
                var o = r.lim("SLOW", "ZETA", Side.BUY, "99.00", 1000);
                r.now.addAndGet(10_000);
                r.engine.cancel(o.order().id);
            }
            for (int i = 0; i < 4; i++) {                       // small orders
                var o = r.lim("SMALL", "ZETA", Side.BUY, "98.00", 10);
                r.now.addAndGet(100);
                r.engine.cancel(o.order().id);
            }
            for (int i = 0; i < 4; i++) {                       // partially filled before cancel
                var o = r.lim("FILLED", "ZETB", Side.BUY, "98.00", 1000);
                r.lim("OTHER", "ZETB", Side.SELL, "98.00", 1);
                r.now.addAndGet(100);
                r.engine.cancel(o.order().id);
            }
            check(r.surveillance.alerts().isEmpty(), "unexpected alerts: " + r.surveillance.alerts());
        });

        test("price spike: >5% move within window raises alert, size scales severity", () -> {
            var r = new Rig();
            r.lim("A", "SPK", Side.SELL, "100.00", 10);
            r.lim("B", "SPK", Side.BUY, "100.00", 10);
            r.now.addAndGet(1000);
            r.lim("C", "SPK", Side.SELL, "112.00", 10);
            r.lim("D", "SPK", Side.BUY, "112.00", 10);
            var alerts = r.surveillance.alerts();
            eq(1, alerts.size());
            eq(AlertType.PRICE_SPIKE, alerts.get(0).type());
            eq(Severity.HIGH, alerts.get(0).severity());   // 12% >= 2 x 5%
            check(alerts.get(0).description().contains("12.0%"), alerts.get(0).description());
        });

        test("no price-spike alert for small moves or moves outside the window", () -> {
            var r = new Rig();
            r.lim("A", "SPK", Side.SELL, "100.00", 10);
            r.lim("B", "SPK", Side.BUY, "100.00", 10);
            r.now.addAndGet(1000);
            r.lim("A", "SPK", Side.SELL, "102.00", 10);     // +2%
            r.lim("B", "SPK", Side.BUY, "102.00", 10);
            r.now.addAndGet(60_000);
            r.lim("A", "SPK", Side.SELL, "130.00", 10);     // big move but far outside the 10s window
            r.lim("B", "SPK", Side.BUY, "130.00", 10);
            check(r.surveillance.alerts().isEmpty(), "unexpected alerts: " + r.surveillance.alerts());
        });

        test("investigator without LLM falls back to template summary", () -> {
            var r = new Rig();
            r.lim("SHADY", "ACME", Side.SELL, "100.00", 10);
            r.lim("SHADY", "ACME", Side.BUY, "100.00", 10);
            var inv = new Investigator(null, new InvestigationTools(r.engine, r.surveillance));
            var rep = inv.investigate(r.surveillance.alerts().get(0));
            eq("TEMPLATE", rep.mode());
            check(rep.summary().contains("SHADY") && rep.summary().contains("WASH_TRADING"), rep.summary());
            check(rep.summary().contains("not a finding of misconduct"), "must carry the disclaimer");
        });

        test("LLM agent: calls a tool, receives its result, then returns the final summary", () -> {
            var r = new Rig();
            for (int i = 0; i < 3; i++) {
                var o = r.lim("GHOST", "ZETA", Side.BUY, "99.00", 1000);
                r.now.addAndGet(100);
                r.engine.cancel(o.order().id);
            }
            AtomicInteger calls = new AtomicInteger();
            List<String> bodies = new ArrayList<>();
            List<String> auth = new ArrayList<>();
            HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mock.createContext("/v1/chat/completions", ex -> {
                bodies.add(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
                auth.add(ex.getRequestHeaders().getFirst("Authorization"));
                String reply = calls.getAndIncrement() == 0
                        ? "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":null,\"tool_calls\":[{\"id\":\"call_1\",\"type\":\"function\","
                          + "\"function\":{\"name\":\"get_participant_activity\",\"arguments\":\"{\\\"participant\\\":\\\"GHOST\\\"}\"}}]}}]}"
                        : "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"FINAL SUMMARY: GHOST cancelled 3 large orders.\"}}]}";
                byte[] b = reply.getBytes(StandardCharsets.UTF_8);
                ex.sendResponseHeaders(200, b.length);
                ex.getResponseBody().write(b);
                ex.close();
            });
            mock.start();
            try {
                var llm = new LlmClient("http://127.0.0.1:" + mock.getAddress().getPort() + "/v1", "test-key", "test-model");
                var rep = new Investigator(llm, new InvestigationTools(r.engine, r.surveillance))
                        .investigate(r.surveillance.alerts().get(0));
                eq("LLM_AGENT", rep.mode());
                check(rep.summary().startsWith("FINAL SUMMARY"), rep.summary());
                eq(1, rep.toolCalls().size());
                check(rep.toolCalls().get(0).startsWith("get_participant_activity"), rep.toolCalls().toString());
                eq(2, calls.get());
                eq("Bearer test-key", auth.get(0));
                check(bodies.get(0).contains("get_participant_activity") && bodies.get(0).contains("\"tools\""), "tools not sent");
                // 2nd request must contain the tool result computed by the real surveillance engine
                check(bodies.get(1).contains("\"role\":\"tool\"") && bodies.get(1).contains("ordersCancelled"), "tool result missing: " + bodies.get(1));
            } finally { mock.stop(0); }
        });

        test("LLM agent: HTTP error falls back to template summary", () -> {
            var r = new Rig();
            r.lim("SHADY", "ACME", Side.SELL, "100.00", 10);
            r.lim("SHADY", "ACME", Side.BUY, "100.00", 10);
            HttpServer mock = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            mock.createContext("/", ex -> { ex.sendResponseHeaders(500, -1); ex.close(); });
            mock.start();
            try {
                var llm = new LlmClient("http://127.0.0.1:" + mock.getAddress().getPort(), "k", "m");
                var rep = new Investigator(llm, new InvestigationTools(r.engine, r.surveillance))
                        .investigate(r.surveillance.alerts().get(0));
                check(rep.mode().startsWith("TEMPLATE"), rep.mode());
                check(rep.summary().contains("SHADY"), rep.summary());
            } finally { mock.stop(0); }
        });

        test("agent tools reject bad input without crashing", () -> {
            var r = new Rig();
            var tools = new InvestigationTools(r.engine, r.surveillance);
            check(tools.execute("get_order_book", "{\"symbol\":\"NOPE\"}").contains("error"), "expected error json");
            check(tools.execute("get_order_book", "not json").contains("error"), "expected error json");
            check(tools.execute("drop_database", "{}").contains("unknown tool"), "expected unknown tool");
        });

        test("REST API: orders with participants produce alerts and /investigate works", () -> {
            var engine = new MatchingEngine();
            var surv = new SurveillanceEngine(SurveillanceEngine.Config.defaults());
            engine.addListener(surv);
            var server = new ApiServer(engine, surv, new Investigator(null, new InvestigationTools(engine, surv)), 0);
            server.start();
            try {
                var http = HttpClient.newHttpClient();
                String base = "http://localhost:" + server.port();
                post(http, base + "/orders", "{\"participant\":\"SHADY\",\"symbol\":\"ACME\",\"side\":\"SELL\",\"price\":100,\"quantity\":10}");
                post(http, base + "/orders", "{\"participant\":\"SHADY\",\"symbol\":\"ACME\",\"side\":\"BUY\",\"price\":100,\"quantity\":10}");
                var alerts = http.send(HttpRequest.newBuilder(URI.create(base + "/alerts")).build(), HttpResponse.BodyHandlers.ofString());
                check(alerts.body().contains("WASH_TRADING") && alerts.body().contains("SHADY"), alerts.body());
                var inv = post(http, base + "/alerts/1/investigate", "");
                eq(200, inv.statusCode());
                check(inv.body().contains("\"mode\":\"TEMPLATE\"") && inv.body().contains("Suggested next steps"), inv.body());
                eq(404, post(http, base + "/alerts/99/investigate", "").statusCode());
                eq(400, post(http, base + "/orders", "{\"participant\":\"bad name!\",\"symbol\":\"ACME\",\"side\":\"BUY\",\"price\":1,\"quantity\":1}").statusCode());
            } finally { server.stop(); }
        });
    }
}
