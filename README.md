# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 8 (regional markets)

The full economy — market, shops, orders, taxation, analytics — plus
**regional markets**: declared geographic zones whose books and pools move
independently, creating transport-and-arbitrage gameplay.

### Regional economies
- Ops create zones: `/economy region create <key> [<x> <z>] <radius>`
  (standing where the center should be), `… remove <key>`, `… list`.
- Inside a zone, `/market` trades against that region's own pressure, pool,
  price history, and trends; outside all zones you use the **global** market.
- Dump iron at your mining outpost → iron gets cheap *there* while farms stay
  expensive → haul goods between regions for profit.
- Region definitions live in `<world>/data/mercatus/regions.json`; pre-region
  market data automatically belongs to the global book.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money (payment tax applies above threshold) |
| `/market …` | Server market (region-aware): list / info / top / buy / sell |
| `/shop …` | Player shops: create / buy / sell / info / price / remove / list |
| `/order …` | Global order book: place / list / mine / fill / cancel |
| `/economy stats` / `history` / `wealth` / `tax` | Analytics (op 2) |
| `/economy export` / `audit <player>` | CSV export / player ledger audit (op 2) |
| `/economy region …` | Create/remove/list market regions (op 2) |
| `/economy give\|take\|set`, `/economy setbaseprice`, `/economy marketpool`, `/economy reload` | Admin tools (op 2) |

### Statistics internals
- Snapshots sampled every `stats.sampleIntervalTicks` (default 600 = 30s),
  kept in a bounded ring of 720 (~6h at default cadence), persisted to
  `stats_history.json` on flush — trends survive restarts.
- Creation/destruction rates derive from snapshot deltas over any window.
- CSV exports are RFC-4180 escaped; ledger tail capped at 5k rows per export.

### Taxation & sinks (all journalled as explicit sink types)
- **Payment tax**: % of `/pay` transfers above a free threshold; recipient
  bears it; destroyed as `TAX`.
- **Wealth tax**: every interval, accounts above a threshold pay % of their
  *excess* (levies under $1 skipped). Disabled by default.
- **Shop license**: one-time fee to found a shop (`LICENSE`).
- **Market/shop fees**: per-trade percentage (`FEE`).
- Market purchases also destroy money outright (`MARKET_PURCHASE`).

### Data & config
- State: `<world>/data/mercatus/` (`accounts.json`, `ledger.jsonl`,
  `markets.json`, `shops.json`)
- Config: `config/mercatus-server.toml` — new `tax.*` section (payment bps +
  free threshold, wealth bps + threshold + interval) and `shop.licenseFee`.

### UI notes
- Item names render with their actual texture sprite inline in chat
  (vanilla items, MC 1.21.9+ object components).
- Hovering any item name shows the genuine Minecraft tooltip.
- Prices are click-to-prefill (`/market buy …`), ids are shift-click-insertable,
  pagination arrows are clickable. Hover the `B/S` legend for the glossary.
- Trend arrows (▲/▼/•) cover a configurable window (`market.trendWindowTicks`).

### How pricing works (short version)
Each good tracks *pressure* (units sold − bought). Price factor is
`clamp(e^(−k·pressure))` between configurable floor/ceiling multipliers,
smoothed by an EMA applied per traded unit and per market tick; pressure
decays toward equilibrium over a configurable half-life (demand
regeneration). Selling floods → price sags; buying drains → price climbs;
stopping activity → prices recover. See ECONOMY_MODEL.md.

### Data & config
- Wallets + journal + markets + shops + orders + regions: `<world>/data/mercatus/`
- Config: `config/mercatus-server.toml` — currency name/symbol, starting
  balance, caps, autosave, elasticity, floor/ceiling multipliers, smoothing,
  reversion half-life, fee %, max units/trade, initial pools, custom goods,
  taxes, shop fees/licenses, order limits.

### Design docs
- ARCHITECTURE.md — layers, money model, security posture
- ECONOMY_MODEL.md — deterministic pricing mathematics
- RESEARCH_UX.md — chat UI capabilities & decisions
- DEVELOPMENT_LOG.md — what changed and why, per session

### Simulation harness

```text
gradlew sim
```

Runs scenarios A–D (mining boom, construction boom, inflation injection,
income crash) headlessly against the real core engine with deterministic
actor populations (miners, farmers, quarries, builders, merchants). Writes
per-scenario CSV time series + `summary.txt` to `sim-out/`. The scenario
outcome invariants are also enforced as unit tests (`SimulationScenarioTest`),
so tuning changes that break a feedback loop fail CI.

### Building / testing
```text
gradlew build      # compile + jar
gradlew test       # core economy test suite (no Minecraft launch needed)
gradlew sim        # headless economy simulations → sim-out/
```
