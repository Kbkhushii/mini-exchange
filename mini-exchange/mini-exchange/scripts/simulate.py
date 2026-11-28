#!/usr/bin/env python3
"""
Market simulation + surveillance report (Python standard library only).

Drives the running Mini Exchange through its REST API:
  1. normal trading by honest participants on NDAQ
  2. a wash trader (SHADY) on ACME
  3. a spoofer (GHOST) on ZETA: large orders cancelled almost immediately
  4. a sudden price spike on SPK
Then it fetches the surveillance alerts, asks the AI investigator to analyse each one,
and writes a Markdown report.

Usage:  python3 scripts/simulate.py [--base http://localhost:8080] [--out report.md] [--seed 7]
"""
import argparse
import json
import random
import time
import urllib.error
import urllib.request

# ignore any system proxy: the exchange runs on localhost
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def call(base, method, path, body=None):
    data = json.dumps(body).encode() if body is not None else (b"" if method == "POST" else None)
    req = urllib.request.Request(base + path, data=data, method=method)
    try:
        with OPENER.open(req, timeout=60) as resp:
            return json.loads(resp.read().decode())
    except urllib.error.HTTPError as e:
        raise SystemExit(f"{method} {path} -> HTTP {e.code}: {e.read().decode()}")
    except urllib.error.URLError as e:
        raise SystemExit(f"Cannot reach the exchange at {base} ({e.reason}). Start it with ./run.sh first.")


def order(base, who, symbol, side, price, qty, otype="LIMIT"):
    body = {"participant": who, "symbol": symbol, "side": side, "type": otype, "quantity": qty}
    if otype == "LIMIT":
        body["price"] = price
    return call(base, "POST", "/orders", body)


def normal_trading(base, rnd, n=60):
    # buyers and sellers are separate groups, so honest participants never trade with themselves
    buyers, sellers = ["ALICE", "BOB"], ["CAROL", "DAVE"]
    for _ in range(n):
        side = rnd.choice(["BUY", "SELL"])
        who = rnd.choice(buyers if side == "BUY" else sellers)
        order(base, who, "NDAQ", side, round(100 + rnd.uniform(-0.5, 0.5), 2), rnd.randint(10, 50))


def wash_trader(base):
    for _ in range(3):
        order(base, "SHADY", "ACME", "SELL", 50.00, 20)
        order(base, "SHADY", "ACME", "BUY", 50.00, 20)
        time.sleep(0.05)


def spoofer(base):
    order(base, "ALICE", "ZETA", "SELL", 101.00, 100)          # genuine liquidity
    for _ in range(3):
        o = order(base, "GHOST", "ZETA", "BUY", 99.00, 1000)["order"]
        call(base, "DELETE", f"/orders/{o['id']}")              # cancelled within milliseconds
        time.sleep(0.05)


def price_spike(base):
    order(base, "ALICE", "SPK", "SELL", 100.00, 10)
    order(base, "BOB", "SPK", "BUY", 100.00, 10)
    order(base, "CAROL", "SPK", "SELL", 112.00, 10)
    order(base, "DAVE", "SPK", "BUY", 112.00, 10)


def write_report(path, alerts, reports, base):
    lines = ["# Market Surveillance Report", "",
             f"Generated {time.strftime('%Y-%m-%d %H:%M:%S')} from `{base}`. "
             f"{len(alerts)} alert(s). Alerts are automated flags for analyst review, not findings of misconduct.", ""]
    by_sev = {}
    for a in alerts:
        by_sev[a["severity"]] = by_sev.get(a["severity"], 0) + 1
    lines += ["| Severity | Count |", "|---|---|"] + [f"| {k} | {v} |" for k, v in sorted(by_sev.items())] + [""]
    for a, r in zip(alerts, reports):
        lines += [f"## Alert #{a['id']} - {a['type']} ({a['severity']})", "",
                  f"- **Symbol:** {a['symbol']}  \n- **Participant:** {a['participant']}",
                  f"- **Description:** {a['description']}", "- **Evidence:**"]
        lines += [f"  - {e}" for e in a["evidence"]]
        lines += ["", f"**Investigator mode:** `{r['mode']}`"]
        if r["toolCalls"]:
            lines += ["", "**Tools the agent called:**"] + [f"- `{t}`" for t in r["toolCalls"]]
        lines += ["", "```", r["summary"], "```", ""]
    with open(path, "w", encoding="utf-8") as f:
        f.write("\n".join(lines))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--base", default="http://localhost:8080")
    ap.add_argument("--out", default="report.md")
    ap.add_argument("--seed", type=int, default=7)
    args = ap.parse_args()
    rnd = random.Random(args.seed)

    call(args.base, "GET", "/health")
    print("Running scenarios...")
    normal_trading(args.base, rnd)
    wash_trader(args.base)
    spoofer(args.base)
    price_spike(args.base)

    alerts = call(args.base, "GET", "/alerts")
    print(f"{len(alerts)} alert(s) raised; investigating...")
    reports = []
    for a in alerts:
        r = call(args.base, "POST", f"/alerts/{a['id']}/investigate")
        reports.append(r)
        print(f"  #{a['id']} {a['type']:<13} {a['severity']:<6} {a['symbol']:<5} -> {r['mode']}")
    write_report(args.out, alerts, reports, args.base)
    print(f"Report written to {args.out}")


if __name__ == "__main__":
    main()
