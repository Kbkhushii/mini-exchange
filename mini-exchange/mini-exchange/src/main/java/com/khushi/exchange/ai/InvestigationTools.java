package com.khushi.exchange.ai;

import com.khushi.exchange.*;
import com.khushi.exchange.surveillance.SurveillanceEngine;

import java.util.*;

/** Read-only tools the investigation agent may call. Each returns a JSON string. */
public final class InvestigationTools {
    private final MatchingEngine engine;
    private final SurveillanceEngine surveillance;

    public InvestigationTools(MatchingEngine engine, SurveillanceEngine surveillance) {
        this.engine = engine;
        this.surveillance = surveillance;
    }

    /** Tool definitions in OpenAI function-calling format. */
    public List<Map<String, Object>> definitions() {
        return List.of(
                tool("get_participant_activity", "Order, cancel and trade statistics for one participant, plus their recent trades.",
                        Map.of("participant", "Participant id, e.g. GHOST")),
                tool("get_recent_trades", "Most recent trades for a symbol (max 20).",
                        Map.of("symbol", "Ticker symbol, e.g. NDAQ")),
                tool("get_order_book", "Top 5 bid and ask price levels for a symbol.",
                        Map.of("symbol", "Ticker symbol, e.g. NDAQ")));
    }

    public String execute(String name, String argumentsJson) {
        try {
            Map<String, Object> args = argumentsJson == null || argumentsJson.isBlank()
                    ? Map.of() : Json.parseObject(argumentsJson);
            return switch (name) {
                case "get_participant_activity" -> Json.write(surveillance.participantActivity(str(args, "participant")));
                case "get_recent_trades" -> Json.trades(engine.book(str(args, "symbol")).recentTrades(20));
                case "get_order_book" -> {
                    OrderBook b = engine.book(str(args, "symbol"));
                    yield "{\"bids\":" + Json.levels(b.depth(Side.BUY, 5)) + ",\"asks\":" + Json.levels(b.depth(Side.SELL, 5)) + "}";
                }
                default -> Json.error("unknown tool " + name);
            };
        } catch (RuntimeException e) {
            return Json.error(e.getMessage() == null ? "tool failed" : e.getMessage());
        }
    }

    private static String str(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (!(v instanceof String s) || s.isBlank()) throw new IllegalArgumentException("missing argument: " + key);
        return s;
    }

    private static Map<String, Object> tool(String name, String description, Map<String, String> params) {
        Map<String, Object> props = new LinkedHashMap<>();
        params.forEach((k, v) -> props.put(k, Map.of("type", "string", "description", v)));
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", props);
        schema.put("required", new ArrayList<>(params.keySet()));
        Map<String, Object> fn = new LinkedHashMap<>();
        fn.put("name", name);
        fn.put("description", description);
        fn.put("parameters", schema);
        return Map.of("type", "function", "function", fn);
    }
}
