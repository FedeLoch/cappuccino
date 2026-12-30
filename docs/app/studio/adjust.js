// Adjustments and filters.

import { tr } from "../i18n.js";
import { h, svg } from "../ui.js";
import { ADJUSTMENT_KINDS, FILTERS, engine, pointsOffset, recentColors } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { setColor } from "./bars.js";
import {
  activeLayer, deleteLayer, duplicateLayer, editLayers, engineLayers, layerById, layerSlots, layers,
  newLayer, recordStroke, refreshLayers, sayFull, setEditingMask, syncLayers,
} from "./layers.js";
import {
  closePanel, gap, rerender, say, segmented, showPanel, smallChip, toolSlider,
} from "./panels.js";
import { markSelection } from "./selection.js";
import { PAPERS, app, panel } from "./state.js";
import { hexToRgb } from "./strokes.js";
import { colorHex, colorInt } from "./text.js";
import { dpr, queueCompose, toCanvasX, toCanvasY } from "./view.js";

// Hue and saturation as a layer. On a layer's own paint, the Adjust panel does this.
export const HUE_KIND = {
  label: "Hue", id: 25, icon: "fx_hue", about: "Turns, strengthens, or lightens every color.",
  sliders: [["Hue", -0.5, 0.5, 0, "hue"], ["Saturation", 0, 2, 1, "times"], ["Brightness", -0.5, 0.5, 0, "signed"]],
};

// The filter panel's tabs, each with its filters by number.
const FILTER_GROUPS = [
  ["Color", [9, 6, 10, 11, 5]],
  ["Light", [17, 18, 20, 8, 19, 12, 21, 7]],
  ["Texture", [22, 23, 24, 4, 13]],
  ["Focus", [1, 2, 16, 3, 14, 15]],
];
const FILTER_VALUES = 8;  // How many slider values the engine takes for a filter.
// Where a filter's place on the canvas starts among its sliders, across and then down, or -1.
const filterPlace = (kind) => kind.sliders.findIndex(([label]) => label === "Across");
// The time of day filter's hours, from one end of its slider to the other.
const DAY_HOURS = ["sunrise", "morning", "noon", "golden hour", "sunset", "dusk", "night"];
const LIGHT_FILTER = 8;
const CURVES_FILTER = 9;
const CURVE_CHANNELS = ["Value", "Red", "Green", "Blue"];
const CURVE_COLORS = ["#F1EFE8", "#E0604A", "#6BBF6A", "#5B8FE0"];
const straightCurve = () => [[0, 0], [1, 1]];
let curves = CURVE_CHANNELS.map(straightCurve);
let curveChannel = 0;

// The curve through points at 256 steps, from 0 to 255, smooth and never overshooting, as
// curveTable() in Model.kt.
export function curveTable(points) {
  const sorted = [...points].sort((a, b) => a[0] - b[0]);
  const x = sorted.map((p) => p[0]);
  const y = sorted.map((p) => p[1]);
  const n = x.length;
  const secant = x.slice(0, -1).map((_, i) => (y[i + 1] - y[i]) / Math.max(x[i + 1] - x[i], 1e-6));
  const tangent = x.map((_, i) => (i === 0 ? secant[0] : i === n - 1 ? secant[n - 2]
    : secant[i - 1] * secant[i] <= 0 ? 0 : (secant[i - 1] + secant[i]) / 2));
  for (let i = 0; i < n - 1; i++) {
    if (secant[i] === 0) {
      tangent[i] = 0;
      tangent[i + 1] = 0;
      continue;
    }
    const a = tangent[i] / secant[i];
    const b = tangent[i + 1] / secant[i];
    const length = a * a + b * b;
    if (length > 9) {
      const scale = 3 / Math.sqrt(length);
      tangent[i] = scale * a * secant[i];
      tangent[i + 1] = scale * b * secant[i];
    }
  }
  return Array.from({ length: 256 }, (_, step) => {
    const at = step / 255;
    let value;
    if (at <= x[0]) value = y[0];
    else if (at >= x[n - 1]) value = y[n - 1];
    else {
      let i = 0;
      while (at > x[i + 1]) i++;
      const h = x[i + 1] - x[i];
      const t = (at - x[i]) / h;
      value = (2 * t ** 3 - 3 * t * t + 1) * y[i] + (t ** 3 - 2 * t * t + t) * h * tangent[i]
        + (-2 * t ** 3 + 3 * t * t) * y[i + 1] + (t ** 3 - t * t) * h * tangent[i + 1];
    }
    return Math.round(Math.min(1, Math.max(0, value)) * 255);
  });
}

