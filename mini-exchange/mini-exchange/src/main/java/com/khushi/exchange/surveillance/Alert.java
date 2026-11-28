package com.khushi.exchange.surveillance;

import com.khushi.exchange.Json;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record Alert(long id, AlertType type, Severity severity, String symbol, String participant,
                    String description, List<String> evidence, long timeMillis) {

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("type", type.name());
        m.put("severity", severity.name());
        m.put("symbol", symbol);
        m.put("participant", participant);
        m.put("description", description);
        m.put("evidence", evidence);
        m.put("time", timeMillis);
        return m;
    }

    public String toJson() { return Json.write(toMap()); }
}
