package com.khushi.exchange.ai;

import com.khushi.exchange.surveillance.Alert;

/** Deterministic case summary used when no LLM is configured or the LLM call fails. */
public final class TemplateSummarizer {
    private TemplateSummarizer() {}

    public static String summarize(Alert a) {
        StringBuilder sb = new StringBuilder();
        sb.append("Alert #").append(a.id()).append(" [").append(a.severity()).append(" ").append(a.type())
          .append("] on ").append(a.symbol()).append(" (").append(a.participant()).append(")\n");
        sb.append("What was observed: ").append(a.description()).append(".\n");
        sb.append("Evidence:\n");
        for (String e : a.evidence()) sb.append("  - ").append(e).append('\n');
        sb.append("Why it matters: ").append(switch (a.type()) {
            case WASH_TRADING -> "trading with oneself can create misleading volume without any change in beneficial ownership.";
            case SPOOFING -> "large orders that are cancelled almost immediately can mislead others about real supply or demand.";
            case PRICE_SPIKE -> "a sudden price move may indicate thin liquidity, an erroneous order, or manipulation.";
        }).append('\n');
        sb.append("Suggested next steps: ").append(switch (a.type()) {
            case WASH_TRADING -> "check whether the buy and sell orders came from one account or related accounts, and review the participant's other self-trades.";
            case SPOOFING -> "review the participant's order and cancel history, and whether it traded on the opposite side during these orders.";
            case PRICE_SPIKE -> "review order book depth around the move and whether one participant drove the price.";
        }).append('\n');
        sb.append("Note: this is an automated alert for analyst review, not a finding of misconduct.");
        return sb.toString();
    }
}
