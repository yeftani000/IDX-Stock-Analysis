#!/usr/bin/env python3
"""Download daily OHLCV for IDX tickers from Yahoo Finance into data/<CODE>.csv (epoch,open,high,low,close,volume)."""
import json, os, sys, time, urllib.request

UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/124 Safari/537.36"
tickers = sys.argv[1].split() if len(sys.argv) > 1 else "BBCA BBRI BMRI BBNI TLKM ASII".split()
rng = sys.argv[2] if len(sys.argv) > 2 else "10y"
os.makedirs("data", exist_ok=True)
ok = 0
for t in tickers:
    url = f"https://query1.finance.yahoo.com/v8/finance/chart/{t}.JK?range={rng}&interval=1d"
    for attempt in range(3):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            res = json.load(urllib.request.urlopen(req, timeout=30))["chart"]["result"][0]
            q = res["indicators"]["quote"][0]
            rows = []
            for i, ts in enumerate(res["timestamp"]):
                o, h, l, c, v = (q[k][i] for k in ("open", "high", "low", "close", "volume"))
                if None in (o, h, l, c):
                    continue
                rows.append(f"{ts},{o},{h},{l},{c},{v or 0}")
            with open(f"data/{t}.csv", "w") as f:
                f.write("time,open,high,low,close,volume\n" + "\n".join(rows) + "\n")
            print(f"{t}: {len(rows)} bars"); ok += 1
            break
        except Exception as e:
            print(f"{t}: attempt {attempt+1} failed: {e}", file=sys.stderr); time.sleep(2 * (attempt + 1))
sys.exit(0 if ok else 1)
