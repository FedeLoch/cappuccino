// Moving around the canvas, and the stats box.

import { applyUiScale, uiScale } from "../ui.js";
import { companion, engine, viewOffset } from "../app.js";
import { drawOverlay, noteMarks, printGuidesShown } from "./companion.js";
import { corrections } from "./corrections.js";
import { figureShown, guideHandleList, positionGuideHandles } from "./guides.js";
import { modelShown } from "./model.js";
import { shapePreview } from "./selection.js";
import { MAX_ZOOM, MIN_ZOOM, app, canvas, gl, overlay, statsBox } from "./state.js";
import { shapeHandleList } from "./strokes.js";
import { moveTransformHandles, transformCorners, warpValues } from "./transform.js";

export let dpr = 1;
export let zoom = 1;
let flipped = false;
let composeQueued = false;

export function writeView() {
  const heap = engine.HEAPF32;
  const [a, b, c, d] = viewLinear();
  heap[viewOffset] = a;
  heap[viewOffset + 1] = b;
  heap[viewOffset + 2] = app.panX;
  heap[viewOffset + 3] = c;
  heap[viewOffset + 4] = d;
  heap[viewOffset + 5] = app.panY;
  heap[viewOffset + 6] = 0;
  heap[viewOffset + 7] = 0;
  heap[viewOffset + 8] = 1;
  if (guideHandleList.length) positionGuideHandles();
  for (const [, place] of shapeHandleList) place();
}

// The view's scale, turn, and flip, as a 2x2 matrix [a b; c d] from canvas to buffer pixels.
export function viewLinear() {
  const cos = Math.cos(app.rotation) * zoom;
  const sin = Math.sin(app.rotation) * zoom;
  const fx = flipped ? -1 : 1;
  return [cos * fx, -sin, sin * fx, cos];
}

// Buffer pixels to canvas pixels.
export function toCanvasX(x, y) {
  const dx = x - app.panX;
  const dy = y - app.panY;
  const along = (Math.cos(app.rotation) * dx + Math.sin(app.rotation) * dy) / zoom;
  return flipped ? -along : along;
}

export function toCanvasY(x, y) {
  const dx = x - app.panX;
  const dy = y - app.panY;
  return (-Math.sin(app.rotation) * dx + Math.cos(app.rotation) * dy) / zoom;
}

export function fitView() {
  zoom = Math.min(canvas.width / app.canvasWidth, canvas.height / app.canvasHeight) * 0.95;
  flipped = false;
  app.rotation = 0;
  app.panX = (canvas.width - app.canvasWidth * zoom) / 2;
  app.panY = (canvas.height - app.canvasHeight * zoom) / 2;
  writeView();
  queueCompose();
}

export function zoomAt(x, y, factor) {
  const next = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, zoom * factor));
  app.panX = x - (x - app.panX) * (next / zoom);
  app.panY = y - (y - app.panY) * (next / zoom);
  zoom = next;
  writeView();
  queueCompose();
}

export function flipCanvas() {
  flipped = !flipped;
  app.rotation = -app.rotation;
  app.panX = canvas.width - app.panX;
  writeView();
  queueCompose();
}

export function resize() {
  applyUiScale();
  canvas.style.zoom = String(1 / uiScale());
  overlay.style.zoom = String(1 / uiScale());
  dpr = window.devicePixelRatio || 1;
  const width = Math.round(window.innerWidth * dpr);
  const height = Math.round(window.innerHeight * dpr);
  if (width === canvas.width && height === canvas.height) return;
  const first = canvas.width === 300 && canvas.height === 150;
  if (!first) {
    // Keeps the same part of the canvas in the middle at the same share of the screen.
    const before = Math.min(canvas.width / app.canvasWidth, canvas.height / app.canvasHeight);
    const after = Math.min(width / app.canvasWidth, height / app.canvasHeight);
    const scale = after / before;
    app.panX = width / 2 + (app.panX - canvas.width / 2) * scale;
    app.panY = height / 2 + (app.panY - canvas.height / 2) * scale;
    zoom *= scale;
  }
  canvas.width = width;
  canvas.height = height;
  overlay.width = width;
  overlay.height = height;
  engine._cap_resize(width, height);
  if (first) fitView();
  writeView();
  composeNow();
  companion.resize();
}

