# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 4 (player shops)

Wallets, payments, a living market, trend UI — and now **player businesses**:
shops anchored to real containers with owner-set prices, real stock, fee
sinks, and full rollback safety.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money to another player |
| `/market list [page]` / `/market info <good>` / `/market top` | Market browsing & movers |
| `/market sell <good> <qty>` / `/market buy <good> <qty>` | Trade with the server market |
| `/shop create <buy\|sell> <price>` | Look at a container + hold the trade item → found your business |
| `/shop buy <qty>` / `/shop sell <qty>` | Trade with the shop you're looking at |
| `/shop info [id]` / `/shop list` | Shop details; your shops (`list all` = op 2) |
| `/shop price <new>` / `/shop remove` | Manage your shop (look at it) |
| `/economy give\|take\|set`, `/economy stats`, `/economy setbaseprice`, `/economy marketpool`, `/economy reload` | Admin tools (op 2) |

### How shops work
- A shop binds one container (chest/barrel/…), one item, one direction:
  `SELL` sells its stock to players; `BUY` buys from players into storage.
- Stock is physical: BUY-shop purchases land in the container for the owner
  to collect; SELL-shops can run out.
- Money moves owner↔trader through journalled transfers; the market-style fee
  is destroyed as an explicit sink. Owner funds are checked before any item
  changes hands, and every leg rolls back if anything fails.

### Data & config
- State: `<world>/data/mercatus/` (`accounts.json`, `ledger.jsonl`,
  `markets.json`, `shops.json`)
- Config: `config/mercatus-server.toml` — plus new `shop.*` section (fee %,
  max units/trade, price cap, cooldown, max distance).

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
