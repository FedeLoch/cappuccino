// The built-in brushes, as BrushKind in app/src/main/java/art/cappuccino/paint/Model.kt defines
// them. Keep the two in step until step 3 shares the Kotlin model with the web.

import { TIP_SIZE, shapeTip, turnedTip } from "./tips.js";

// String.hashCode from Java, which seeds each brush preview's randomness.
export function javaHash(text) {
  let hash = 0;
  for (let i = 0; i < text.length; i++) hash = (Math.imul(hash, 31) + text.charCodeAt(i)) | 0;
  return hash;
}

// java.util.Random, so the generated tips come out the same as on Android.
export class JavaRandom {
  constructor(seed) {
    this.seed = (BigInt.asUintN(64, BigInt(seed)) ^ 0x5DEECE66Dn) & ((1n << 48n) - 1n);
  }
  next(bits) {
    this.seed = (this.seed * 0x5DEECE66Dn + 0xBn) & ((1n << 48n) - 1n);
    const value = Number(this.seed >> BigInt(48 - bits));
    return value >= 2 ** (bits - 1) && bits === 32 ? value - 2 ** 32 : value;
  }
  nextFloat() {
    return this.next(24) / (1 << 24);
  }
  nextBoolean() {
    return this.next(1) !== 0;
  }
  // Collections.shuffle(list, random), as Kotlin's shuffled(random) uses.
  shuffled(items) {
    const list = [...items];
    for (let i = list.length - 1; i > 0; i--) {
      const j = this.nextInt(i + 1);
      [list[i], list[j]] = [list[j], list[i]];
    }
    return list;
  }
  nextInt(bound) {
    if ((bound & -bound) === bound) return Number((BigInt(bound) * BigInt(this.next(31))) >> 31n);
    let bits, value;
    do {
      bits = this.next(31);
      value = bits % bound;
    } while (bits - value + (bound - 1) >= 2 ** 31);
    return value;
  }
}

function spongeTip() {
  const random = new JavaRandom(11);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let n = 0; n < 420; n++) {
    const x = random.nextInt(TIP_SIZE);
    const y = random.nextInt(TIP_SIZE);
    const radius = 1 + random.nextInt(4);
    for (let dy = -radius; dy <= radius; dy++) {
      for (let dx = -radius; dx <= radius; dx++) {
        const px = x + dx;
        const py = y + dy;
        if (px >= 0 && px < TIP_SIZE && py >= 0 && py < TIP_SIZE && dx * dx + dy * dy <= radius * radius) {
          tip[py * TIP_SIZE + px] = 255;
        }
      }
    }
  }
  return tip;
}

function dryBrushTip() {
  const random = new JavaRandom(23);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  let row = 0;
  while (row < TIP_SIZE) {
    const thickness = 1 + random.nextInt(3);
    const start = random.nextInt(24);
    const end = TIP_SIZE - random.nextInt(24);
    for (let y = row; y < Math.min(TIP_SIZE, row + thickness); y++) {
      for (let x = start; x < end; x++) {
        if (random.nextInt(9) !== 0) tip[y * TIP_SIZE + x] = 255;
      }
    }
    row += thickness + 1 + random.nextInt(3);
  }
  return tip;
}

// A loaded flat bristle brush, as acrylicTip() in Model.kt.
function acrylicTip() {
  const random = new JavaRandom(31);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let y = 0; y < TIP_SIZE; y++) {
    const v = y / (TIP_SIZE - 1) * 2 - 1;
    const half = Math.trunc(Math.sqrt(1 - v * v * 0.85) * TIP_SIZE / 2);
    const start = TIP_SIZE / 2 - half + random.nextInt(24);
    const end = TIP_SIZE / 2 + half - random.nextInt(24);
    // Some bristles carry no paint and some only a little, so streaks show along the stroke.
    const load = random.nextInt(10);
    if (load < 2) continue;
    for (let x = start; x < end; x++) {
      if (random.nextInt(load < 4 ? 2 : 16) !== 0) tip[y * TIP_SIZE + x] = 255;
    }
  }
  return tip;
}

