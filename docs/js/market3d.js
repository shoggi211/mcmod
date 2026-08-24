// ─────────────────────────────────────────────────────────────────────────────
// market3d.js — the Exchange Floor. A stylised Roman balance scale driven by
// the ported pricing engine: supply ingots pile the left pan, gold coins the
// right, and the beam tilts with net pressure while a price ribbon trails
// behind. Custom orbit controls; honours prefers-reduced-motion.
// ─────────────────────────────────────────────────────────────────────────────

import * as THREE from 'three';

const GOLD = 0xd4af37, GOLD_HI = 0xf0cf6e, IRON = 0x9fb2c8,
      BRONZE = 0x8a6d3b, STONE = 0x1a1510, INK = 0x0d0b08;

export function createMarketScene(container, exchange) {
    const reduced = matchMedia('(prefers-reduced-motion: reduce)').matches;

    // ── renderer / scene / camera ──────────────────────────────────────────
    const renderer = new THREE.WebGLRenderer({ antialias: true });
    renderer.setPixelRatio(Math.min(devicePixelRatio, 2));
    renderer.setSize(container.clientWidth, container.clientHeight);
    renderer.toneMapping = THREE.ACESFilmicToneMapping;
    renderer.toneMappingExposure = 1.15;
    container.appendChild(renderer.domElement);

    const scene = new THREE.Scene();
    scene.background = new THREE.Color(INK);
    scene.fog = new THREE.FogExp2(INK, 0.026);

    const camera = new THREE.PerspectiveCamera(
        42, container.clientWidth / container.clientHeight, 0.1, 200);

    // ── lights ────────────────────────────────────────────────────────────
    scene.add(new THREE.HemisphereLight(0x40331e, INK, 1.0));
    const key = new THREE.DirectionalLight(GOLD_HI, 1.5);
    key.position.set(6, 12, 7);
    scene.add(key);
    const core = new THREE.PointLight(GOLD, 14, 18, 1.8);
    core.position.set(0, 4.4, 0);
    scene.add(core);

    // ── floor ─────────────────────────────────────────────────────────────
    const floor = new THREE.Mesh(
        new THREE.CylinderGeometry(15, 16, 0.6, 64),
        new THREE.MeshStandardMaterial({ color: STONE, roughness: 0.95 }));
    floor.position.y = -0.3;
    scene.add(floor);
    const grid = new THREE.GridHelper(30, 30, BRONZE, 0x241c11);
    grid.position.y = 0.02;
    grid.material.transparent = true;
    grid.material.opacity = 0.35;
    scene.add(grid);

    // ── materials shared ─────────────────────────────────────────────────
    const bronzeMat = new THREE.MeshStandardMaterial({
        color: BRONZE, metalness: 0.75, roughness: 0.45 });
    const goldMat = new THREE.MeshStandardMaterial({
        color: GOLD, metalness: 0.9, roughness: 0.28 });
    const ironMat = new THREE.MeshStandardMaterial({
        color: IRON, metalness: 0.85, roughness: 0.35 });

    // ── the balance scale ─────────────────────────────────────────────────
    const scaleGroup = new THREE.Group();
    scene.add(scaleGroup);

    const pillar = new THREE.Mesh(
        new THREE.CylinderGeometry(0.16, 0.3, 4.3, 24), bronzeMat);
    pillar.position.y = 2.15;
    scaleGroup.add(pillar);

    const capital = new THREE.Mesh(new THREE.BoxGeometry(0.7, 0.22, 0.7), goldMat);
    capital.position.y = 4.32;
    scaleGroup.add(capital);

    const beamPivot = new THREE.Group();
    beamPivot.position.y = 4.55;
    scaleGroup.add(beamPivot);

    const beam = new THREE.Mesh(new THREE.BoxGeometry(7, 0.2, 0.32), bronzeMat);
    beamPivot.add(beam);
    for (const s of [-1, 1]) {
        const cap = new THREE.Mesh(new THREE.SphereGeometry(0.17, 16, 12), goldMat);
        cap.position.x = s * 3.5;
        beamPivot.add(cap);
    }

    // Pans hang rigidly from the beam ends (stylised).
    function makePan(side) {
        const g = new THREE.Group();
        g.position.x = side * 3.5;
        for (const dz of [-0.55, 0.55]) {
            const chain = new THREE.Mesh(
                new THREE.CylinderGeometry(0.025, 0.025, 1.5, 6), bronzeMat);
            chain.position.set(0, -0.75, dz);
            g.add(chain);
        }
        const pan = new THREE.Mesh(
            new THREE.CylinderGeometry(1.25, 1.05, 0.28, 28), bronzeMat);
        pan.position.y = -1.55;
        g.add(pan);
        beamPivot.add(g);
        return g;
    }
    const supplyPan = makePan(-1);   // iron enters here
    const demandPan = makePan(1);    // coins enter here

    // ── instanced goods on the pans ──────────────────────────────────────
    const MAXI = 48;
    const ingots = new THREE.InstancedMesh(
        new THREE.BoxGeometry(0.62, 0.26, 0.36), ironMat, MAXI);
    const coins = new THREE.InstancedMesh(
        new THREE.CylinderGeometry(0.3, 0.3, 0.09, 20), goldMat, MAXI);
    supplyPan.add(ingots);
    demandPan.add(coins);

    const dummy = new THREE.Object3D();
    function layoutStack(inst, count, y0) {
        let i = 0;
        outer:
        for (let layer = 0; layer < 4; layer++) {
            const n = Math.min(count - i, 12 - layer * 2);
            for (let r = 0; r < n && i < count; r++, i++) {
                const cols = 6 - layer;
                dummy.position.set(
                    ((r % cols) - (cols - 1) / 2) * 0.68 + (layer % 2) * 0.3,
                    y0 + 0.18 + layer * 0.27,
                    (Math.floor(r / cols) - 1) * 0.44);
                dummy.rotation.y = (i % 3) * 0.06;
                dummy.updateMatrix();
                inst.setMatrixAt(i, dummy.matrix);
            }
            if (count <= i) break outer;
        }
        for (; i < MAXI; i++) {
            dummy.position.set(0, -50, 0);
            dummy.updateMatrix();
            inst.setMatrixAt(i, dummy.matrix);
        }
        inst.count = Math.max(count, 0);
        inst.instanceMatrix.needsUpdate = true;
    }

    // ── price ribbon ──────────────────────────────────────────────────────
    const RIBBON_N = 90;
    const history = [];
    let ribbon = null;
    const ribbonMat = new THREE.MeshBasicMaterial({
        color: GOLD_HI, transparent: true, opacity: 0.9, toneMapped: false });
    const headMat = new THREE.MeshBasicMaterial({ color: GOLD_HI, toneMapped: false });
    const head = new THREE.Mesh(new THREE.SphereGeometry(0.13, 16, 12), headMat);
    scene.add(head);

    function rebuildRibbon() {
        if (ribbon) { scene.remove(ribbon); ribbon.geometry.dispose(); }
        if (history.length < 3) return;
        const lo = Math.min(...history), hi = Math.max(...history);
        const span = Math.max(hi - lo, 10);
        const pts = history.map((p, i) => new THREE.Vector3(
            -7 + (i / (RIBBON_N - 1)) * 9,
            1.2 + ((p - lo) / span) * 5.2,
            -4.2));
        const curve = new THREE.CatmullRomCurve3(pts);
        ribbon = new THREE.Mesh(new THREE.TubeGeometry(curve, 110, 0.055, 8), ribbonMat);
        scene.add(ribbon);
        head.position.copy(pts[pts.length - 1]);
    }

    // ── trade particles ───────────────────────────────────────────────────
    const PARTS = 60;
    const partGeo = new THREE.TetrahedronGeometry(0.09);
    const particles = [];
    for (let i = 0; i < PARTS; i++) {
        const m = new THREE.Mesh(partGeo,
            new THREE.MeshBasicMaterial({
                color: i % 2 ? IRON : GOLD, transparent: true, toneMapped: false }));
        m.visible = false;
        m.userData.vel = new THREE.Vector3();
        m.userData.life = 0;
        scene.add(m);
        particles.push(m);
    }
    let particleCursor = 0;
    function burst(side, units) {
        if (reduced) return;
        const origin = side > 0
            ? new THREE.Vector3(-3.5, 3.0, 0)
            : new THREE.Vector3(3.5, 3.0, 0);
        for (let n = 0; n < Math.min(units * 3, 12); n++) {
            const p = particles[particleCursor++ % PARTS];
            p.visible = true;
            p.userData.life = 1;
            p.position.copy(origin).add(new THREE.Vector3(
                (Math.random() - .5) * .6, Math.random() * .5, (Math.random() - .5) * .6));
            p.userData.vel.set((Math.random() - .5) * .12,
                0.10 + Math.random() * .08, (Math.random() - .5) * .12);
        }
    }

    // ── camera controls (custom orbit: drag / wheel / pinch) ─────────────
    let yaw = 0.62, pitch = 0.42, radius = 13.5;
    let yawT = yaw, pitchT = pitch, radiusT = radius;
    let dragging = false, px = 0, py = 0, lastInteract = performance.now();

    function onDown(e) { dragging = true; px = e.clientX ?? e.touches?.[0]?.clientX; py = e.clientY ?? e.touches?.[0]?.clientY; poke(); }
    function onMove(e) {
        if (!dragging) return;
        const x = e.clientX ?? e.touches?.[0]?.clientX, y = e.clientY ?? e.touches?.[0]?.clientY;
        yawT += (x - px) * 0.0055;
        pitchT = Math.min(1.32, Math.max(0.12, pitchT + (y - py) * 0.004));
        px = x; py = y; poke();
    }
    function onUp() { dragging = false; }
    function onWheel(e) {
        e.preventDefault();
        radiusT = Math.min(24, Math.max(7, radiusT + e.deltaY * 0.012));
        poke();
    }
    function poke() { lastInteract = performance.now(); }

    container.addEventListener('pointerdown', onDown);
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    container.addEventListener('wheel', onWheel, { passive: false });
    container.addEventListener('touchstart', onDown, { passive: true });
    container.addEventListener('touchmove', onMove, { passive: true });
    container.addEventListener('touchend', onUp);

    // ── resize ────────────────────────────────────────────────────────────
    function resize() {
        const w = container.clientWidth, h = container.clientHeight;
        if (!w || !h) return;
        camera.aspect = w / h;
        camera.updateProjectionMatrix();
        renderer.setSize(w, h);
    }
    new ResizeObserver(resize).observe(container);
    resize();

    // ── per-frame update ──────────────────────────────────────────────────
    let sampleClock = 0, frame = 0;
    const clock = new THREE.Clock();

    function frameLoop() {
        requestAnimationFrame(frameLoop);
        if (document.hidden) return;
        const dt = Math.min(clock.getDelta(), 0.05);
        frame++;

        // idle auto-demo keeps the floor alive
        if (!reduced && performance.now() - lastInteract > 4000 && frame % 150 === 0) {
            const bias = exchange.S > 400 ? -1 : exchange.S < -400 ? 1 : (Math.random() < 0.5 ? 1 : -1);
            api.trade(bias, 1 + Math.floor(Math.random() * 4));
        }

        // camera easing
        yaw += (yawT - yaw) * 0.08;
        pitch += (pitchT - pitch) * 0.08;
        radius += (radiusT - radius) * 0.08;
        camera.position.set(
            radius * Math.sin(pitch) * Math.sin(yaw),
            radius * Math.cos(pitch),
            radius * Math.sin(pitch) * Math.cos(yaw));
        camera.lookAt(0, 3.2, 0);

        // beam tilt from pressure — the physical voice of supply & demand
        const tiltTarget = Math.max(-0.34, Math.min(0.34, exchange.S * 0.0011));
        beamPivot.rotation.z += (tiltTarget - beamPivot.rotation.z) * 0.06;

        layoutStack(ingots, Math.min(MAXI, Math.round(exchange.ingots)), -1.69);
        layoutStack(coins, Math.min(MAXI, Math.round(exchange.coins)), -1.73);

        core.intensity = 12 + Math.sin(performance.now() * 0.0021) * 2.5;

        // ribbon sampling
        if (++sampleClock % 10 === 0) {
            history.push(exchange.price());
            if (history.length > RIBBON_N) history.shift();
            rebuildRibbon();
        }

        // particles
        for (const p of particles) {
            if (!p.visible) continue;
            p.userData.life -= dt * 1.4;
            if (p.userData.life <= 0) { p.visible = false; continue; }
            p.userData.vel.y -= dt * 0.35;
            p.position.addScaledVector(p.userData.vel, dt * 60);
            p.rotation.x += dt * 6; p.rotation.y += dt * 5;
            p.material.opacity = p.userData.life;
        }

        renderer.render(scene, camera);
    }

    // ── external API ──────────────────────────────────────────────────────
    const offTrade = exchange.on(evt => { if (evt.dir !== 0) burst(evt.dir, evt.units); });

    const api = {
        trade(dir, units) { burst(dir, units); exchange.trade(dir, units); },
        dispose() {
            offTrade();
            container.removeEventListener('pointerdown', onDown);
            window.removeEventListener('pointermove', onMove);
            window.removeEventListener('pointerup', onUp);
            container.removeEventListener('wheel', onWheel);
            renderer.dispose();
            container.removeChild(renderer.domElement);
        },
    };

    frameLoop();
    return api;
}
