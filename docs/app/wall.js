// Where each artwork hangs on the home screen's wall, as wallLayout in Wall.kt: the latest one big,
// a couple of short rows beside it, and the rest in rows that end at the page's edge. Everything
// keeps close to its own proportions.

export const WALL_GAP = 12;
const WIDE = 700;  // From here on there's room beside the latest artwork.
const MOST_BESIDE = 4;
const clamp = (value, low, high) => Math.min(high, Math.max(low, value));

// Takes each artwork's width over its height and the wall's width. Returns a rectangle for each,
// the space left beside an only artwork, or null, and the wall's height.
export function wallLayout(ratios, width) {
  const shapes = ratios.map((ratio) => clamp(ratio || 1, 0.5, 2.4));
  const tiles = [];
  const row = (from, count, x, y, across, height) => {
    const sum = shapes.slice(from, from + count).reduce((total, shape) => total + shape, 0);
    const room = across - WALL_GAP * (count - 1);
    for (let i = from; i < from + count; i++) {
      const wide = room * shapes[i] / sum;
      tiles.push({ x, y, width: wide, height });
      x += wide + WALL_GAP;
    }
  };
  // How tall a row is when its artworks fill it uncropped.
  const natural = (from, count, across) =>
    (across - WALL_GAP * (count - 1)) / shapes.slice(from, from + count).reduce((total, shape) => total + shape, 0);
  if (!shapes.length) return { tiles, spare: null, height: 0 };

  let next = 1, y, spare = null;
  if (width < WIDE) {
    const height = Math.min(width / shapes[0], width * 0.9);
    row(0, 1, 0, 0, width, height);
    y = height;
  } else {
    const height = clamp(width * 0.363, 240, 460);
    const first = clamp(height * shapes[0], width * 0.3, width * 0.6);
    row(0, 1, 0, 0, first, height);
    const left = first + WALL_GAP, room = width - left, others = shapes.length - 1;
    // One or two rows beside it, whichever crops the least.
    let best = null;
    for (let above = 1; above <= Math.min(MOST_BESIDE, others); above++) {
      for (let below = 0; below <= Math.min(MOST_BESIDE, others - above); below++) {
        const top = natural(1, above, room), bottom = below ? natural(1 + above, below, room) : 0;
        const free = height - (below ? WALL_GAP : 0);
        const cost = Math.abs(Math.log((top + bottom) / free)) + (below ? 0.3 * Math.abs(Math.log(top / bottom)) : 0);
        if (!best || cost < best.cost) best = { cost, above, below, top: free * top / (top + bottom) };
      }
    }
    if (best) {
      row(1, best.above, left, 0, room, best.top);
      if (best.below) row(1 + best.above, best.below, left, best.top + WALL_GAP, room, height - best.top - WALL_GAP);
      next = 1 + best.above + best.below;
    } else {
      spare = { x: left, y: 0, width: room, height };
    }
    y = height;
  }

  const tall = width < WIDE ? clamp(width * 0.4, 110, 260) : clamp(width * 0.23, 170, 300);
  while (next < shapes.length) {
    y += WALL_GAP;
    let count = 1;
    while (next + count < shapes.length && natural(next, count, width) > tall) count++;
    const fits = natural(next, count, width);
    if (fits > tall * 1.3) {
      // Too few to reach the edge, so they keep their size.
      let x = 0;
      for (let i = next; i < next + count; i++) {
        tiles.push({ x, y, width: tall * shapes[i], height: tall });
        x += tall * shapes[i] + WALL_GAP;
      }
      y += tall;
    } else {
      row(next, count, 0, y, width, fits);
      y += fits;
    }
    next += count;
  }
  return { tiles, spare, height: y };
}
