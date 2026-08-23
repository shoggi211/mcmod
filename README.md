# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 5 (taxation, sinks/sources, wealth statistics)

Wallets, payments, a living market, player shops — now joined by a
configurable taxation framework and wealth analytics for balancing
inflation against currency destruction.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money (payment tax applies above the free threshold) |
| `/market list [page]` / `/market info <good>` / `/market top` | Market browsing & movers |
| `/market sell <good> <qty>` / `/market buy <good> <qty>` | Trade with the server market |
| `/shop create <buy\|sell> <price>` | Found a business on a container (license fee applies) |
| `/shop buy <qty>` / `/shop sell <qty>` / `/shop info` / `/shop price` / `/shop remove` / `/shop list` | Shop trading & management |
| `/economy stats` | Supply, created/destroyed by type, hourly txn count, supply trend, most traded, movers (op 2) |
| `/economy wealth` | Wealth snapshot: mean, median, top 5, quintile shares of supply (op 2) |
| `/economy tax` | Current taxation configuration + total collected (op 2) |
| `/economy give\|take\|set`, `/economy setbaseprice`, `/economy marketpool`, `/economy reload` | Admin tools (op 2) |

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
