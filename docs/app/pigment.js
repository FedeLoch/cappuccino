// Color as paint and as light, as Pigment.kt: pigments that mix as they do on a palette, a color
// space whose lightness matches what you see, and how a color looks lit and in shadow. Colors are
// "#RRGGBB" strings.

const CYAN = [0.944, 0.965, 1, 1, 1, 0.605, 0.019, 0.012];
const MAGENTA = [1, 1, 0.743, 0.012, 0.012, 0.418, 0.982, 1];
const YELLOW = [0.012, 0.012, 0.281, 0.894, 1, 1, 0.956, 0.943];
const RED = [0.053, 0.031, 0.012, 0.012, 0.012, 0.377, 1, 1];
const GREEN = [0.012, 0.012, 0.234, 1, 1, 0.566, 0.03, 0.012];
const BLUE = [1, 1, 0.699, 0.092, 0.012, 0.012, 0.028, 0.036];
const BAND_TO_RGB = [
  [0.0191, 0.0573, -0.1138, -0.2797, -0.0253, 0.5604, 0.6472, 0.1348],
  [-0.0161, -0.0672, 0.08, 0.3797, 0.4739, 0.1889, -0.0289, -0.0103],
  [0.1153, 0.6345, 0.3413, 0.0085, -0.0539, -0.0347, -0.0096, -0.0015],
];

const clamp = (value, low = 0, high = 1) => Math.min(high, Math.max(low, value));
const channels = (hex) => [1, 3, 5].map((at) => parseInt(hex.slice(at, at + 2), 16) / 255);
const bytes = (rgb) => rgb.map((value) => Math.floor(clamp(value) * 255 + 0.5));
const packed = (rgb) => `#${bytes(rgb).map((value) => value.toString(16).padStart(2, "0")).join("")}`.toUpperCase();

// How much of each band of light a linear color reflects.
function bands(c) {
  const least = Math.min(...c);
  const [r, g, b] = c.map((value) => value - least);
  const cyan = Math.min(g, b);
  const magenta = Math.min(r, b);
  const yellow = Math.min(r, g);
  return CYAN.map((_, i) => clamp(
    least + cyan * CYAN[i] + magenta * MAGENTA[i] + yellow * YELLOW[i]
      + (r - magenta - yellow) * RED[i] + (g - cyan - yellow) * GREEN[i] + (b - cyan - magenta) * BLUE[i], 0.004, 1));
}

const fromBands = (s) => BAND_TO_RGB.map((row) => row.reduce((sum, weight, i) => sum + weight * s[i], 0));

// Mixes two colors as paint, t of the way to the second: blue and yellow make green, not gray.
export function mixPigment(from, to, t) {
  const a = channels(from).map((v) => Math.pow(v, 2.2));
  const b = channels(to).map((v) => Math.pow(v, 2.2));
  const weight = (c) => Math.sqrt(Math.max(0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2], 0.01));
  const wa = (1 - t) * (1 - t) * weight(a);
  const wb = t * t * weight(b);
  const share = wb / Math.max(wa + wb, 1e-6);
  const sa = bands(a);
  const sb = bands(b);
  const mixed = fromBands(sa.map((_, i) => {
    const k = (1 - share) * (1 - sa[i]) ** 2 / (2 * sa[i]) + share * (1 - sb[i]) ** 2 / (2 * sb[i]);
    return 1 + k - Math.sqrt(k * k + 2 * k);
  }));
  const ra = fromBands(sa);
  const rb = fromBands(sb);
  return packed(mixed.map((value, i) => Math.pow(Math.max(0, value + (1 - share) * (a[i] - ra[i]) + share * (b[i] - rb[i])), 1 / 2.2)));
}

// What two paints make: the mix across, and the same with white above and with a dark below.
export function mixGrid(from, to, steps = 7) {
  const middle = Array.from({ length: steps }, (_, i) => mixPigment(from, to, i / (steps - 1)));
  return [
    middle.map((value) => mixPigment(value, "#FFFFFF", 0.45)),
    middle,
    middle.map((value) => mixPigment(value, "#1B1620", 0.3)),
  ];
}

// --- OKLCH: lightness from 0 to 1 as the eye sees it, chroma, and hue in radians ----------------

const toLinear = (v) => (v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4));
const fromLinear = (v) => (v <= 0.0031308 ? v * 12.92 : 1.055 * Math.pow(v, 1 / 2.4) - 0.055);

export function toOklch(color) {
  const [r, g, b] = channels(color).map(toLinear);
  const l = Math.cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b);
  const m = Math.cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b);
  const s = Math.cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b);
  const x = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s;
  const y = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s;
  return [0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s, Math.hypot(x, y), Math.atan2(y, x)];
}

