import assert from "node:assert/strict";
import { test } from "node:test";
import { SKETCHBOOK_COLORS, coverColors, isPaleCover, ownCover } from "../covers.js";

test("the colors that come with the app stay as they were", () => {
  for (let color = 0; color < 14; color++) {
    assert.deepEqual(coverColors(color), SKETCHBOOK_COLORS[color % SKETCHBOOK_COLORS.length]);
  }
});

test("a color of your own comes back with a spine in its shade", () => {
  assert.deepEqual(coverColors(ownCover("#C86432")), ["#C86432", "#8C4623"]);
  assert.deepEqual(coverColors(ownCover("#000000")), ["#000000", "#404040"]);
  assert.deepEqual(coverColors(ownCover("#FFFFFF")), ["#FFFFFF", "#B3B3B3"]);
});

test("versions from before own colors can still read them", () => {
  for (const hex of ["#000000", "#FFFFFF", "#123456"]) {
    assert.ok(ownCover(hex) > 0 && ownCover(hex) < 2 ** 31);
    assert.ok(SKETCHBOOK_COLORS[ownCover(hex) % SKETCHBOOK_COLORS.length]);
  }
});

test("only nearly white covers need an edge", () => {
  assert.ok(isPaleCover(ownCover("#F1EFE8")));
  assert.ok(!isPaleCover(ownCover("#F1EF20")));
  assert.ok(!isPaleCover(0));
});
