// The ink blot on the home page: a body of wet ink that drips into a puddle. Drag to turn it, poke it and it wobbles.

const TAU = Math.PI * 2;
// The companion's own outline, as BLOT in web/companion.js: a start, then curves of two handles and an end.
const OUTLINE = [[0, -42], [24, -48, 36, -28, 40, -10], [50, 8, 42, 30, 22, 36], [8, 48, -18, 46, -30, 34], [-50, 30, -54, 0, -40, -14], [-38, -34, -18, -44, 0, -42]];
const UNIT = 46; // How many of the outline's units make one of the model's.
const WAVES = 10;
const FLOOR = -1.42;
const GRAVITY = 4.6;
const DRIPS = 3;
const SPLASHES = 5;
const PERIOD = 5.4; // Seconds from one drop to the next in the same place.
const HANG = 0.56; // The share of that a drop takes to swell, and then to let go.
const LET_GO = 0.68;
const GROW_SECONDS = 1.3;

/** The outline's distance from the middle by angle, as a few waves: the mean, then a cosine and a sine of each. */
function outlineWaves() {
  const spots = 256;
  const reach = new Array(spots).fill(0);
  let [px, py] = OUTLINE[0];
  for (const [ax, ay, bx, by, x, y] of OUTLINE.slice(1)) {
    for (let i = 0; i <= 300; i++) {
      const t = i / 300, u = 1 - t;
      const at = (p, a, b, q) => u * u * u * p + 3 * u * u * t * a + 3 * u * t * t * b + t * t * t * q;
      const sx = at(px, ax, bx, x), sy = -at(py, ay, by, y);
      reach[Math.floor(((Math.atan2(sy, sx) / TAU + 1) % 1) * spots)] = Math.hypot(sx, sy) / UNIT;
    }
    [px, py] = [x, y];
  }
  const found = reach.map((r, i) => [(i + 0.5) / spots * TAU, r]).filter(([, r]) => r);
  const mean = (weigh) => found.reduce((sum, [angle, r]) => sum + r * weigh(angle), 0) / found.length;
  return Array.from({ length: WAVES }, (_, k) => (k ? [2 * mean((a) => Math.cos(k * a)), 2 * mean((a) => Math.sin(k * a))] : [mean(() => 1), 0])).flat();
}