// Writes curves where the engine reads them: red, green, blue, then value, for each of 256 steps.
function writeCurves(lines) {
  const tables = lines.map(curveTable);
  const at = engine._cap_curves();
  for (let step = 0; step < 256; step++) {
    engine.HEAPU8[at + step * 4] = tables[1][step];
    engine.HEAPU8[at + step * 4 + 1] = tables[2][step];
    engine.HEAPU8[at + step * 4 + 2] = tables[3][step];
    engine.HEAPU8[at + step * 4 + 3] = tables[0][step];
  }
}

function pushCurves() {
  writeCurves(curves);
  engine._cap_set_curves();
}

// The Curves line: drag a point to bend it, tap the line to add a point, drag a point out of the
// square to remove it. The two ends stay at the left and right edges.
export function curvesEditor(pointsOf = () => curves[curveChannel], lineColor = () => CURVE_COLORS[curveChannel], changed = pushFilter, side = 272) {
  const pad = 10;
  const ratio = window.devicePixelRatio || 1;
  const canvasElement = h("canvas", { className: "curves", width: side * ratio, height: side * ratio, });
  canvasElement.style.width = canvasElement.style.height = `${side}px`;
  const c = canvasElement.getContext("2d");
  const sx = (v) => (pad + v * (side - 2 * pad)) * ratio;
  const sy = (v) => (pad + (1 - v) * (side - 2 * pad)) * ratio;
  const draw = () => {
    const points = pointsOf();
    c.clearRect(0, 0, canvasElement.width, canvasElement.height);
    c.fillStyle = getComputedStyle(document.body).getPropertyValue("--surface-raised") || "#3a3a38";
    c.beginPath();
    c.roundRect(0, 0, canvasElement.width, canvasElement.height, 12 * ratio);
    c.fill();
    c.strokeStyle = "rgba(241, 239, 232, 0.2)";
    c.lineWidth = ratio;
    c.beginPath();
    for (let q = 1; q <= 3; q++) {
      c.moveTo(sx(q / 4), sy(0));
      c.lineTo(sx(q / 4), sy(1));
      c.moveTo(sx(0), sy(q / 4));
      c.lineTo(sx(1), sy(q / 4));
    }
    c.moveTo(sx(0), sy(0));
    c.lineTo(sx(1), sy(1));
    c.stroke();
    const table = curveTable(points);
    c.strokeStyle = lineColor();
    c.lineWidth = 2.5 * ratio;
    c.beginPath();
    table.forEach((value, step) => (step ? c.lineTo(sx(step / 255), sy(value / 255)) : c.moveTo(sx(0), sy(value / 255))));
    c.stroke();
    for (const [x, y] of points) {
      c.beginPath();
      c.arc(sx(x), sy(y), 6 * ratio, 0, Math.PI * 2);
      c.fillStyle = "#FFFFFF";
      c.fill();
      c.strokeStyle = "#D85A30";
      c.lineWidth = 2 * ratio;
      c.stroke();
    }
  };
  let dragged = -1;
  const place = (event) => {
    const box = canvasElement.getBoundingClientRect();
    const px = (event.clientX - box.left) / box.width * side;
    const py = (event.clientY - box.top) / box.height * side;
    return [px, py, Math.min(1, Math.max(0, (px - pad) / (side - 2 * pad))), Math.min(1, Math.max(0, 1 - (py - pad) / (side - 2 * pad)))];
  };
  canvasElement.addEventListener("pointerdown", (event) => {
    canvasElement.setPointerCapture(event.pointerId);
    const points = pointsOf();
    points.sort((a, b) => a[0] - b[0]);
    const [px, py, x, y] = place(event);
    dragged = points.findIndex(([qx, qy]) => Math.hypot(sx(qx) / ratio - px, sy(qy) / ratio - py) < 24);
    if (dragged < 0) {
      const point = [x, y];
      points.push(point);
      points.sort((a, b) => a[0] - b[0]);
      dragged = points.indexOf(point);
    }
    draw();
    changed();
  });
  canvasElement.addEventListener("pointermove", (event) => {
    if (dragged < 0 || !canvasElement.hasPointerCapture(event.pointerId)) return;
    const points = pointsOf();
    const [px, py, x, y] = place(event);
    const ends = dragged === 0 || dragged === points.length - 1;
    if (!ends && (px < -32 || px > side + 32 || py < -32 || py > side + 32)) {
      points.splice(dragged, 1);
      dragged = -1;
    } else {
      points[dragged][1] = y;
      if (!ends) {
        const low = points[dragged - 1][0] + 0.01;
        const high = points[dragged + 1][0] - 0.01;
        points[dragged][0] = Math.min(Math.max(x, low), Math.max(low, high));
      }
    }
    draw();
    changed();
  });
  canvasElement.addEventListener("pointerup", () => { dragged = -1; });
  draw();
  return canvasElement;
}
const SOFT_LIGHT_BLEND = 6;
// Where light comes from, by eighths of a turn counterclockwise from the right.
const LIGHT_DIRECTIONS = ["right", "upper right", "top", "upper left", "left", "lower left", "bottom", "lower right"];

