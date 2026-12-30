// The cup on the home page: strokes left in space, as on a 3D layer. It draws itself, then you can turn it.

const COCOA = [107, 66, 38];
const ESPRESSO = [42, 29, 22];
const ACCENT = [216, 90, 48];
const CARAMEL = [198, 134, 84];
const PAPER = [246, 239, 227];
const PITCH = 0.36;
const DRAW_SECONDS = 4.2;
const TAU = Math.PI * 2;

let seed = 7;
const random = () => {
  seed = (seed * 16807) % 2147483647;
  return seed / 2147483647;
};

/** The cup's radius at height [y], from a narrow foot at -0.6 to an open rim at 0.6. */
const radius = (y) => 0.44 + 0.42 * Math.pow((y + 0.6) / 1.2, 0.55);
/** A place on the cup's side. Angle 0 faces you. */
const side = (angle, y, lift = 0) => {
  const r = radius(y) + lift;
  return [Math.sin(angle) * r, y, Math.cos(angle) * r, Math.sin(angle), Math.cos(angle)];
};

const strokes = [];
/** Adds a stroke through [at](t) for t in 0..1. Its hand wobbles a little and its ends thin out. */
function stroke(color, width, count, at, { ends = 0.35, wobble = 0.006, under = false } = {}) {
  const phase = random() * TAU;
  const points = [];
  for (let i = 0; i <= count; i++) {
    const t = i / count;
    const [x, y, z, nx = 0, nz = 0] = at(t);
    const sway = Math.sin(t * 9 + phase) * wobble;
    const taper = ends + (1 - ends) * Math.pow(Math.sin(Math.PI * Math.min(1, Math.max(0, t))), 0.45);
    points.push({ x: x + sway, y: y + sway * 0.6, z, nx, nz, size: width * taper * (0.86 + 0.28 * random()) });
  }
  strokes.push({ color, points, under });
}

function sketchCup() {
  const ring = (color, width, y, r, from, turn, under = false) =>
    stroke(color, width, 72, (t) => {
      const angle = from + turn * t;
      return [Math.sin(angle) * r, y, Math.cos(angle) * r, Math.sin(angle), Math.cos(angle)];
    }, { under });
  // The rim goes around twice, as a hand does it.
  ring(ESPRESSO, 0.03, 0.6, radius(0.6), 2.4, TAU * 1.08);
  ring(COCOA, 0.014, 0.585, radius(0.6) - 0.045, 0.6, TAU * 1.03);
  ring(ESPRESSO, 0.026, -0.6, radius(-0.6), 1.2, TAU * 1.05);
  for (let i = 0; i < 12; i++) {
    const angle = (i / 12) * TAU + TAU / 24 * 1.02;
    if (Math.cos(angle) > 0.9) continue; // Room for the face.
    stroke(COCOA, i % 3 ? 0.013 : 0.022, 26, (t) => side(angle + (random() - 0.5) * 0.006, 0.6 - 1.2 * t));
  }
  // The handle, once outside and once inside.
  for (const [out, width] of [[0.44, 0.034], [0.32, 0.018]]) {
    stroke(ESPRESSO, width, 36, (t) => {
      const turn = Math.PI * t;
      const y = 0.36 * (out / 0.44) * Math.cos(turn) + 0.06;
      return [radius(y) - 0.02 + Math.sin(turn) * out, y, 0, 0, 0];
    });
  }
  // The coffee, with a heart poured on it.
  stroke(CARAMEL, 0.05, 150, (t) => {
    const angle = t * TAU * 4.2;
    const r = (radius(0.5) - 0.07) * (1 - 0.86 * t);
    return [Math.sin(angle) * r, 0.47, Math.cos(angle) * r];
  }, { ends: 0.7, wobble: 0.01 });
  for (const [scale, width] of [[0.0215, 0.085], [0.0145, 0.1], [0.007, 0.11]]) {
    stroke([255, 249, 238], width, 44, (t) => {
      const a = t * TAU;
      return [scale * 16 * Math.sin(a) ** 3, 0.49, -scale * (13 * Math.cos(a) - 5 * Math.cos(2 * a) - 2 * Math.cos(3 * a) - Math.cos(4 * a))];
    }, { ends: 0.9 });
  }
  // Shade, hatched on the side away from the light.
  for (let i = 0; i < 26; i++) {
    const angle = 0.95 + (i / 26) * 1.7;
    const top = 0.42 - random() * 0.12;
    stroke(COCOA, 0.016, 12, (t) => side(angle + 0.2 * t, top - (0.62 + 0.2 * Math.sin(i)) * t, 0.004), { ends: 0.15 });
  }
  // One sure sweep of color around it.
  stroke(ACCENT, 0.085, 110, (t) => side(-2.2 + t * 5.6, -0.4 + 0.12 * Math.sin(t * 7), 0.03), { ends: 0.2, wobble: 0.004 });
  // Its face, since everything here has one.
  for (const x of [-0.3, 0.3]) stroke(ESPRESSO, 0.085, 6, (t) => side(x, 0.2 - 0.05 * t, 0.012), { ends: 0.85, wobble: 0 });
  stroke(ESPRESSO, 0.034, 20, (t) => side(-0.15 + 0.3 * t, 0.04 - 0.065 * Math.sin(Math.PI * t), 0.012), { ends: 0.6, wobble: 0 });
  // The saucer.
  ring(ESPRESSO, 0.024, -0.64, 1.12, 0.4, TAU * 1.05, true);
  ring(COCOA, 0.013, -0.66, 0.98, 3.4, TAU * 0.8, true);
  // Steam, in three ribbons.
  [[-0.24, 0.1, 0.62], [0.05, -0.12, 0.85], [0.28, 0.14, 0.56]].forEach(([x, z, tall], i) => {
    stroke(i === 1 ? ACCENT : CARAMEL, 0.036, 40, (t) => [x + Math.sin(t * 6 + i) * 0.075, 0.68 + tall * t, z + Math.cos(t * 5 + i) * 0.075], { ends: 0.1 });
  });
}

