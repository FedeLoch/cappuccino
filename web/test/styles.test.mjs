import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { test } from "node:test";

// Two parts of the app that share a class name restyle each other: a full screen view once took
// over the color panel's row that way.
test("no class is laid out in two places", () => {
  const css = readFileSync(new URL("../style.css", import.meta.url), "utf8").replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/@(media|keyframes)[^{]*\{(?:[^{}]*\{[^{}]*\})*[^{}]*\}/g, "");
  const places = new Map();
  for (const [, selectors, rules] of css.matchAll(/([^{}]+)\{([^{}]*)\}/g)) {
    const position = rules.match(/(?:^|[;\s])position:\s*([\w-]+)/)?.[1];
    const display = rules.match(/(?:^|[;\s])display:\s*([\w-]+)/)?.[1];
    if (!position && !display) continue;
    for (const selector of selectors.split(",").map((text) => text.trim())) {
      if (/^\.[\w-]+$/.test(selector)) places.set(selector, (places.get(selector) || 0) + 1);
    }
  }
  assert.ok(places.size > 50, "the styles were not read");
  assert.deepEqual([...places].filter(([, count]) => count > 1).map(([name]) => name), []);
});
