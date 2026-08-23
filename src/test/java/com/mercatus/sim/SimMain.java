package com.mercatus.sim;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

/**
 * CLI entry point: runs scenarios A–D and writes CSV time series plus a
 * summary to sim-out/. Run with:
 *
 * <pre>  gradlew sim</pre>
 */
public final class SimMain {

    private static final int BASELINE = 1_500;
    private static final int AFTER = 2_500;
    private static final int SAMPLE_EVERY = 25;

    public static void main(String[] args) throws Exception {
        Path outDir = Path.of("sim-out");
        Files.createDirectories(outDir);

        List<Scenarios.Summary> summaries = List.of(
            Scenarios.miningBoom(BASELINE, AFTER, SAMPLE_EVERY),
            Scenarios.constructionBoom(BASELINE, AFTER, SAMPLE_EVERY),
            Scenarios.inflation(BASELINE, AFTER, SAMPLE_EVERY, 200L),
            Scenarios.crash(BASELINE, AFTER, SAMPLE_EVERY));

        StringBuilder report = new StringBuilder();
        for (Scenarios.Summary s : summaries) {
            writeCsv(outDir, s);
            report.append(render(s)).append('\n');
        }
        System.out.print(report);
        Files.writeString(outDir.resolve("summary.txt"), report.toString());
        System.out.println("CSV series + summary written to " + outDir.toAbsolutePath());
    }

    private static void writeCsv(Path dir, Scenarios.Summary s) throws Exception {
        StringBuilder sb = new StringBuilder(
            "round,supply_minor,iron_price_minor,wheat_price_minor,stone_price_minor,"
                + "gini,top_quintile_pct,lifetime_volume\n");
        for (var p : s.series()) {
            sb.append(p.round()).append(',').append(p.supplyCents()).append(',')
                .append(p.ironPrice()).append(',').append(p.wheatPrice()).append(',')
                .append(p.stonePrice()).append(',')
                .append(String.format(Locale.ROOT, "%.4f", p.gini())).append(',')
                .append(String.format(Locale.ROOT, "%.2f", p.topQuintileShare())).append(',')
                .append(p.lifetimeVolume()).append('\n');
        }
        Files.writeString(dir.resolve(s.name() + ".csv"), sb.toString());
    }

    private static String render(Scenarios.Summary s) {
        return String.format(Locale.ROOT,
            "=== %s ===%n"
                + "iron price   before/after event: %d / %d minor%n"
                + "stone price  before/after event: %d / %d minor%n"
                + "volume after event (units): %d%n"
                + "supply start/end: %d / %d minor%n"
                + "final gini: %.3f | top-quintile: %.1f%%%n"
                + "conservation held: %s%n",
            s.name(), s.avgIronPriceBefore(), s.avgIronPriceAfter(),
            s.avgStonePriceBefore(), s.avgStonePriceAfter(),
            s.volumeAfter(), s.supplyStart(), s.supplyEnd(),
            s.giniEnd(), topQuintileOf(s), s.conservationHeld());
    }

    private static double topQuintileOf(Scenarios.Summary s) {
        return s.series().isEmpty() ? 0
            : s.series().get(s.series().size() - 1).topQuintileShare();
    }
}