const VERTEX = "attribute vec2 at; void main() { gl_Position = vec4(at, 0.0, 1.0); }";
const FRAGMENT = `
precision highp float;
uniform vec2 size;
uniform float yaw, clock, grown, squash, blink, ripple;
uniform vec2 waves[${WAVES}];
uniform vec4 drops[${DRIPS}];   // Where each hangs or falls, and its radius.
uniform vec4 necks[${DRIPS}];   // Where the thread that holds it starts, and how thick it is.
uniform vec4 splashes[${SPLASHES}];

const vec3 INK = vec3(0.172, 0.170, 0.164);
const vec3 CREAM = vec3(0.945, 0.937, 0.910);
const vec3 SPARKLE = vec3(0.980, 0.780, 0.459);

float join(float a, float b, float k) {
  float h = max(k - abs(a - b), 0.0) / k;
  return min(a, b) - h * h * k * 0.25;
}

// Into the body's own space, which turns, and squashes when poked.
vec3 turned(vec3 p) {
  p.y -= 0.02 * sin(clock * 1.5);
  p /= vec3(1.0 + squash * 0.5, 1.0 - squash, 1.0 + squash * 0.5) * max(grown, 0.001);
  float c = cos(yaw), s = sin(yaw);
  return vec3(p.x * c - p.z * s, p.y, p.x * s + p.z * c);
}

float body(vec3 q) {
  float far = length(q);
  vec3 way = q / max(far, 0.001);
  float angle = atan(way.y, way.x);
  float edge = waves[0].x;
  for (int k = 1; k < ${WAVES}; k++) edge += waves[k].x * cos(float(k) * angle) + waves[k].y * sin(float(k) * angle);
  // From the front it has the companion's outline. Toward you and away it bulges evenly.
  float side = dot(way.xy, way.xy);
  float radius = mix(0.88, edge, side * side);
  // Wet ink never holds quite still.
  radius += 0.012 * sin(way.y * 5.0 + clock * 1.3) * sin(way.x * 4.0 - clock * 0.9) * cos(way.z * 4.0 + clock);
  return (far - radius) * 0.8;
}

float thread(vec3 p, vec3 a, vec3 b, float r) {
  vec3 pa = p - a, ba = b - a;
  float h = clamp(dot(pa, ba) / max(dot(ba, ba), 0.0001), 0.0, 1.0);
  // Thinnest in the middle, as it's about to break.
  return length(pa - ba * h) - r * (0.45 + 2.2 * (h - 0.5) * (h - 0.5));
}

float puddle(vec3 p) {
  vec3 q = p - vec3(0.02, ${FLOOR.toFixed(2)}, 0.05);
  float angle = atan(q.z, q.x);
  float around = length(q.xz);
  float wide = (0.62 + 0.05 * sin(angle * 2.0 + 0.6) + 0.035 * sin(angle * 3.0 + 2.0) + 0.02 * sin(angle * 5.0)) * (0.35 + 0.65 * grown);
  float high = 0.05 * sqrt(max(0.0, 1.0 - around * around / (wide * wide)));
  high += 0.016 * ripple * sin(around * 26.0 - clock * 15.0) * smoothstep(wide, wide * 0.4, around);
  float above = max(abs(q.y) - high, 0.0);
  float beyond = max(around - wide, 0.0);
  return (length(vec2(above, beyond)) - 0.012) * 0.75;
}

float sparkle(vec3 q) { return length(q - vec3(0.86, 0.99 + 0.03 * sin(clock * 1.7), -0.12)) - 0.085; }

float ink(vec3 p) {
  vec3 q = turned(p);
  float d = body(q);
  // The drops that got away stay around it.
  d = min(d, length(q - vec3(1.02, 0.62 + 0.03 * sin(clock * 1.2 + 1.0), 0.2)) - 0.1);
  d = min(d, length(q - vec3(-1.05, -0.62 + 0.03 * sin(clock * 1.4), 0.28)) - 0.075);
  float pool = puddle(p);
  for (int i = 0; i < ${DRIPS}; i++) {
    vec4 drop = drops[i];
    if (drop.w <= 0.0) continue;
    float each = length(p - drop.xyz) - drop.w;
    if (necks[i].w > 0.0) each = join(each, thread(p, necks[i].xyz, drop.xyz, necks[i].w), 0.07);
    d = join(d, each, 0.16);
    pool = join(pool, each, 0.09);
  }
  for (int i = 0; i < ${SPLASHES}; i++) {
    if (splashes[i].w > 0.0) pool = join(pool, length(p - splashes[i].xyz) - splashes[i].w, 0.05);
  }
  return min(d, pool);
}

float scene(vec3 p) { return min(ink(p), sparkle(turned(p))); }

vec3 facing(vec3 p) {
  vec2 e = vec2(0.004, -0.004);
  return normalize(e.xyy * scene(p + e.xyy) + e.yyx * scene(p + e.yyx) + e.yxy * scene(p + e.yxy) + e.xxx * scene(p + e.xxx));
}

// The companion's own face, painted on the front, so it goes around with it.
float face(vec3 q, float soft) {
  if (q.z < 0.0) return 0.0;
  vec2 eye = (vec2(abs(q.x) - 0.283, q.y + 0.043)) / vec2(1.0, mix(0.14, 1.0, blink));
  float d = length(eye) - 0.098;
  vec2 m = q.xy - vec2(0.0, -0.283);
  float angle = atan(m.x, -m.y);
  float reach = 1.047;
  float smile = abs(angle) < reach ? abs(length(m) - 0.163) : length(vec2(abs(m.x), m.y) - 0.163 * vec2(sin(reach), -cos(reach)));
  d = min(d, smile - 0.038);
  return (1.0 - smoothstep(-soft, soft, d)) * smoothstep(0.02, 0.14, q.z);
}

void main() {
  vec2 uv = (gl_FragCoord.xy * 2.0 - size) / min(size.x, size.y);
  const float tilt = 0.15;
  mat2 lean = mat2(cos(tilt), -sin(tilt), sin(tilt), cos(tilt));
  vec3 from = vec3(0.0, 0.0, 6.4);
  vec3 way = normalize(vec3(uv * 1.46, -6.4));
  from.yz = lean * from.yz;
  way.yz = lean * way.yz;
  from.y -= 0.18;
  float pixel = 1.46 * 2.0 / min(size.x, size.y) / 6.4;

  // Nothing is outside this ball.
  vec3 middle = vec3(0.0, -0.18, 0.0);
  float near = dot(middle - from, way);
  float miss = length(middle - from - way * near);
  if (miss > 1.7) { gl_FragColor = vec4(0.0); return; }
  float reach = sqrt(1.7 * 1.7 - miss * miss);
  float t = near - reach, closest = 1e9, best = t;
  for (int i = 0; i < 72; i++) {
    float d = scene(from + way * t);
    float share = d / (t * pixel);
    if (share < closest) { closest = share; best = t; }
    if (share < 0.25 || t > near + reach) break;
    t += d;
  }
  // The edge is as soft as one pixel.
  float cover = 1.0 - smoothstep(0.25, 1.25, closest);
  if (cover <= 0.0) { gl_FragColor = vec4(0.0); return; }

  vec3 p = from + way * best;
  vec3 n = facing(p);
  vec3 q = turned(p);
  vec3 light = normalize(vec3(-0.55, 0.85, 0.6));
  float lit = max(0.0, dot(n, light) * 0.5 + 0.5);
  float rim = pow(1.0 - max(0.0, -dot(n, way)), 3.0);
  vec3 shine = reflect(way, n);
  vec3 color;
  if (sparkle(q) < ink(p)) {
    color = SPARKLE * (0.82 + 0.26 * lit);
  } else {
    color = INK * (0.62 + 0.75 * lit * lit);
    // The paper all around bounces into its edges.
    color += vec3(0.30, 0.25, 0.20) * rim * (0.35 + 0.65 * smoothstep(-0.6, 0.6, -n.y));
    float marked = body(q) < 0.02 ? face(q, best * pixel * 1.2) : 0.0;
    color = mix(color, CREAM * (0.86 + 0.16 * lit), marked);
    // A window's soft reflection, and a small glint under it. The puddle only takes light from above.
    float window = smoothstep(0.945, 0.985, dot(shine, normalize(vec3(-0.62, 0.72, 0.52))));
    float glint = smoothstep(0.990, 0.997, dot(shine, normalize(vec3(-0.92, 0.36, 0.42))));
    float still = p.y < -1.3 ? 0.0 : 1.0;
    color += (vec3(0.50, 0.48, 0.44) * window + vec3(0.42, 0.40, 0.37) * glint) * (1.0 - marked) * still;
  }
  // A little tooth, so it sits on the same paper as the page.
  float tooth = fract(sin(dot(floor(gl_FragCoord.xy), vec2(12.9898, 78.233))) * 43758.5453);
  color += (tooth - 0.5) * 0.022;
  gl_FragColor = vec4(clamp(color, 0.0, 1.0) * cover, cover);
}`;

