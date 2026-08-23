# Mercatus — Roadmap

Incremental phases. Each phase ships buildable, tested code.

- **Phase 0 — Repository analysis & toolchain** ✅
  Empty repo → pinned MC 1.21.11 / NeoForge 21.11.45 / ModDevGradle 2.0.144 /
  Gradle 8.14.3 / Java 21 target.

- **Phase 1 — Currency core** ← *current*
  Money (long minor units), accounts, ledger journal, EconomyService
  (deposit/withdraw/transfer), JSON persistence in world save,
  `/money` `/balance` `/pay`, admin `/economy give|take|set|stats|reload`,
  config (currency name/symbol, starting balance), full unit test suite.

- **Phase 2 — Goods + markets + deterministic pricing**
  Good registry (config + defaults for common items), market state per good,
  exponential price model with floors/ceilings/smoothing (ECONOMY_MODEL.md),
  `/market list|info|buy|sell`, market tick job.

- **Phase 3 — Supply/demand dynamics + price history**
  Mean reversion tuning, per-good history ring buffers, price movement stats,
  rate limits/cooldowns, anti-manipulation tests.

- **Phase 4 — Player shops**
  Server-authoritative shop blocks/entities: stock containers, owner-set
  prices, escrowed transactions, shop fees; minimal GUI/networking (server
  recomputes everything).

- **Phase 5 — Sinks/sources + taxation**
  Configurable taxes, transaction fees, licenses; sink/source statistics;
  wealth distribution snapshots.

- **Phase 6 — Orders/auctions/contracts**
  Escrowed buy/sell orders on the transaction architecture from Phases 1–2.

- **Phase 7 — Economic statistics + admin tooling**
  Money supply, creation/destruction rates, trade volume leaders, fastest
  movers; `/economy stats` expansion; data export.

- **Phase 8 — Regional markets**
  Region-keyed market instances, transport/arbitrage gameplay.

- **Phase 9 — Simulation harness**
  Headless actor simulation (miners/farmers/builders/merchants) running
  scenarios A–D to tune elasticity/reversion constants.

- **Phase 10 — Polish, optimization, exploit hardening pass**

## Smallest useful first milestone (now)
A server can install the mod and get persistent wallets with secure
payments and admin controls — the foundation every later phase builds on.
