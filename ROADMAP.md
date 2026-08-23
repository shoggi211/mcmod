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

- **Phase 2 — Goods + markets + deterministic pricing** ✅
  Good registry (34 default goods + config overrides), per-good market state
  with real item pools (hard scarcity) and pressure-driven pricing,
  exponential price model with floors/ceilings/per-unit EMA smoothing,
  market tick job, `/market list|info|buy|sell`, admin `setbaseprice` /
  `marketpool`.

- **Phase 3 — Supply/demand dynamics + price history** ✅
  Tick-sampled price-history ring buffers (tick-sequence keyed, deterministic),
  trend arrows with % hovers, `/market top` movers board, per-player trade
  cooldowns (RATE_LIMITED), created/destroyed-by-type aggregates, rich chat UI
  (inline sprites, item-tooltips-on-hover, click navigation — RESEARCH_UX.md).

- **Phase 4 — Player shops** ✅
  Shops anchored to real containers (chest/barrel) via pure-core `StockView`
  abstraction; owner-set prices, BUY/SELL modes, physical stock, journalled
  owner↔trader transfers with fee sinks, item-first ordering with rollback
  correctness, ownership permissions, `/shop` command family, `shops.json`
  persistence.

- **Phase 5 — Sinks/sources + taxation** ✅
  Payment tax (bps + free threshold, recipient-borne, journalled TAX),
  periodic wealth tax on excess above threshold (min-levy skip), shop
  license fees (LICENSE type), wealth snapshots (mean/median/quintile
  shares/top-N), rolling hourly transaction counter, supply-trend history;
  `/economy wealth` + `/economy tax` + expanded stats.

- **Phase 6 — Orders/escrow** ✅
  Escrowed limit-order book: SELL orders escrow items, BUY orders lock
  currency (ORDER_ESCROW sink → ORDER_PAYOUT/ORDER_REFUND sources), partial
  fills, self-trade prevention, cancellation with full restitution,
  `/order place|list|mine|fill|cancel`, `orders.json` persistence.
  *Auctions and contracts deferred to a later phase by design.*

- **Phase 7 — Statistics + admin tooling** ✅
  Persisted snapshot history (bounded ring, survives restarts) with derived
  creation/destruction rates, rolling hourly market-volume counter,
  `/economy history`, `/economy export` (RFC-4180 CSV: accounts / ledger tail /
  snapshots), `/economy audit <player>` for exploit investigation.

- **Phase 8 — Regional markets** ✅
  Region-keyed market instances (`region|good` composite state keys, legacy-key
  migration), geometric zone resolution (nearest containing circle per
  dimension, global fallback), independent pools/pressure/history/trends per
  region, `/economy region create|remove|list` (persisted to regions.json),
  region-aware `/market` with region label in listings.

- **Phase 9 — Simulation harness** ✅
  `gradlew sim` + `SimulationScenarioTest`: deterministic actor world
  (miners/farmers/quarries/builders/merchants) running scenarios A–D.
  Findings fed back into ECONOMY_MODEL.md §7 (quantity-vs-price response,
  empty-pool rationing, producer discipline).

- **Phase 10 — Polish, optimization, hardening** ✅
  Batched account persistence (write-through now opt-in), ledger size
  rotation with archival, mixed-service concurrency conservation hammer,
  generated mod logo, storefront/version conventions, final docs sweep.
  *Roadmap complete — future work tracked in DEVELOPMENT_LOG next-steps.*

## Final milestone
A server drops the jar in `mods/`, restarts, and gets the full economy.
Publishing steps: PUBLISHING.md.
