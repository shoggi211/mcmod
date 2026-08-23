# Mercatus — Architecture

Server-authoritative economy mod for Minecraft 1.21.11 / NeoForge 21.11.x.
**No AI, no ML, no external services.** All economic behavior is deterministic,
rule-based, and driven by player activity.

## Toolchain (pinned)

| Component        | Version                          |
|------------------|----------------------------------|
| Minecraft        | 1.21.11 (Java 21)                |
| Mod loader       | NeoForge 21.11.45                |
| Build plugin     | ModDevGradle 2.0.144             |
| Gradle           | 8.14.3 (wrapper)                 |
| Local JDK        | 23 (compiles with `--release 21`)|

## Layering rule (enforced by convention + review)

```
com.mercatus.core      ← PURE JAVA. ZERO imports of net.minecraft / net.neoforged.
com.mercatus.persist   ← Pure Java + Gson. Knows files, not Minecraft.
com.mercatus.config    ← NeoForge ModConfigSpec; feeds plain values into core.
com.mercatus.command   ← Brigadier wiring only; delegates to core services.
com.mercatus.event     ← NeoForge event handlers; delegate to core services.
MercatusMod.java       ← Entrypoint; owns service lifecycle.
```

Everything economically meaningful lives in `core` and is unit-testable with
plain JUnit, without launching Minecraft.

## Core model

### Money
- Internal representation: **long minor units** (1 major = 100 minor).
- No floating point anywhere in currency math. Checked arithmetic only.
- Hard caps: `MAX_SINGLE_AMOUNT`, `MAX_BALANCE` prevent overflow by design;
  every add/subtract is range-checked before it happens.

### Accounts
- One wallet per player UUID: balance, creation/update timestamps,
  last-known name (for offline resolution), monotonically increasing version.
- Balances can never go below zero; the type system makes debt unrepresentable.

### Ledger (source of truth)
- Append-only journal of immutable entries:
  `{id, timestamp, type, source category, primary account, counterparty?, amount, memo, idempotency key?}`.
- Money **created** (sources: starting grant, market purchase payout, admin give)
  and money **destroyed** (sinks: fees, taxes, admin take) are explicit entry
  categories, so global conservation is auditable:
  `sum(credits) - sum(debits) == sum(balances)` — an invariant we test.

### EconomyService (the only mutation path)
- Single-threaded contract: all mutations run on the server thread (commands,
  events already do). This eliminates races *by design* rather than by locking;
  a debug assert enforces the contract.
- Operations validate all legs first, then commit both legs atomically in one
  method call — no partially visible state exists at any point.
- Optional idempotency keys make client-initiated operations retry-safe
  (retries return the original result instead of executing twice).

### Persistence
- Interfaces live in core (`AccountRepository`, `LedgerRepository`).
- Default implementation: JSON files under `<world>/data/mercatus/`
  - `accounts.json` — map of UUID → account
  - `ledger.jsonl`   — append-only journal (one JSON object per line)
- Writes are atomic: write temp file, then `ATOMIC_MOVE`. Flush on server stop,
  periodic autosave, and after admin operations. Swap-in SQLite later without
  touching game code if scale ever demands it.

## Determinism policy
- No `Random` in any pricing/economic decision path.
- Prices derive from recorded transaction volumes via fixed formulas (see
  ECONOMY_MODEL.md). Events are scheduled/configured rules, not RNG rolls.

## Security posture
- The client never sees authoritative state and never sends prices/amounts that
  are trusted; commands re-validate everything server-side.
- No networking layer exists until Phase 4+ GUI work, and even then the server
  recomputes every result from authoritative state keyed to the acting player.
