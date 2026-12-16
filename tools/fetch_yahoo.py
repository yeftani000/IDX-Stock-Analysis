#!/usr/bin/env python3
"""Download daily OHLCV for IDX tickers from Yahoo Finance into data/<CODE>.csv (time,open,high,low,close,volume).

Usage: fetch_yahoo.py "BBCA BBRI ..." [range=10y]

Yahoo rate-limits shared cloud IPs (GitHub Actions runners often get HTTP 429), so this script:
  * skips tickers whose data/<CODE>.csv already exists (committed, cached or fetched on your own PC),
  * paces requests, honours Retry-After, backs off exponentially with jitter,
  * alternates query1/query2 hosts and sends a session cookie plus browser-like headers,
  * keeps whatever it managed to download and exits 0 if at least one ticker is available.
Tip: if the runner stays blocked, run this script on your own PC/phone (Termux) and commit data/*.csv.
"""
import http.cookiejar, json, os, random, sys, time, urllib.error, urllib.request

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
      "Chrome/126.0.0.0 Safari/537.36")
HEADERS = {"User-Agent": UA, "Accept": "application/json,text/plain,*/*", "Accept-Language": "en-US,en;q=0.9",
           "Referer": "https://finance.yahoo.com/", "Origin": "https://finance.yahoo.com"}
HOSTS = ["query1.finance.yahoo.com", "query2.finance.yahoo.com"]
ATTEMPTS = 6
PACE = 4.0  # seconds between tickers

tickers = sys.argv[1].split() if len(sys.argv) > 1 else "BBCA BBRI BMRI BBNI TLKM ASII".split()
rng = sys.argv[2] if len(sys.argv) > 2 else "10y"
os.makedirs("data", exist_ok=True)

jar = http.cookiejar.CookieJar()
opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))


def warm_up():
    """Pick up a Yahoo session cookie; failures are fine, the chart endpoint often works without it."""
    for u in ("https://fc.yahoo.com/", "https://finance.yahoo.com/quote/BBCA.JK"):
        try:
            opener.open(urllib.request.Request(u, headers=HEADERS), timeout=20).read(1)
        except Exception:
            pass


def fetch(t):
    last = None
    for attempt in range(ATTEMPTS):
        host = HOSTS[attempt % 2]
        url = f"https://{host}/v8/finance/chart/{t}.JK?range={rng}&interval=1d&events=div%2Csplit"
        try:
            res = json.load(opener.open(urllib.request.Request(url, headers=HEADERS), timeout=30))["chart"]["result"][0]
            q = res["indicators"]["quote"][0]
            rows = []
            for i, ts in enumerate(res["timestamp"]):
                o, h, l, c, v = (q[k][i] for k in ("open", "high", "low", "close", "volume"))
                if None in (o, h, l, c):
                    continue
                rows.append(f"{ts},{o},{h},{l},{c},{v or 0}")
            return rows
        except urllib.error.HTTPError as e:
            last = e
            wait = None
            try:
                wait = float(e.headers.get("Retry-After", ""))
            except Exception:
                pass
            if e.code == 429 and attempt == 2:
                warm_up()  # new cookie after a few refusals
            if wait is None:
                wait = min(120, 8 * (2 ** attempt))
        except Exception as e:  # timeouts, bad JSON, missing fields
            last, wait = e, 5 * (attempt + 1)
        wait += random.uniform(0, 3)
        print(f"{t}: attempt {attempt + 1}/{ATTEMPTS} failed: {last}; retrying in {wait:.0f}s", file=sys.stderr)
        time.sleep(wait)
    print(f"{t}: giving up ({last})", file=sys.stderr)
    return None


warm_up()
have, failed = [], []
for n, t in enumerate(tickers):
    path = f"data/{t}.csv"
    if os.path.exists(path) and os.path.getsize(path) > 500:
        print(f"{t}: using existing {path}")
        have.append(t)
        continue
    if n:
        time.sleep(PACE + random.uniform(0, 2))
    rows = fetch(t)
    if rows:
        with open(path, "w") as f:
            f.write("time,open,high,low,close,volume\n" + "\n".join(rows) + "\n")
        print(f"{t}: {len(rows)} bars")
        have.append(t)
    else:
        failed.append(t)
        if len(failed) >= 3 and not have:  # blocked outright: stop burning minutes
            print("Yahoo is refusing every request from this IP; stopping early.", file=sys.stderr)
            break

print(f"\nAvailable: {len(have)}/{len(tickers)} ({' '.join(have)})")
if failed:
    print(f"Missing:   {' '.join(failed)}", file=sys.stderr)
sys.exit(0 if have else 1)
