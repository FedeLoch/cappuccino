// Transform, warp, liquify, clone, and copy.

import { h, toUi, uiScale } from "../ui.js";
import { onAdjustment } from "./adjust.js";
import { engine, handleLayer, pointsOffset, touches, transformBar } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { settingsFor } from "./brush.js";
import { canvasToScreen, drawOverlay } from "./companion.js";
import { capture } from "./input.js";
import {
  activeLayer, duplicateLayer, editLayers, engineLayers, layerById, layerSlots, layers, newLayer,
  recordStroke, redo, refreshLayers, sayFull, setEditingMask, undo,
} from "./layers.js";
import {
  IDENTITY, invert3, mapPoint, multiply3, polyToPoly, rotateAround, scaleAround, translate3,
  viewMatrix,
} from "./matrix.js";
import { closePanel, say, segmented } from "./panels.js";
import { REPEAT_MS, TAP_TRAVEL, app, overlay, studioView } from "./state.js";
import {
  dpr, fitView, queueCompose, toCanvasX, toCanvasY, writeView, zoom, zoomAt,
} from "./view.js";

let copyMenu = null;
let clipboardFull = false;

function hideCopyMenu() {
  copyMenu?.remove();
  copyMenu = null;
}

export function showCopyMenu(x, y) {
  hideCopyMenu();
  const layer = layerById(app.doc?.manifest.activeLayer);
  if (!layer) return;
  const act = (name, work) => h("button", { className: "chip-dark", onClick: () => { hideCopyMenu(); work(); } }, name);
  copyMenu = h("div", { className: "copy-menu pill-bar scroll-bar" },
    act("Cut", () => copyPixels(true, false)),
    act("Copy", () => copyPixels(false, false)),
    act("Copy all", () => copyPixels(false, true)),
    act("Duplicate", () => duplicateLayer(layer)),
    act("Cut & paste", () => copyPixels(true, false) && pastePixels()),
    clipboardFull ? act("Paste", () => pastePixels()) : "");
  copyMenu.style.left = `${toUi(x / dpr)}px`;
  copyMenu.style.top = `${toUi(y / dpr)}px`;
  studioView.append(copyMenu);
  setTimeout(() => document.addEventListener("pointerdown", (event) => {
    if (!copyMenu?.contains(event.target)) hideCopyMenu();
  }, { once: true, capture: true }), 0);
}

// Copies the selection, or the whole layer, into the engine's clipboard; false when it was empty.
function copyPixels(cut, merged) {
  if (!merged && onAdjustment(!cut)) return false;
  if (!engine._cap_copy_to_clipboard(cut ? 1 : 0, merged ? 1 : 0)) {
    say("There's nothing here to copy");
    return false;
  }
  clipboardFull = true;
  if (cut) {
    recordStroke();
    markUnsaved();
    queueCompose();
  }
  say(cut ? "Cut" : "Copied");
  return true;
}

