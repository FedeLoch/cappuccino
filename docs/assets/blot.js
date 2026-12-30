// The ink blot on the home page: strokes left in space, as on a 3D layer. It draws itself, then you can turn it.

const INK = [59, 58, 55];
const SHINE = [132, 128, 119];
const LINE = [86, 83, 77];
const CREAM = [241, 239, 232];
const SPARKLE = [250, 199, 117];
const PITCH = 0.14;
const DRAW_SECONDS = 2.2;
const TAU = Math.PI * 2;

let seed = 7;
const random = () => {
  seed = (seed * 16807) % 2147483647;
  return seed / 2147483647;
};

// The companion's own outline, as BLOT in web/companion.js: a start, then curves of two handles and an end.
const OUTLINE = [[0, -42], [24, -48, 36, -28, 40, -10], [50, 8, 42, 30, 22, 36], [8, 48, -18, 46, -30, 34], [-50, 30, -54, 0, -40, -14], [-38, -34, -18, -44, 0, -42]];
const UNIT = 46; // How many of the outline's units make one of the drawing's.
const SPOTS = 256;
/** How far the outline is from the middle in each direction. */
const reach = (() => {
  const found = new Array(SPOTS).fill(0);
  let [px, py] = OUTLINE[0];
  for (const [ax, ay, bx, by, x, y] of OUTLINE.slice(1)) {
    for (let i = 0; i <= 200; i++) {
      const t = i / 200, u = 1 - t;
      const at = (p, a, b, q) => u * u * u * p + 3 * u * u * t * a + 3 * u * t * t * b + t * t * t * q;
      const sx = at(px, ax, bx, x), sy = -at(py, ay, by, y);
      found[Math.floor(((Math.atan2(sy, sx) / TAU + 1) % 1) * SPOTS)] = Math.hypot(sx, sy) / UNIT;
    }
    [px, py] = [x, y];
  }
  // Rounder than on paper, as something with a body.
  return found.map((_, i) => [-4, -2, 0, 2, 4].reduce((sum, k) => sum + (found[(i + k + SPOTS) % SPOTS] || 0.95), 0) / 5);
})();
const edge = (angle) => {
  const at = ((angle / TAU + 1) % 1) * SPOTS;
  const i = Math.floor(at);
  return reach[i % SPOTS] + (reach[(i + 1) % SPOTS] - reach[i % SPOTS]) * (at - i);
};
/** A place on the blot, by how far around it is, 0 facing you, and how high, from -1 to 1. */
const skin = (around, high, lift = 0) => {
  const flat = Math.sqrt(Math.max(0, 1 - high * high));
  const [nx, ny, nz] = [Math.sin(around) * flat, high, Math.cos(around) * flat];
  // From the front it has the companion's outline. Toward you and away it bulges evenly.
  const side = Math.hypot(nx, ny);
  const far = 0.9 + (edge(Math.atan2(ny, nx)) - 0.9) * side * side + lift;
  return [nx * far, ny * far, nz * far, nx, ny, nz];
};

const strokes = [];
/** Adds a stroke through [at](t) for t in 0..1. Its hand wobbles a little and its ends thin out. */
function stroke(color, width, count, at, { ends = 0.35, wobble = 0.006, kind = "body" } = {}) {
  const phase = random() * TAU;
  const points = [];
  for (let i = 0; i <= count; i++) {
    const t = i / count;
    const [x, y, z, nx = 0, ny = 0, nz = 0] = at(t);
    const sway = Math.sin(t * 9 + phase) * wobble;
    const taper = ends + (1 - ends) * Math.pow(Math.sin(Math.PI * t), 0.45);
    points.push({ x: x + sway, y: y + sway * 0.6, z, nx, ny, nz, size: width * taper * (0.92 + 0.16 * random()) });
  }
  strokes.push({ color, points, kind });
}