// A drier load that skips over the canvas, as dryAcrylicTip() in Model.kt.
function dryAcrylicTip() {
  const random = new JavaRandom(37);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  let y = 0;
  while (y < TIP_SIZE) {
    const thickness = 2 + random.nextInt(3);
    let x = random.nextInt(12);
    const end = TIP_SIZE - random.nextInt(12);
    while (x < end) {
      const run = 4 + random.nextInt(18);
      const painted = random.nextInt(10) < 7;
      for (let row = y; row < Math.min(TIP_SIZE, y + thickness); row++) {
        for (let column = x; column < Math.min(end, x + run); column++) {
          if (painted && random.nextInt(7) !== 0) tip[row * TIP_SIZE + column] = 255;
        }
      }
      x += run;
    }
    y += thickness + random.nextInt(2);
  }
  return tip;
}

// Tips for the illustrator brushes, as in Model.kt. Whole-number math only, so both make the very
// same textures. Each pixel is measured from the tip's middle: dx and dy run from -127 to 127.
const TIP_EDGE = 127 * 127;

function roundTip(seed, paint) {
  const random = new JavaRandom(seed);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let y = 0; y < TIP_SIZE; y++) {
    for (let x = 0; x < TIP_SIZE; x++) {
      const dx = x * 2 - 127;
      const dy = y * 2 - 127;
      const reach = dx * dx + dy * dy;
      if (reach < TIP_EDGE && paint(random, dx, dy, reach)) tip[y * TIP_SIZE + x] = 255;
    }
  }
  return tip;
}

// Kotlin divides whole numbers toward zero.
const div = (a, b) => Math.trunc(a / b);

const gouacheTip = () => roundTip(41, (random, dx, dy, reach) => {
  const inner = div(TIP_EDGE * 90, 100);
  return reach < inner || random.nextInt(100) < div((TIP_EDGE - reach) * 100, TIP_EDGE - inner);
});

function crayonTip() {
  const random = new JavaRandom(59);
  const loads = Array.from({ length: TIP_SIZE }, () => (random.nextInt(4) === 0 ? 40 : 85));
  return roundTip(60, (pixels, dx, dy) => pixels.nextInt(100) < loads[div(dy + 127, 2)]);
}

const pastelTip = () => roundTip(61, (random, dx, dy, reach) =>
  random.nextInt(100) < Math.min(95, div((TIP_EDGE - reach) * 100, TIP_EDGE) + 20));

const dryInkTip = () => roundTip(47, (random, dx, dy, reach) =>
  (reach > div(TIP_EDGE * 6, 10) ? random.nextInt(10) < 7 : random.nextInt(40) !== 0));

const noiseTip = () => roundTip(71, (random, dx, dy, reach) => random.nextInt(100) < div((TIP_EDGE - reach) * 60, TIP_EDGE));

const calligraphyTip = () => roundTip(0, (random, dx, dy) => {
  const across = dx - dy;
  const along = dx + dy;
  return across * across < 800 && along * along < 28800;
});

function oilTip() {
  const random = new JavaRandom(43);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  let y = 0;
  while (y < TIP_SIZE) {
    const clump = 3 + random.nextInt(6);
    const load = random.nextInt(10);
    for (let row = y; row < Math.min(TIP_SIZE, y + clump); row++) {
      const start = random.nextInt(30);
      const end = TIP_SIZE - random.nextInt(30);
      for (let x = start; x < end; x++) {
        const laid = load < 1 ? false : load < 3 ? random.nextInt(2) === 0 : random.nextInt(16) !== 0;
        if (laid) tip[row * TIP_SIZE + x] = 255;
      }
    }
    y += clump;
  }
  return tip;
}

function dots(seed, count, smallest, spread) {
  const random = new JavaRandom(seed);
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let n = 0; n < count; n++) {
    const cx = random.nextInt(TIP_SIZE);
    const cy = random.nextInt(TIP_SIZE);
    const radius = smallest + random.nextInt(spread);
    const fromMiddle = (cx * 2 - 127) ** 2 + (cy * 2 - 127) ** 2;
    if (fromMiddle > TIP_EDGE) continue;
    for (let dy = -radius; dy <= radius; dy++) {
      for (let dx = -radius; dx <= radius; dx++) {
        const px = cx + dx;
        const py = cy + dy;
        if (px >= 0 && px < TIP_SIZE && py >= 0 && py < TIP_SIZE && dx * dx + dy * dy <= radius * radius) {
          tip[py * TIP_SIZE + px] = 255;
        }
      }
    }
  }
  return tip;
}

