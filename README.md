# AI Fund — an autonomous multi-agent paper-trading fund

A Spring Boot service that runs a small **paper** investment fund on **US stocks** with no human in
the loop. A team of LLM agents — macro & sentiment analyst, scout, technical analyst,
fundamental/news analyst, portfolio manager, risk manager and a CIO — finds stocks, decides what to buy and sell, sizes positions, and
reviews its own results every week. Hard risk limits are enforced in code, every fill is simulated
against live prices, and **every step is logged** (each agent's exact prompt and answer, each
reviewer's verdict, each fill) so a bad result can be traced back and fixed.

The fund starts with a configurable imaginary budget (default **1,000 USD**) and is measured against
**SPY buy-and-hold** with the same starting cash.

```
backend  (this repo, Java 21 / Spring Boot 4)   -> Azure App Service (free)
database (PostgreSQL)                           -> Neon (free)
ui       (ui/, Nuxt)                            -> Vercel (free)
heartbeat (.github/workflows/fund-tick.yml)     -> GitHub Actions cron (free)
market data: Alpaca (free Basic plan), Finnhub (free tier), TradingView scanner (free, JSON),
             FRED (macro series), ApeWisdom (Reddit mentions)
LLM: DeepSeek in prod; locally a Copilot proxy serving Claude models
```

---

## How the fund works

### The day of the fund (New York time, trading days only)

| When | What runs | LLM? |
|---|---|---|
| 08:45 until the open | **Pre-open check** — overnight news, earnings and pre-market prints of every holding → plan: sell / trim at the open, tighten the stop, or hold (no trading) | yes (1 call, only with holdings) |
| 09:45 | **Morning decision cycle** — scouting + full analysis + trading | yes |
| 12:30 | **Midday decision cycle** — re-analyse holdings and today's candidates | yes |
| 15:15 | **Pre-close decision cycle** | yes |
| every 10 min while open | **Risk check** — planned sales at the open, stop-loss, take-profit, trailing stop, limit-order fills | no |
| after 16:10 | **Daily close** — NAV vs benchmark, decision scoring, CIO daily memo | yes (1 call) |
| Friday after close (or weekend) | **Weekly review** — CIO post-mortem, writes lessons | yes (1 call) |
| big intraday move (≥6%) in a holding | **Event cycle** on the holdings (max 2/day) | yes |

A missed slot (the app was asleep) still runs within 90 minutes; older missed slots are skipped.
Each scheduled slot runs **at most once** (unique slot key in the database).

**Regular session only.** The fund never trades pre-market, after hours or overnight: those prices are
thin single-venue (IEX) prints that would make simulated fills look better than real ones. Every fill
needs a trade printed after today's 09:30 open, so a gap through a stop or past a target is booked at
the price the market really opened at (the journal notes the gap). A sale the pre-open check planned
fills at the first regular-session price, in whichever risk check or decision cycle runs first.

**Earnings.** No new buys within 3 days of a report. A *held* position that reports before the next
regular session (after today's close, or before/during tomorrow's session) is flagged to the portfolio
manager as `EARNINGS DECISION REQUIRED`: it must decide hold-through, trim or sell explicitly, and the
decision is journaled as `EARNINGS_DECISION` (`EARNINGS_UNADDRESSED` when it gave none). Report timing
(before the open / after the close) comes from Finnhub.

### One decision cycle

```
 MACRO & SENTIMENT ANALYST ── market + macro headlines (Finnhub, Alpaca), VIX / yields / credit spread /
        │                     oil (FRED), index + sector ETF trends, Reddit attention (ApeWisdom)
        │                     → regime RISK_ON / NEUTRAL / RISK_OFF + drivers, risks, sectors, guidance
        │                     (brief reused for 90 min; every other agent reads it)
        ▼
 TradingView screens + Alpaca most-actives/top-gainers      (morning only)
        │  code: tradable US listing, price ≥ $5, avg $-volume ≥ $20M,
        │        market cap ≥ $1B, rank by momentum  → top 20
        ▼
 SCOUT ─── picks up to 6 candidates with a thesis
        ▼
 TECHNICAL ANALYST  ┐  in parallel, for every holding and candidate
 FUNDAMENTAL+NEWS   ┘  company news + Reddit attention as a crowding risk
                       (fundamental report reused within the day if no newer news)
        ▼
 PORTFOLIO MANAGER ─── BUY / ADD / TRIM / SELL / HOLD, size in USD, stop, target,
        │              optional limit price (resting order that fills on a pullback)
        ▼
 HARD RISK RULES (code) ─── caps or blocks: position ≤20% of equity, sector ≤45%,
        │                    cash ≥5%, ≤8 positions, ≤3 new per cycle, stop 2–15% below,
        │                    earnings blackout 3 days, 5-day re-entry cooldown after a stop,
        │                    drawdown 10% → half size, 20% → no buys, -4% day → no buys,
        │                    commissions: min order 150 USD (buy+sell fee ≤ 2% of the position),
        │                    gain at target ≥ 3× the round-trip fee, small TRIMs become full SELLs
        ▼
 RISK MANAGER (LLM) ─── APPROVE / REDUCE / REJECT (can never increase a size)
        ▼
 CIO (LLM) ─── APPROVE / VETO + cycle memo
        ▼
 PAPER BROKER ─── sells first, then buys; fills at the live price with 5 bps slippage and a flat
                  1.5 USD commission per fill (Midas); fractional shares; limit buys rest until
                  the price reaches them. Cost basis includes the buy fee, realized P/L is net of both.
```

### Learning loop

Seven days after each decision, the daily close scores it: the stock's move and its **excess
return over SPY**. The weekly review gives the CIO every scored decision, every trade and the
equity curve; it writes short, evidence-based **lessons** and retires outdated ones. Active lessons
(max 8) are injected into every agent prompt.

### What gets logged (all in PostgreSQL)

| Table | Content |
|---|---|
| `fund_cycle` | every run: type, trigger, status, summary/error, LLM calls, tokens, cost |
| `agent_call` | every LLM call: agent, symbol, model, **full system + user prompt, raw answer**, tokens, latency |
| `analyst_report` | structured analyst verdicts (stance, score, conviction, full JSON) |
| `candidate` | the scout's picks and theses |
| `trade_decision` | each idea through PM → rules → risk → CIO → execution, plus its later outcome vs SPY |
| `trade` | simulated fills with slippage and realized P/L |
| `fund_position`, `fund_account` | holdings with stops/targets; cash, peak equity, benchmark anchor |
| `nav_snapshot` | end-of-day equity next to benchmark-equivalent equity |
| `fund_memo`, `lesson` | CIO memos (cycle / daily / weekly) and lessons |
| `fund_event` | non-LLM journal: rule blocks, stop exits, limit fills, pre-open plans, planned-sale fills, earnings decisions, stale quotes, data problems, failures |

The schema is managed by Flyway (`src/main/resources/db/migration`). `V1` **drops the old
decision-support tables** and creates the fund schema.

---

## Running it

### Profiles

| Profile | Database | Market data | LLM | Use |
|---|---|---|---|---|
| `mock` | H2 in memory | synthetic | mock | tests, offline UI work |
| `local` | Postgres in Docker | Alpaca + Finnhub + TradingView + FRED + ApeWisdom | Copilot proxy → Claude | real local runs |
| `prod` | Neon Postgres | Alpaca + Finnhub + TradingView + FRED + ApeWisdom | DeepSeek | Azure |

### Offline (no keys needed)

```bash
./mvnw test                                           # unit + end-to-end tests on the mock profile
./mvnw spring-boot:run -Dspring-boot.run.profiles=mock
```

### Local with real data

```bash
# 1) Postgres for local runs only (never the prod database)
docker run -d --name trading-fund-pg -p 5544:5432 -e POSTGRES_DB=fund -e POSTGRES_USER=fund \
  -e POSTGRES_PASSWORD=<password> -v trading-fund-pg:/var/lib/postgresql/data postgres:16-alpine

# 2) LLM: the Copilot proxy on :4655 (~/Projects/proxy) — serves claude-sonnet-5.5 / claude-haiku-5.5
# 3) src/main/resources/application-local.yml (git-ignored): DB password, Alpaca + Finnhub keys, API user
./mvnw spring-boot:run -Dspring-boot.run.profiles=local      # http://localhost:4650

# 4) UI
cd ui && npm install
NUXT_API_PROXY_TARGET=http://localhost:4650 npx nuxt dev --port 3210   # log in with the backend user
```

In `local` the internal scheduler is off and `require-market-open` is false, so you start cycles by
hand (UI → Settings, or `POST /api/v1/fund/run?type=DECISION`) and they fill at the last price even
after hours.

### Production (Azure App Service + Neon + Vercel)

Backend environment variables:

| Variable | Notes |
|---|---|
| `SPRING_PROFILES_ACTIVE=prod` | |
| `DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASS` | Neon; `?sslmode=require` is appended by default (`DB_URL_PARAMS`) |
| `APP_AUTH_USERNAME`, `APP_AUTH_PASSWORD` | HTTP Basic for the API |
| `APP_CORS_ALLOWED_ORIGINS` | the Vercel URL (not needed when the UI uses its server proxy) |
| `LLM_PROVIDER=deepseek`, `DEEPSEEK_API_KEY` | model `deepseek-flash` (latest V4.1 Flash). The cost column defaults to DeepSeek's off-peak price (0.15 / 0.6 USD per 1M input / output tokens); override with `DEEPSEEK_PRICE_INPUT` / `DEEPSEEK_PRICE_OUTPUT` |
| `ALPACA_API_KEY_ID`, `ALPACA_API_SECRET_KEY` | Alpaca **paper** account keys (Trading API, free Basic plan) |
| `FINNHUB_API_KEY` | Finnhub free tier |
| `FRED_API_KEY` | optional free key (fred.stlouisfed.org); without it the public CSV download is used |
| `FUND_COMMISSION_PER_ORDER` | default 1.5 (Midas); 0 for a commission-free broker |
| `FUND_STARTING_CASH` | default 1000 |

GitHub repository secrets for the heartbeat workflow: `FUND_API_URL`, `FUND_API_USERNAME`,
`FUND_API_PASSWORD`. The free App Service tier sleeps after ~20 idle minutes, so the in-app
scheduler alone is not reliable — the workflow ticks every 15 minutes around market hours, wakes the
app, and the app decides what is due.

UI (Vercel): `NUXT_API_PROXY_TARGET` (backend URL). The UI's `/api/v1/**` proxy forwards the logged-in
user's own Basic credentials and holds none itself, so a caller who has not logged in gets 401.

---

## API (`/api/v1/fund`, HTTP Basic)

| Method & path | Purpose |
|---|---|
| `GET /overview` | equity, cash, return vs benchmark, holdings, latest memo, recent cycles |
| `GET /nav` | end-of-day equity curve with the benchmark |
| `GET /cycles?includeRiskChecks=` · `GET /cycles/{id}` | runs; one run with its agent calls, reports, decisions, fills, memo, events |
| `GET /agent-calls/{id}` | full prompts and answer of one LLM call |
| `GET /decisions?symbol=` · `/trades` · `/candidates` · `/lessons` · `/memos?kind=` · `/events` | journals |
| `GET /config` | live limits, schedule, providers |
| `POST /tick?source=` | heartbeat: start whatever is due |
| `POST /run?type=DECISION\|RISK_CHECK\|DAILY_CLOSE\|WEEKLY_REVIEW&forceScout=` | run now |
| `POST /reset?confirm=RESET&startingCash=` | wipe the fund and start again |

`GET /api/v1/health` is public.

---

## Code map

```
src/main/java/com/trading/
├── llm/            LlmClient: OpenAI-compatible client (DeepSeek, Copilot proxy, OpenAI) + mock
├── market/         Alpaca (prices, news, calendar, movers), Finnhub (fundamentals + general news),
│   ├── tradingview/ scanner screens;  macro/ FRED + ApeWisdom + market news
│   ├── ta/         indicators: EMA, RSI, MACD, ATR, returns, 52w range, support/resistance, momentum
│   └── mock/       SyntheticMarket for the mock profile and tests
├── fund/
│   ├── agent/      the six agents, their prompts, AgentRunner (calls + logs every LLM call)
│   ├── engine/     DecisionCycleRunner, RiskRules, PaperBroker, RiskCheckRunner, DailyCloseRunner,
│   │               WeeklyReviewRunner, SchedulePlanner, FundOrchestrator (tick), FundLedger
│   ├── domain/     JPA entities;  repo/ Spring Data repositories;  web/ REST API
├── auth/, config/, web/   login endpoint, security/CORS, health + error handling
ui/                 Nuxt dashboard: overview, cycles (agent-by-agent trace), decisions, trades,
                    candidates, journal (memos, lessons, events), settings (run / reset)
```

## Known limits

- Alpaca's free plan gives real-time quotes from IEX only (~2.5% of volume); fills are simulated at
  that price plus slippage. Daily bars use full SIP data delayed 15 minutes.
- The TradingView scanner and the FRED CSV download are free but unofficial endpoints: if one fails the
  cycle continues without it and logs a `SCOUT_SOURCE` / macro warning. A FRED API key makes FRED official.
- No free economic calendar was found (Finnhub's is paid); the macro analyst infers events from headlines.
- Reddit and StockTwits block anonymous API access; ApeWisdom (aggregated Reddit mentions) is used instead.
- The US pattern-day-trader rule was removed on 2026-06-04, so the fund has no day-trading limit.
- The LLM cost column uses list prices and counts every input token as a cache miss, so it slightly overstates the real bill.
