# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 7 (statistics deepening + admin tooling)

Full analytics stack: live stats, persisted snapshot history with derived
rates, wealth distribution, CSV export for external analysis, per-player
audit trail.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money (payment tax applies above threshold) |
| `/market …` | Server market: list / info / top / buy / sell |
| `/shop …` | Player shops: create / buy / sell / info / price / remove / list |
| `/order …` | Order book: place / list / mine / fill / cancel |
| `/economy stats` | Supply, created/destroyed, hourly txns + market volume, supply trend, movers (op 2) |
| `/economy history <count>` | Recent snapshot table (supply, flows, activity) (op 2) |
| `/economy wealth` | Mean/median/top-5/quintile shares (op 2) |
| `/economy tax` | Tax configuration + totals (op 2) |
| `/economy export` | CSV export: accounts, ledger tail, snapshot history → `<world>/data/mercatus/export/` (op 2) |
| `/economy audit <player>` | Recent ledger entries touching a player — exploit investigation (op 2) |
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
- Wallets + journal + markets: `<world>/data/mercatus/`
  (`accounts.json`, `ledger.jsonl`, `markets.json`)
- Config: `config/mercatus-server.toml` — currency name/symbol, starting
  balance, caps, autosave, elasticity, floor/ceiling multipliers, smoothing,
  reversion half-life, fee %, max units/trade, initial pools, custom goods.

### Design docs
- ARCHITECTURE.md — layers, money model, security posture
- ECONOMY_MODEL.md — deterministic pricing mathematics
- DEVELOPMENT_LOG.md — what changed and why, per session

### Building / testing
```text
gradlew build      # compile + jar
gradlew test       # core economy test suite (no Minecraft launch needed)
```

Requires JDK 21+ (toolchain auto-provisioned).
