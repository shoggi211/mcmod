# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 2 (goods + markets + deterministic pricing)

Wallets, payments, and a living market: prices respond to real trades,
pools enforce real scarcity, fees drain currency.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money to another player |
| `/market list [page]` | Browse all goods with live buy/sell prices |
| `/market info <good>` | Base price, current prices, pool, pressure, volumes |
| `/market sell <good> <qty>` | Sell plain items to the market (fills pool, lowers price) |
| `/market buy <good> <qty>` | Buy from the market pool (drains pool, raises price) |
| `/economy give\|take <player> <amount>` | Create/destroy currency (op 2) |
| `/economy set <player> <amount>` | Set a wallet to an exact balance (op 2) |
| `/economy stats` | Money supply, accounts, ledger size (op 2) |
| `/economy setbaseprice <good> <price>` | Live base-price override (op 2) |
| `/economy marketpool <good> <count>` | Set market pool liquidity (op 2) |
| `/economy reload` | Reload config values (op 2) |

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