export function queueCompose() {
  if (composeQueued) return;
  composeQueued = true;
  requestAnimationFrame(composeNow);
}

function composeNow() {
  if (!composeQueued && arguments.length > 0) return;
  composeQueued = false;
  if (!app.opened) return;
  const start = performance.now();
  engine._cap_compose();
  if (noteMarks.length || corrections().length || printGuidesShown() || shapePreview || figureShown() || modelShown || warpValues) drawOverlay();
  if (transformCorners) moveTransformHandles();
  app.composeIndex = record(composeTimes, app.composeIndex, performance.now() - start);
}

const STAT_WINDOW = 120;
export const drawTimes = new Float64Array(STAT_WINDOW);
export const inputLatencies = new Float64Array(STAT_WINDOW);
const frameLatencies = new Float64Array(STAT_WINDOW);
const frameIntervals = new Float64Array(STAT_WINDOW);
const composeTimes = new Float64Array(STAT_WINDOW);
let lastFrame = 0;
export let statsOn = new URLSearchParams(location.search).has("stats");
let statsUpdated = 0;

export function record(buffer, index, value) {
  buffer[index % STAT_WINDOW] = value;
  return index + 1;
}

function statsFrame() {
  if (!statsOn) return;
  const now = performance.now();
  if (lastFrame) app.frameIndex = record(frameIntervals, app.frameIndex, now - lastFrame);
  lastFrame = now;
  if (app.pendingEventTime >= 0) {
    app.frameLatencyIndex = record(frameLatencies, app.frameLatencyIndex, now - app.pendingEventTime);
    app.pendingEventTime = -1;
  }
  if (now - statsUpdated > 250) {
    statsUpdated = now;
    showStats();
  }
  requestAnimationFrame(statsFrame);
}

export function setStats(on) {
  statsOn = on;
  statsBox.hidden = !on;
  if (on) {
    lastFrame = 0;
    requestAnimationFrame(statsFrame);
  }
}

function average(buffer, count) {
  const n = Math.min(count, STAT_WINDOW);
  if (n === 0) return NaN;
  let sum = 0;
  for (let i = 0; i < n; i++) sum += buffer[i];
  return sum / n;
}

function maximum(buffer, count) {
  const n = Math.min(count, STAT_WINDOW);
  let max = 0;
  for (let i = 0; i < n; i++) max = Math.max(max, buffer[i]);
  return n === 0 ? NaN : max;
}

function ms(value) {
  return Number.isNaN(value) ? "   -" : value.toFixed(2).padStart(5);
}

function showStats() {
  const attributes = gl.getContextAttributes();
  const interval = average(frameIntervals, app.frameIndex);
  statsBox.textContent =
    `pointer      ${app.lastPointerType}\n` +
    `pressure     ${app.lastPressure.toFixed(3)}   tilt ${(app.lastTilt * 180 / Math.PI).toFixed(0)}°\n` +
    `samples/s    ${app.sampleRate.toFixed(0)}   (${app.lastCoalesced} coalesced, ${app.lastPredicted} predicted)\n` +
    `frame        ${ms(interval)} ms  (${Number.isNaN(interval) ? "-" : (1000 / interval).toFixed(0)} fps)\n` +
    `stroke draw  ${ms(average(drawTimes, app.drawIndex))} ms avg  ${ms(maximum(drawTimes, app.drawIndex))} max\n` +
    `full redraw  ${ms(average(composeTimes, app.composeIndex))} ms avg\n` +
    `event→drawn  ${ms(average(inputLatencies, app.inputIndex))} ms avg\n` +
    `event→frame  ${ms(average(frameLatencies, app.frameLatencyIndex))} ms avg\n` +
    `desync       ${attributes && attributes.desynchronized ? "on" : "off"}   zoom ${(zoom * 100).toFixed(0)}%`;
}