const stippleTip = () => dots(53, 16, 3, 5);

function spatterTip() {
  const big = dots(67, 8, 4, 11);
  const small = dots(68, 40, 1, 2);
  return big.map((value, index) => (value || small[index] ? 255 : 0));
}

// Ink pressed through rough paper: solid, with a torn, ragged edge.
const roughInkTip = () => roundTip(79, (random, dx, dy, reach) => reach < div(TIP_EDGE * 7, 10) || random.nextInt(100) < 55);

// A worn round brush: gritty and broken all the way through.
const roughRoundTip = () => roundTip(83, (random) => random.nextInt(100) < 70);

// Blotchy patches with holes in them, for weathered and dirty surfaces.
function grungeTip() {
  const blots = dots(89, 12, 6, 16);
  const random = new JavaRandom(90);
  return blots.map((value) => (value && random.nextInt(100) < 75 ? 255 : 0));
}

// A four-point sparkle: thin arms that taper from a bright middle.
const starTip = () => roundTip(0, (random, dx, dy) => Math.abs(dx) * Math.abs(dy) < 260);

// Soft round puffs as gray levels, so overlapping dabs blend without rings: [x, y, radius] each.
function puffs(list) {
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let index = 0; index < tip.length; index++) {
    const x = index % TIP_SIZE;
    const y = Math.trunc(index / TIP_SIZE);
    let best = 0;
    for (const [cx, cy, radius] of list) {
      const outside = radius * radius - ((x - cx) * (x - cx) + (y - cy) * (y - cy));
      if (outside <= 0) continue;
      const square = radius * radius;
      best = Math.max(best, Math.trunc(outside * outside * 255 / (square * square)));
    }
    tip[index] = best;
  }
  return tip;
}

// A cumulus: lumps heaped on a flatter base.
function cloudTip() {
  const random = new JavaRandom(73);
  const lumps = Array.from({ length: 4 }, () => [36 + random.nextInt(56), 46 + random.nextInt(24), 32 + random.nextInt(16)]);
  for (let n = 0; n < 3; n++) lumps.push([32 + n * 32, 84, 34]);
  return puffs(lumps);
}

function blobTip(paint) {
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let index = 0; index < tip.length; index++) {
    const x = (index % TIP_SIZE) / (TIP_SIZE - 1) * 2 - 1;
    const y = Math.floor(index / TIP_SIZE) / (TIP_SIZE - 1) * 2 - 1;
    if (paint(x, y)) tip[index] = 255;
  }
  return tip;
}

// id, label, minScale, spacing, flow, pressureFlow, hardness, grain, defaultSize, and extras.
function kind(id, label, minScale, spacing, flow, pressureFlow, hardness, grain, size, extra = {}) {
  return {
    id, label, minScale, spacing, flow, pressureFlow, hardness, grain, size,
    eraser: false, mode: "paint", tip: null,
    scatter: 0, sizeJitter: 0, angleJitter: 0, shadeJitter: 0, hueJitter: 0, strokeJitter: 0, taper: 0,
    wet: 0, paper: 0, paperDepth: 0.8, paperScale: 1, rough: 0,
    ...extra,
  };
}

