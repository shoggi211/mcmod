package com.mercatus.core;

import com.mercatus.core.market.PriceHistory;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PriceHistoryTest {

    @Test
    void emptyHistoryHasNoTrend() {
        PriceHistory h = new PriceHistory(16);
        assertTrue(h.latest().isEmpty());
        assertEquals(Optional.empty(), h.changePct(1000, 5000));
    }

    @Test
    void ringWrapsAndKeepsCapacity() {
        PriceHistory h = new PriceHistory(4);
        for (int i = 0; i < 20; i++) {
            h.add(i * 10L, 100 + i);
        }
        assertEquals(4, h.size());
        // Latest is the last write.
        assertEquals(119, h.latest().orElseThrow().midCents());
    }

    @Test
    void oldestWithinRespectsWindow() {
        PriceHistory h = new PriceHistory(64);
        h.add(0, 100);
        h.add(1000, 110);
        h.add(2000, 120);

        var within2s = h.oldestWithin(2500, 2000);   // cutoff −500 → seq 0
        assertEquals(100, within2s.orElseThrow().midCents());

        var within1s = h.oldestWithin(1500, 2000);   // cutoff 500 → seq 1000
        assertEquals(110, within1s.orElseThrow().midCents());

        var withinTiny = h.oldestWithin(300, 2000);  // cutoff 1700 → none
        assertTrue(withinTiny.isEmpty() || withinTiny.orElseThrow().seq() >= 1700);
    }

    @Test
    void changePctComputesSignedChange() {
        PriceHistory h = new PriceHistory(64);
        h.add(0, 100);
        h.add(1000, 125);
        double pct = h.changePct(5000, 1000).orElseThrow();
        assertEquals(0.25, pct, 1e-9);

        PriceHistory falling = new PriceHistory(64);
        falling.add(0, 200);
        falling.add(1000, 100);
        assertEquals(-0.5, falling.changePct(5000, 1000).orElseThrow(), 1e-9);
    }

    @Test
    void singleSampleYieldsNoChange() {
        PriceHistory h = new PriceHistory(8);
        h.add(0, 100);
        assertEquals(Optional.empty(), h.changePct(1000, 0),
            "one sample cannot express a trend");
    }

    @Test
    void identicalPricesAreFlatNotMissing() {
        PriceHistory h = new PriceHistory(8);
        h.add(0, 100);
        h.add(50, 100);
        assertEquals(0.0, h.changePct(1000, 100).orElseThrow(), 1e-12);
    }

    @Test
    void rejectsTinyCapacity() {
        org.junit.jupiter.api.Assertions.assertThrows(
            IllegalArgumentException.class, () -> new PriceHistory(1));
    }
}
