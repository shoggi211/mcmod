// ─────────────────────────────────────────────────────────────────────────────
// main.js — bootstrap: shared exchange instance, hero scene, curve playground,
// ticker, trade buttons, scroll reveals.
// ─────────────────────────────────────────────────────────────────────────────

import { Exchange } from './exchange.js';
import { createMarketScene } from './market3d.js';
import { createCurvePlayground } from './curve.js';

const exchange = new Exchange({ base: 300 });

// ── hero scene ──────────────────────────────────────────────────────────────
const heroCanvasHost = document.getElementById('gl-host');
let scene3d = null;
if (heroCanvasHost) {
    scene3d = createMarketScene(heroCanvasHost, exchange);
}

// ── trade buttons ───────────────────────────────────────────────────────────
const sellBtn = document.getElementById('btn-sell');
const buyBtn = document.getElementById('btn-buy');
const unitsInput = document.getElementById('trade-units');

function units() {
    const n = parseInt(unitsInput?.value ?? '5', 10);
    return Number.isFinite(n) ? Math.min(50, Math.max(1, n)) : 5;
}
sellBtn?.addEventListener('click', () => scene3d?.trade(1, units()));
buyBtn?.addEventListener('click', () => scene3d?.trade(-1, units()));

// ── ticker ──────────────────────────────────────────────────────────────────
const tPrice = document.getElementById('tick-price');
const tArrow = document.getElementById('tick-arrow');
const tPressure = document.getElementById('tick-pressure');
const tSupply = document.getElementById('tick-supply');
const tRound = document.getElementById('tick-round');

let lastPrice = 300;
let pending = false;

exchange.on(evt => {
    if (pending) return;
    pending = true;
    requestAnimationFrame(() => {
        pending = false;
        const p = evt.price;
        const d = p - lastPrice;
        lastPrice = p;
        if (tPrice) tPrice.textContent = (p / 100).toFixed(2) + '¢';
        if (tArrow) {
            tArrow.textContent = d > 0 ? '▲' : d < 0 ? '▼' : '—';
            tArrow.style.color = d > 0 ? '#9fb2c8' : d < 0 ? '#f0cf6e' : '#7a6f5a';
        }
        if (tPressure) {
            tPressure.textContent = (evt.S >= 0 ? '+' : '') + Math.round(evt.S);
        }
        if (tSupply) tSupply.textContent = exchange.coins.toLocaleString();
        if (tRound) tRound.textContent = String(Math.abs(Math.round(exchange.S / 7)) + 1);
    });
});

// market tick cadence (~ every 500ms) for reversion, like the real server job
setInterval(() => exchange.tick(), 500);

// ── reveal on scroll ────────────────────────────────────────────────────────
const io = new IntersectionObserver(entries => {
    for (const e of entries) {
        if (e.isIntersecting) {
            e.target.classList.add('revealed');
            io.unobserve(e.target);
        }
    }
}, { threshold: 0.18 });

document.querySelectorAll('.reveal').forEach(el => io.observe(el));

// ── curve playground (lazy: only build when scrolled into view) ─────────────
const curveCanvas = document.getElementById('curve-canvas');
if (curveCanvas) {
    let built = false;
    const cio = new IntersectionObserver(entries => {
        for (const e of entries) {
            if (e.isIntersecting && !built) {
                built = true;
                createCurvePlayground(curveCanvas, exchange);
                cio.disconnect();
            }
        }
    }, { threshold: 0.25 });
    cio.observe(curveCanvas);
}

// ── footer year ─────────────────────────────────────────────────────────────
const y = document.getElementById('year');
if (y) y.textContent = String(new Date().getFullYear());