/** Small specks that let the paper through, so the strokes read as pencil. */
function grain() {
  const tile = document.createElement("canvas");
  tile.width = tile.height = 160;
  const context = tile.getContext("2d");
  for (let i = 0; i < 2300; i++) {
    context.globalAlpha = 0.25 + random() * 0.6;
    context.fillRect(random() * 160, random() * 160, 0.7 + random() * 1.5, 0.7 + random() * 1.1);
  }
  return tile;
}

export function startCup(canvas) {
  sketchCup();
  const context = canvas.getContext("2d");
  const specks = context.createPattern(grain(), "repeat");
  const total = strokes.reduce((sum, { points }) => sum + points.length, 0);
  const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
  let drawn = still ? 1 : 0;
  let turned = 0; // What your hand has added to the turn.
  let push = 0;
  let clock = 0;
  let last = 0;
  let held = null;
  let running = false;

  function draw() {
    const box = canvas.getBoundingClientRect();
    if (!box.width) return;
    const density = Math.min(devicePixelRatio || 1, 2);
    const width = Math.round(box.width * density);
    const height = Math.round(box.height * density);
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    const yaw = (still ? -0.45 : -0.3 + Math.sin(clock * 0.42) * 0.62) + turned;
    const [cy, sy, cp, sp] = [Math.cos(yaw), Math.sin(yaw), Math.cos(PITCH), Math.sin(PITCH)];
    const unit = Math.min(width, height) * 0.345;
    const back = [];
    const front = [];
    let left = drawn * total;
    for (const { color, points, under } of strokes) {
      if (left <= 1) break;
      let before = null;
      for (let i = 0; i < Math.min(points.length, left); i++) {
        const p = points[i];
        const x = p.x * cy + p.z * sy;
        const depth = p.z * cy - p.x * sy;
        const near = 5 / (5 - (depth * cp + p.y * sp));
        const spot = {
          x: width / 2 + x * unit * near,
          y: height * 0.57 - (p.y * cp - depth * sp) * unit * near,
          size: Math.max(0.6 * density, p.size * unit * near),
        };
        // The cup hides the saucer behind it.
        if (before && !(under && depth < 0 && Math.abs(x) < 0.74)) {
          // Lines on the far side stay, faint, so you can see it's all there.
          const faces = p.nx || p.nz ? (p.nz * cy - p.nx * sy) * cp + 0.12 : 1;
          const clear = 0.15 + 0.85 * Math.min(1, Math.max(0, faces * 3.2));
          const tint = color.map((value, c) => Math.round(PAPER[c] + (value - PAPER[c]) * clear));
          (faces > 0 ? front : back).push([before, spot, `rgb(${tint})`]);
        }
        before = spot;
      }
      left -= points.length;
    }
    context.globalCompositeOperation = "source-over";
    context.clearRect(0, 0, width, height);
    context.lineCap = "round";
    for (const [from, to, tint] of [...back, ...front]) {
      context.strokeStyle = tint;
      context.lineWidth = (from.size + to.size) / 2;
      context.beginPath();
      context.moveTo(from.x, from.y);
      context.lineTo(to.x, to.y);
      context.stroke();
    }
    context.globalCompositeOperation = "destination-out";
    context.fillStyle = specks;
    context.fillRect(0, 0, width, height);
  }

  function frame(now) {
    if (!running) return;
    const step = Math.min(0.05, (now - last) / 1000);
    last = now;
    drawn = Math.min(1, drawn + step / DRAW_SECONDS);
    if (!held) {
      if (drawn > 0.6) clock += step;
      turned += push * step;
      push *= Math.exp(-2.2 * step);
      // Left alone, it comes back around to show its face.
      const home = Math.round(turned / TAU) * TAU;
      if (Math.abs(push) < 0.2) turned += (home - turned) * (1 - Math.exp(-0.5 * step));
    }
    draw();
    requestAnimationFrame(frame);
  }

  canvas.addEventListener("pointerdown", (event) => {
    held = { x: event.clientX, time: event.timeStamp };
    push = 0;
    canvas.setPointerCapture(event.pointerId);
  });
  canvas.addEventListener("pointermove", (event) => {
    if (!held) return;
    const move = (event.clientX - held.x) * 0.009;
    turned += move;
    push = Math.max(-7, Math.min(7, move / Math.max(0.008, (event.timeStamp - held.time) / 1000)));
    held = { x: event.clientX, time: event.timeStamp };
    if (!running) draw();
  });
  const release = () => (held = null);
  canvas.addEventListener("pointerup", release);
  canvas.addEventListener("pointercancel", release);

  if (still) {
    draw();
    addEventListener("resize", draw);
    return;
  }
  // It rests while it's off screen.
  new IntersectionObserver(([entry]) => {
    if (entry.isIntersecting === running) return;
    running = entry.isIntersecting;
    last = performance.now();
    if (running) requestAnimationFrame(frame);
  }).observe(canvas);
}
