// Strokes, and the clean shapes they snap to.

import {
  ROUGH_ANGLE_JITTER, ROUGH_SIZE_JITTER, shapeFlow, shapeSpacing, stampFlow,
} from "../brushes.js";
import { h, toUi } from "../ui.js";
import { reshapeShape, shapeAnchors, snapShape } from "../shapes.js";
import {
  MAX_SAMPLES, SAMPLE_FLOATS, engine, guideHandles, samplesOffset, tipPointer,
} from "../app.js";
import { markUnsaved } from "./artworks.js";
import { fadeChrome } from "./bars.js";
import { followsStroke, loadOwnPaper, pressureGamma, settingsFor, shapeTipFor, surfaceFor } from "./brush.js";
import { colorToHsv, hsvToColor } from "./color.js";
import { canvasToScreen, scheduleNap } from "./companion.js";
import { checkPerspective } from "./guides.js";
import { alphaLocked, recordStroke, undo } from "./layers.js";
import { MAX_SMOOTHING, OWN_PAPER, app, loadPreference, savePreference } from "./state.js";
import { cloneSource } from "./transform.js";
import { dpr, queueCompose, toCanvasX, toCanvasY } from "./view.js";

export let stabilizerFollow = 1;

export function hexToRgb(hex) {
  const value = parseInt(hex.slice(1), 16);
  return [((value >> 16) & 255) / 255, ((value >> 8) & 255) / 255, (value & 255) / 255];
}

// BrushKind.strokeColor: moves the hue, saturation, and value a little for each stroke.
// How far the brush's strokes thin at their ends, as Android keeps it.
export const brushTaper = (kind) => loadPreference(`taper-${kind.id}`, shapeTipFor(kind) ? 0 : kind.taper ?? 0);

// The brush's color variety, as Android keeps it: how far strokes and dabs stray into close tones.
const colorVariety = (kind) => loadPreference(`variety-${kind.id}`, 0);

// The color one stroke paints with, as BrushKind.strokeColor(). random gives numbers from 0 to 1.
// Color variety: how far each stroke and dab of this brush strays into close tones of your color,
// with a strip of the tones it can reach.
export function varietyRow(kind) {
  const percent = () => Math.round(colorVariety(kind) * 100);
  const value = h("span", {}, `${percent()}%`);
  const strip = h("div", { className: "variety-strip" });
  const showTones = () => {
    // A fixed seed, so the strip doesn't flicker as you slide.
    let seed = 5;
    const random = () => {
      seed = (seed * 16807) % 2147483647;
      return seed / 2147483647;
    };
    strip.replaceChildren(...Array.from({ length: 9 }, () => h("span", { style: { background: strokeColor(kind, app.color, random) } })));
  };
  showTones();
  return h("div", { className: "column" },
    h("div", { className: "row small" }, h("span", { className: "grow" }, "Color variety"), value),
    h("input", {
      className: "range", type: "range", min: "0", max: "100", value: String(percent()), ariaLabel: "Color variety",
      onInput: (event) => {
        savePreference(`variety-${kind.id}`, Number(event.target.value) / 100);
        value.textContent = `${event.target.value}%`;
        showTones();
      },
    }),
    strip);
}

function strokeColor(kind, base = app.color, random = Math.random) {
  const jitter = Math.max(kind.strokeJitter, kind.eraser ? 0 : colorVariety(kind));
  if (jitter <= 0 || kind.eraser) return base;
  const hsv = colorToHsv(base);
  const spread = () => random() * 2 - 1;
  hsv[0] = (hsv[0] + spread() * 24 * jitter + 360) % 360;
  hsv[1] = Math.min(1, Math.max(0, hsv[1] + spread() * 0.14 * jitter));
  hsv[2] = Math.min(1, Math.max(0, hsv[2] + spread() * 0.14 * jitter));
  return hsvToColor(hsv);
}

export function beginStroke(kind, x = 0, y = 0) {
  const settings = settingsFor(kind);
  const rgb = hexToRgb(strokeColor(kind));
  const shape = shapeTipFor(kind);
  const tip = shape || kind.tip;
  const surface = surfaceFor(kind);
  if (tip) engine.HEAPU8.set(tip, tipPointer);
  const paper = surface.paper === OWN_PAPER && !kind.ownPaper ? 0 : surface.paper;
  if (paper === OWN_PAPER) loadOwnPaper(kind.ownPaper);
  app.speedLevel = 0;
  app.speedLast = null;
  // Clone strokes copy from the ring; the first stroke after placing it fixes how far away it is.
  if (kind.mode === "clone" && cloneSource && !app.cloneOffset) app.cloneOffset = [cloneSource[0] - x, cloneSource[1] - y];
  const offset = app.cloneOffset || [0, 0];
  engine._cap_set_clone(kind.mode === "clone" ? 1 : 0, offset[0], offset[1]);
  engine._cap_begin_stroke(
    settings.diameter, rgb[0], rgb[1], rgb[2],
    shape ? shapeFlow(kind, settings.opacity) : stampFlow(kind, settings.opacity), kind.minScale,
    shape ? shapeSpacing(kind) : kind.spacing, kind.pressureFlow,
    kind.hardness, kind.grain, kind.eraser ? 1 : 0, kind.mode === "smudge" ? 1 : 0,
    pressureGamma(kind), kind.scatter,
    Math.max(kind.sizeJitter, surface.rough * ROUGH_SIZE_JITTER),
    Math.max(kind.angleJitter, surface.rough * ROUGH_ANGLE_JITTER),
    // Each dab's lightness and hue change, raised by the brush's color variety.
    kind.eraser ? kind.shadeJitter : Math.max(kind.shadeJitter, colorVariety(kind) * 0.1),
    kind.eraser ? kind.hueJitter : Math.max(kind.hueJitter, colorVariety(kind) * 0.25), tip ? 1 : 0, alphaLocked() ? 1 : 0, followsStroke(kind) ? 1 : 0,
    kind.mode === "paint" ? brushTaper(kind) : 0,
    kind.mode === "paint" && !kind.eraser ? surface.wet : 0, paper, surface.depth, surface.scale, surface.rough,
  );
  app.strokeKind = kind;
  app.strokePath = kind.eraser ? null : [];
  app.pressureTotal = 0;
  app.pressureSamples = 0;
  stabilizerFollow = kind.eraser ? 1 : 1 - MAX_SMOOTHING * settings.stabilizer;
  app.stabilizerStarted = false;
  app.strokeHadSamples = false;
  app.assistOrigin = null;
  app.assistLine = NaN;
}

