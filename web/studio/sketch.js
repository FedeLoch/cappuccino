// 3D layers: their pencils, the surface they land on, and turning them. StudioSketch.kt is the same on Android.

import ICONS from "../icons.js";
import { h } from "../ui.js";
import { engine } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { selectTool } from "./bars.js";
import { feltPressure, pressureTable, settingsFor, surfaceFor } from "./brush.js";
import { activeLayer, addLayer, duplicateLayer, layerById, layers, recordStroke } from "./layers.js";
import { applyScene } from "./model.js";
import { say } from "./panels.js";
import { app, loadPreference, savePreference, studioView } from "./state.js";
import { hexToRgb } from "./strokes.js";
import { dpr, queueCompose, toCanvasX, toCanvasY } from "./view.js";

const pencil = (id, label, sketch, size, texture = {}) => ({
  id: `sketch-${id}`, label, sketch, size, eraser: false, mode: "paint", tip: null, hardness: 1, minScale: 0.35, spacing: 0.04, flow: 1,
  pressureFlow: 0, grain: 0, scatter: 0, sizeJitter: 0, angleJitter: 0, shadeJitter: 0, hueJitter: 0, strokeJitter: 0, taper: 0, wet: 0,
  paper: 0, paperDepth: 0.8, paperScale: 1, rough: 0, ...texture,
});

// In the engine's order, with the same numbers as SKETCH_PENCILS in Model.kt.
export const SKETCH_PENCILS = [
  pencil("pencil", "3D pencil", 0, 20, { paper: 1, paperDepth: 0.85, rough: 0.25 }),
  pencil("ink", "3D ink", 1, 16),
  pencil("ribbon", "Ribbon", 2, 70),
  pencil("tube", "Tube", 3, 60),
  pencil("hatch", "Hatching", 4, 90),
  pencil("charcoal", "3D charcoal", 5, 60, { paper: 8, paperDepth: 0.9, paperScale: 1, rough: 0.7 }),
  pencil("dry", "3D dry brush", 6, 110, { paper: 6, paperDepth: 0.85, paperScale: 1.2, rough: 0.7 }),
];

const SURFACES = [[1, "sheet", "Sheet"], [5, "sheet_curved", "Curved sheet"], [2, "sphere", "Ball"], [3, "cylinder", "Cylinder"], [4, "cube", "Box"],
  [6, "figure", "Figure"], [7, "head", "Head"], [8, "dice", "Your reference"]];
const REFERENCE = 8;
const HANDLE = 13;  // The surface's handles, in CSS pixels, and how close a touch has to be.
const HANDLE_REACH = 24;

const bar = h("div", { id: "sketch-bar", hidden: true });
studioView.append(bar);

export const onSketch = () => Boolean(activeLayer()?.sketch) && !app.editingMask;

// The pencils go with the layer: a 3D one takes 3D pencils, and paint gets its last brush back.
export function followLayer() {
  if (!app.doc) return;
  const on = onSketch();
  document.body.classList.toggle("on-sketch", on);
  bar.hidden = !on || app.interfaceHidden;
  engine._cap_set_sketch_guide(on ? HANDLE * dpr : 0);
  if (on && app.brush.sketch === undefined && !app.brush.eraser) selectTool(lastPencil());
  if (!on && app.brush.sketch !== undefined) selectTool(app.lastBrush);
  if (on) showBar();
  queueCompose();
}

export const lastPencil = () => SKETCH_PENCILS.find((kind) => kind.id === loadPreference("sketchPencil", "")) || SKETCH_PENCILS[0];
export const rememberPencil = (kind) => savePreference("sketchPencil", kind.id);

function showBar() {
  const current = engine._cap_sketch_surface();
  const button = (icon, title, on, click) => h("button", { className: on ? "icon on" : "icon", ariaLabel: title, title, innerHTML: ICONS[icon], onClick: click });
  bar.replaceChildren(h("div", { className: "pill-bar" },
    SURFACES.map(([shape, icon, title]) => button(icon, title, shape === current, () => {
      if (shape === REFERENCE) applyScene();
      engine._cap_set_sketch_surface(shape);
      if (shape === 5) say("Draw a line. It becomes a sheet with that curve.");
      showBar();
      queueCompose();
    })),
    h("span", { className: "bar-gap" }),
    button("front", "Look from the front", false, () => {
      const turn = Math.PI * 2;
      const yaw = engine._cap_sketch_yaw();
      glide(Math.round(yaw / turn) * turn - yaw, -engine._cap_sketch_pitch());
    })));
}

// Turns every 3D layer smoothly, then draws them sharp.
let gliding = 0;
let landGlide = null;  // Finishes the turn at once.
function glide(yaw, pitch) {
  landGlide?.();
  const steps = matchMedia("(prefers-reduced-motion: reduce)").matches ? 1 : 16;
  let done = 0;
  const step = (index) => {
    const share = 1 - (1 - index / steps) ** 3;
    engine._cap_turn_sketch(yaw * (share - done), pitch * (share - done));
    done = share;
    if (index < steps) {
      gliding = setTimeout(() => step(index + 1), 16);
    } else {
      landGlide = null;
      engine._cap_settle_sketches();
      keepView();
    }
    queueCompose();
  };
  landGlide = () => {
    clearTimeout(gliding);
    step(steps);
  };
  step(1);
}