function sketchBlot() {
  // One long line of ink, wound from the top to the bottom.
  const turns = 58;
  stroke(INK, 0.1, turns * 38, (t) => skin(-1 + t * turns * TAU, Math.cos(Math.PI * (0.02 + 0.96 * t)), -0.035), { ends: 0.85, wobble: 0.003 });
  // Where the light catches it, and a softer patch on its back, so you can see it turn.
  const mark = (color, width, around, sweep, high, fall) =>
    stroke(color, width, 26, (t) => skin(around + sweep * t, high - fall * t), { ends: 0.1, kind: "mark" });
  for (let i = 0; i < 9; i++) mark(SHINE, 0.022, -1.15 + i * 0.045 + random() * 0.05, 0.5 + random() * 0.25, 0.82 - i * 0.055, 0.05 + random() * 0.05);
  for (let i = 0; i < 8; i++) mark(LINE, 0.022, 2.5 + i * 0.05 + random() * 0.05, 0.5 + random() * 0.25, 0.3 - i * 0.055, 0.05 + random() * 0.05);
  // Its face.
  const face = (x, y, lift = 0.012) => skin(Math.asin(x), y, lift);
  for (const x of [-0.29, 0.29]) stroke(CREAM, 0.2, 5, (t) => face(x, 0.004 - 0.012 * t), { ends: 0.95, wobble: 0, kind: "face" });
  stroke(CREAM, 0.078, 22, (t) => face(-0.15 + 0.3 * t, -0.24 - 0.1 * Math.sin(Math.PI * t)), { ends: 0.85, wobble: 0, kind: "face" });
  // The drops that got away, and the dot that says it has an idea.
  const drop = (color, size, x, y, z) => stroke(color, size, 5, (t) => [x + 0.004 * t, y, z], { ends: 0.95, wobble: 0, kind: "loose" });
  drop(INK, 0.2, 1.02, 0.66, 0.2);
  drop(INK, 0.15, -1.04, -0.8, 0.28);
  drop(SPARKLE, 0.17, 0.86, 1.0, -0.12);
}

/** Small specks that let the paper through, so the strokes read as pencil. */
function grain() {
  const tile = document.createElement("canvas");
  tile.width = tile.height = 160;
  const context = tile.getContext("2d");
  for (let i = 0; i < 520; i++) {
    context.globalAlpha = 0.15 + random() * 0.45;
    context.fillRect(random() * 160, random() * 160, 0.7 + random() * 1.5, 0.7 + random() * 1.1);
  }
  return tile;
}

export function startBlot(canvas) {
  sketchBlot();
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
    const unit = Math.min(width, height) * 0.355;
    const layers = [[], [], [], []]; // Loose drops behind, the far side, the near side with what sits on it, and loose drops in front.
    let left = drawn * total;
    for (const { color, points, kind } of strokes) {
      if (left <= 1) break;
      let before = null;
      for (let i = 0; i < Math.min(points.length, left); i++) {
        const p = points[i];
        const x = p.x * cy + p.z * sy;
        const depth = p.z * cy - p.x * sy;
        const near = 5 / (5 - (depth * cp + p.y * sp));
        const spot = {
          x: width / 2 + x * unit * near,
          y: height * (0.5 + (still ? 0 : Math.sin(clock * 1.5) * 0.012)) - (p.y * cp - depth * sp) * unit * near,
          size: Math.max(0.6 * density, p.size * unit * near),
        };
        if (before) {
          const faces = (p.nz * cy - p.nx * sy) * cp + p.ny * sp;
          if (kind === "loose") {
            layers[depth < 0 ? 0 : 3].push([before, spot, `rgb(${color})`]);
          } else if (kind === "face" || kind === "mark") {
            // It narrows as it goes around the side.
            const shown = Math.min(1, faces * 2.6);
            if (faces > 0.03) layers[2].push([before, { ...spot, size: spot.size * shown }, `rgb(${color})`, true]);
          } else {
            // Light from above and to the left gives the ink its volume.
            const lit = Math.max(0, faces * 0.45 + p.ny * 0.5 - (p.nx * cy + p.nz * sy) * 0.5);
            const tint = color.map((value) => Math.round(value * (0.72 + 0.62 * lit)));
            layers[faces > 0 ? 2 : 1].push([before, spot, `rgb(${tint})`]);
          }
        }
        before = spot;
      }
      left -= points.length;
    }
    context.globalCompositeOperation = "source-over";
    context.clearRect(0, 0, width, height);
    context.lineCap = "round";
    for (const [from, to, tint, on] of layers.flat()) {
      // What sits on the ink never leaves its edge.
      context.globalCompositeOperation = on ? "source-atop" : "source-over";
      context.strokeStyle = tint;
      context.lineWidth = on ? to.size : (from.size + to.size) / 2;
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
