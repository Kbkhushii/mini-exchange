package com.khushi.exchange;

import java.math.BigDecimal;
import java.util.*;

/**
 * Small JSON helper (no external libraries).
 * parse() returns Map / List / String / BigDecimal / Boolean / null; write() is the reverse.
 */
public final class Json {
    private final String s;
    private int i;

    private Json(String s) { this.s = s; }

    public static Object parse(String text) {
        Json p = new Json(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i != p.s.length()) throw new IllegalArgumentException("invalid JSON: trailing data");
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parseObject(String text) {
        Object v = parse(text);
        if (!(v instanceof Map)) throw new IllegalArgumentException("invalid JSON: expected an object");
        return (Map<String, Object>) v;
    }

    private Object value() {
        char c = peek();
        if (c == '{') return object();
        if (c == '[') return array();
        if (c == '"') return string();
        if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
        if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
        if (s.startsWith("null", i)) { i += 4; return null; }
        int start = i;
        while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
        if (start == i) throw new IllegalArgumentException("invalid JSON value");
        try { return new BigDecimal(s.substring(start, i)); }
        catch (NumberFormatException e) { throw new IllegalArgumentException("invalid JSON number"); }
    }

    private Map<String, Object> object() {
        expect('{');
        Map<String, Object> map = new LinkedHashMap<>();
        ws();
        if (peek() == '}') { i++; return map; }
        while (true) {
            ws();
            String key = string();
            ws();
            expect(':');
            ws();
            map.put(key, value());
            ws();
            char c = next();
            if (c == '}') return map;
            if (c != ',') throw new IllegalArgumentException("invalid JSON: expected ',' or '}'");
        }
    }

    private List<Object> array() {
        expect('[');
        List<Object> list = new ArrayList<>();
        ws();
        if (peek() == ']') { i++; return list; }
        while (true) {
            ws();
            list.add(value());
            ws();
            char c = next();
            if (c == ']') return list;
            if (c != ',') throw new IllegalArgumentException("invalid JSON: expected ',' or ']'");
        }
    }

    private String string() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (true) {
            char c = next();
            if (c == '"') return sb.toString();
            if (c == '\\') {
                char e = next();
                switch (e) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case 'u' -> {
                        if (i + 4 > s.length()) throw new IllegalArgumentException("invalid JSON: bad unicode escape");
                        sb.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                    }
                    default -> sb.append(e);
                }
            } else sb.append(c);
        }
    }

    private void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
    private char peek() { if (i >= s.length()) throw new IllegalArgumentException("invalid JSON: unexpected end"); return s.charAt(i); }
    private char next() { char c = peek(); i++; return c; }
    private void expect(char c) { if (next() != c) throw new IllegalArgumentException("invalid JSON: expected '" + c + "'"); }

    // ---------- writing ----------

    public static String write(Object v) {
        StringBuilder sb = new StringBuilder();
        write(v, sb);
        return sb.toString();
    }

    private static void write(Object v, StringBuilder sb) {
        if (v == null) sb.append("null");
        else if (v instanceof String str) sb.append(quote(str));
        else if (v instanceof BigDecimal bd) sb.append(bd.toPlainString());
        else if (v instanceof Number || v instanceof Boolean) sb.append(v);
        else if (v instanceof Map<?, ?> m) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                sb.append(quote(String.valueOf(e.getKey()))).append(':');
                write(e.getValue(), sb);
            }
            sb.append('}');
        } else if (v instanceof Collection<?> c) {
            sb.append('[');
            boolean first = true;
            for (Object o : c) {
                if (!first) sb.append(',');
                first = false;
                write(o, sb);
            }
            sb.append(']');
        } else sb.append(quote(v.toString()));
    }

    public static String quote(String v) {
        StringBuilder sb = new StringBuilder("\"");
        for (char c : v.toCharArray()) {
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> { if (c < 0x20) sb.append(String.format("\\u%04x", (int) c)); else sb.append(c); }
            }
        }
        return sb.append('"').toString();
    }

    // ---------- domain objects ----------

    public static String order(Order o) {
        return "{\"id\":" + o.id + ",\"participant\":" + quote(o.participant) + ",\"symbol\":" + quote(o.symbol)
                + ",\"side\":\"" + o.side + "\",\"type\":\"" + o.type
                + "\",\"price\":" + (o.type == OrderType.MARKET ? "null" : Money.format(o.price))
                + ",\"quantity\":" + o.quantity + ",\"filled\":" + o.filled() + ",\"remaining\":" + o.remaining()
                + ",\"status\":\"" + o.status() + "\"}";
    }

    public static String trade(Trade t) {
        return "{\"tradeId\":" + t.tradeId() + ",\"symbol\":" + quote(t.symbol()) + ",\"buyOrderId\":" + t.buyOrderId()
                + ",\"sellOrderId\":" + t.sellOrderId() + ",\"buyParticipant\":" + quote(t.buyParticipant())
                + ",\"sellParticipant\":" + quote(t.sellParticipant()) + ",\"price\":" + Money.format(t.price())
                + ",\"quantity\":" + t.quantity() + ",\"time\":" + t.timeMillis() + "}";
    }

    public static String levels(List<long[]> levels) {
        StringJoiner j = new StringJoiner(",", "[", "]");
        for (long[] l : levels)
            j.add("{\"price\":" + Money.format(l[0]) + ",\"quantity\":" + l[1] + ",\"orders\":" + l[2] + "}");
        return j.toString();
    }

    public static String trades(List<Trade> trades) {
        StringJoiner j = new StringJoiner(",", "[", "]");
        trades.forEach(t -> j.add(trade(t)));
        return j.toString();
    }

    public static String error(String msg) { return "{\"error\":" + quote(msg) + "}"; }
}