function oklchLinear(light, chroma, hue) {
  const a = chroma * Math.cos(hue);
  const b = chroma * Math.sin(hue);
  const l = (light + 0.3963377774 * a + 0.2158037573 * b) ** 3;
  const m = (light - 0.1055613458 * a - 0.0638541728 * b) ** 3;
  const s = (light - 0.0894841775 * a - 1.2914855480 * b) ** 3;
  return [
    4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
  ];
}

// The strongest chroma a screen can show at this lightness and hue.
export function mostChroma(light, hue) {
  let low = 0;
  let high = 0.4;
  for (let i = 0; i < 14; i++) {
    const middle = (low + high) / 2;
    if (oklchLinear(light, middle, hue).every((v) => v >= -0.0005 && v <= 1.0005)) low = middle;
    else high = middle;
  }
  return low;
}

export function fromOklch(light, chroma, hue) {
  // The edge of what a screen shows dips near pure blue, so a color that already fits stays as it is.
  const asked = oklchLinear(light, chroma, hue);
  const fits = asked.every((v) => v >= -0.002 && v <= 1.002);
  const c = fits ? asked : oklchLinear(light, Math.min(chroma, mostChroma(light, hue)), hue);
  return packed(c.map((v) => fromLinear(Math.max(0, v))));
}

// --- Light on a color ---------------------------------------------------------------------------

// Each kind of light: its name, how it behaves, its key color, and what fills the shadows.
export const LIGHT_MOODS = [
  ["Daylight", "Slightly warm light, cool blue shadows.", [1, 0.96, 0.86], [0.14, 0.18, 0.27]],
  ["Golden hour", "Orange light, and shadows that turn violet.", [1.05, 0.7, 0.36], [0.13, 0.12, 0.26]],
  ["Overcast", "Soft light from everywhere, with gentle shadows.", [0.55, 0.58, 0.62], [0.3, 0.33, 0.37]],
  ["Moonlight", "Dim blue light. Colors lose their strength.", [0.26, 0.36, 0.58], [0.02, 0.035, 0.09]],
  ["Candlelight", "Deep orange light that falls into warm darks.", [0.95, 0.48, 0.15], [0.05, 0.02, 0.025]],
  ["Neon", "Pink light against a cyan fill.", [1, 0.22, 0.62], [0.02, 0.15, 0.24]],
].map(([name, about, key, fill]) => ({ name, about, key, fill }));

export const LIGHT_STEPS = ["Highlight", "Light", "Halftone", "Shadow", "Reflected", "Cast"];

const lit = (local, mood, key, fill, shine = 0) => local.map((value, i) =>
  fromLinear(clamp(value * (mood.key[i] * key + mood.fill[i] * fill) + mood.key[i] * shine)));

// Pure black or a pure primary can't take a colored light, so paint is never quite pure.
const localColor = (color) => channels(color).map((v) => 0.02 + 0.95 * toLinear(v));

// A color under a light, from its highlight to the shadow it casts, as LIGHT_STEPS names them.
export function lightSteps(color, mood) {
  const local = localColor(color);
  return [[1, 1, 0.45], [1, 1], [0.42, 1], [0.02, 0.75], [0.07, 1.35], [0, 0.4]]
    .map(([key, fill, shine]) => packed(lit(local, mood, key, fill, shine)));
}

function smooth(low, high, value) {
  const t = clamp((value - low) / (high - low));
  return t * t * (3 - 2 * t);
}

// A ball of a color under a light from the upper left, as an ImageData size pixels on each side.
export function lightBall(color, mood, size) {
  const image = new ImageData(size, size);
  const local = localColor(color);
  const ground = [0.42, 0.4, 0.38];
  const radius = size * 0.33;
  for (let index = 0; index < size * size; index++) {
    const x = (index % size + 0.5 - size * 0.46) / radius;
    const y = (Math.floor(index / size) + 0.5 - size * 0.45) / radius;
    const reach = x * x + y * y;
    // The shadow lies on the table, away from the light, darkest where the ball touches it.
    const shadow = 1 - smooth(0.35, 1.15, Math.hypot((x - 0.55) / 1.25, (y - 1) / 0.34));
    let shown = lit(ground, mood, 0.8 * (1 - shadow), 1 - 0.5 * shadow);
    if (reach < 1.03) {
      const z = Math.sqrt(Math.max(0, 1 - reach));
      const facing = x * -0.52 + y * -0.62 + z * 0.59;
      const half = Math.max(0, x * -0.29 + y * -0.35 + z * 0.89);
      const ball = lit(local, mood, smooth(-0.06, 1, facing) * 1.02, 0.75 + Math.max(0, y) * 0.6, Math.pow(half, 46) * 0.6);
      const table = shown;
      const t = clamp((reach - 0.97) / 0.06);
      shown = ball.map((value, i) => value + (table[i] - value) * t);
    }
    image.data.set([...bytes(shown), 255], index * 4);
  }
  return image;
}
