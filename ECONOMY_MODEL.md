# Mercatus — Economic Model (v1)

Deterministic supply/demand pricing with mean reversion. Every parameter below
is server-configurable per good.

## 1. Market state per good

| Symbol | Meaning                                              |
|--------|------------------------------------------------------|
| `B`    | base price (minor units) — anchor from config        |
| `S`    | **net stock**: cumulative units sold-to-market minus bought-from-market |
| `k`    | elasticity constant (per-good, default 0.0025)       |
| `F`/`C`| floor/ceiling multipliers on the price multiplier (default 0.25 / 4.0) |
| `τ`    | reversion half-life in market ticks (default: stock decays toward 0) |
| `m_eff`| smoothed effective multiplier (EMA of raw multiplier) |

## 2. Price formula

Raw multiplier from net stock pressure `S` (= units sold-to-market minus
bought-from-market):

```
m_raw(S) = exp(−k · S)
```

- Players sell to market → `S` rises → `m_raw` falls → price drops.
- Players buy from market → `S` falls → `m_raw` rises → price climbs.
- Symmetric in log space; one tunable (`k`) controls responsiveness.

Clamped and smoothed:

```
m_clamped = clamp(m_raw, F, C)
m_eff    += α · (m_clamped − m_eff)          (per market tick AND per traded unit)
price    = round(B · m_eff), min 1
```

Execution detail: every traded unit advances S by one and takes one EMA step
before its price is read, so quotes equal settlement prices at trade time and
large trades glide along the curve instead of jumping (anti-manipulation).

## 3. Mean reversion (the feedback loop)

Each market tick:

```
S ← S · (1 − λ),   λ = ln(2) / τ      (exponential decay toward equilibrium)
```

Interpretation: consumed/regenerated goods flow back out of the market buffer.
Stop mining iron → iron stock drains → price recovers. Flood the market → price
sags until either consumption drains it or miners stop. This is exactly the
loop requested, fully deterministic.

## 4. Stability & anti-exploit controls

- **Floors/ceilings** (`F`,`C`): prices can never leave `[B·F, B·C]`.
- **Smoothing** (`α`): single huge trades move prices only a fraction; no
  instant spikes.
- **Rate limiting**: per-player transaction cooldown + max volume per tick
  (config).
- **Tick-sized updates**: market math runs every N ticks (config, default 100),
  never per-tick-per-item.
- Market is an **automated market maker**: selling to it destroys money,
  buying from it creates money — both logged as explicit sink/source ledger
  entries, so inflation is measurable and controllable via fees/taxes.
- Player shops transfer real money between players (conserved); only explicit
  fees destroy currency.

## 5. Why exponential/log-linear

1. One intuitive knob (elasticity) shapes the whole response curve.
2. Multiplicative symmetry: doubling stock halves the *relative* effect — no
   negative or runaway prices once clamped.
3. Closed-form, branch-free, allocation-free evaluation → trivially cheap.
4. Mean reversion composes cleanly in log space (linear decay of exponent).

## 6. Future extensions (architecture already supports)

- Regional markets: same model per region key; arbitrage emerges from
  divergent stocks. Region = string key now; binding rules come in Phase 8.
- NPC merchants: read/write the same market state with configurable spread.
- Events: temporary multipliers applied as ordered, named modifiers with
  expiry ticks — pure functions over current price, no RNG.
