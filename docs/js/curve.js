// ─────────────────────────────────────────────────────────────────────────────
// curve.js — the price-mechanism playground. Draws p(S) = B·clamp(e^(−kS),F,C)
// on canvas, with the clamp band shaded and the live market position marked.
// Sliders retune the shared Exchange so hero + ticker react too.
// ─────────────────────────────────────────────────────────────────────────────

export function createCurvePlayground(canvas, exchange, sliders) {
    const ctx = canvas.getContext('2d');
    const S_MIN = -1400, S_MAX = 1400;
    const BASE = exchange.base;

    function params() {
        return {
            k: exchange.k,
            floor: exchange.floorMult,
            ceil: exchange.ceilMult,
        };
    }

    function xToScreen(s, w) { return ((s - S_MIN) / (S_MAX - S_MIN)) * w; }

    function draw() {
        const dpr = Math.min(devicePixelRatio, 2);
        const w = canvas.clientWidth, h = canvas.clientHeight;
        if (!w || !h) return;
        if (canvas.width !== w * dpr || canvas.height !== h * dpr) {
            canvas.width = w * dpr; canvas.height = h * dpr;
        }
        ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
        ctx.clearRect(0, 0, w, h);

        const { k, floor, ceil } = params();
        const yMax = BASE * Math.max(ceil, 1.2) * 1.08;
        const yOf = price => h - (price / yMax) * (h - 26) - 8;

        // grid
        ctx.strokeStyle = 'rgba(138,109,59,.18)';
        ctx.lineWidth = 1;
        for (let g = 1; g < 6; g++) {
            const y = (h / 6) * g;
            ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(w, y); ctx.stroke();
        }
        for (let i = 0; i <= 8; i++) {
            const x = (w / 8) * i;
            ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, h); ctx.stroke();
        }
        // zero-pressure axis
        ctx.strokeStyle = 'rgba(212,175,55,.4)';
        const zx = xToScreen(0, w);
        ctx.beginPath(); ctx.moveTo(zx, 0); ctx.lineTo(zx, h); ctx.stroke();

        // clamp band
        const fY = yOf(BASE * floor), cY = yOf(BASE * ceil);
        ctx.fillStyle = 'rgba(212,175,55,.07)';
        ctx.fillRect(0, cY, w, fY - cY);
        ctx.strokeStyle = 'rgba(212,175,55,.5)';
        ctx.setLineDash([6, 6]);
        for (const yy of [fY, cY]) {
            ctx.beginPath(); ctx.moveTo(0, yy); ctx.lineTo(w, yy); ctx.stroke();
        }
        ctx.setLineDash([]);

        // the curve
        ctx.strokeStyle = '#d4af37';
        ctx.lineWidth = 2.2;
        ctx.beginPath();
        const steps = 220;
        for (let i = 0; i <= steps; i++) {
            const s = S_MIN + (i / steps) * (S_MAX - S_MIN);
            const m = Math.min(ceil, Math.max(floor, Math.exp(-k * s)));
            const price = Math.max(1, Math.round(BASE * m));
            const x = xToScreen(s, w), y = yOf(price);
            i === 0 ? ctx.moveTo(x, y) : ctx.lineTo(x, y);
        }
        ctx.stroke();

        // live marker
        const sNow = Math.max(S_MIN, Math.min(S_MAX, exchange.S));
        const mNow = exchange.mEff;
        const mx = xToScreen(sNow, w), my = yOf(Math.max(1, Math.round(BASE * mNow)));
        ctx.fillStyle = '#f0cf6e';
        ctx.beginPath(); ctx.arc(mx, my, 5, 0, Math.PI * 2); ctx.fill();
        ctx.strokeStyle = 'rgba(240,207,110,.35)';
        ctx.beginPath(); ctx.moveTo(mx, my); ctx.lineTo(mx, h); ctx.stroke();

        // labels
        ctx.fillStyle = 'rgba(230,217,186,.65)';
        ctx.font = '11px "IBM Plex Mono", monospace';
        ctx.fillText(`B = ${BASE}¢`, 10, 16);
        ctx.fillText('pressure S →', w - 96, h - 8);
        ctx.save();
        ctx.translate(12, h / 2 + 30); ctx.rotate(-Math.PI / 2);
        ctx.fillText('price ¢', 0, 0);
        ctx.restore();
        ctx.fillStyle = 'rgba(212,175,55,.75)';
        ctx.fillText(`floor ${(floor * 100).toFixed(0)}%`, 8, fY - 6);
        ctx.fillText(`ceiling ${(ceil * 100).toFixed(0)}%`, 8, cY - 6);
    }

    function bind(id, apply, fmt) {
        const el = document.getElementById(id);
        const out = document.getElementById(id + '-out');
        if (!el) return () => {};
        const handler = () => {
            const v = parseFloat(el.value);
            apply(v);
            if (out) out.textContent = fmt(v);
            draw();
        };
        el.addEventListener('input', handler);
        handler();
        return handler;
    }

    const redraw =
        bind('ctl-k', v => exchange.tune({ k: v }), v => v.toFixed(4)) +
        bind('ctl-floor', v => exchange.tune({ floorMult: v }), v => (v * 100).toFixed(0) + '%') +
        bind('ctl-ceil', v => exchange.tune({ ceilMult: v }), v => (v * 100).toFixed(0) + '%');

    exchange.on(() => requestAnimationFrame(draw));
    window.addEventListener('resize', () => requestAnimationFrame(draw));
    draw();

    return { draw };
}
