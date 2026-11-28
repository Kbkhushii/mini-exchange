# Mini Exchange — Matching Engine + AI Market Surveillance (Java)

A small stock exchange written in **pure Java 17+ (zero external dependencies)** with a built-in
**market-surveillance layer** and an **agentic AI investigator**.

```
 orders ──► ApiServer ──► MatchingEngine ──► OrderBook (per symbol, price-time priority)
 (REST)                        │ events
                               ▼
                     SurveillanceEngine ── alerts ──► Investigator (LLM agent + tools)
                     wash trading · spoofing · price spike     get_participant_activity
                                                               get_recent_trades · get_order_book
```

## What it does
**Exchange core**
- Limit and market orders, partial fills, cancellation; price-time priority; trades at the resting order's price
- Prices stored as integer cents; thread-safe per-symbol order books; input validation

**Surveillance (rule-based detectors)**
- `WASH_TRADING` — a participant trades with itself
- `SPOOFING` — repeated large orders cancelled within milliseconds without being filled
- `PRICE_SPIKE` — a trade price jumps more than 5% versus recent trades
- Thresholds are configurable (`SurveillanceEngine.Config`); alerts are advisory, not accusations

**AI investigator agent**
- For each alert an LLM decides which read-only tools to call (participant history, recent trades,
  order book), gathers evidence over up to 5 steps, then writes a short analyst-style case summary
- Works with any OpenAI-compatible API (Groq by default) via function calling
- Falls back to a deterministic template summary when no API key is set or the LLM call fails
- Prompt tells the model to use only tool/alert facts and not to accuse anyone

**Python automation**
- `scripts/simulate.py` (standard library only) drives the REST API through honest trading, a wash
  trader, a spoofer and a price spike, then asks the agent to investigate every alert and writes a
  Markdown report. See `docs/sample_report.md`.

## Run it
Requires JDK 17+ (and Python 3 for the simulator).

```bash
./build.sh test              # compile + run all 24 tests
./run.sh                     # start on http://localhost:8080
python3 scripts/simulate.py  # in another terminal: run scenarios, writes report.md
```

Enable the LLM agent (optional):
```bash
export LLM_API_KEY=...                         # e.g. a Groq API key
export LLM_MODEL=llama-3.3-70b-versatile       # optional; use any model your provider offers
export LLM_BASE_URL=https://api.groq.com/openai/v1   # optional, any OpenAI-compatible endpoint
./run.sh
```

## API
| Method | Path | Description |
|---|---|---|
| POST | `/orders` | `{participant?, symbol, side, type?, price?, quantity}` |
| GET / DELETE | `/orders/{id}` | order status / cancel a resting order |
| GET | `/book/{symbol}?depth=5` | aggregated bids and asks |
| GET | `/trades/{symbol}?limit=20` | recent trades |
| GET | `/alerts` , `/alerts/{id}` | surveillance alerts |
| POST | `/alerts/{id}/investigate` | run the AI investigator on an alert |
| GET | `/health` | liveness |

## Testing
24 dependency-free tests: matching rules, validation, an 8-thread concurrency test (no lost or
duplicated fills, book never crossed), each detector's positive and negative cases using an injectable
clock, the agent loop against a **mock LLM server** (checks the tool call is executed and its result is
sent back), HTTP-error fallback, and the REST API end to end.

## Limitations / next steps
Single-process, in-memory (no persistence); detectors are simple threshold rules; the LLM path has been
tested against a mock server, so try it with your own key. Ideas: PostgreSQL persistence, WebSocket
market-data feed, Spring Boot port, more detectors (layering across symbols, order-to-trade ratio).