// The engine's values for a filter: the light filter wants roundness, height, strength, then direction.
const engineFilterValues = (kind, values) => (kind.id === LIGHT_FILTER ? [values[2], values[1], values[3], values[0], 0, 0, 0, 0] : values);
const FILTER_STEPS = 240;

// How a filter slider's value reads beside it.
function filterValueText([, low, high, , unit], value) {
  switch (unit) {
    case "px": return `${Math.round(value)} px`;
    case "deg": return `${Math.round(value * 180 / Math.PI)}°`;
    case "level": return `${Math.round(value * 255)}`;
    case "gamma": return value.toFixed(2);
    case "times": return `${Math.round(value * 100)}%`;
    case "signed": return `${value > 0.005 ? "+" : ""}${Math.round(value * 100)}`;
    case "tones": return value < 0.34 ? "shadows" : value > 0.66 ? "highlights" : "midtones";
    case "hue": return `${Math.round(value * 360)}°`;
    case "hour": return DAY_HOURS[Math.round(value * (DAY_HOURS.length - 1))];
    case "paper": return PAPERS[Math.round(value) + 1];
    case "dir": return LIGHT_DIRECTIONS[((Math.round(value / (Math.PI / 4)) % 8) + 8) % 8];
    default: return `${Math.round((value - low) / (high - low) * 100)}%`;
  }
}

let adjustment = [0, 1, 0, 0, 0, 0];
let filterGroup = 0;
let touchBeforeFilter = null;  // Whatever followed touches before the filters opened.

export function startValues(kind) {
  const values = new Array(FILTER_VALUES).fill(0);
  kind.sliders.forEach(([, , , start], index) => { values[index] = start; });
  return values;
}

// Moves a filter's lamp, or whatever else it places, with one finger while its panel is open.
function filterTouch(event, phase) {
  const place = filterPlace(app.filter);
  if (app.panelKey !== "filter" || place < 0) return touchBeforeFilter?.(event, phase) ?? false;
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  app.filterValues[place] = Math.min(1, Math.max(0, toCanvasX(x, y) / app.canvasWidth));
  app.filterValues[place + 1] = Math.min(1, Math.max(0, toCanvasY(x, y) / app.canvasHeight));
  pushFilter();
  return true;
}

export function stopPlacingFilter() {
  if (app.guideTouch === filterTouch) app.guideTouch = touchBeforeFilter;
  touchBeforeFilter = null;
}

function pushAdjustment() {
  engine.HEAPF32.set(adjustment, pointsOffset);
  engine._cap_set_adjustment(1);
  queueCompose();
}

