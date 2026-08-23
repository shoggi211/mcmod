# UI/UX Research — Chat-based Market Interface (MC 1.21.11)

Findings from the Minecraft Wiki (Text component format, current) and
verification against the actual 1.21.11 jars (javap + decompiled sources).
Everything below is server-side constructible; no client mod required.

## Capabilities available to us

### 1. Inline item sprites (NEW in 1.21.9 — verified present)
`Component.object(new AtlasSprite(atlas, sprite))` renders an actual 8×8
texture sprite inside chat text.
- Default atlas: `minecraft:blocks` (`AtlasIds.BLOCKS`) — the same atlas that
  holds item textures.
- Sprite id = texture path without `textures/`/`.png`, e.g. `item/iron_ingot`,
  `block/stone`.
- Heuristic for vanilla goods: `BlockItem` → `block/<tail>`, else
  `item/<tail>`; only attempted for `minecraft:` namespace, degrading to a
  colored text name otherwise (modded sprites may live in other atlases).
- Bold/italic are ignored when drawing sprites (per wiki).

### 2. Real item tooltips on hover
`HoverEvent.ShowItem(ItemStack)` renders the genuine client tooltip (name,
rarity color, enchant glint text). Used on every good name we print.

### 3. Explanatory tooltips
`HoverEvent.ShowText(Component)` — multi-line glossary hovers ("Why do buy
and sell prices differ?", "What is market pressure?").

### 4. Click actions
- `ClickEvent.RunCommand("/market info minecraft:x")` — click-to-navigate.
- `ClickEvent.SuggestCommand("/market sell ...")` — prefill trade commands.
- `ClickEvent.CopyToClipboard(text)` — copy good ids (admin lists).
- `Style.withInsertion(id)` — shift-click inserts the good id into chat input.

### 5. Localized names
`ItemStack.getHoverName()` / translatable description ids render in the
viewer's language automatically.

## UX decisions (applied in MarketChatUi)

| Element | Decision |
|---|---|
| Palette | gold headers, dark_gray rules/labels, green = sell proceeds, yellow = buy cost, red = warnings/falls, gray = neutral |
| Good name | [sprite] + localized name; hover = real item tooltip; click = `/market info`; shift-click inserts id |
| Prices | "B $3.07" yellow, "S $2.94" green per unit incl./net of fee respectively |
| Trend | ▲ green / ▼ red / • gray over configured window; hover shows exact % |
| Pagination | ◀ ▶ clickable arrows running `/market list <page>` |
| Trade prefill | click buy/sell price suggests `/market buy\|sell <id> <qty>` |
| Feedback | every action echoes what happened with amounts formatted `$X.YZ` |

Anti-confusion: buy price shown is what the player pays (gross+fee), sell
price is what they receive (gross−fee) — labeled B/S with glossary hover,
never raw mid alone.

## Phase 3 features this research enables
1. Rich `/market list` (sprites, trends, clicks) and `/market info`.
2. `/market top` movers (risers/fallers via price history ring buffers).
3. Per-player trade cooldowns (rate limiting against spam/wash trades).
4. `/economy stats` expansion: currency created/destroyed by type (incremental
   aggregates), top traded goods, movers summary.

## Deliberate limitations
- Price history is **in-memory only** (diagnostic data; rebuilt while the
  server runs). Persisting it would bloat saves for zero authoritative value.
- Aggregates count since server start; all-time figures derive from the ledger
  journal if ever needed.
- Sprites only for vanilla-namespace goods; others fall back to text.