const INK = kind("ink", "Ink", 0.12, 0.08, 1, 0, 1, 0, 24);
const LINER = kind("liner", "Liner", 0.85, 0.06, 1, 0, 1, 0, 12);
const PENCIL = kind("pencil", "Pencil", 0.5, 0.1, 0.35, 0.8, 0.7, 0.8, 16);
const FINE_PENCIL = kind("fine-pencil", "Fine pencil", 0.35, 0.05, 0.55, 0.95, 0.8, 0.65, 9);
const SOFT_PENCIL = kind("soft-pencil", "Soft pencil", 0.55, 0.07, 0.42, 0.9, 0.55, 0.95, 30);
const CHARCOAL = kind("charcoal", "Charcoal", 0.7, 0.1, 0.55, 0.6, 0.6, 1, 60);
const CHALK = kind("chalk", "Chalk", 0.8, 0.12, 0.6, 0.3, 0.8, 0.9, 80);
const MARKER = kind("marker", "Marker", 0.9, 0.05, 0.18, 0.2, 0.9, 0, 70);
const SOFT = kind("soft", "Soft", 0.6, 0.06, 0.08, 0.7, 0, 0, 160);
const WASH = kind("wash", "Wash", 0.7, 0.08, 0.05, 0.5, 0.2, 0.35, 220);
const SPONGE = kind("sponge", "Sponge", 0.8, 0.45, 0.55, 0.5, 0.5, 0, 120, { tip: spongeTip() });
const DRY_BRUSH = kind("dry-brush", "Dry brush", 0.7, 0.12, 0.45, 0.5, 0.5, 0.3, 110, { tip: dryBrushTip() });
const ACRYLIC = kind("acrylic", "Acrylic", 0.65, 0.05, 0.8, 0.3, 0.75, 0.12, 100, {
  tip: acrylicTip(), shadeJitter: 0.04, strokeJitter: 0.06, followStroke: true,
});
const DRY_ACRYLIC = kind("dry-acrylic", "Dry acrylic", 0.6, 0.1, 0.75, 0.5, 0.6, 0.55, 120, {
  tip: dryAcrylicTip(), shadeJitter: 0.06, strokeJitter: 0.08, followStroke: true,
});
const LEAVES = kind("leaves", "Leaves", 0.5, 0.55, 0.9, 0.2, 0.8, 0, 90, {
  tip: blobTip((x, y) => x * x * 7 + y * y < 0.95),
  scatter: 0.7, sizeJitter: 0.5, angleJitter: 1, shadeJitter: 0.25, hueJitter: 0.3, strokeJitter: 0.4,
});
const GRASS = kind("grass", "Grass", 0.6, 0.2, 0.9, 0.2, 0.8, 0, 120, {
  tip: blobTip((x, y) => Math.abs(x) < 0.09 * (1 - y) && y > -0.95),
  scatter: 0.45, sizeJitter: 0.5, angleJitter: 0.09, shadeJitter: 0.2, hueJitter: 0.25, strokeJitter: 0.3,
});
const ROCKS = kind("rocks", "Rocks", 0.6, 0.6, 1, 0.1, 0.9, 0.25, 110, {
  tip: blobTip((x, y) => Math.abs(x) + Math.abs(y) * 1.3 + Math.abs(x + y) * 0.35 < 1),
  scatter: 0.6, sizeJitter: 0.7, angleJitter: 1, shadeJitter: 0.3, strokeJitter: 0.2,
});
const PARTICLES = kind("particles", "Particles", 0.4, 0.5, 1, 0.4, 0.5, 0, 90, {
  scatter: 1.1, sizeJitter: 0.9, shadeJitter: 0.15,
});

const GOUACHE = kind("gouache", "Gouache", 0.7, 0.05, 0.9, 0.35, 0.6, 0.3, 90, {
  tip: gouacheTip(), strokeJitter: 0.05,
});
const OIL = kind("oil", "Oil", 0.65, 0.05, 0.85, 0.3, 0.7, 0.15, 120, {
  tip: oilTip(), shadeJitter: 0.06, hueJitter: 0.04, strokeJitter: 0.08, followStroke: true,
});
const CALLIGRAPHY = kind("calligraphy", "Calligraphy", 0.3, 0.03, 1, 0, 1, 0, 30, { tip: calligraphyTip(), taper: 0.3 });
const DRY_INK = kind("dry-ink", "Dry ink", 0.2, 0.07, 1, 0.1, 0.9, 0.35, 26, { tip: dryInkTip(), taper: 0.35 });
const STIPPLE = kind("stipple", "Stipple", 0.6, 0.6, 1, 0.3, 0.9, 0, 60, {
  tip: stippleTip(), scatter: 0.25, sizeJitter: 0.4, angleJitter: 1,
});
const CRAYON = kind("crayon", "Crayon", 0.7, 0.08, 0.7, 0.5, 0.8, 0.85, 40, { tip: crayonTip(), angleJitter: 0.15 });
const PASTEL = kind("pastel", "Pastel", 0.75, 0.07, 0.45, 0.5, 0.4, 0.8, 80, { tip: pastelTip(), angleJitter: 1 });
const SPATTER = kind("spatter", "Spatter", 0.8, 1.2, 1, 0.2, 0.9, 0, 140, {
  tip: spatterTip(), scatter: 0.5, sizeJitter: 0.7, angleJitter: 1,
});
const NOISE = kind("noise", "Noise", 0.9, 0.3, 0.25, 0.3, 0.5, 0.4, 200, { tip: noiseTip(), angleJitter: 1 });