export function adjustPanel() {
  adjustment = [0, 1, 0, 0, 0, 0];
  pushAdjustment();
  const body = h("div", { className: "column" }, h("div", { className: "title" }, "Adjust layer"));
  const slider = (title, index, low, high) => body.append(toolSlider(title, 50, (value) => {
    adjustment[index] = low + (high - low) * value / 100;
    pushAdjustment();
  }));
  slider("Hue", 0, -0.5, 0.5);
  slider("Saturation", 1, 0, 2);
  slider("Brightness", 2, -0.5, 0.5);
  slider("Shadows", 3, -0.5, 0.5);
  slider("Midtones", 4, -0.5, 0.5);
  slider("Highlights", 5, -0.5, 0.5);
  body.append(gap(h("div", { className: "chips" },
    smallChip("Cancel", false, () => closePanel()),
    smallChip("Apply", true, () => {
      app.panelKey = "";
      panel.hidden = true;
      pushAdjustment();
      engine._cap_commit_adjustment(0);
      recordStroke();
      markUnsaved();
      queueCompose();
    }))));
  return body;
}

function pushFilter(shown = true, shadeOnly = false) {
  if (app.filter.id === CURVES_FILTER) pushCurves();
  engine.HEAPF32.set(engineFilterValues(app.filter, app.filterValues), pointsOffset);
  // The light filter reads its color slot as a switch: shading alone, for its own layer.
  const rgb = app.filter.id === LIGHT_FILTER ? [0, shadeOnly ? 1 : 0, 0] : hexToRgb(app.color);
  engine._cap_set_filter(shown ? 1 : 0, app.filter.id, rgb[0], rgb[1], rgb[2]);
  queueCompose();
}

function chooseFilter(kind) {
  if (kind.id === CURVES_FILTER) {
    curves = CURVE_CHANNELS.map(straightCurve);
    curveChannel = 0;
  }
  app.filter = kind;
  filterGroup = Math.max(0, FILTER_GROUPS.findIndex(([, ids]) => ids.includes(kind.id)));
  app.filterValues = startValues(kind);
  pushFilter();
  rerender();
}

export function openFilters() {
  if (activeLayer()?.adjust) return openAdjustment();
  if (onAdjustment()) return;
  setEditingMask(false);
  closePanel();
  chooseFilter(app.filter);
  touchBeforeFilter = app.guideTouch;
  app.guideTouch = filterTouch;
  showPanel("filter", filterPanel);
}

// A slider with its name on the left and its value on the right. It changes values in place.
function filterSlider(slider, index, values, push) {
  const [label, low, high] = slider;
  const span = high - low;
  const value = h("span", {}, tr(filterValueText(slider, values[index])));
  return h("div", { className: "column" },
    gap(h("div", { className: "row small" }, h("span", { className: "grow" }, label), value)),
    h("input", {
      className: "range", type: "range", min: "0", max: String(FILTER_STEPS), ariaLabel: label,
      value: String(Math.round((values[index] - low) / span * FILTER_STEPS)),
      onInput: (event) => {
        values[index] = low + span * Number(event.target.value) / FILTER_STEPS;
        value.textContent = tr(filterValueText(slider, values[index]));
        push();
      },
    }));
}

// The current color, yours, and recent ones, with the current one marked.
function colorRow(current, pick) {
  const colors = [...new Set([current, app.color, ...recentColors].map((it) => it.toUpperCase()))].slice(0, 8);
  return h("div", { className: "filter-colors" }, colors.map((value) => h("button", {
    className: value === current.toUpperCase() ? "on" : "", ariaLabel: "Color swatch", style: { background: value }, onClick: () => pick(value),
  })));
}

// Held down, shows how things were; let go and the change is back.
function compareChip(title, show) {
  const compare = smallChip("Compare", false, () => {});
  compare.title = tr(title);
  compare.addEventListener("pointerdown", (event) => {
    compare.setPointerCapture(event.pointerId);
    compare.classList.add("on");
    show(false);
  });
  const release = () => {
    compare.classList.remove("on");
    show(true);
  };
  compare.addEventListener("pointerup", release);
  compare.addEventListener("pointercancel", release);
  return compare;
}

