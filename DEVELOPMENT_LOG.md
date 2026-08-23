# Development Log

## 2026-08-23 — Phase 10 complete: roadmap finished (v0.2.0)

### What changed
- **Performance**: account persistence is now batched by default
  (`persistence.writeThroughAccounts=false`) — transactions no longer
  rewrite accounts.json per op; saves happen at autosave/stop/flush.
  Write-through remains available for max crash safety. Ledger appends stay
  per-operation.
- **Hardening**: `ledger.jsonl` auto-rotates to timestamped archives at
  `persistence.maxLedgerMegabytes` (64MB default); in-memory journal and id
  continuity survive rotation.
- **Exploit testing**: new mixed-service concurrency hammer — market, shop,
  and order-book operations run concurrently through the shared
  EconomyService monitor; global conservation verified across 450 mixed ops.
  Batched-save semantics proven by save-counting repository.
- **Polish**: generated mod logo (`pack.png`, wired via logoFile), jar
  naming `<version>+<mc_version>`, README restructured for release,
  version bumped to 0.2.0.

### Tests performed
122/122 passing (+4 hardening tests). Full `gradlew sim` run green.

### Known problems / notes
- sim-out/ now gitignored.
- Deferred backlog lives on: auctions/contracts, regional shops/order book,
  shop container-open protection, localization, GUI screens, SQLite swap.

### Roadmap status
All phases 0–10 shipped. Future work tracked here as next-steps only.

---

## 2026-08-23 — Phase 9 complete: simulation harness

### What changed
- `com.mercatus.sim` (test sources; never ships in the jar):
  `SimWorld` (deterministic seeded economy + actors: miners, farmers,
  quarries, builders, merchants with EMA scalping), `Scenarios` A–D drivers
  with before/after metrics + conservation checkpoints,
  `SimMain` CLI writing CSV series + summary to `sim-out/`.
- Gradle task `gradlew sim`.
- `SimulationScenarioTest`: scenario outcomes locked as CI invariants.

### Findings (the point of Phase 9)
1. **Quantity vs price response**: with elastic producers anchored at base,
   demand booms resolve in *quantity* (volume expands) while price returns to
   the producers' anchor — transient spikes only during pool drain.
   Documented in ECONOMY_MODEL.md §7.
2. **Empty-pool rationing**: once a pool hits zero, excess demand fails by
   availability, collapsing measured volume despite booming demand. Future
   lever: queue unfilled demand into pressure (Phase 10 candidate).
3. **Producer discipline matters**: without reserve-price withholding,
   chronic oversupply walks prices to the floor even when the flow gap is
   tiny (λ-reversion fights it but equilibrium sits below base). Withholding
   restores base-price anchoring.
4. Helicopter grants compress gini (0.27→0.14 in scenario C) while project
   income under a boom compresses it further (0.098) — measurable inequality
   levers for admins.
5. Conservation held across all four scenarios including mid-run shocks.

### Bugs/fixes during development
- Scenario fixtures initially lacked stone producers and used dumping
  producers without discipline → misleading results; fixed fixtures and
  documented semantics rather than changing engine math.

### Tests performed
118/118 passing (6 new scenario-invariant tests). `gradlew sim` produces
interpretable summaries for all scenarios (~20s total).

### Known problems / notes
- Sim uses fixed wall-clock (deterministic); hour-windows therefore rely on
  explicit clock injection per service — handled via mutable clocks.
- Actors are deliberately simple; richer strategies can be added per role.

### Next steps
- Phase 10: localization/lang files, GUI screens (wallet/market), performance
  pass, final exploit review, publishing assets (icon/screenshots).

---

## 2026-08-23 — Phase 8 complete: regional markets

### What changed
- Core (`com.mercatus.core.region`): `RegionDef` (circular zone, per-dimension,
  'global' reserved) with pure `resolve()` — nearest containing region by
  center distance, else global; `RegionRepository`.