function keepView() {
  app.doc.manifest.sketchView = [engine._cap_sketch_yaw(), engine._cap_sketch_pitch()];
  markUnsaved();
}

export function addSketchLayer() {
  const count = layers().length;
  addLayer({ sketch: true });
  if (layers().length === count) return;
  followLayer();
  if (!loadPreference("sketchSeen", false)) {
    savePreference("sketchSeen", true);
    say("Draw on the sheet. Drag outside it to turn everything.", true);
  }
}

// A new 3D layer with your reference as its surface. The first one starts from the side you saw it.
export function drawOnReference(yaw, pitch) {
  const first = !layers().some((layer) => layer.sketch);
  const count = layers().length;
  addSketchLayer();
  if (layers().length === count) return false;
  applyScene();
  engine._cap_set_sketch_surface(REFERENCE);
  if (first) {
    engine._cap_set_sketch_view(yaw, pitch);
    keepView();
  }
  showBar();
  queueCompose();
  return true;
}

// Leaves the 3D layer hidden and works on a painted copy of it, so nothing is lost.
export function convertToPaint(layer) {
  const count = layers().length;
  duplicateLayer(layer, (copy) => {
    engine._cap_flatten_sketch(copy.id);
    copy.sketch = false;
    copy.name = layer.name;
    layerById(layer.id).visible = false;
  });
  if (layers().length === count) return;
  followLayer();
  say("Now it's paint. The 3D layer waits under it, hidden.");
}

let pointer = -1;
let kindInHand = null;

const spot = (event) => [toCanvasX(event.clientX * dpr, event.clientY * dpr), toCanvasY(event.clientX * dpr, event.clientY * dpr)];

// A mouse draws like a relaxed pen, a little fuller than on paint, since these pencils have no build-up.
function pressureOf(event) {
  const raw = event.pointerType === "mouse" ? 0.7 : Math.max(event.pressure, 0.01);
  return Math.max(0.01, feltPressure(raw, pressureTable(kindInHand), 0, 0));
}

// draws is false for a finger, which turns the view and moves the surface.
export function sketchDown(event, kind, draws) {
  if (pointer !== -1) return false;
  landGlide?.();
  pointer = event.pointerId;
  kindInHand = kind;
  const settings = settingsFor(kind);
  const surface = surfaceFor(kind);
  const [red, green, blue] = hexToRgb(app.color);
  const [x, y] = spot(event);
  const zoom = Math.abs(toCanvasX(100, 0) - toCanvasX(0, 0)) + Math.abs(toCanvasY(100, 0) - toCanvasY(0, 0));
  engine._cap_sketch_down(kind.sketch ?? 0, settings.diameter, red, green, blue, surface.paper, surface.depth, surface.scale, surface.rough,
    kind.eraser ? 1 : 0, draws ? 1 : 0, x, y, pressureOf(event), HANDLE_REACH * dpr * zoom / 100);
  queueCompose();
  return true;
}

export function sketchMove(event) {
  if (event.pointerId !== pointer) return false;
  const all = event.getCoalescedEvents?.() || [];
  for (const each of all.length ? all : [event]) engine._cap_sketch_move(...spot(each), pressureOf(each));
  queueCompose();
  return true;
}

export function sketchUp(event, cancelled) {
  if (event && event.pointerId !== pointer) return false;
  if (pointer === -1) return false;
  pointer = -1;
  if (cancelled) {
    engine._cap_sketch_cancel();
  } else {
    const did = engine._cap_sketch_up();
    if (did === 1) {
      recordStroke();
      markUnsaved();
    }
    if (did === 2) keepView();
    if (did === 4) {
      showBar();
      glide(0.75, 0.22);
    }
  }
  queueCompose();
  return true;
}

export const sketching = () => pointer !== -1;

// What every 3D layer holds, to save with the artwork.
export function readSketches() {
  landGlide?.();
  const held = {};
  for (const layer of layers()) {
    if (!layer.sketch) continue;
    const start = engine._cap_read_sketch(layer.id);
    const bytes = engine.HEAPU8.subarray(start, start + engine._cap_sketch_size());
    let text = "";
    for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192));
    held[layer.id] = btoa(text);
  }
  return held;
}

export function writeSketches(manifest) {
  clearTimeout(gliding);
  landGlide = null;
  const [yaw, pitch] = manifest.sketchView || [-0.42, 0.26];
  engine._cap_set_sketch_view(yaw, pitch);
  for (const layer of manifest.layers) {
    if (!layer.sketch) continue;
    engine._cap_make_sketch(layer.id);
    const saved = manifest.sketches?.[layer.id];
    if (!saved) continue;
    const bytes = Uint8Array.from(atob(saved), (ch) => ch.charCodeAt(0));
    const start = engine._malloc(bytes.length);
    engine.HEAPU8.set(bytes, start);
    engine._cap_write_sketch(layer.id, start, bytes.length);
    engine._free(start);
  }
}