function filterPanel() {
  const layer = activeLayer();
  const tile = (kind) => h("button", { className: kind === app.filter ? "icon-tile on" : "icon-tile", ariaLabel: kind.label, onClick: () => chooseFilter(kind) },
    svg(kind.icon), h("span", {}, kind.label));
  const body = h("div", { className: "column" },
    h("div", { className: "row" },
      h("div", { className: "title grow" }, "Filters"),
      // Which layer it lands on, since the panel covers the layer list.
      layer && h("div", { className: "small filter-layer", translate: false }, layer.name)),
    gap(segmented(FILTER_GROUPS.map(([name]) => name), filterGroup, (index) => {
      chooseFilter(FILTERS.find((kind) => kind.id === FILTER_GROUPS[index][1][0]));
    })),
    gap(h("div", { className: "tile-grid" }, FILTER_GROUPS[filterGroup][1].map((id) => tile(FILTERS.find((kind) => kind.id === id))))),
    gap(h("div", { className: "small" }, app.filter.about)));
  if (app.filter.id === CURVES_FILTER) {
    body.append(
      gap(segmented(CURVE_CHANNELS, curveChannel, (index) => {
        curveChannel = index;
        rerender();
      })),
      gap(curvesEditor()));
  }
  const place = filterPlace(app.filter);
  app.filter.sliders.forEach((slider, index) => {
    // Its place on the canvas is set by dragging there, so those two need no sliders.
    if (place >= 0 && (index === place || index === place + 1)) return;
    body.append(filterSlider(slider, index, app.filterValues, pushFilter));
  });
  if (app.filter.usesColor) {
    body.append(gap(h("div", { className: "small" }, "Color")), gap(colorRow(app.color, (value) => {
      setColor(value);
      pushFilter();
      rerender();
    })));
  }
  body.append(gap(h("div", { className: "chips" },
    compareChip("Hold to see the layer without the filter", (shown) => pushFilter(shown)),
    smallChip("Reset", false, () => chooseFilter(app.filter)),
    h("span", { className: "grow" }),
    smallChip("Cancel", false, () => closePanel()),
    smallChip("Apply", true, () => {
      app.panelKey = "";
      panel.hidden = true;
      stopPlacingFilter();
      commitFilter();
    }))));
  return body;
}

function commitFilter() {
  if (app.filter.id === LIGHT_FILTER) return commitLight();
  pushFilter();
  engine._cap_commit_filter();
  recordStroke();
  markUnsaved();
  queueCompose();
}

// Light lands on a copy of the layer, clipped to it in Soft light, so it stays editable.
function commitLight() {
  const source = activeLayer();
  if (!source) return;
  duplicateLayer(source);
  const light = activeLayer();
  if (!light || light.id === source.id) return;
  editLayers(() => {
    const it = layerById(light.id);
    it.name = tr("%1 light", source.name);
    it.clip = true;
    it.blend = SOFT_LIGHT_BLEND;
    it.opacity = 1;
  }, { structural: false });
  pushFilter(true, true);
  engine._cap_commit_filter();
  recordStroke();
  markUnsaved();
  queueCompose();
  refreshLayers();
}

const startAdjustment = (kind, tint) => ({
  kind: kind.id, values: kind.sliders.map(([, , , start]) => start), color: tint,
  curves: kind.id === CURVES_FILTER ? CURVE_CHANNELS.map(straightCurve) : [],
});

// Adds a layer that recolors everything below it and stays editable. A selection limits where it
// shows, as with masks: its own paint hides it.
export function addAdjustment(kind = HUE_KIND) {
  if (layerSlots() >= app.maxLayers) return sayFull();
  setEditingMask(false);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  engine._cap_hide_outside_selection(id);
  engine._cap_clear_selection();
  markSelection(false);
  editLayers(() => {
    const active = activeLayer();
    const index = layers().indexOf(active) + 1;
    layers().splice(index, 0, { ...newLayer(id, tr(kind.label)), group: active?.group || 0, adjust: startAdjustment(kind, colorInt(app.color)) });
    app.doc.manifest.activeLayer = id;
  });
  openAdjustment();
}

export function openAdjustment() {
  if (!activeLayer()?.adjust) return;
  closePanel();
  curveChannel = 0;
  showPanel("adjustment", adjustmentPanel);
}

// Changes the active adjustment. A run of changes, such as a slider drag, undoes in one step.
function setAdjustmentLayer(change) {
  const layer = activeLayer();
  if (!layer?.adjust) return;
  editLayers(() => { layer.adjust = { ...layer.adjust, ...change }; }, { mergeKey: `adjust${layer.id}-${layer.adjust.kind}`, structural: false });
}