const ROUGH_INK = kind("rough-ink", "Rough ink", 0.25, 0.05, 1, 0.1, 1, 0.2, 30, { tip: roughInkTip(), angleJitter: 1 });
const ROUGH_ROUND = kind("rough-round", "Rough round", 0.6, 0.08, 0.6, 0.4, 0.7, 0.6, 70, { tip: roughRoundTip(), angleJitter: 1 });
const GRUNGE = kind("grunge", "Grunge", 0.8, 0.25, 0.5, 0.3, 0.6, 0.3, 160, {
  tip: grungeTip(), scatter: 0.2, sizeJitter: 0.4, angleJitter: 1, shadeJitter: 0.08,
});
const CLOUDS = kind("clouds", "Clouds", 0.6, 0.12, 0.22, 0.5, 0.2, 0, 300, {
  tip: cloudTip(), scatter: 0.2, sizeJitter: 0.35, angleJitter: 0.05, shadeJitter: 0.05, strokeJitter: 0.05,
});
const STARS = kind("stars", "Stars", 0.5, 1.5, 1, 0.2, 0.9, 0, 60, {
  tip: starTip(), scatter: 1.2, sizeJitter: 0.9, angleJitter: 0.2, shadeJitter: 0.2,
});
const SNOW = kind("snow", "Snow", 0.6, 1, 0.9, 0.2, 0.5, 0, 50, {
  tip: puffs([[64, 64, 60]]), scatter: 1.4, sizeJitter: 0.8, shadeJitter: 0.1,
});

// Brushes that catch on paper, and brushes that mix with the paint under them.
const GRAPHITE = kind("graphite", "Graphite", 0.45, 0.06, 0.6, 0.85, 0.75, 0, 18, { paper: 1, paperDepth: 0.95 });
const WATERCOLOR = kind("watercolor", "Watercolor", 0.55, 0.07, 0.12, 0.4, 0.55, 0, 180, { wet: 0.45, paper: 2, paperDepth: 0.6 });
const WET_OIL = kind("wet-oil", "Wet oil", 0.7, 0.05, 0.9, 0.2, 0.7, 0, 110, {
  tip: oilTip(), strokeJitter: 0.05, followStroke: true, wet: 0.7, paper: 3, paperDepth: 0.35,
});
const SOFT_BLEND = kind("soft-blend", "Soft blend", 0.75, 0.06, 0.35, 0.6, 0.15, 0, 150, { wet: 0.75 });
const DRY_CANVAS = kind("dry-canvas", "Dry canvas", 0.75, 0.07, 0.7, 0.5, 0.7, 0, 120, {
  tip: dryAcrylicTip(), followStroke: true, paper: 3, paperDepth: 1,
});

const VINE_CHARCOAL = kind("vine-charcoal", "Vine charcoal", 0.6, 0.05, 0.55, 0.7, 0.6, 0, 55, { paper: 5, paperDepth: 0.9, rough: 0.5 });

// Opaque paint in planes, as PAINTERLY_BRUSHES in Model.kt.
const PAINTERLY_BRUSHES = [
  kind("block-in", "Block in", 0.75, 0.03, 1, 0.1, 0.95, 0, 110, {
    tip: shapeTip("Square", 0.05), shadeJitter: 0.02, strokeJitter: 0.3, followStroke: true, paper: 6, paperDepth: 0.4, rough: 0.45,
  }),
  kind("flat-gouache", "Flat gouache", 0.7, 0.025, 1, 0.2, 0.95, 0, 90, {
    tip: shapeTip("Flat", 0.05), shadeJitter: 0.02, strokeJitter: 0.2, paper: 2, paperDepth: 0.5, rough: 0.35,
  }),
  kind("bristle-drag", "Bristle drag", 0.8, 0.025, 0.9, 0.35, 0.9, 0, 120, {
    tip: shapeTip("Bristles", 0.1), strokeJitter: 0.25, followStroke: true, paper: 6, paperDepth: 0.75, rough: 0.5,
  }),
  kind("facet", "Facet", 0.3, 0.025, 1, 0.05, 1, 0, 80, {
    tip: shapeTip("Triangle", 0), strokeJitter: 0.3, paper: 7, paperDepth: 0.25, rough: 0.3,
  }),
  kind("palette-knife", "Palette knife", 0.9, 0.025, 1, 0.15, 1, 0, 130, {
    tip: turnedTip(shapeTip("Flat", 0)), shadeJitter: 0.03, strokeJitter: 0.25, followStroke: true, wet: 0.25, paper: 7, paperDepth: 0.6, paperScale: 1.4, rough: 0.55,
  }),
  kind("scumble", "Scumble", 0.7, 0.05, 0.7, 0.6, 0.7, 0, 170, {
    tip: shapeTip("Oval", 0.3), strokeJitter: 0.2, paper: 8, paperDepth: 1, paperScale: 1.2, rough: 0.8,
  }),
];