const chance = (n) => {
  const x = Math.sin(n * 127.1) * 43758.5453;
  return x - Math.floor(x);
};
const ease = (t) => t * t * (3 - 2 * t);

/** Everything that drips at one moment: the drops, the threads they hang from, and what they splash. */
function dripping(clock) {
  const drops = new Float32Array(DRIPS * 4);
  const necks = new Float32Array(DRIPS * 4);
  const splashes = new Float32Array(SPLASHES * 4);
  let ripple = 0;
  for (let i = 0; i < DRIPS; i++) {
    // Nothing drips until it has grown.
    const passed = (clock - GROW_SECONDS) / PERIOD - i / DRIPS;
    if (passed < 0) continue;
    const turn = Math.floor(passed);
    const share = passed - turn;
    const luck = chance(turn * DRIPS + i + 1);
    const x = (i - (DRIPS - 1) / 2) * 0.36 + (luck - 0.5) * 0.18;
    const z = 0.12 + 0.16 * chance(turn * 7 + i);
    const under = -Math.sqrt(0.83 - x * x);
    const full = 0.072 + 0.028 * luck;
    const put = (y, r, neck) => {
      drops.set([x, y, z, r], i * 4);
      necks.set([x * 0.94, under + 0.12, z * 0.9, neck], i * 4);
    };
    const hung = under - 0.13;
    const low = under - 0.33;
    const fall = (share - LET_GO) * PERIOD;
    const lands = Math.sqrt((low - FLOOR) * 2 / GRAVITY);
    if (share < HANG) {
      const s = ease(share / HANG);
      put(under + 0.14 + (hung - under - 0.14) * s, full * (0.55 + 0.45 * s), 0.055);
    } else if (share < LET_GO) {
      const s = (share - HANG) / (LET_GO - HANG);
      put(hung + (low - hung) * s * s, full, 0.055 * (1 - s) ** 1.2);
    } else if (fall < lands) {
      put(low - GRAVITY * fall * fall / 2, full, 0);
    } else {
      const since = fall - lands;
      ripple = Math.max(ripple, Math.exp(-since * 3.2) * Math.min(1, since * 12));
      const flight = 0.5;
      if (since < flight) {
        for (let k = 0; k < SPLASHES; k++) {
          const angle = (k + luck) / SPLASHES * TAU;
          const speed = 0.35 + 0.3 * chance(k + turn * 5);
          const up = 0.75 + 0.5 * chance(k * 3 + turn);
          const y = FLOOR + 0.05 + up * since - GRAVITY * since * since / 2;
          splashes.set([x + Math.cos(angle) * speed * since, y, z + Math.sin(angle) * speed * since, 0.05 * (1 - since / flight)], k * 4);
        }
      }
    }
  }
  return { drops, necks, splashes, ripple };
}

