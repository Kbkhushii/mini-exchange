# Market Surveillance Report

Generated 2026-11-28 19:39:48 from `http://localhost:8099`. 4 alert(s). Alerts are automated flags for analyst review, not findings of misconduct.

| Severity | Count |
|---|---|
| HIGH | 3 |
| MEDIUM | 1 |

## Alert #1 - WASH_TRADING (MEDIUM)

- **Symbol:** ACME  
- **Participant:** SHADY
- **Description:** SHADY traded with itself (1 self-trade in the last 30s)
- **Evidence:**
  - trade 35 ACME 20 @ 50.00 (buyer SHADY, seller SHADY)

**Investigator mode:** `TEMPLATE`

```
Alert #1 [MEDIUM WASH_TRADING] on ACME (SHADY)
What was observed: SHADY traded with itself (1 self-trade in the last 30s).
Evidence:
  - trade 35 ACME 20 @ 50.00 (buyer SHADY, seller SHADY)
Why it matters: trading with oneself can create misleading volume without any change in beneficial ownership.
Suggested next steps: check whether the buy and sell orders came from one account or related accounts, and review the participant's other self-trades.
Note: this is an automated alert for analyst review, not a finding of misconduct.
```

## Alert #2 - WASH_TRADING (HIGH)

- **Symbol:** ACME  
- **Participant:** SHADY
- **Description:** SHADY traded with itself (3 self-trades in the last 30s)
- **Evidence:**
  - trade 37 ACME 20 @ 50.00 (buyer SHADY, seller SHADY)

**Investigator mode:** `TEMPLATE`

```
Alert #2 [HIGH WASH_TRADING] on ACME (SHADY)
What was observed: SHADY traded with itself (3 self-trades in the last 30s).
Evidence:
  - trade 37 ACME 20 @ 50.00 (buyer SHADY, seller SHADY)
Why it matters: trading with oneself can create misleading volume without any change in beneficial ownership.
Suggested next steps: check whether the buy and sell orders came from one account or related accounts, and review the participant's other self-trades.
Note: this is an automated alert for analyst review, not a finding of misconduct.
```

## Alert #3 - SPOOFING (HIGH)

- **Symbol:** ZETA  
- **Participant:** GHOST
- **Description:** GHOST placed and cancelled 3 large orders (>= 500 shares) within 2000 ms each, none filled
- **Evidence:**
  - order 68: qty 1000 cancelled after 1 ms with 0 filled
  - order 69: qty 1000 cancelled after 3 ms with 0 filled
  - order 70: qty 1000 cancelled after 4 ms with 0 filled

**Investigator mode:** `TEMPLATE`

```
Alert #3 [HIGH SPOOFING] on ZETA (GHOST)
What was observed: GHOST placed and cancelled 3 large orders (>= 500 shares) within 2000 ms each, none filled.
Evidence:
  - order 68: qty 1000 cancelled after 1 ms with 0 filled
  - order 69: qty 1000 cancelled after 3 ms with 0 filled
  - order 70: qty 1000 cancelled after 4 ms with 0 filled
Why it matters: large orders that are cancelled almost immediately can mislead others about real supply or demand.
Suggested next steps: review the participant's order and cancel history, and whether it traded on the opposite side during these orders.
Note: this is an automated alert for analyst review, not a finding of misconduct.
```

## Alert #4 - PRICE_SPIKE (HIGH)

- **Symbol:** SPK  
- **Participant:** MARKET
- **Description:** SPK price moved 12.0% (100.00 -> 112.00) within 10s
- **Evidence:**
  - trade 39 SPK 10 @ 112.00 (buyer DAVE, seller CAROL)

**Investigator mode:** `TEMPLATE`

```
Alert #4 [HIGH PRICE_SPIKE] on SPK (MARKET)
What was observed: SPK price moved 12.0% (100.00 -> 112.00) within 10s.
Evidence:
  - trade 39 SPK 10 @ 112.00 (buyer DAVE, seller CAROL)
Why it matters: a sudden price move may indicate thin liquidity, an erroneous order, or manipulation.
Suggested next steps: review order book depth around the move and whether one participant drove the price.
Note: this is an automated alert for analyst review, not a finding of misconduct.
```
