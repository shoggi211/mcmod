package com.mercatus.core.market;

/**
 * Pure, stateless price mathematics (see ECONOMY_MODEL.md).
 *
 * Determinism note: doubles are used ONLY as intermediate values on the
 * price curve (exp is transcendental); every value that touches a wallet or
 * ledger is rounded once to integer minor units at the boundary. The same
 * operation sequence always yields identical results — there is no
 * randomness anywhere in this class.
 */
public final class PricingEngine {

    /** |exponent| guard: exp(±50) spans ~5e21, far beyond any clamp we use. */
    private static final double MAX_EXPONENT = 50.0;

    private PricingEngine() {
    }

    /**
     * m_raw(P) = e^(−k·P) where P is pressure (sold − bought).
     * Positive pressure (players flooding the market) lowers the multiplier;
     * negative pressure (buying frenzy) raises it. Domain-guarded so it can
     * never return Inf/NaN.
     */
    public static double rawMultiplier(double netStockPressure, double elasticity) {
        double x = -elasticity * netStockPressure;
        if (!(x == x)) { // NaN stock should never happen; fail safe toward neutral
            return 1.0;
        }
        if (x > MAX_EXPONENT) {
            x = MAX_EXPONENT;
        } else if (x < -MAX_EXPONENT) {
            x = -MAX_EXPONENT;
        }
        return Math.exp(x);
    }

    /** Clamp the multiplier into [floorMult, ceilMult]. */
    public static double clampedMultiplier(double raw, double floorMult, double ceilMult) {
        if (raw < floorMult) {
            return floorMult;
        }
        if (raw > ceilMult) {
            return ceilMult;
        }
        return raw;
    }

    /** EMA smoothing step: m_eff ← m_eff + α·(target − m_eff). */
    public static double nextSmoothed(double current, double target, double alpha) {
        return current + alpha * (target - current);
    }

    /** Round(base·mult) with an absolute minimum of 1 cent. */
    public static long priceCents(long baseCents, double multiplier) {
        long cents = Math.round(baseCents * multiplier);
        return Math.max(1L, cents);
    }

    /** Exponential decay of pressure: S ← S·(1−λ). */
    public static double decayedStock(double netStock, double lambda) {
        return netStock * (1.0 - lambda);
    }

    /** λ from a half-life in ticks; halfLife ≤ 0 disables reversion. */
    public static double lambdaFromHalfLife(double halfLifeTicks) {
        if (halfLifeTicks <= 0.0) {
            return 0.0;
        }
        return Math.log(2.0) / halfLifeTicks;
    }
}