- `MarketService` regionalized via `region|goodId` composite state keys.
  Back-compat overloads keep the old signatures operating on the global book;
  tick() iterates every region's states unchanged. New: `quote/sell/buy/
  trendPct/stateOf/adminSetPool(region, …)` and regional `topTraded`.
- Migration: `JsonMarketStateRepository.load` maps legacy bare-itemId keys to
  `global|itemId`; composite keys round-trip untouched (tested).
- Runtime: region registry loaded from `regions.json`, mutations persisted
  immediately; `RegionDef.resolve` used by `/market` via player position
  (raycast-free, position-based).
- Commands: `/economy region create [at-player]|remove|list`; `/market list`
  header and info now show the active region.

### Design notes
- Pools are per-region, so arbitrage requires physically moving goods —
  exactly the transport gameplay requested in spec §13. Shops/order book stay
  global for MVP; regional shops are a natural follow-up using the same keys.
- Region data lives in the world save (not TOML): regions are world-specific.

### Tests performed
112/112 passing. New RegionMarketTest (6): nearest-containing resolution +
dimension/global fallbacks, independent pressure/pool divergence between
regions, independent trend sampling, regional vs global topTraded aggregation,
legacy-key migration + composite round-trip persistence.

### Known problems / notes
- Overlapping zones resolve by center proximity; document spacing guidance.
- Dormant region data remains in markets.json after /region remove (harmless).

### Next steps
- Phase 9: headless simulation harness (miners/farmers/builders/merchants)
  running scenarios A–D to tune elasticity/reversion constants.

---

## 2026-08-23 — Phase 7 complete: statistics deepening + admin tooling

### What changed
- Core stats (`com.mercatus.core.stats`): `StatsSnapshot` + `StatsService`
  bounded ring (720 samples ≈ 6h at default 30s cadence) with derived-rate
  queries (`rateOver(minutes)` → per-minute created/destroyed); restore trims
  from the oldest side so restarts keep the newest history.
- Persistence: `stats_history.json` (atomic) written on periodic flush
  (~every 60 samples) and server stop; the sampling path never touches disk.
- Market activity: rolling hourly traded-units counter in `MarketService`
  (same minute-bucket pattern as EconomyService), surfaced in snapshots and
  `/economy stats`.
- Export: pure `CsvExport` builders (RFC-4180 escaping, major-unit balances)
  for accounts / ledger tail / snapshot history; `/economy export` writes
  timestamped CSVs under `<world>/data/mercatus/export/`.
- Audit: `/economy audit <player>` prints latest ledger entries touching a
  player (newest first), backed by new `LedgerRepository.tail(n)` default +
  efficient override; `EconomyService.recentLedger(For)` bound to 50k/20k rows.
- Commands: expanded `/economy stats` (+hourly volume, supply trend),
  new `/economy history <count>`, `/economy export`, `/economy audit`.
- Config: `stats.sampleIntervalTicks` (default 600).

### Bugs caught by tests this phase
1. Snapshot-restore kept the OLDEST samples when over capacity instead of the
   newest — fixed to trim from the head.

### Tests performed
107/107 passing. New StatsAndExportTest (7): ring capacity/drop-oldest,
restore trimming direction, rate math over a window, rate null-safety,
CSV escaping (commas/quotes/major-unit conversion), ledger CSV columns,
market hourly-volume roll-over via mutable clock.

### Known problems / notes
- `tail()` default scans the full stream; JSON impl keeps entries in memory
  so cost is a sort of in-memory data — fine at expected scales.
- Hourly counters reset semantics unchanged (window-based, not persisted).

### Next steps
- Phase 8: regional markets (region-keyed market instances, transport
  arbitrage gameplay).

---

## 2026-08-23 — Phase 6 complete: escrowed order book (+ publishing infra)

### Publishing research & infrastructure
- Researched the 2026 standard pipeline: GitHub tag → Actions build →
  `Kira-NT/mc-publish@v3` publishing to Modrinth + CurseForge + GitHub
  Releases simultaneously. Verified inputs (auto-detection from mods.toml,
  environment tokens, game-version filters) from upstream README.
- Added `PUBLISHING.md` (accounts, tokens with minimal scopes, CF moderation
  queue notes, manual route, description skeleton, versioning conventions)
  and `.github/workflows/release.yml` (needs MODRINTH_TOKEN,
  CURSEFORGE_TOKEN secrets + project ids after first project creation).
- Jar naming now `<mod_version>+<minecraft_version>` per ecosystem convention.

### What changed (Phase 6)
- Core (`com.mercatus.core.orders`): `Order` model, `OrderRepository`,
  `OrderBookService` — escrowed limit orders on a synchronized book:
  - SELL: items extracted into the order at placement; buyers transfer
    gross to owner (ORDER_TRADE) + fee; cancel returns items.
  - BUY: money locked at placement (ORDER_ESCROW sink); sellers deliver and
    draw ORDER_PAYOUT; cancel refunds remainder (ORDER_REFUND).
  - Partial fills clamp to remaining/stock/space; self-trade blocked;
    per-player cooldowns; fee convention matches shops (filler pays).
- New TxTypes: ORDER_ESCROW / ORDER_REFUND / ORDER_PAYOUT / ORDER_TRADE wired
  into creation/destruction/transfer sets.
- Persistence: `orders.json` atomic writes; sequential ids survive restarts.
- Commands: `/order place|list [item]|mine|fill <id> [qty]|cancel <id>|help`.
- Config: new `order.*` section; reload refreshes order settings too.

### Bugs caught by tests this phase
Two assertion-baseline errors in my own tests (forgotten starting grants in
expected balances) — service math verified correct both times via ledger
replay. No production defects this phase.

### Tests performed
100/100 passing. New OrderBookTest (10): item/money escrow at placement,
fills with fee math both directions, partial-fill clamping, fully-filled
rejection, self-trade blocks, owner-only cancellation with admin bypass,
cancel restitution for items AND escrow, 300-op mixed conservation sweep.

### Known problems / notes
- SELL-order item escrow is abstract (units leave inventory, held by the
  order record) — documented; no physical buffer container exists.
- Auctions/contracts intentionally deferred.
- Release workflow is inert until project IDs + tokens are configured.

### Next steps
- Phase 7: statistics deepening (per-period exports, richest-player
  history), admin tooling polish; then Phase 8 regional markets.

---

## 2026-08-23 — Phase 5 complete: taxation, sinks/sources, wealth statistics

### What changed
- **Payment tax**: `transfer()` levies configurable bps on PAYMENT legs above
  a free threshold; recipient bears it via an explicit journalled TAX debit
  leg grouped with the transfer. Threshold-exempt payments untouched.
- **Wealth tax**: `applyWealthTax(threshold, bps, minLevy)` runs on a config
  interval from the game-bus tick handler; levies % of EXCESS above threshold
  per account, skips sub-minimum levies to avoid journal spam; every levy is
  a normal TAX withdrawal (reentrant-safe under the service monitor).
- **Shop licenses**: one-time LICENSE sink at shop founding; insolvent
  founders rejected before the shop exists.
- **Wealth snapshot** (`/economy wealth`): mean, median (odd/even), top-N
  with names, quintile shares of total supply (round-to-nearest).
- **Activity metrics**: rolling 60-minute transaction counter (read-only
  aging separated from write-path increment), supply-trend ring buffer
  sampled per market tick (`/economy stats` shows inflation over window).
- Config `tax.*` section + `shop.licenseFee`; `/economy reload` now refreshes
  shop settings too.

### Bugs caught by tests this phase
1. **Double-charged recipients**: first tax implementation credited net AND
   debited tax again. Fixed: credit gross in full, then one TAX debit leg.
2. Atomicity guard lost while refactoring (cap projection check) — restored
   before any mutation.
3. `transactionsLastHour()` mutated state on read (phantom transactions) —
   aging split from counting.
4. Quintile shares used floor division → sums as low as 97% on small
   populations — switched to round-to-nearest.

### Tests performed
90/90 passing. New TaxationAndWealthTest (10): payment-tax math/threshold/
floor-rounding + conservation, wealth-tax excess-only & minimum-levy skip &
disabled noop, license charging + insolvent-founder rejection, wealth
snapshot (mean/median/quintiles/top ordering), hourly counter roll-over via
mutable clock, supply-trend inflation sampling.

### Known problems / notes
- Wealth tax iterates all accounts each pass — O(n) on server thread;
  fine for thousands of wallets, batch later if ever needed.
- Aggregates/hourly counters reset on restart (ledger remains all-time truth).

### Next steps
- Phase 6: escrowed buy/sell orders and contracts on the existing
  idempotency + ledger architecture.

---

## 2026-08-23 — Phase 4 complete: player shops

### What changed
- Core (`com.mercatus.core.shop`, zero MC imports): `Shop` model (position +
  dimension anchor, BUY/SELL mode, item id string, unit price),
  `ShopRepository`, and `ShopService` — synchronized money orchestration over
  an abstract **`StockView`** interface (count/extract/insert/freeCapacity on
  opaque item-id strings), keeping the core pure and unit-testable.
- Trade semantics: SELL shops transfer buyer→owner (SHOP_PURCHASE) + fee sink;
  BUY shops pay sellers from the owner's balance (SHOP_REVENUE) after
  affordability check; fees destroyed as FEE. Partial fills clamp to held
  stock / container capacity / inventory space.
- Rollback correctness: item legs run first with compensating reinsertion if
  any money leg throws; BUY-shop storage capacity is pre-checked so purchases
  always fit.
- Ownership: remove/reprice are owner-only (admin bypass flag); shops persist
  atomically to `shops.json`; sequential ids survive restarts.
- MC layer: `ShopInteractor` bridges containers via
  `HopperBlockEntity.getContainerAt` (chests/doubles/barrels) and player
  inventories into StockViews; targeting = look-at raycast then nearest within
  configured radius; plain-items-only rule reused from market.
- Commands: `/shop create|buy|sell|info|list|price|remove|help` (+op `list all`).
- Config: new `shop.*` section (fee bp, max units/trade, price cap,
  cooldown ms, max distance blocks).
- New exception reasons: SHOP_NOT_FOUND / WRONG_MODE / NOT_OWNER /
  STORAGE_FULL / INSUFFICIENT_ITEMS / INSUFFICIENT_SPACE.

### Design notes
- Shops anchor to vanilla containers instead of a custom block for MVP:
  zero client assets, instant compat, chest IS the visible stock. A dedicated
  shop block/GUI can replace the anchor later without touching core.
- Container protection is out of scope this phase — pair with a protection
  mod or trust rules; noted in README/docs next revision.

### Tests performed
80/80 passing. New ShopServiceTest (12): sequential ids, price cap,
ownership enforcement, fee math both directions, partial fills from held
stock and low stock, SHOP_STORAGE_FULL rejection, owner-insolvent sell
rollback (items returned), buyer-insolvent buy rollback (stock restored),
300-op conservation sweep.

### Known problems / notes
- No direct-container-open protection yet (players can still open chests).
- Shop trade cooldown shares no state with market cooldown (intentional).

### Next steps
- Phase 5: sinks/sources + taxation framework, wealth statistics snapshots;
  revisit shop reputation/licenses hooks designed into ShopService.

---

## 2026-08-23 — Phase 3 complete: dynamics, history, rich market UI

### Research first (RESEARCH_UX.md)
Verified against the wiki + actual 1.21.11 jars before writing UI code:
- **Object components** (new in 1.21.9): `Component.object(AtlasSprite)`
  renders real item/block textures inline in chat; atlas `minecraft:blocks`,
  sprite `item/<tail>` or `block/<tail>` (BlockItem heuristic, vanilla
  namespace only).
- `HoverEvent.ShowItem/ShowText`, sealed `ClickEvent.RunCommand/
  SuggestCommand/CopyToClipboard`, and `Style.withInsertion` all confirmed.
- UX decisions documented in RESEARCH_UX.md (palette semantics, B/S labeling
  with glossary hover, click targets).

### What changed
- Core: `PriceHistory` ring buffer keyed by **tick sequence numbers** (not
  wall clock) → deterministic trends even under frozen clocks. Sampled once
  per market tick in `MarketService.tick()`.
- Core: per-player trade cooldown (`RATE_LIMITED` reason), config
  `market.tradeCooldownMillis` (0 disables); lazy map cleanup.
- Core: EconomyService incremental aggregates `createdByType()` /
  `destroyedByType()`; starting grants now recorded too.
- Config: `market.trendWindowTicks` (600), `market.tradeCooldownMillis`
  (1000).
- MC layer: `MarketChatUi` renders sprites + localized names + real item
  tooltip hovers + click-to-info / click-to-prefill / copy-id actions,
  clickable pagination, trend arrows with % hovers, glossary tooltip.
- Commands: `/market top` (risers/fallers/most traded), `/market list`
  and `/info` fully reworked, `/economy stats` expanded (flows by type,
  most traded, top riser/faller).

### Bugs caught by tests this phase
1. Starting-grant path bypassed flow aggregation (stats under-counted
   creation) — recordFlow added to the provisioning path.
2. Wall-clock-keyed history returned "no trend" under fixed clocks —
   redesigned to tick-sequence keys.

### Tests performed
67/67 passing: new PriceHistoryTest (ring wrap, window selection, signed
change, flat-vs-missing distinction), cooldown enforcement incl. per-player
isolation via mutable clock, trend data after tick sampling, topTraded
ranking, flow aggregates incl. transfer-exclusion and conservation cross-check.

### Known problems / notes
- History is in-memory only by design (diagnostic data).
- Sprites only for vanilla-namespace goods; others fall back to text+tooltip.
- `/market top` needs a few market ticks of uptime before trends appear.

### Next steps
- Phase 4: player shops (server-authoritative shop containers, owner prices,
  escrowed trades, shop fees) on top of the transaction architecture.

---

## 2026-08-23 — Phase 2 complete: goods + markets + deterministic pricing

### What changed
- Core market package (zero MC imports): `GoodRegistry` (extensible, config
  overridable), `MarketState` (pool + pressure + volumes), `PricingEngine`
  (pure static math), `MarketService` (synchronized trades/ticks/quotes),
  `DefaultGoods` (34-item starter catalog).
- Two-layer market model:
  - **Pool** = real units; selling fills it, buying drains it → hard scarcity.
  - **Pressure S** = sold − bought; drives price via exp(−k·S); decays with a
    configurable half-life (demand regeneration).
- Execution model: every traded unit advances S and takes an EMA step before
  its price is read → quotes equal settlement prices, large trades glide
  along the curve instead of jumping (built-in anti-manipulation).
- Money flows journalled: sells create gross−fee (MARKET_SALE) and destroy
  fee (FEE sink); buys destroy gross+fee (MARKET_PURCHASE + FEE). First
  explicit money sinks are live.
- Persistence: `markets.json` (atomic writes) wired into runtime lifecycle
  and autosave; state survives restarts (tested).
- MC layer: `MarketController` — server-side inventory counting/removal/giving;
  only *plain* items sellable (components patch must be empty: no enchants,
  renames, damage). `/market list|info|buy|sell` with tab completion,
  admin `/economy setbaseprice|marketpool`, market tick job on ServerTickEvent.
- Config additions: elasticity, floor/ceiling multipliers, smoothing alpha,
  reversion half-life, fee basis points, max units/trade, initial pool,
  custom goods list (`"minecraft:id=price"`).

### Bugs caught by the test suite during this phase
1. **Pricing sign inversion**: engine computed e^(+k·S) so flooding a good
   RAISED its price. Caught by monotonicity tests; fixed to e^(−k·S) and
   ECONOMY_MODEL.md corrected (it had contradicted itself).
2. **MARKET_PURCHASE missing from destruction types** — buys threw instead of
   destroying currency.
3. Double-counted pressure in trade settlement (stepPrice advanced per unit
   AND applyTrade re-added totals) — restructured into advancePressure +
   finalizeTrade.

### Tests performed
- 55/55 passing. New suites: PricingEngineTest (monotonicity, log-space
  symmetry, clamps at extremes incl. ±∞ guard, EMA convergence, half-life
  decay), MarketServiceTest (price response both directions, pool scarcity,
  fee sinks journalled, conservation across 300 mixed ops, tick recovery to
  base after ~10 half-lives, admin pool rules), GoodRegistryTest,
  market-state persistence roundtrip.

### Known problems / notes
- `/economy setbaseprice` is runtime-only until restart (TOML stays source of
  truth) — documented in command feedback.
- Gradle 9 deprecation warnings originate in ModDevGradle (upstream).

### Next steps
- Phase 3: price-history ring buffers + movement stats, per-player rate
  limits/cooldowns, reversion tuning harness, `/economy stats` expansion.

---

## 2026-08-22 — Phase 0 complete, Phase 1 started

### What changed
- Inspected repository: **completely empty** (no prior code).
- Researched live ecosystem data (Fabric meta API, NeoForge maven,
  Mojang piston-meta):
  - Latest MC is 26.2 (new date-based scheme) but requires Java 25 and has
    early-cycle loader builds → rejected for a correctness-critical economy.
  - Chosen: **MC 1.21.11 + NeoForge 21.11.45** (mature line), ModDevGradle
    2.0.144, Gradle wrapper 8.14.3. Local JDK 23 compiles with `--release 21`.
- Wrote ARCHITECTURE.md, ECONOMY_MODEL.md (deterministic exponential pricing
  with mean reversion — no AI anywhere), ROADMAP.md (phases 0–10).

### Key decisions
1. **Money = long minor units.** No floats, checked arithmetic, hard caps.
2. **Append-only ledger** as source of truth; balances are derived cache.
   Sources/sinks are explicit entry categories → auditable conservation.
3. **Single-writer mutation contract**: all mutations flow through the
   synchronized EconomyService on the server thread.
4. **JSON persistence** under `<world>/data/mercatus/` behind repository
   interfaces; atomic temp-file + move writes; swappable later.
5. **No networking in Phase 1** — commands only. Smallest trusted-client
   surface possible.
6. Pricing model for Phase 2/3: `price = B · clamp(exp(k·S))` with EMA
   smoothing and exponential stock reversion (see ECONOMY_MODEL.md).

---

## 2026-08-22 — Phase 1 complete: currency core shipped

### What changed
- Scaffolded Gradle project (ModDevGradle 2.0.144, Gradle wrapper 8.14.3,
  Foojay toolchain resolver auto-provisioning Temurin JDK 21).
- Implemented `com.mercatus.core` (zero Minecraft imports):
  `MoneyMath` (checked long arithmetic, parse/format, caps),
  `Account` (validated credit/debit, versioned),
  `EconomyService` (synchronized single-writer; deposit/withdraw/transfer;
  explicit creation/destruction type enforcement; idempotency keys),
  `LedgerEntry`/`LedgerRepository` append-only journal with grouped legs.
- Implemented persistence: in-memory repositories (tests) + JSON repositories
  (`accounts.json` atomic rewrite, `ledger.jsonl` append-only with torn-line
  recovery), stored under `<world>/data/mercatus/`.
- Wired NeoForge entrypoint, SERVER TOML config (currency name/symbol,
  starting balance, caps, autosave), commands `/money /balance /pay /
  economy give|take|set|stats|reload`, join-provisioning, autosave tick.
- Test suite: 27 tests across money math, service semantics, persistence.

### API drift found by compiling against real NeoForge 21.11.45
1. `FMLJavaModLoadingContext` no longer exists → constructor-inject
   `ModContainer`, call `container.registerConfig(...)`.
2. `GameProfileArgument.getGameProfiles` now returns
   `Collection<NameAndId>` (`net.minecraft.server.players.NameAndId`,
   record with `id()`/`name()`); authlib GameProfile accessors are record-style.
3. Permission model reworked: `CommandSourceStack.hasPermission(int)` is gone.
   Now `stack.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER)`
   via new `net.minecraft.server.permissions.*` (PermissionLevel enum).
4. `ServerTickEvent.Pre/Post` confirmed for the autosave hook.

All four were verified by javap against the actual dependency jars before fixing.

### Tests performed
- `gradlew build` green; jar `mercatus-0.1.0.jar`.
- 27/27 tests pass, including:
  conservation invariant over 2k deterministic ops,
  concurrent-transfer supply conservation (8 threads × 200 ops),
  idempotency key survival across restart,
  torn-tail JSONL crash recovery,
  overdraft/self-transfer/cap/negative rejection.

### Known problems
- None open. (Gradle 9 deprecation warnings from ModDevGradle — upstream.)

### Next steps
- Phase 2: goods registry + market state + deterministic pricing engine
  (per ECONOMY_MODEL.md), `/market` command family, market tick job.

