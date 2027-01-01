import assert from "node:assert/strict";
import { test } from "node:test";
import { WALL_GAP, wallLayout } from "../wall.js";

const SHAPES = [1.5, 1, 0.66, 1.78, 1.5, 0.7, 1, 1.5, 2.2, 0.56, 1.33, 1];
const some = (count, from = 0) => Array.from({ length: count }, (_, i) => SHAPES[(i + from) % SHAPES.length]);

test("artworks stay on the wall and never overlap", () => {
  for (const width of [312, 552, 720, 1032, 1600]) {
    for (let count = 1; count < 30; count++) {
      const { tiles, height } = wallLayout(some(count, count), width);
      assert.equal(tiles.length, count);
      tiles.forEach((a, i) => {
        assert.ok(a.x >= -0.01 && a.x + a.width <= width + 0.01 && a.y + a.height <= height + 0.01, `${width}, ${count}: ${i} is off the wall`);
        assert.ok(a.width > 40 && a.height > 40, `${width}, ${count}: ${i} is too small`);
        for (const b of tiles.slice(i + 1)) {
          assert.ok(a.x + a.width + WALL_GAP <= b.x + 0.01 || b.x + b.width + WALL_GAP <= a.x + 0.01
            || a.y + a.height + WALL_GAP <= b.y + 0.01 || b.y + b.height + WALL_GAP <= a.y + 0.01, `${width}, ${count}: ${i} touches another`);
        }
      });
    }
  }
});

test("the latest artwork is the biggest", () => {
  for (let count = 2; count < 20; count++) {
    const [first, ...rest] = wallLayout(some(count), 1032).tiles;
    for (const tile of rest) assert.ok(first.width * first.height > tile.width * tile.height);
  }
});

test("with a few artworks, little is cropped", () => {
  const shapes = some(12);
  wallLayout(shapes, 1032).tiles.forEach((tile, i) => {
    const change = tile.width / tile.height / shapes[i];
    assert.ok(change > 0.7 && change < 1.43, `${i} changes by ${change}`);
  });
});

test("an only artwork leaves room beside it, and none leaves an empty wall", () => {
  assert.ok(wallLayout([1.5], 1032).spare.width > 300);
  assert.equal(wallLayout([1.5], 400).spare, null);
  assert.equal(wallLayout([1, 1], 1032).spare, null);
  assert.equal(wallLayout([], 1032).height, 0);
});