// Uneven on purpose, with broken edges and a surface of their own, as in Model.kt.
const [CHARCOAL_BLOCK, DRY_SUMI, TORN_EDGE, CRACKED] = [
  kind("charcoal-block", "Charcoal block", 0.75, 0.03, 0.8, 0.45, 0.85, 0, 120, {
    tip: shapeTip("Flat", 0.1), paper: 8, paperDepth: 0.95, rough: 0.8,
  }),
  kind("dry-sumi", "Dry sumi", 0.35, 0.025, 1, 0.2, 0.95, 0, 90, {
    tip: shapeTip("Bristles", 0.05), followStroke: true, taper: 0.2, paper: 6, paperDepth: 0.95, paperScale: 1.3, rough: 0.75,
  }),
  kind("torn-edge", "Torn edge", 0.85, 0.03, 1, 0.05, 1, 0, 100, { tip: shapeTip("Round", 0.02), paper: 7, paperDepth: 0.35, paperScale: 1.5, rough: 1 }),
  kind("cracked", "Cracked paint", 0.8, 0.03, 1, 0.3, 0.9, 0, 140, {
    tip: shapeTip("Square", 0.1), strokeJitter: 0.1, followStroke: true, paper: 7, paperDepth: 1, paperScale: 2, rough: 0.6,
  }),
];

const PAINT_BRUSHES = [INK, LINER, FINE_PENCIL, PENCIL, SOFT_PENCIL, CHARCOAL, CHALK, MARKER, SOFT, WASH];
export const BRUSH_FAMILIES = [
  ["Sketch", [...PAINT_BRUSHES.slice(0, 7), GRAPHITE, VINE_CHARCOAL]],
  ["Ink", [CALLIGRAPHY, DRY_INK, DRY_SUMI, STIPPLE]],
  ["Paint", [WATERCOLOR, WET_OIL, SOFT_BLEND, DRY_CANVAS, ...PAINT_BRUSHES.slice(7), SPONGE, DRY_BRUSH, ACRYLIC, DRY_ACRYLIC, GOUACHE, OIL]],
  ["Painterly", [...PAINTERLY_BRUSHES, CRACKED, TORN_EDGE]],
  ["Rough", [CRAYON, PASTEL, CHARCOAL_BLOCK, SPATTER, NOISE, ROUGH_INK, ROUGH_ROUND, GRUNGE]],
  ["Elements", [CLOUDS, STARS, SNOW, LEAVES, GRASS, ROCKS, PARTICLES]],
];

const eraser = (id, label, minScale, spacing, flow, pressureFlow, hardness, grain, size) =>
  kind(id, label, minScale, spacing, flow, pressureFlow, hardness, grain, size, { eraser: true });

