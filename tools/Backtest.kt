name: Backtest & tune

on:
  workflow_dispatch:
    inputs:
      tickers:
        description: "IDX codes, space separated"
        default: "BBCA BBRI BMRI BBNI TLKM ASII UNVR ICBP ANTM ADRO AMRT INDF KLBF PGAS PTBA SMGR MDKA ITMG CPIN INCO"
      horizon:
        description: "Forward-return horizon in bars"
        default: "20"

jobs:
  backtest:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: "17" }
      - uses: actions/setup-python@v5
        with: { python-version: "3.12" }

      # Reuse data from earlier runs (Yahoo often rate-limits runner IPs, so never re-download what we have)
      - uses: actions/cache@v4
        with:
          path: data
          key: idx-data-${{ github.run_id }}
          restore-keys: idx-data-

      # CSVs committed in the repo under data/ are used as-is; only missing tickers are downloaded.
      - name: Download real IDX history (Yahoo Finance)
        run: python3 tools/fetch_yahoo.py "${{ inputs.tickers }}" 10y

      - name: Require enough data
        run: |
          n=$(ls data/*.csv 2>/dev/null | wc -l); echo "$n ticker files available"
          if [ "$n" -lt 5 ]; then echo "::error::Only $n tickers available. Yahoo is blocking this runner: run tools/fetch_yahoo.py on your own PC/phone and commit data/*.csv, then re-run."; exit 1; fi

      - name: Install Kotlin compiler
        run: |
          curl -sL -o kotlinc.zip https://github.com/JetBrains/kotlin/releases/download/v2.0.20/kotlin-compiler-2.0.20.zip
          unzip -q kotlinc.zip

      - name: Run backtest
        run: |
          ./kotlinc/bin/kotlinc app/src/main/kotlin/com/idxtascope/analysis/*.kt tools/Backtest.kt -include-runtime -d bt.jar
          java -cp bt.jar BacktestKt data ${{ inputs.horizon }} 5 | tee backtest.md
          cat backtest.md >> "$GITHUB_STEP_SUMMARY"

      - uses: actions/upload-artifact@v4
        with:
          name: backtest-report
          path: |
            backtest.md
            data/*.csv