/** The same blot, flat, where 3D isn't available. */
function drawFlat(canvas) {
  const context = canvas.getContext("2d");
  const side = canvas.width = canvas.height = 800;
  context.translate(side / 2, side / 2);
  context.scale(side / 124, side / 124);
  context.fillStyle = "#2c2c2a";
  context.beginPath();
  context.moveTo(...OUTLINE[0]);
  for (const curve of OUTLINE.slice(1)) context.bezierCurveTo(...curve);
  context.fill();
  const dot = (x, y, r) => {
    context.beginPath();
    context.arc(x, y, r, 0, TAU);
    context.fill();
  };
  dot(46, -34, 5);
  dot(-48, 38, 4);
  context.fillStyle = context.strokeStyle = "#f1efe8";
  dot(-13, 2, 4.5);
  dot(13, 2, 4.5);
  context.lineWidth = 3.5;
  context.lineCap = "round";
  context.beginPath();
  context.arc(0, 12, 7.5, Math.PI / 6, Math.PI * 5 / 6);
  context.stroke();
}

function prepare(canvas) {
  const gl = canvas.getContext("webgl", { alpha: true, premultipliedAlpha: true, antialias: false });
  if (!gl) return null;
  const program = gl.createProgram();
  for (const [kind, source] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, FRAGMENT]]) {
    const shader = gl.createShader(kind);
    gl.shaderSource(shader, source);
    gl.compileShader(shader);
    gl.attachShader(program, shader);
  }
  gl.linkProgram(program);
  if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
    console.warn("The ink blot can't be drawn here.", gl.getAttachedShaders(program).map((each) => gl.getShaderInfoLog(each)).join(" "));
    return null;
  }
  gl.useProgram(program);
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer());
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
  const corner = gl.getAttribLocation(program, "at");
  gl.enableVertexAttribArray(corner);
  gl.vertexAttribPointer(corner, 2, gl.FLOAT, false, 0, 0);
  const spots = new Map();
  const at = (name) => {
    if (!spots.has(name)) spots.set(name, gl.getUniformLocation(program, name));
    return spots.get(name);
  };
  gl.uniform2fv(at("waves"), outlineWaves());
  return { gl, at };
}

/** Starts it on [canvas]. With motion turned down it holds still at [restAt] seconds, and still turns by hand. */
export function startBlot(canvas, { restAt = 6.4 } = {}) {
  const still = matchMedia("(prefers-reduced-motion: reduce)").matches;
  const ready = prepare(canvas);
  if (!ready) {
    // A canvas that was asked for 3D can't go back to 2D.
    const flat = canvas.cloneNode();
    canvas.replaceWith(flat);
    drawFlat(flat);
    return;
  }
  const { gl, at } = ready;
  let clock = still ? restAt : 0;
  let turned = 0; // What your hand has added to the turn.
  let push = 0;
  let squash = 0;
  let bounce = 0;
  let detail = 1;
  let slow = 0;
  let last = 0;
  let held = null;
  let running = false;

  function draw() {
    const box = canvas.getBoundingClientRect();
    if (!box.width) return;
    const density = Math.min(devicePixelRatio || 1, 2) * detail;
    const width = Math.round(box.width * density);
    const height = Math.round(box.height * density);
    if (canvas.width !== width || canvas.height !== height) {
      canvas.width = width;
      canvas.height = height;
    }
    gl.viewport(0, 0, width, height);
    gl.uniform2f(at("size"), width, height);
    gl.uniform1f(at("clock"), clock);
    gl.uniform1f(at("yaw"), -((still ? 0.18 : Math.sin(clock * 0.42) * 0.42) + turned));
    // It swells up from a drop, a little too far, and settles.
    const g = Math.min(1, clock / GROW_SECONDS);
    gl.uniform1f(at("grown"), 1 + 2.2 * (g - 1) ** 3 + 1.2 * (g - 1) ** 2);
    gl.uniform1f(at("squash"), squash);
    const lid = clock % 4.2;
    gl.uniform1f(at("blink"), !still && lid > 4.05 ? 0 : 1);
    const { drops, necks, splashes, ripple } = dripping(clock);
    gl.uniform4fv(at("drops"), drops);
    gl.uniform4fv(at("necks"), necks);
    gl.uniform4fv(at("splashes"), splashes);
    gl.uniform1f(at("ripple"), ripple);
    gl.drawArrays(gl.TRIANGLES, 0, 3);
  }

  function frame(now) {
    if (!running) return;
    const passed = (now - last) / 1000;
    const step = Math.min(0.05, passed);
    last = now;
    // A slower device gets fewer pixels, so it stays smooth.
    slow = passed > 0.024 && passed < 0.2 ? slow + 1 : Math.max(0, slow - 0.5);
    if (slow > 20 && detail > 0.4) {
      detail *= 0.8;
      slow = 0;
    }
    clock += step;
    bounce += (-140 * squash - 7 * bounce) * step;
    squash += bounce * step;
    if (!held) {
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
    if (!still) bounce += 1.3;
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
