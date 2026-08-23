# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 3 (dynamics, price history, rich market UI)

Wallets, payments, a living market with real scarcity and feedback loops,
trend indicators, movers board, rate limiting — and a chat UI with inline
item sprites, real item tooltips on hover, and click-to-navigate commands.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money to another player |
| `/market` or `/market list [page]` | Browse goods: sprites, B/S prices, pools, trends; clickable pagination |
| `/market info <good>` | Full detail: base/buy/sell prices, pool, pressure, lifetime volume, trend |
| `/market top` | Top risers, fallers, and most traded goods |
| `/market sell <good> <qty>` | Sell plain items to the market (fills pool, lowers price) |
| `/market buy <good> <qty>` | Buy from the market pool (drains pool, raises price) |
| `/economy give\|take <player> <amount>` | Create/destroy currency (op 2) |
| `/economy set <player> <amount>` | Set a wallet to an exact balance (op 2) |
| `/economy stats` | Supply, created/destroyed by type, most traded, movers (op 2) |
| `/economy setbaseprice <good> <price>` | Live base-price override (op 2) |
| `/economy marketpool <good> <count>` | Set market pool liquidity (op 2) |
| `/economy reload` | Reload config values (op 2) |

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
