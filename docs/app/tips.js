// The shapes a brush can paint with, as in Model.kt.

export const TIP_SIZE = 128;

export const BRUSH_SHAPES = ["Own", "Round", "Square", "Flat", "Oval", "Triangle", "Star", "Leaf", "Bristles"];
// Three uneven rows of bristles, across a stroke to the side.
const BRISTLES = Array.from({ length: 27 }, (_, i) => {
  const row = (i % 3) - 1;
  const along = (Math.floor(i / 3) - 4) / 4.4;
  return [
    along + row * 0.07 + (tipHash(i, 0, 4) - 0.5) * 0.12,
    row * 0.24 * (1 - along * along * 0.5) + (tipHash(i, 1, 4) - 0.5) * 0.1,
    0.03 + tipHash(i, 2, 4) * 0.06,
  ];
});

function tipHash(x, y, seed) {
  let h = (Math.imul(x, 374761393) + Math.imul(y, 668265263) + Math.imul(seed, 974634777)) | 0;
  h = Math.imul(h ^ (h >>> 13), 1274126177);
  return ((h ^ (h >>> 16)) & 0xFFFF) / 65535;
}

// How far a point is outside a shape, negative inside, where 1 is the brush's radius.
function shapeDistance(shape, x, y) {
  const ax = Math.abs(x);
  const ay = Math.abs(y);
  switch (shape) {
    case "Square": return Math.max(ax, ay) - 0.82;
    case "Flat": return Math.max(ax - 1, ay - 0.2);
    case "Oval": return (Math.hypot(x, y * 2) - 1) * 0.5;
    case "Triangle": return Math.log(Math.exp(9 * (ax * Math.sqrt(3) / 2 + y / 2)) + Math.exp(-9 * y)) / 9 - 0.5;
    case "Star": {
      const turn = Math.atan2(y, x) + Math.PI / 2;
      const spoke = 2 * Math.PI / 5;
      const within = Math.abs((((turn % spoke) + spoke) % spoke) - spoke / 2) / (spoke / 2);
      return (Math.hypot(x, y) - (0.42 + 0.58 * within * within)) * 0.6;
    }
    case "Leaf": return Math.max(Math.hypot(x, y - 0.75), Math.hypot(x, y + 0.75)) - 1.25;
    case "Bristles": return Math.min(...BRISTLES.map(([bx, by, r]) => Math.hypot(y - bx, x - by) - r));
    default: return Math.hypot(x, y) - 1;
  }
}

// A tip in one of BRUSH_SHAPES; softness from 0 to 1 blurs its edge, so soft brushes stay soft. The
// edge is clean; the engine tears it when the brush is rough.
export function shapeTip(shape, softness) {
  const edge = 0.04 + Math.min(1, Math.max(0, softness)) * 0.45;
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let i = 0; i < tip.length; i++) {
    const x = ((i % TIP_SIZE) + 0.5 - TIP_SIZE / 2) / (0.42 * TIP_SIZE);
    const y = (Math.floor(i / TIP_SIZE) + 0.5 - TIP_SIZE / 2) / (0.42 * TIP_SIZE);
    const coverage = Math.min(1, Math.max(0, (edge - shapeDistance(shape, x, y)) / (2 * edge)));
    tip[i] = Math.floor(coverage * coverage * (3 - 2 * coverage) * 255);
  }
  return tip;
}

// A tip turned a quarter, so one that follows the stroke paints with its wide side.
export const turnedTip = (tip) => tip.map((_, i) => tip[(i % TIP_SIZE) * TIP_SIZE + Math.floor(i / TIP_SIZE)]);
