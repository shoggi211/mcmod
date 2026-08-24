// ─────────────────────────────────────────────────────────────────────────────
// exchange.js — faithful JavaScript port of Mercatus' deterministic pricing
// engine (see ECONOMY_MODEL.md). Same math as the mod: exponential response,
// clamp band, per-unit EMA smoothing, mean-reversion decay.
// ─────────────────────────────────────────────────────────────────────────────

const clamp = (v, lo, hi) => Math.min(hi, Math.max(lo, v));

export class Exchange {
    /**
     * @param {object} o
     *   base      anchor price in minor units ("cents")
     *   k         elasticity: multiplier = exp(-k · pressure)
     *   floorMult ceilingMult   clamp band around base
     *   alpha     per-unit/tick EMA factor toward the clamped target
     *   lambda    per-tick pressure decay (ln2 / halfLife)
     */
    constructor(o = {}) {
        this.base      = o.base      ?? 300;
        this.k         = o.k         ?? 0.0025;
        this.floorMult = o.floorMult ?? 0.25;
        this.ceilMult  = o.ceilMult  ?? 4.0;
        this.alpha     = o.alpha     ?? 0.15;
        this.lambda    = o.lambda    ?? Math.LN2 / 1000;
        this.S         = 0;          // net pressure: sold minus bought
        this.mEff      = 1.0;        // smoothed multiplier
        this.coins     = 0;          // visual counters for the floor
        this.ingots    = 0;
        this.listeners = new Set();
    }

    /** Raw clamped multiplier for the current pressure. */
    target() {
        return clamp(Math.exp(-this.k * this.S), this.floorMult, this.ceilMult);
    }

    /** Current displayed unit price (minor units). */
    price() {
        return Math.max(1, Math.round(this.base * this.mEff));
    }

    /**
     * Executes `units` trades in one direction. dir=+1 supply enters (sell),
     * dir=-1 demand enters (buy). Returns the gross value moved.
     */
    trade(dir, units) {
        let gross = 0;
        for (let i = 0; i < units; i++) {
            this.S += dir;
            const t = this.target();
            this.mEff += this.alpha * (t - this.mEff);
            gross += Math.max(1, Math.round(this.base * this.mEff));
        }
        if (dir > 0) this.ingots += units; else this.coins += units;
        this.emit({ dir, units, price: this.price(), S: this.S });
        return gross;
    }

    /** One market tick: pressure reversion + smoothing + sample. */
    tick() {
        this.S *= 1 - this.lambda;
        const t = this.target();
        this.mEff += this.alpha * (t - this.mEff);
        this.emit({ dir: 0, units: 0, price: this.price(), S: this.S });
    }

    on(fn) { this.listeners.add(fn); return () => this.listeners.delete(fn); }
    emit(evt) { for (const fn of this.listeners) fn(evt); }

    /** Slider-driven retune (curve playground). */
    tune(o) {
        if (o.k !== undefined) this.k = o.k;
        if (o.floorMult !== undefined) this.floorMult = o.floorMult;
        if (o.ceilMult !== undefined) this.ceilMult = o.ceilMult;
        // Keep the band sane whatever the sliders do.
        this.floorMult = Math.min(this.floorMult, 0.999);
        this.ceilMult = Math.max(this.ceilMult, this.floorMult + 0.01);
    }
}
