# Mercatus

A deterministic, server-authoritative economy mod for Minecraft **1.21.11**
(NeoForge 21.11.x). No AI, no ML, no external services — every economic
outcome follows from configured rules and real player activity.

## Status: Phase 1 (currency core)

Persistent wallets, secure payments, admin controls — see ROADMAP.md.

### Commands
| Command | Description |
|---|---|
| `/money`, `/balance` | Show your balance |
| `/pay <player> <amount>` | Transfer money to another player |
| `/economy give\|take <player> <amount>` | Create/destroy currency (op 2) |
| `/economy set <player> <amount>` | Set a wallet to an exact balance (op 2) |
| `/economy stats` | Money supply, accounts, ledger size (op 2) |
| `/economy reload` | Reload config values (op 2) |

### Data & config
- Wallets + journal: `<world>/data/mercatus/accounts.json`, `ledger.jsonl`
- Config: `config/mercatus-server.toml` (currency name/symbol, starting
  balance, transaction/balance caps, autosave interval)

### Design docs
- ARCHITECTURE.md — layers, money model, security posture
- ECONOMY_MODEL.md — deterministic pricing mathematics (Phases 2–3)
- DEVELOPMENT_LOG.md — what changed and why, per session

### Building / testing
```text
gradlew build      # compile + jar
gradlew test       # core economy test suite (no Minecraft launch needed)
```

Requires JDK 21+ (toolchain auto-provisioned).
