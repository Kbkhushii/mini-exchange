package com.khushi.exchange;

import com.khushi.exchange.ai.InvestigationTools;
import com.khushi.exchange.ai.Investigator;
import com.khushi.exchange.ai.LlmClient;
import com.khushi.exchange.surveillance.SurveillanceEngine;

public final class Main {
    public static void main(String[] args) throws Exception {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : 8080;

        MatchingEngine engine = new MatchingEngine();
        SurveillanceEngine surveillance = new SurveillanceEngine(SurveillanceEngine.Config.defaults());
        engine.addListener(surveillance);

        LlmClient llm = LlmClient.fromEnv();
        Investigator investigator = new Investigator(llm, new InvestigationTools(engine, surveillance));

        ApiServer server = new ApiServer(engine, surveillance, investigator, port);
        server.start();
        System.out.println("Mini Exchange running on http://localhost:" + server.port() + "  (Ctrl+C to stop)");
        System.out.println(llm == null
                ? "AI investigator: TEMPLATE mode (set LLM_API_KEY to enable the LLM agent)"
                : "AI investigator: LLM agent enabled");
    }
}
