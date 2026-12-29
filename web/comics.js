// Speech balloons behind lettering, and pages of comic panels, as Comics.kt.

export const BALLOONS = ["None", "Speech", "Thought", "Shout", "Caption"];
export const CAPTION_BALLOON = 4;
const THOUGHT_BALLOON = 2;
const SHOUT_BALLOON = 3;
export const BALLOON_TAILS = ["None", "↙", "↘", "↖", "↗"];
const TAIL_WAYS = [[0, 0], [-1, 1], [1, 1], [-1, -1], [1, -1]];
export const BALLOON_LINE = 0.07;
const AROUND = 180;
const ROUNDNESS = 2.5;
const PUFFS = 11;
const SPIKES = 14;
const SPIKE_LENGTHS = [1, 0.6, 0.85, 0.5, 1, 0.7, 0.9];

// The outlines of a balloon around a block of text, as [x, y] points from the text's middle: the body,
// then its tail or the bubbles that trail off a thought. size is the text size.
export function balloonOutlines(kind, tail, textWidth, textHeight, size) {
  if (kind === CAPTION_BALLOON) {
    const x = textWidth / 2 + size * 0.35;
    const y = textHeight / 2 + size * 0.2;
    return [[[-x, -y], [x, -y], [x, y], [-x, y]]];
  }
  // Wide enough for the corners of the text to fit inside the round body.
  const snug = 0.5 ** (1 / ROUNDNESS);
  const halfWidth = textWidth / 2 / snug + size * 0.45;
  const halfHeight = textHeight / 2 / snug + size * 0.45;
  const rim = (angle, out) => {
    const x = Math.cos(angle);
    const y = Math.sin(angle);
    return [Math.sign(x) * Math.abs(x) ** (2 / ROUNDNESS) * halfWidth + x * out, Math.sign(y) * Math.abs(y) ** (2 / ROUNDNESS) * halfHeight + y * out];
  };
  const [across, down] = TAIL_WAYS[tail] || TAIL_WAYS[0];
  const body = [];
  if (kind === SHOUT_BALLOON) {
    for (let i = 0; i < SPIKES; i++) {
      const angle = 2 * Math.PI * i / SPIKES;
      body.push(rim(angle, size * 0.05), rim(angle + Math.PI / SPIKES, size * SPIKE_LENGTHS[i % SPIKE_LENGTHS.length]));
    }
  } else {
    for (let i = 0; i < AROUND; i++) {
      const angle = 2 * Math.PI * i / AROUND;
      body.push(rim(angle, kind === THOUGHT_BALLOON ? size * 0.4 * Math.abs(Math.sin(angle * PUFFS / 2)) : 0));
    }
  }
  if (down === 0) return [body];
  // Tails leave from under the text, a little to their side.
  const root = rim(down * Math.PI / 2 - across * down * 0.42, 0);
  if (kind === THOUGHT_BALLOON) {
    return [body, ...[[0.75, 0.3], [1.35, 0.2], [1.8, 0.12]].map(([away, radius]) => {
      const x = root[0] + across * size * away * 0.75;
      const y = root[1] + down * size * (away + 0.1);
      return Array.from({ length: 24 }, (_, i) => [x + Math.cos(Math.PI * i / 12) * radius * size, y + Math.sin(Math.PI * i / 12) * radius * size]);
    })];
  }
  const tip = [root[0] + across * size * 0.95, root[1] + down * size * 1.5];
  // Both sides start inside the body, so the tail joins it with no line across.
  const inside = root[1] - down * size * 0.5;
  const near = root[0] + across * size * 0.42;
  const far = root[0] - across * size * 0.42;
  const curve = (from, bend) => Array.from({ length: 13 }, (_, i) => {
    const t = i / 12;
    const u = 1 - t;
    return [u * u * from + 2 * u * t * bend + t * t * tip[0], u * u * inside + 2 * u * t * (root[1] + down * size * 0.55) + t * t * tip[1]];
  });
  const straight = kind === SHOUT_BALLOON;
  return [body, [...curve(far, straight ? (far + tip[0]) / 2 : far + across * size * 0.08), ...curve(near, straight ? (near + tip[0]) / 2 : near).reverse()]];
}

// How far the middle of the whole balloon sits from the middle of its text, before it's turned.
export function balloonShift(outlines) {
  const middle = (axis) => {
    const all = outlines.flatMap((points) => points.map((point) => point[axis]));
    return (Math.min(...all) + Math.max(...all)) / 2;
  };
  return [middle(0), middle(1)];
}

// Paints a balloon around the middle of its text: paper inside, and a line in the text's color.
export function drawBalloon(c, outlines, size, color, light) {
  const paths = outlines.map((points) => {
    const path = new Path2D();
    points.forEach(([x, y], index) => (index ? path.lineTo(x, y) : path.moveTo(x, y)));
    path.closePath();
    return path;
  });
  // The line sits outside the shape, and the paper covers its inner half.
  c.lineJoin = "round";
  c.lineWidth = size * BALLOON_LINE * 2;
  c.strokeStyle = color;
  for (const path of paths) c.stroke(path);
  c.fillStyle = light ? "#000000" : "#FFFFFF";
  for (const path of paths) c.fill(path);
}

// Pages to choose from: how tall each row is, and how wide each panel in it.
export const COMIC_PAGES = [
  [[1, [1]], [1, [1]]],
  [[1, [1]], [1, [1]], [1, [1]]],
  [[1, [1, 1]], [1, [1, 1]]],
  [[1, [1, 1]], [1, [1, 1]], [1, [1, 1]]],
  [[1.5, [1]], [1, [1, 1]]],
  [[1, [3, 2]], [1, [2, 3]]],
  [[1, [1, 1]], [1.3, [1]], [1, [1, 1]]],
  [[1, [1, 1, 1]], [1.6, [1]], [1, [3, 2]]],
];

const PAGE_MARGIN = 0.045;
const GUTTER = 0.018;
const sum = (values) => values.reduce((total, value) => total + value, 0);

// The panels of a page as left, top, right, and bottom. Rows stand further apart, so they read across.
export function comicPanels(page, width, height) {
  const short = Math.min(width, height);
  const margin = short * PAGE_MARGIN;
  const gutter = short * GUTTER;
  const rowGutter = gutter * 1.6;
  const tall = height - margin * 2 - rowGutter * (page.length - 1);
  let top = margin;
  return page.flatMap(([share, panels]) => {
    const bottom = top + tall * share / sum(page.map((row) => row[0]));
    const wide = width - margin * 2 - gutter * (panels.length - 1);
    let left = margin;
    const row = panels.map((panel) => {
      const box = [left, top, left + wide * panel / sum(panels), bottom];
      left = box[2] + gutter;
      return box;
    });
    top = bottom + rowGutter;
    return row;
  });
}

// White paper around clear panels, so whatever is drawn under it stays inside them.
export function drawComicPage(c, page, width, height) {
  c.fillStyle = "#FFFFFF";
  c.fillRect(0, 0, width, height);
  c.strokeStyle = "#1E1C1B";
  c.lineWidth = Math.max(1.5, Math.min(width, height) * 0.0045);
  for (const [left, top, right, bottom] of comicPanels(page, width, height)) {
    c.clearRect(left, top, right - left, bottom - top);
    c.strokeRect(left, top, right - left, bottom - top);
  }
}
