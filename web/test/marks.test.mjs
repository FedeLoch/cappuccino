import assert from "node:assert/strict";
import { test } from "node:test";
import { markNear, toggleMark } from "../studio/marks.js";

test("marks go on and come off", () => {
  assert.deepEqual(toggleMark([400], 200), [200, 400]);
  assert.deepEqual(toggleMark([400], 404), []);
  assert.deepEqual(toggleMark([100, 300, 500, 700], 900), [100, 300, 500, 700]);
});

test("the nearest mark within reach is found", () => {
  assert.equal(markNear([460, 500], 490, 25), 500);
  assert.equal(markNear([0], 10, 25), 0);
  assert.equal(markNear([460, 500], 560, 25), null);
  assert.equal(markNear([], 0, 25), null);
});