function chooseAdjustment(kind) {
  const layer = activeLayer();
  if (!layer?.adjust) return;
  const before = ADJUSTMENT_KINDS.find((it) => it.id === layer.adjust.kind);
  editLayers(() => {
    // It keeps a name you gave it, and otherwise goes by what it does.
    if (before && layer.name === tr(before.label)) layer.name = tr(kind.label);
    layer.adjust = startAdjustment(kind, layer.adjust.color);
  }, { structural: false });
  curveChannel = 0;
  rerender();
}

// True, with a word about it, when the active layer has no paint of its own to work on.
// Says why a tool that changes paint can't work here. 3D layers hold strokes, so most don't apply.
export function onAdjustment(strokesToo = false) {
  if (activeLayer()?.sketch && !app.editingMask && !strokesToo) {
    say("That works on paint. Convert this 3D layer to 2D first, from Layers.");
    return true;
  }
  if (!activeLayer()?.adjust) return false;
  say("This layer only changes color. Pick a layer with paint first.");
  return true;
}

function adjustmentPanel() {
  const layer = activeLayer();
  const body = h("div", { className: "column" });
  if (!layer?.adjust) return body;
  const kind = ADJUSTMENT_KINDS.find((it) => it.id === layer.adjust.kind);
  body.append(
    h("div", { className: "title" }, "Adjustment layer"),
    gap(h("div", { className: "small" }, "Recolors everything below it. Paint on it to hide the effect, and erase to bring it back.")),
    gap(h("div", { className: "tile-grid" }, ADJUSTMENT_KINDS.map((each) => h("button", {
      className: each === kind ? "icon-tile on" : "icon-tile", ariaLabel: each.label, onClick: () => { if (each !== kind) chooseAdjustment(each); },
    }, svg(each.icon), h("span", {}, each.label))))));
  if (kind.id === CURVES_FILTER) {
    const lines = structuredClone(layer.adjust.curves);
    body.append(
      gap(segmented(CURVE_CHANNELS, curveChannel, (index) => {
        curveChannel = index;
        rerender();
      })),
      gap(curvesEditor(() => lines[curveChannel], () => CURVE_COLORS[curveChannel], () => setAdjustmentLayer({ curves: structuredClone(lines) }))));
  }
  const values = [...layer.adjust.values];
  kind.sliders.forEach((slider, index) => body.append(filterSlider(slider, index, values, () => setAdjustmentLayer({ values: [...values] }))));
  if (kind.usesColor) {
    body.append(gap(h("div", { className: "small" }, "Color")), gap(colorRow(colorHex(layer.adjust.color), (value) => {
      setAdjustmentLayer({ color: colorInt(value) });
      rerender();
    })));
  }
  body.append(gap(h("div", { className: "chips" },
    compareChip("Hold to see the artwork without this adjustment", (shown) => {
      if (!shown) engine._cap_set_layer_properties(layer.id, 1, 0, 0, layer.clip ? 1 : 0);
      else syncLayers(false);
      queueCompose();
    }),
    smallChip("Reset", false, () => chooseAdjustment(kind)),
    h("span", { className: "grow" }),
    smallChip("Remove", false, () => {
      closePanel();
      deleteLayer(activeLayer());
    }),
    smallChip("Done", true, () => closePanel()))));
  return body;
}

// Tells the engine what an adjustment layer does, or that a layer is an ordinary one.
export function pushLayerAdjustment(layer) {
  const adjust = layer.adjust;
  if (!adjust) {
    engine._cap_set_layer_adjustment(layer.id, 0, 0, 0, 0, 0);
    return;
  }
  engine.HEAPF32.set(Array.from({ length: FILTER_VALUES }, (_, index) => adjust.values[index] || 0), pointsOffset);
  const lines = adjust.curves?.length === CURVE_CHANNELS.length;
  if (lines) writeCurves(adjust.curves);
  engine._cap_set_layer_adjustment(layer.id, adjust.kind, ...hexToRgb(colorHex(adjust.color)), lines ? 1 : 0);
}

// An adjustment as paint: the recolored picture, as opaque as the adjustment is strong.
export function readAdjustedLayer(id, width, height, clipped) {
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_adjusted_layer(id, width, height, clipped ? 1 : 0, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}
