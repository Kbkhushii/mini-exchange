package com.khushi.exchange.ai;

import com.khushi.exchange.Json;
import com.khushi.exchange.surveillance.Alert;

import java.util.*;

/**
 * Agentic alert investigator. Given an alert, an LLM decides which read-only tools to call
 * (participant history, recent trades, order book), gathers evidence over several steps, then writes
 * an analyst-style case summary. If no LLM is configured or a call fails, it falls back to a deterministic summary.
 */
public final class Investigator {
    static final int MAX_STEPS = 5;

    private static final String SYSTEM_PROMPT = """
            You are a market surveillance analyst assistant at an exchange. You are given an automated alert.
            Use the available tools to gather evidence, then write a short case summary with exactly these sections:
            Summary, Evidence, Assessment, Suggested next steps.
            Rules: use ONLY facts from the alert and tool results; never invent numbers; do not accuse anyone of
            misconduct - say the pattern is consistent with or warrants review; keep it under 200 words.""";

    public record Report(long alertId, String mode, String summary, List<String> toolCalls) {
        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("alertId", alertId);
            m.put("mode", mode);
            m.put("toolCalls", toolCalls);
            m.put("summary", summary);
            return m;
        }
    }

    private final LlmClient llm;            // may be null
    private final InvestigationTools tools;

    public Investigator(LlmClient llm, InvestigationTools tools) {
        this.llm = llm;
        this.tools = tools;
    }

    @SuppressWarnings("unchecked")
    public Report investigate(Alert alert) {
        List<String> trace = new ArrayList<>();
        if (llm == null) return new Report(alert.id(), "TEMPLATE", TemplateSummarizer.summarize(alert), trace);

        try {
            List<Map<String, Object>> messages = new ArrayList<>();
            messages.add(Map.of("role", "system", "content", SYSTEM_PROMPT));
            messages.add(Map.of("role", "user", "content", "Investigate this alert:\n" + alert.toJson()));

            for (int step = 0; step < MAX_STEPS; step++) {
                Map<String, Object> msg = llm.chat(messages, tools.definitions());
                Object calls = msg.get("tool_calls");
                if (calls instanceof List<?> list && !list.isEmpty()) {
                    Map<String, Object> assistant = new LinkedHashMap<>();
                    assistant.put("role", "assistant");
                    assistant.put("content", msg.get("content"));
                    assistant.put("tool_calls", list);
                    messages.add(assistant);
                    for (Object c : list) {
                        Map<String, Object> call = (Map<String, Object>) c;
                        Map<String, Object> fn = (Map<String, Object>) call.get("function");
                        String name = (String) fn.get("name");
                        String args = fn.get("arguments") == null ? "{}" : fn.get("arguments").toString();
                        trace.add(name + "(" + args + ")");
                        messages.add(Map.of("role", "tool", "tool_call_id", String.valueOf(call.get("id")),
                                "content", tools.execute(name, args)));
                    }
                } else {
                    Object content = msg.get("content");
                    if (content instanceof String s && !s.isBlank()) return new Report(alert.id(), "LLM_AGENT", s.trim(), trace);
                    break;
                }
            }
            return new Report(alert.id(), "TEMPLATE (LLM gave no final answer)", TemplateSummarizer.summarize(alert), trace);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            return new Report(alert.id(), "TEMPLATE (LLM unavailable: " + e.getMessage() + ")",
                    TemplateSummarizer.summarize(alert), trace);
        }
    }
}
