import assert from "node:assert/strict";
import { test } from "node:test";
import { BALLOON_TAILS, BALLOONS, CAPTION_BALLOON, COMIC_PAGES, balloonOutlines, balloonShift, comicPanels } from "../comics.js";

test("every balloon holds its text", () => {
  for (let kind = 1; kind < BALLOONS.length; kind++) {
    for (const [x, y] of balloonOutlines(kind, 0, 400, 120, 50)[0]) assert.ok(Math.abs(x) > 199 || Math.abs(y) > 59, BALLOONS[kind]);
  }
});

test("tails point where asked", () => {
  for (let kind = 1; kind < CAPTION_BALLOON; kind++) {
    for (let tail = 1; tail < BALLOON_TAILS.length; tail++) {
      const down = balloonShift(balloonOutlines(kind, tail, 400, 120, 50))[1];
      assert.equal(Math.sign(down), tail < 3 ? 1 : -1);
    }
  }
});

test("panels stay on the page without touching", () => {
  for (const page of COMIC_PAGES) {
    const panels = comicPanels(page, 2000, 3000);
    for (const a of panels) {
      assert.ok(a[0] > 0 && a[1] > 0 && a[2] < 2000 && a[3] < 3000);
      for (const b of panels) if (a !== b) assert.ok(a[2] < b[0] || b[2] < a[0] || a[3] < b[1] || b[3] < a[1]);
    }
  }
});
