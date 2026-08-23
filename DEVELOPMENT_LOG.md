# Development Log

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