// The lasso eraser waits for selections on the web.
export const ERASERS = [
  eraser("erase-ink", "Ink", 0.12, 0.08, 1, 0, 1, 0, 40),
  eraser("erase-liner", "Liner", 0.85, 0.06, 1, 0, 1, 0, 24),
  eraser("erase-fine-pencil", "Fine pencil", 0.35, 0.05, 0.55, 0.95, 0.8, 0.65, 18),
  eraser("erase-pencil", "Pencil", 0.5, 0.1, 0.35, 0.8, 0.7, 0.8, 30),
  eraser("erase-soft-pencil", "Soft pencil", 0.55, 0.07, 0.42, 0.9, 0.55, 0.95, 50),
  eraser("erase-charcoal", "Charcoal", 0.7, 0.1, 0.55, 0.6, 0.6, 1, 80),
  eraser("erase-chalk", "Chalk", 0.8, 0.12, 0.6, 0.3, 0.8, 0.9, 80),
  eraser("erase-marker", "Marker", 0.9, 0.05, 0.18, 0.2, 0.9, 0, 90),
  eraser("erase-soft", "Soft", 0.6, 0.06, 0.15, 0.5, 0, 0, 160),
  eraser("erase-wash", "Wash", 0.7, 0.08, 0.08, 0.5, 0.2, 0.35, 220),
];

export const TOOLS = {
  smudge: kind("smudge", "Smudge", 0.6, 0.2, 0.65, 0.4, 0.5, 0, 90, { mode: "smudge" }),
  fill: kind("fill", "Fill", 1, 1, 1, 0, 1, 0, 40, { mode: "fill" }),
  gradient: kind("gradient", "Gradient", 1, 1, 1, 0, 1, 0, 40, { mode: "gradient" }),
  lassoFill: kind("lasso-fill", "Lasso fill", 1, 1, 1, 0, 1, 0, 40, { mode: "lasso" }),
  clone: kind("clone", "Clone", 0.5, 0.08, 0.9, 0.4, 0.4, 0, 70, { mode: "clone" }),
};

// Any brush as an eraser or a smudge, with its settings and tip: the same object each time, so it's
// selected like the others. As BrushKind.erasing and smudging on Android.
const ERASE_PREFIX = "erase-with:";
const SMUDGE_PREFIX = "smudge-with:";
const derivedKinds = new Map();

function derived(prefix, source, eraser, mode) {
  const id = prefix + source.id;
  if (!derivedKinds.has(id)) {
    derivedKinds.set(id, {
      ...source, id, eraser, mode, strokeJitter: 0, wet: 0,
      shadeJitter: eraser ? 0 : source.shadeJitter, hueJitter: eraser ? 0 : source.hueJitter,
    });
  }
  return derivedKinds.get(id);
}

export const erasing = (source) => derived(ERASE_PREFIX, source, true, "paint");
export const smudging = (source) => derived(SMUDGE_PREFIX, source, false, "smudge");

// The brush with this id among all, including brushes made to erase or smudge.
export function findBrush(id, all) {
  if (id.startsWith(ERASE_PREFIX)) {
    const source = all.find((kind) => kind.id === id.slice(ERASE_PREFIX.length));
    return source && erasing(source);
  }
  if (id.startsWith(SMUDGE_PREFIX)) {
    const source = all.find((kind) => kind.id === id.slice(SMUDGE_PREFIX.length));
    return source && smudging(source);
  }
  return all.find((kind) => kind.id === id);
}

export const DEFAULT_BRUSH = INK;
export const DEFAULT_ERASER = ERASERS[0];

export function isTool(brush) {
  return !brush.eraser && brush.mode !== "paint";
}

// Stamp alpha that builds up to about opacity across one stamp width. Layers keep 8 bits, so a
// fainter stamp than this would round to nothing and the brush wouldn't paint.
const FAINTEST_STAMP = 1 / 255;

export function stampFlow(brush, opacity) {
  if (opacity >= 1) return brush.flow;
  return Math.max(brush.flow * (1 - Math.pow(1 - opacity, brush.spacing)), Math.min(brush.flow, FAINTEST_STAMP));
}

// How much the stamps of a brush with a fully rough edge differ from each other.
export const ROUGH_SIZE_JITTER = 0.1;
export const ROUGH_ANGLE_JITTER = 0.01;

// A picked shape's stamps sit closer, so its corners draw one edge and not the teeth of a saw.
// Brushes with loose stamps, such as leaves, keep theirs.
export const shapeSpacing = (brush) => (brush.spacing > 0.2 ? brush.spacing : Math.min(brush.spacing, 0.035));

export function shapeFlow(brush, opacity) {
  const stamp = stampFlow(brush, opacity);
  if (stamp >= 1) return stamp;
  return Math.max(1 - Math.pow(1 - stamp, shapeSpacing(brush) / brush.spacing), Math.min(brush.flow, FAINTEST_STAMP));
}
