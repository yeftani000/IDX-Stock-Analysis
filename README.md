# IDX TA Scope

Android app (phone + tablet) for technical analysis of Indonesian (IDX) stocks, with a chart overview,
rule-based Buy / Hold / Sell suggestions grounded in Edwards & Magee, and optional Stockbit login.

Inspired by [basnugroho/indonesia-stocks-scraper](https://github.com/basnugroho/indonesia-stocks-scraper):
this app re-implements its Yahoo Finance `.JK` price fetching natively and links to Stockbit like its
`Stockbit_Downloader`. The scraper's Selenium-based IDX/RTI fundamentals downloaders can't run on Android
and are not ported.

## Features
- **Market overview**: watchlist (12 LQ45-style defaults, add/remove any IDX code) with sparklines, daily change,
  signal chips, and a buy/hold/sell pulse bar.
- **Chart**: candlesticks + volume, 3M/6M/1Y, drag to inspect a bar; overlays for trendlines, pattern lines,
  support/resistance and MA50/MA200.
- **Edwards & Magee engine** (`analysis/Analyzer.kt`): Dow trend (swing highs/lows), support/resistance,
  trendlines with the 3% closing-penetration rule, Head & Shoulders (top/bottom), Double Top/Bottom,
  Ascending / Descending / Symmetrical Triangles, Rectangles, breakaway / runaway / common gaps,
  volume confirmation, measured-move targets. Thresholds are approximations; tune them at the top of the file.
- **Adaptive UI**: phones get bottom nav + list→detail; tablets / landscape / foldables get a navigation rail
  and a two-pane list + detail (Material 3 window size classes).
- **Stockbit login**: Stockbit's own login page in a WebView (persistent session). The app never sees your password.
  Stockbit has no public API, so the session is used for browsing Stockbit alongside the analysis.

- **Fundamentals tilt**: P/E, ROE, earnings growth, debt/equity etc. from Yahoo's quoteSummary shift the technical
  score by at most ±2 (`analysis/Fundamentals.kt`). Best-effort: if the data is missing the signal is purely technical.
- **In-app updates**: *About → Check for updates* reads the repo's latest GitHub Release, downloads the APK and opens
  the system installer. It also checks silently at launch. Needs tagged releases (below).
- **Liquid-glass UI**: gradient/blurred backdrop with translucent, rim-lit glass cards (`ui/Glass.kt`).

## Build in GitHub
1. Create a repo and push this folder to `main`:
   ```bash
   git init && git add . && git commit -m "Initial commit"
   git branch -M main
   git remote add origin https://github.com/<you>/idx-ta-scope.git
   git push -u origin main
   ```
2. **Actions → Android CI** runs unit tests and builds the APK. Download it from the run's *Artifacts*
   (`idx-ta-scope-debug-apk`).
3. To publish a release (this is what in-app updates consume): `git tag v1.0.1 && git push --tags`.
   CI sets versionName from the tag, versionCode from the run number, and bakes in `owner/repo`, then attaches
   the APK to a GitHub Release. Releases must not be drafts/pre-releases to count as "latest".

### Updates and signing
Android only updates in place if the new APK has the **same signing key** and a **higher versionCode**. CI runners
generate a fresh debug key on every run, so this repo commits `app/debug.keystore` (password `android`) and uses it for
all CI builds. That makes updates work, but it also means anyone with repo access can sign an APK as this app.
For anything beyond personal use, swap in a private keystore kept in GitHub secrets.

## Tuning the thresholds on real data
**Actions → Backtest & tune → Run workflow.** It downloads 10 years of daily IDX data, replays the analyzer
walk-forward (only data available at each date), and reports forward returns by signal, directional hit rates per
pattern, and a parameter sweep (pivot window, minimum swing, breakout margin) with a train/test split in the run
summary. Defaults live in `Params` in `analysis/Analyzer.kt`. Only adopt a setting if the *test* columns agree with *train*;
otherwise you are fitting noise.

Local build: open in Android Studio (Koala+), or `gradle :app:assembleDebug` (JDK 17, Gradle 8.9).
Optionally run `gradle wrapper` once and commit the wrapper.

## Caveats
- Prices come from Yahoo Finance's unofficial chart endpoint (same source as the original repo's Yahoo module). It may
  be delayed, rate-limited, or change without notice.
- Signals are mechanical readings of past prices, for education only, not investment advice.
- Debug-signed APK only; add your own signing config for Play Store distribution.