// Puts what was copied on a new layer above this one, where it was.
function pastePixels() {
  if (layerSlots() >= app.maxLayers) return sayFull();
  setEditingMask(false);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_paste_clipboard(id);
  editLayers(() => {
    const index = layers().findIndex((it) => it.id === app.doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, newLayer(id, `Pasted ${id}`));
    app.doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

// Holding two or three fingers still keeps undoing or redoing until they lift or move.
export function holdRepeat() {
  if (app.tapTravel >= TAP_TRAVEL || touches.size < 2) return;
  app.tapSpent = true;
  if (app.tapFingers === 2) undo();
  else if (app.tapFingers === 3) redo();
  else return;
  app.holdTimer = setTimeout(holdRepeat, REPEAT_MS);
}

// A quick pinch inward fits the whole canvas again. A slower gesture that leaves the canvas nearly
// straight settles it exactly straight, as endViewGesture() in CanvasView.kt.
export function endViewGesture(event, last) {
  if (app.tapTravel < TAP_TRAVEL || last.count !== 2) return;
  if (event.timeStamp - app.viewGestureStart < 350 && last.span < app.viewGestureSpan * 0.6) {
    fitView();
    return;
  }
  const quarter = Math.PI / 2;
  const straight = Math.round(app.rotation / quarter) * quarter;
  const off = straight - app.rotation;
  if (off === 0 || Math.abs(off) >= 6 * Math.PI / 180) return;
  const cos = Math.cos(off);
  const sin = Math.sin(off);
  const dx = app.panX - last.x;
  const dy = app.panY - last.y;
  app.panX = last.x + cos * dx - sin * dy;
  app.panY = last.y + sin * dx + cos * dy;
  app.rotation = straight;
  writeView();
  queueCompose();
}

// One finger pans; two pan and pinch around their midpoint.
export function moveGesture() {
  let x = 0, y = 0, n = 0;
  let ax = 0, ay = 0, bx = 0, by = 0;
  for (const touch of touches.values()) {
    if (n === 0) { ax = touch.x; ay = touch.y; } else if (n === 1) { bx = touch.x; by = touch.y; }
    x += touch.x;
    y += touch.y;
    n++;
    if (n === 2) break;
  }
  if (n === 0) return;
  x /= n;
  y /= n;
  const span = n === 2 ? Math.hypot(bx - ax, by - ay) : 0;
  const angle = n === 2 ? Math.atan2(by - ay, bx - ax) : 0;
  if (app.gesture && app.gesture.count === n) {
    app.panX += x - app.gesture.x;
    app.panY += y - app.gesture.y;
    if (n === 2 && app.gesture.span > 0) {
      zoomAt(x, y, span / app.gesture.span);
      // Two fingers also turn the canvas around their midpoint, as on Android.
      let turn = angle - app.gesture.angle;
      if (turn > Math.PI) turn -= 2 * Math.PI;
      if (turn < -Math.PI) turn += 2 * Math.PI;
      const cos = Math.cos(turn);
      const sin = Math.sin(turn);
      const dx = app.panX - x;
      const dy = app.panY - y;
      app.panX = x + cos * dx - sin * dy;
      app.panY = y + sin * dx + cos * dy;
      app.rotation += turn;
    }
    writeView();
    queueCompose();
  } else {
    app.gesture = app.gesture || { x: 0, y: 0, span: 0, count: 0, angle: 0 };
  }
  app.gesture.x = x;
  app.gesture.y = y;
  app.gesture.span = span;
  app.gesture.angle = angle;
  app.gesture.count = n;
}

export let cloneSource = null;  // Where the clone tool copies from, in canvas pixels.
let cloneDragging = false;

export function showCloneRing() {
  if (!cloneSource && app.opened) {
    cloneSource = [toCanvasX(overlay.width / 2 - 140 * dpr, overlay.height / 2), toCanvasY(overlay.width / 2 - 140 * dpr, overlay.height / 2)];
    app.cloneOffset = null;
  }
  if (!app.guideTouch || app.guideTouch === cloneTouch) app.guideTouch = cloneTouch;
  drawOverlay();
}

export function hideCloneRing() {
  if (app.guideTouch === cloneTouch) app.guideTouch = null;
  drawOverlay();
}

export function cloneTouch(event, phase) {
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  if (phase === "down") {
    if (!cloneSource) return false;
    const [sx, sy] = canvasToScreen(cloneSource[0], cloneSource[1]);
    cloneDragging = Math.hypot(sx - x, sy - y) < 36 * dpr * uiScale();
    return cloneDragging;
  }
  if (phase === "move" && cloneDragging) {
    cloneSource = [toCanvasX(x, y), toCanvasY(x, y)];
    app.cloneOffset = null;
    drawOverlay();
  }
  if (phase === "up") cloneDragging = false;
  return true;
}

export function drawCloneRing(c) {
  if (app.brush.mode !== "clone" || !cloneSource) return;
  const unit = dpr * uiScale();
  const [sx, sy] = canvasToScreen(cloneSource[0], cloneSource[1]);
  const radius = 16 * unit;
  for (const [width, style] of [[4.5, "rgba(30, 22, 18, 0.43)"], [2, "#FFFFFF"]]) {
    c.lineWidth = width * unit;
    c.strokeStyle = style;
    c.beginPath();
    c.arc(sx, sy, radius, 0, Math.PI * 2);
    c.moveTo(sx - radius * 0.45, sy);
    c.lineTo(sx + radius * 0.45, sy);
    c.moveTo(sx, sy - radius * 0.45);
    c.lineTo(sx, sy + radius * 0.45);
    c.stroke();
  }
}

export const TEXT_FIND_WIDTH = 512;
export let transforming = false;
let transformLayer = 0;
export let transformCorners = null;
let distorting = false;
const transformTouches = new Map();
let transformGesture = null;

function publishTransform() {
  engine.HEAPF32.set(app.layerMatrix, pointsOffset);
  engine._cap_set_layer_transform(transformLayer);
  queueCompose();
  moveTransformHandles();
}

export function startTransform() {
  if (onAdjustment()) return;
  const layer = activeLayer();
  if (!layer) return;
  closePanel();
  setEditingMask(false);
  transforming = true;
  transformLayer = layer.id;
  app.layerMatrix = IDENTITY;
  distorting = false;
  publishTransform();
  const distort = h("button", { className: "chip-dark" }, "Distort");
  distort.addEventListener("click", () => {
    distorting = !distorting;
    distort.classList.toggle("on", distorting);
    say(distorting ? "Drag a corner to bend the layer into perspective." : "Drag a corner to resize.");
  });
  transformBar.replaceChildren(h("div", { className: "pill-bar" }, distort,
    h("button", {
      className: "chip-dark",
      onClick: () => {
        finishTransform(false);
        startWarp();
      },
    }, "Warp"),
    h("button", { className: "chip-dark", onClick: () => finishTransform(false) }, "Cancel"),
    h("button", { className: "chip-dark main", onClick: () => finishTransform(true) }, "Done")));
  transformBar.hidden = false;
  say("Drag to move. Drag a corner to resize. Pinch to rotate.");
  showTransformHandles(layer.id);
}

export let warpValues = null;  // The box, left, top, right, bottom, then 16 points, while warping.
let warpDragged = -1;

// Where the warp surface puts a spot of its box, s and t from 0 to 1, as warpPoint() on Android.
function warpPoint(controls, s, t) {
  const bernstein = (i, v) => {
    const u = 1 - v;
    return [u * u * u, 3 * v * u * u, 3 * v * v * u, v * v * v][i];
  };
  let x = 0;
  let y = 0;
  for (let row = 0; row < 4; row++) {
    for (let column = 0; column < 4; column++) {
      const weight = bernstein(column, s) * bernstein(row, t);
      x += weight * controls[(row * 4 + column) * 2];
      y += weight * controls[(row * 4 + column) * 2 + 1];
    }
  }
  return [x, y];
}

function startWarp() {
  if (onAdjustment()) return;
  const layer = activeLayer();
  if (!layer) return;
  closePanel();
  setEditingMask(false);
  if (!engine._cap_layer_bounds(layer.id)) {
    say("This layer is empty");
    return;
  }
  const [x0, y0, x1, y1] = engine.HEAPF32.subarray(pointsOffset, pointsOffset + 4);
  // A little room around the drawing, so its edges bend too.
  const margin = Math.max(16, Math.trunc(Math.max(x1 - x0, y1 - y0) / 25));
  const left = Math.max(0, x0 - margin);
  const top = Math.max(0, y0 - margin);
  const right = Math.min(app.canvasWidth, x1 + margin);
  const bottom = Math.min(app.canvasHeight, y1 + margin);
  warpValues = [left, top, right, bottom];
  for (let row = 0; row < 4; row++) {
    for (let column = 0; column < 4; column++) warpValues.push(left + (right - left) * column / 3, top + (bottom - top) * row / 3);
  }
  engine._cap_begin_liquify(layer.id);
  pushWarp();
  transformBar.replaceChildren(h("div", { className: "pill-bar" },
    h("span", { className: "small" }, "Drag the points to bend the layer"),
    h("button", { className: "chip-dark", onClick: () => finishWarp(false) }, "Cancel"),
    h("button", { className: "chip-dark main", onClick: () => finishWarp(true) }, "Done")));
  transformBar.hidden = false;
  app.guideTouch = warpTouch;
}

function pushWarp() {
  engine.HEAPF32.set(warpValues, pointsOffset);
  engine._cap_warp();
  queueCompose();
  drawOverlay();
}

function warpTouch(event, phase) {
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  if (phase === "down") {
    const reach = 36 * dpr * uiScale();
    warpDragged = -1;
    let best = reach;
    for (let i = 0; i < 16; i++) {
      const [sx, sy] = canvasToScreen(warpValues[4 + i * 2], warpValues[5 + i * 2]);
      const distance = Math.hypot(sx - x, sy - y);
      if (distance < best) {
        best = distance;
        warpDragged = i;
      }
    }
    // A pen only moves points while warping; fingers away from the points pan and zoom as usual.
    return warpDragged >= 0 || event.pointerType !== "touch";
  }
  if (phase === "move" && warpDragged >= 0) {
    warpValues[4 + warpDragged * 2] = toCanvasX(x, y);
    warpValues[5 + warpDragged * 2] = toCanvasY(x, y);
    pushWarp();
  }
  if (phase === "up") warpDragged = -1;
  return true;
}

export function drawWarp(c) {
  if (!warpValues) return;
  const controls = warpValues.slice(4);
  const unit = dpr * uiScale();
  const path = new Path2D();
  for (let line = 0; line <= 3; line++) {
    for (const across of [true, false]) {
      for (let step = 0; step <= 24; step++) {
        const [px, py] = across ? warpPoint(controls, step / 24, line / 3) : warpPoint(controls, line / 3, step / 24);
        const [sx, sy] = canvasToScreen(px, py);
        if (step === 0) path.moveTo(sx, sy);
        else path.lineTo(sx, sy);
      }
    }
  }
  c.lineWidth = 3.5 * unit;
  c.strokeStyle = "rgba(30, 22, 18, 0.4)";
  c.stroke(path);
  c.lineWidth = 1.5 * unit;
  c.strokeStyle = "#FFFFFF";
  c.stroke(path);
  for (let i = 0; i < 16; i++) {
    const [sx, sy] = canvasToScreen(controls[i * 2], controls[i * 2 + 1]);
    c.beginPath();
    c.arc(sx, sy, 7 * unit, 0, Math.PI * 2);
    c.fillStyle = "#FFFFFF";
    c.fill();
    c.lineWidth = 2 * unit;
    c.strokeStyle = "#D85A30";
    c.stroke();
  }
}

function finishWarp(keep) {
  if (!warpValues) return;
  if (keep) {
    engine._cap_commit_liquify();
    recordStroke();
    markUnsaved();
  } else {
    engine._cap_cancel_liquify();
  }
  warpValues = null;
  app.guideTouch = null;
  transformBar.hidden = true;
  queueCompose();
  drawOverlay();
}

export function finishTransform(keep) {
  if (!transforming) return;
  transforming = false;
  if (keep) {
    engine.HEAPF32.set(app.layerMatrix, pointsOffset);
    engine._cap_set_layer_transform(transformLayer);
    engine._cap_commit_layer_transform();
    recordStroke();
    markUnsaved();
  } else {
    engine.HEAPF32.fill(0, pointsOffset, pointsOffset + 9);
    engine._cap_set_layer_transform(0);
  }
  handleLayer.replaceChildren();
  transformCorners = null;
  transformBar.hidden = true;
  queueCompose();
}

// Finds what's drawn on the layer, so its corners can carry handles that work with a pen.
function showTransformHandles(id) {
  const width = TEXT_FIND_WIDTH;
  const height = Math.max(1, Math.floor(width * app.doc.height / app.doc.width));
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer_thumbnail(id, width, height, pointer);
  const small = engine.HEAPU8.subarray(pointer, pointer + size);
  let left = width;
  let top = height;
  let right = -1;
  let bottom = -1;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (small[(y * width + x) * 4 + 3] <= 8) continue;
      left = Math.min(left, x);
      right = Math.max(right, x + 1);
      top = Math.min(top, y);
      bottom = Math.max(bottom, y + 1);
    }
  }
  engine._free(pointer);
  if (right < 0) return;
  const scale = app.doc.width / width;
  transformCorners = [left * scale, top * scale, right * scale, top * scale, right * scale, bottom * scale, left * scale, bottom * scale];
  handleLayer.replaceChildren(...[0, 1, 2, 3].map((corner) => transformHandle(corner)));
  moveTransformHandles();
}

function transformedToScreen(x, y) {
  const [lx, ly] = mapPoint(app.layerMatrix, x, y);
  const [sx, sy] = canvasToScreen(lx, ly);
  return [sx / dpr, sy / dpr];
}

function transformHandle(corner) {
  const handle = h("div", { className: "quiet-handle", ariaLabel: "Resize" });
  let lastDistance = 0;
  let startX = 0;
  let startY = 0;
  let startSpot = [0, 0];
  handle.addEventListener("pointerdown", (event) => {
    event.stopPropagation();
    handle.setPointerCapture(event.pointerId);
    startX = event.clientX;
    startY = event.clientY;
    startSpot = transformedToScreen(transformCorners[corner * 2], transformCorners[corner * 2 + 1]);
    const across = (corner + 2) % 4;
    const anchor = transformedToScreen(transformCorners[across * 2], transformCorners[across * 2 + 1]);
    lastDistance = Math.hypot(event.clientX - anchor[0], event.clientY - anchor[1]);
  });
  handle.addEventListener("pointermove", (event) => {
    if (!handle.hasPointerCapture(event.pointerId)) return;
    if (distorting) {
      moveTransformCorner(corner, startSpot[0] + event.clientX - startX, startSpot[1] + event.clientY - startY);
      return;
    }
    const across = (corner + 2) % 4;
    const anchor = transformedToScreen(transformCorners[across * 2], transformCorners[across * 2 + 1]);
    const distance = Math.hypot(event.clientX - anchor[0], event.clientY - anchor[1]);
    if (lastDistance > 1 && distance > 1) {
      applyTransform(scaleAround(distance / lastDistance, anchor[0] * dpr, anchor[1] * dpr));
      lastDistance = distance;
    }
  });
  return handle;
}

export function moveTransformHandles() {
  if (!transformCorners) return;
  [...handleLayer.children].forEach((handle, corner) => {
    const [x, y] = transformedToScreen(transformCorners[corner * 2], transformCorners[corner * 2 + 1]);
    handle.style.left = `${toUi(x) - 18}px`;
    handle.style.top = `${toUi(y) - 18}px`;
  });
}

// Applies a change made on screen, in buffer pixels, to the layer's own transform.
function applyTransform(change) {
  const view = viewMatrix();
  const inverse = invert3(view);
  if (!inverse) return;
  app.layerMatrix = multiply3(inverse, multiply3(change, multiply3(view, app.layerMatrix)));
  publishTransform();
}

// Pins one corner to a point on screen while the other three stay, bending the layer.
function moveTransformCorner(corner, screenX, screenY) {
  const inverse = invert3(viewMatrix());
  const target = [];
  for (let index = 0; index < 4; index++) {
    const [x, y] = index === corner ? [screenX, screenY] : transformedToScreen(transformCorners[index * 2], transformCorners[index * 2 + 1]);
    target.push(...mapPoint(inverse, x * dpr, y * dpr));
  }
  const bent = polyToPoly(transformCorners, target);
  if (!bent) return;
  app.layerMatrix = bent;
  publishTransform();
}

// One pointer moves the layer; two pinch, turn, and move it together.
export function transformPointer(event, type) {
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  if (type === "down") {
    capture(event);
    transformTouches.set(event.pointerId, [x, y]);
    transformGesture = null;
    return;
  }
  if (!transformTouches.has(event.pointerId)) return;
  if (type === "up") {
    transformTouches.delete(event.pointerId);
    transformGesture = null;
    return;
  }
  transformTouches.set(event.pointerId, [x, y]);
  const points = [...transformTouches.values()].slice(0, 2);
  const cx = points.reduce((s, p) => s + p[0], 0) / points.length;
  const cy = points.reduce((s, p) => s + p[1], 0) / points.length;
  const span = points.length === 2 ? Math.hypot(points[1][0] - points[0][0], points[1][1] - points[0][1]) : 0;
  const angle = points.length === 2 ? Math.atan2(points[1][1] - points[0][1], points[1][0] - points[0][0]) : 0;
  if (transformGesture && transformGesture.count === points.length) {
    let change = translate3(cx - transformGesture.x, cy - transformGesture.y);
    if (points.length === 2 && transformGesture.span > 1 && span > 1) {
      change = multiply3(scaleAround(span / transformGesture.span, cx, cy), change);
      change = multiply3(rotateAround(angle - transformGesture.angle, cx, cy), change);
    }
    applyTransform(change);
  }
  transformGesture = { x: cx, y: cy, span, angle, count: points.length };
}

const LIQUIFY_TOOLS = ["Push", "Grow", "Shrink", "Restore"];
export let liquifying = false;
let liquifyTool = 0;
let liquifyStrength = 0.5;
export let liquifyPointer = -1;
let liquifyLast = [0, 0];
export let liquifyRing = null;

export function startLiquify() {
  if (onAdjustment()) return;
  const layer = activeLayer();
  if (!layer) return;
  closePanel();
  setEditingMask(false);
  liquifying = true;
  liquifyTool = 0;
  engine._cap_begin_liquify(layer.id);
  const build = () => {
    transformBar.replaceChildren(h("div", { className: "pill-bar" },
      h("div", { className: "liquify-tools" }, segmented(LIQUIFY_TOOLS, liquifyTool, (index) => {
        liquifyTool = index;
        build();
      })),
      h("input", {
        className: "range liquify-strength", type: "range", min: "0", max: "100", value: String(Math.round(liquifyStrength * 100)), ariaLabel: "Strength",
        onInput: (event) => { liquifyStrength = Math.max(Number(event.target.value), 5) / 100; },
      }),
      h("button", { className: "chip-dark", onClick: () => finishLiquify(false) }, "Cancel"),
      h("button", { className: "chip-dark main", onClick: () => finishLiquify(true) }, "Done")));
  };
  build();
  transformBar.hidden = false;
  say("Push the image with your pen. Your size slider sets the brush.", true);
  queueCompose();
}

export function finishLiquify(keep) {
  if (!liquifying) return;
  liquifying = false;
  if (keep) {
    engine._cap_commit_liquify();
    recordStroke();
    markUnsaved();
  } else {
    engine._cap_cancel_liquify();
  }
  transformBar.hidden = true;
  liquifyRing = null;
  drawOverlay();
  queueCompose();
}

// Shows the reach of the liquify brush, as BrushRing does.
export function showLiquifyRing(event) {
  liquifyRing = [event.clientX * dpr, event.clientY * dpr, settingsFor(app.brush).diameter / 2 * zoom];
  drawOverlay();
}

export function liquifyPointerEvent(event, type) {
  showLiquifyRing(event);
  const x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  const y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  if (type === "down") {
    capture(event);
    liquifyPointer = event.pointerId;
    liquifyLast = [x, y];
    return;
  }
  if (event.pointerId !== liquifyPointer) return;
  if (type === "up") {
    liquifyPointer = -1;
    return;
  }
  const events = event.getCoalescedEvents ? event.getCoalescedEvents() : [event];
  for (const sample of events.length ? events : [event]) {
    const sx = toCanvasX(sample.clientX * dpr, sample.clientY * dpr);
    const sy = toCanvasY(sample.clientX * dpr, sample.clientY * dpr);
    const pressure = sample.pointerType === "mouse" ? 0.5 : sample.pressure;
    const strength = liquifyStrength * Math.min(1, Math.max(0.2, pressure));
    engine._cap_liquify_dab(liquifyLast[0], liquifyLast[1], sx, sy, settingsFor(app.brush).diameter / 2, strength, liquifyTool);
    liquifyLast = [sx, sy];
  }
  queueCompose();
}
