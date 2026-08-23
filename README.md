# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: 0.2.0 — feature-complete (Phases 0–10)

Currency, a living supply/demand market with regional arbitrage, player
shops, an escrowed order book, taxation, wealth analytics, CSV export, and a
simulation harness for balance tuning. **Fully server-side: players never
install anything.**

### Highlights
- **Market** — per-good pools (real scarcity), exponential pricing with
  floors/ceilings/smoothing and mean-reversion feedback loops; price history,
  trend arrows, movers board; region-aware (`/economy region …`).
- **Shops** — container-anchored player businesses: owner prices, physical
  stock, fees, rollback-safe trades.
- **Orders** — escrowed BUY/SELL limit orders with partial fills.
- **Taxes & sinks** — payment tax, periodic wealth tax on excess, shop
  licenses, trade fees; every destroyed cent is a journalled sink type.
- **Analytics** — supply/flows/activity stats, persisted snapshot history,
  wealth distribution, CSV export, per-player audit trail.
- **Safety** — long minor-unit math, single-writer services, idempotency,
  cooldowns, append-only ledger with rotation, batched-or-write-through
  persistence.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money (payment tax applies above threshold) |
| `/market list [page]` / `info <good>` / `top` / `buy <g> <q>` / `sell <g> <q>` | Region-aware market |
| `/shop create <buy\|sell> <price>` / `buy` / `sell` / `info` / `price` / `remove` / `list` | Player shops |
| `/order place <buy\|sell> <price> <qty>` / `list` / `mine` / `fill <id> [qty]` / `cancel <id>` | Order book |
| `/economy stats|history <n>|wealth|tax` | Analytics (op 2) |
| `/economy export` / `audit <player>` | CSV export / ledger audit (op 2) |
| `/economy region create|remove|list` | Market regions (op 2) |
| `/economy give|take|set`, `setbaseprice`, `marketpool`, `reload` | Admin tools (op 2) |

### How pricing works (short version)
Each good tracks *pressure* (units sold − bought). Price factor is
`clamp(e^(−k·pressure))` between configurable floor/ceiling multipliers,
smoothed by an EMA applied per traded unit and per market tick; pressure
decays toward equilibrium over a configurable half-life (demand
regeneration). Selling floods → price sags; buying drains → price climbs;
stopping activity → prices recover. See ECONOMY_MODEL.md.

### UI notes
- Vanilla items render their actual texture sprite inline in chat
  (MC 1.21.9+ object components); hovering shows the genuine tooltip.
- Prices are click-to-prefill, ids shift-click-insertable, pagination
  clickable. Hover the `B/S` legend for the glossary.

### Data & config
- State: `<world>/data/mercatus/` — `accounts.json`, `ledger.jsonl`
  (auto-rotates at `persistence.maxLedgerMegabytes`), `markets.json`,
  `shops.json`, `orders.json`, `regions.json`, `stats_history.json`.
- Config: `config/mercatus-server.toml` — currency name/symbol, starting
  balance, caps, autosave + write-through toggle, elasticity, floor/ceiling,
  smoothing, reversion half-life, fee %, unit caps, initial pools, custom
  goods, taxes, shop fees/licenses, order limits, stats cadence.

### Design docs
- ARCHITECTURE.md — layers, money model, security posture
- ECONOMY_MODEL.md — pricing mathematics (+ simulation findings)
- RESEARCH_UX.md — chat UI capabilities & decisions
- PUBLISHING.md — releasing to Modrinth & CurseForge
- DEVELOPMENT_LOG.md — what changed and why, per session

### Simulation harness

```text
gradlew sim
```

Runs scenarios A–D (mining boom, construction boom, inflation injection,
income crash) headlessly against the real core engine with deterministic
actor populations. Writes CSV time series + `summary.txt` to `sim-out/`.
Scenario outcome invariants are also enforced as unit tests
(`SimulationScenarioTest`), so tuning changes that break a feedback loop
fail CI.

### Building / testing
```text
gradlew build      # compile + jar
gradlew test       # core economy test suite (no Minecraft launch needed)
gradlew sim        # headless economy simulations → sim-out/
```

Requires JDK 21+ (toolchain auto-provisioned).
