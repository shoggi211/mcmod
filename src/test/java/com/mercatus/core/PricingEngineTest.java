package com.mercatus.core;

import com.mercatus.core.market.PricingEngine;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PricingEngineTest {

    private static final double EPS = 1e-9;

    @Test
    void moreStockMeansLowerPrice() {
        double k = 0.0025;
        double atZero = PricingEngine.rawMultiplier(0, k);
        double surplus = PricingEngine.rawMultiplier(1000, k);
        double shortage = PricingEngine.rawMultiplier(-1000, k);
        assertTrue(surplus < atZero, "selling pressure must lower the multiplier");
        assertTrue(shortage > atZero, "buying pressure must raise the multiplier");
        assertEquals(1.0, atZero, EPS);
    }

    @Test
    void multiplierIsSymmetricInLogSpace() {
        double k = 0.0025;
        double up = Math.log(PricingEngine.rawMultiplier(+500, k));
        double down = Math.log(PricingEngine.rawMultiplier(-500, k));
        assertEquals(up, -down, 1e-9, "exp(kS) must be symmetric around S=0");
    }

    @Test
    void clampsHoldAtExtremes() {
        // Positive pressure (surplus) drives to the FLOOR; shortage to the CEILING.
        assertEquals(0.25,
            PricingEngine.clampedMultiplier(PricingEngine.rawMultiplier(1e12, 0.0025), 0.25, 4.0),
            1e-12);
        assertEquals(4.0,
            PricingEngine.clampedMultiplier(PricingEngine.rawMultiplier(-1e12, 0.0025), 0.25, 4.0),
            1e-12);
    }

    @Test
    void extremeStockNeverProducesInfinityOrNaN() {
        double m = PricingEngine.rawMultiplier(Double.MAX_VALUE / 2, 0.0025);
        assertTrue(Double.isFinite(m), "multiplier must stay finite");
        assertTrue(m > 0);
    }

    @Test
    void priceNeverBelowOneCent() {
        assertEquals(1L, PricingEngine.priceCents(100L, 0.000001));
        assertEquals(150L, PricingEngine.priceCents(100L, 1.5));
    }

    @Test
    void smoothingConvergesTowardTarget() {
        double m = 1.0;
        for (int i = 0; i < 500; i++) {
            m = PricingEngine.nextSmoothed(m, 2.0, 0.15);
        }
        assertEquals(2.0, m, 1e-6, "EMA must converge to target");
    }

    @Test
    void smoothingIsMonotoneAndBounded() {
        double m = 1.0;
        for (int i = 0; i < 100; i++) {
            double next = PricingEngine.nextSmoothed(m, 3.0, 0.15);
            assertTrue(next >= m && next <= 3.0);
            m = next;
        }
    }

    @Test
    void reversionHalvesPressureOverHalfLife() {
        double halfLife = 24_000;
        double lambda = PricingEngine.lambdaFromHalfLife(halfLife);
        double stock = 10_000;
        for (int i = 0; i < 24_000; i++) {
            stock = PricingEngine.decayedStock(stock, lambda);
        }
        assertEquals(5_000, stock, 25.0, "pressure should halve over its half-life");
    }

    @Test
    void zeroHalfLifeDisablesReversion() {
        assertEquals(0.0, PricingEngine.lambdaFromHalfLife(0), EPS);
        assertEquals(123.0, PricingEngine.decayedStock(123.0, 0.0), EPS);
    }
}
