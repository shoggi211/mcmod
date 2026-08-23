package com.mercatus.command;

import com.mercatus.EconomyRuntime;
import com.mercatus.core.market.GoodRegistry;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * Rich chat rendering for the market, per RESEARCH_UX.md:
 * inline item sprites (1.21.9+ object components), real item tooltips on
 * hover, click-to-navigate / click-to-prefill actions, and a consistent
 * palette (gold headers, green sell, yellow buy, gray labels).
 */
final class MarketChatUi {

    private MarketChatUi() {
    }

    // ------------------------------------------------------------- building blocks

    /** Inline texture sprite for vanilla items; null when not renderable. */
    static MutableComponent spriteFor(Item item) {
        Identifier itemId = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(item);
        if (itemId == null || !"minecraft".equals(itemId.getNamespace())) {
            return null;
        }
        String tail = itemId.getPath();
        String spritePath = (item instanceof BlockItem) ? "block/" + tail : "item/" + tail;
        return Component.object(new net.minecraft.network.chat.contents.objects.AtlasSprite(
            Identifier.withDefaultNamespace("blocks"),
            Identifier.withDefaultNamespace(spritePath)));
    }

    /**
     * [sprite] + localized name with the real item tooltip on hover.
     * Click opens info; shift-click inserts the id into chat input.
     */
    static MutableComponent goodName(GoodRegistry.Good good, ItemStack icon) {
        MutableComponent c = Component.empty();
        MutableComponent sprite = icon == null ? null : spriteFor(icon.getItem());
        if (sprite != null) {
            c.append(sprite).append(" ");
        }
        MutableComponent name = Component.literal(good.displayName())
            .withStyle(ChatFormatting.WHITE)
            .withStyle(s -> s
                .withHoverEvent(new HoverEvent.ShowItem(icon != null ? icon : fallbackStack(good)))
                .withClickEvent(new ClickEvent.RunCommand("/market info " + good.id()))
                .withInsertion(good.id()));
        c.append(name);
        return c;
    }

    private static ItemStack fallbackStack(GoodRegistry.Good good) {
        var itemOpt = com.mercatus.market.MarketController.resolveItem(good.id());
        return itemOpt.map(ItemStack::new).orElseGet(() ->
            new ItemStack(net.minecraft.world.item.Items.BARRIER));
    }

    static MutableComponent price(String label, long cents, ChatFormatting color,
                                  boolean clickable, String suggestCmd) {
        MutableComponent c = Component.literal(label + " ")
            .withStyle(ChatFormatting.DARK_GRAY)
            .append(Component.literal(EconomyRuntime.format(cents)).withStyle(color));
        if (clickable && suggestCmd != null) {
            c.withStyle(s -> s.withClickEvent(new ClickEvent.SuggestCommand(suggestCmd))
                .withHoverEvent(new HoverEvent.ShowText(Component.literal(
                    "Click to prefill: " + suggestCmd))));
        }
        return c;
    }

    /** Trend arrow over the configured window; hover shows exact %. */
    static MutableComponent trend(java.util.Optional<Double> pctOpt) {
        if (pctOpt.isEmpty()) {
            return Component.literal("  •  ").withStyle(ChatFormatting.DARK_GRAY)
                .withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(
                    Component.literal("Not enough price history yet."))));
        }
        double pct = pctOpt.get();
        String arrow = pct > 0.005 ? "▲" : (pct < -0.005 ? "▼" : "•");
        ChatFormatting color = pct > 0.005 ? ChatFormatting.GREEN
            : (pct < -0.005 ? ChatFormatting.RED : ChatFormatting.GRAY);
        long pctRounded = Math.round(pct * 100.0);
        String sign = pctRounded > 0 ? "+" : "";
        return Component.literal(arrow + sign + pctRounded + "%")
            .withStyle(color)
            .withStyle(s -> s.withHoverEvent(new HoverEvent.ShowText(
                Component.literal("Price change over trend window: "
                    + sign + pctRounded + "%"))));
    }

    /** Clickable pagination arrows. */
    static MutableComponent pagination(int page, int pages) {
        MutableComponent c = Component.empty();
        if (page > 1) {
            c.append(Component.literal("◀ ").withStyle(ChatFormatting.YELLOW)
                .withStyle(s -> s.withClickEvent(
                    new ClickEvent.RunCommand("/market list " + (page - 1)))
                    .withHoverEvent(new HoverEvent.ShowText(
                        Component.literal("Previous page")))));
        }
        c.append(Component.literal("page " + page + "/" + pages)
            .withStyle(ChatFormatting.DARK_GRAY));
        if (page < pages) {
            c.append(Component.literal(" ▶").withStyle(ChatFormatting.YELLOW)
                .withStyle(s -> s.withClickEvent(
                    new ClickEvent.RunCommand("/market list " + (page + 1)))
                    .withHoverEvent(new HoverEvent.ShowText(
                        Component.literal("Next page")))));
        }
        return c;
    }

    static final Component GLOSSARY = Component.literal(
        "B = what you PAY to buy one unit (includes market fee).\n"
            + "S = what you RECEIVE selling one unit (after market fee).\n"
            + "Pool = units currently available to buy; selling refills it.\n"
            + "Pressure = net units sold minus bought; more pressure → lower\n"
            + "prices. It decays over time as demand regenerates.\n"
            + "Trend = price change over the recent window.")
        .withStyle(ChatFormatting.GRAY);

    static MutableComponent header(String title) {
        return Component.literal("=== ").withStyle(ChatFormatting.DARK_GRAY)
            .append(Component.literal(title).withStyle(ChatFormatting.GOLD, ChatFormatting.BOLD))
            .append(Component.literal(" ===").withStyle(ChatFormatting.DARK_GRAY));
    }
}