const SNAP_HOLD_MS = 600;
const SNAP_TRAVEL = 8;
export let snapTimer = 0;
export let shapeHandleList = [];

export function waitForSnap(event) {
  if (!app.snapShapes || app.strokeKind.mode !== "paint" || app.strokeKind.eraser) return;
  if (app.snapAnchor && Math.hypot(event.clientX - app.snapAnchor[0], event.clientY - app.snapAnchor[1]) <= SNAP_TRAVEL) return;
  app.snapAnchor = [event.clientX, event.clientY];
  clearTimeout(snapTimer);
  snapTimer = setTimeout(snapStroke, SNAP_HOLD_MS);
}

function snapStroke() {
  if (app.strokePointer === -1 || !app.strokePath) return;
  const shape = snapShape(app.strokePath, app.doc?.manifest.perspective || []);
  if (!shape) return;
  const kind = app.strokeKind;
  const pressure = app.pressureSamples > 0 ? app.pressureTotal / app.pressureSamples : 0.5;
  app.strokePointer = -1;  // The pen stays down, but this stroke is finished.
  app.snapAnchor = null;
  engine._cap_cancel_stroke();
  drawShape(kind, shape, pressure);
  fadeChrome(1);
  scheduleNap();
  showShapeHandles(kind, shape, pressure);
}

// Draws a shape as one stroke, with the stroke's average pressure all along it.
function drawShape(kind, shape, pressure) {
  beginStroke(kind);
  app.strokePath = null;
  const heap = engine.HEAPF32;
  const count = shape.length / 2;
  for (let start = 0; start < count; start += MAX_SAMPLES) {
    const n = Math.min(MAX_SAMPLES, count - start);
    for (let i = 0; i < n; i++) {
      const at = samplesOffset + i * SAMPLE_FLOATS;
      heap.fill(0, at, at + SAMPLE_FLOATS);
      heap[at] = shape[(start + i) * 2];
      heap[at + 1] = shape[(start + i) * 2 + 1];
      heap[at + 2] = pressure;
    }
    engine._cap_draw(n, 0, start + n >= count ? 1 : 0);
  }
  recordStroke();
  markUnsaved();
  queueCompose();
  checkPerspective(shape);
}

export function hideShapeHandles() {
  for (const [handle] of shapeHandleList) handle.remove();
  shapeHandleList = [];
}

// Two handles that stay on a snapped shape until the next stroke, so it can still be adjusted.
function showShapeHandles(kind, shape, pressure) {
  hideShapeHandles();
  let current = shape;
  let anchors = shapeAnchors(shape);
  const place = (handle, end) => {
    const [x, y] = canvasToScreen(anchors[end], anchors[end + 1]);
    handle.style.left = `${toUi(x / dpr) - 18}px`;
    handle.style.top = `${toUi(y / dpr) - 18}px`;
  };
  for (const end of [0, 2]) {
    const handle = h("div", { className: "quiet-handle shape-handle", ariaLabel: "Adjust shape" });
    handle.addEventListener("pointerdown", (event) => {
      event.stopPropagation();
      try {
        handle.setPointerCapture(event.pointerId);
      } catch {
        // Moves still arrive while the pointer stays over the handle.
      }
    });
    handle.addEventListener("pointermove", (event) => {
      if (!handle.hasPointerCapture(event.pointerId)) return;
      anchors = anchors.slice();
      anchors[end] = toCanvasX(event.clientX * dpr, event.clientY * dpr);
      anchors[end + 1] = toCanvasY(event.clientX * dpr, event.clientY * dpr);
      place(handle, end);
    });
    handle.addEventListener("pointerup", () => {
      current = reshapeShape(current, shapeAnchors(current), anchors);
      undo();
      drawShape(kind, current, pressure);
    });
    guideHandles.append(handle);
    shapeHandleList.push([handle, () => place(handle, end)]);
    place(handle, end);
  }
}
