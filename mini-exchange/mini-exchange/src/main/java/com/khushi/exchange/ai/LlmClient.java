package com.khushi.exchange.ai;

import com.khushi.exchange.Json;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;

/**
 * Minimal client for any OpenAI-compatible chat-completions API (Groq, OpenAI, local servers...),
 * including tool/function calling. Configure via environment variables:
 *   LLM_API_KEY   (required to enable the LLM)
 *   LLM_BASE_URL  (default https://api.groq.com/openai/v1)
 *   LLM_MODEL     (default llama-3.3-70b-versatile)
 */
public final class LlmClient {
    private final String baseUrl, apiKey, model;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public LlmClient(String baseUrl, String apiKey, String model) {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        this.apiKey = apiKey;
        this.model = model;
    }

    /** Returns null when LLM_API_KEY is not set (the investigator then uses the template summary). */
    public static LlmClient fromEnv() {
        String key = System.getenv("LLM_API_KEY");
        if (key == null || key.isBlank()) return null;
        return new LlmClient(
                Optional.ofNullable(System.getenv("LLM_BASE_URL")).filter(s -> !s.isBlank()).orElse("https://api.groq.com/openai/v1"),
                key,
                Optional.ofNullable(System.getenv("LLM_MODEL")).filter(s -> !s.isBlank()).orElse("llama-3.3-70b-versatile"));
    }

    /** Sends the conversation and returns the assistant message object (role, content, tool_calls). */
    @SuppressWarnings("unchecked")
    public Map<String, Object> chat(List<Map<String, Object>> messages, List<Map<String, Object>> tools) throws IOException, InterruptedException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("temperature", 0.2);
        if (tools != null && !tools.isEmpty()) {
            body.put("tools", tools);
            body.put("tool_choice", "auto");
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(baseUrl + "/chat/completions"))
                .timeout(Duration.ofSeconds(45))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(Json.write(body)))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() / 100 != 2) throw new IOException("LLM API returned HTTP " + resp.statusCode());
        try {
            Map<String, Object> root = Json.parseObject(resp.body());
            List<Object> choices = (List<Object>) root.get("choices");
            return (Map<String, Object>) ((Map<String, Object>) choices.get(0)).get("message");
        } catch (RuntimeException e) {
            throw new IOException("unexpected LLM response format", e);
        }
    }
}
