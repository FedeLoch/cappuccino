// Fills, selections, and the tools panel.

import { tr } from "../i18n.js";
import ICONS from "../icons.js";
import { TOOLS, smudging } from "../brushes.js";
import { h, svg, uiScale } from "../ui.js";
import { onAdjustment } from "./adjust.js";
import { MAX_POINTS, engine, pointsOffset, selectionBar } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { markTools, selectTool } from "./bars.js";
import { brushPicker, settingsFor } from "./brush.js";
import { canvasToScreen, drawOverlay } from "./companion.js";
import {
  editLayers, engineLayers, layerSlots, layers, newLayer, recordStroke, sayFull, setEditingMask,
} from "./layers.js";
import { closePanel, gap, rerender, say, segmented, showPanel, smallChip } from "./panels.js";
import { app, overlayContext } from "./state.js";
import { hexToRgb } from "./strokes.js";
import { startTransform } from "./transform.js";
import { dpr, queueCompose, toCanvasX, toCanvasY } from "./view.js";

// How the lasso and lasso fill draw their outline, as LassoShape in CanvasView.kt.
const LASSO_SHAPES = [["freehand", "Freehand"], ["rectangle", "Rectangle"], ["ellipse", "Ellipse"], ["polygon", "Polygon"]];
let lassoShape = localStorage.getItem("lassoShape") || "freehand";
let polygon = [];  // A polygon's corners so far, in canvas pixels, kept between taps.
export let shapePreview = null;  // A shaped outline being drawn, in canvas pixels.
const ELLIPSE_POINTS = 72;
const CLOSE_POLYGON = 24;

export const isLassoKind = (kind) => kind.mode === "lasso" || kind.mode === "select";
const shaped = (kind) => isLassoKind(kind) && lassoShape !== "freehand";

function setLassoShape(shape) {
  lassoShape = shape;
  localStorage.setItem("lassoShape", shape);
  polygon = [];
  shapePreview = null;
  drawOverlay();
}

// The corners of a rectangle, or points around an ellipse, fitted between two corners.
function boxShape(fromX, fromY, toX, toY) {
  if (lassoShape === "rectangle") return [fromX, fromY, toX, fromY, toX, toY, fromX, toY];
  const [centerX, centerY] = [(fromX + toX) / 2, (fromY + toY) / 2];
  const [radiusX, radiusY] = [Math.abs(toX - fromX) / 2, Math.abs(toY - fromY) / 2];
  const points = [];
  for (let index = 0; index < ELLIPSE_POINTS; index++) {
    const angle = index * 2 * Math.PI / ELLIPSE_POINTS;
    points.push(centerX + radiusX * Math.cos(angle), centerY + radiusY * Math.sin(angle));
  }
  return points;
}

function writePoints(points) {
  const count = Math.min(MAX_POINTS, points.length / 2);
  engine.HEAPF32.set(points.slice(0, count * 2), pointsOffset);
  return count;
}

export function beginToolGesture(kind, event) {
  const x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  const y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  app.toolGesture = { kind, startX: x, startY: y, count: 0 };
  if (shaped(kind)) {
    shapePreview = lassoShape === "polygon" ? [...polygon, x, y] : boxShape(x, y, x, y);
    drawOverlay();
  } else if (isLassoKind(kind)) {
    addLassoPoint(event);
  }
}

export function moveToolGesture(event) {
  if (shaped(app.toolGesture.kind)) {
    const x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
    const y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
    app.toolGesture.endX = x;
    app.toolGesture.endY = y;
    shapePreview = lassoShape === "polygon" ? [...polygon, x, y] : boxShape(app.toolGesture.startX, app.toolGesture.startY, x, y);
    drawOverlay();
    return;
  }
  if (app.toolGesture.kind.mode === "gradient") {
    const rgb = hexToRgb(app.color);
    engine._cap_set_gradient(1, app.toolGesture.startX, app.toolGesture.startY,
      toCanvasX(event.clientX * dpr, event.clientY * dpr), toCanvasY(event.clientX * dpr, event.clientY * dpr), rgb[0], rgb[1], rgb[2]);
    queueCompose();
    return;
  }
  const events = event.getCoalescedEvents ? event.getCoalescedEvents() : [event];
  for (const sample of events.length ? events : [event]) addLassoPoint(sample);
  drawOverlay();
}

function addLassoPoint(event) {
  if (app.toolGesture.count >= MAX_POINTS) return;
  const heap = engine.HEAPF32;
  const i = pointsOffset + app.toolGesture.count * 2;
  heap[i] = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  heap[i + 1] = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  app.toolGesture.count++;
}

// Shows the lasso as you draw it, as LassoOverlay does: a white line under accent dashes.
export function drawLasso() {
  const c = overlayContext;
  const heap = engine.HEAPF32;
  // A shaped outline is drawn from its own points; a freehand one from the samples so far.
  const points = shapePreview || (app.toolGesture ? heap.subarray(pointsOffset, pointsOffset + app.toolGesture.count * 2) : []);
  if (points.length < 4) return;
  const count = points.length / 2;
  c.beginPath();
  for (let n = 0; n < count; n++) {
    const [x, y] = canvasToScreen(points[n * 2], points[n * 2 + 1]);
    if (n === 0) c.moveTo(x, y); else c.lineTo(x, y);
  }
  c.lineWidth = 2 * dpr;
  c.setLineDash([]);
  c.strokeStyle = "#FFFFFF";
  c.stroke();
  c.setLineDash([14, 10]);
  c.strokeStyle = "#D85A30";
  c.stroke();
  // A faint line back to the start, and a dot where it closes.
  const [startX, startY] = canvasToScreen(points[0], points[1]);
  const [endX, endY] = canvasToScreen(points[(count - 1) * 2], points[(count - 1) * 2 + 1]);
  c.beginPath();
  c.moveTo(endX, endY);
  c.lineTo(startX, startY);
  c.globalAlpha = 0.47;
  c.stroke();
  c.globalAlpha = 1;
  c.setLineDash([]);
  c.beginPath();
  c.arc(startX, startY, 5 * dpr, 0, Math.PI * 2);
  c.fillStyle = "#FFFFFF";
  c.fill();
  c.beginPath();
  c.arc(startX, startY, 4 * dpr, 0, Math.PI * 2);
  c.fillStyle = "#D85A30";
  c.fill();
}

export function endToolGesture(cancelled) {
  const gesture = app.toolGesture;
  app.toolGesture = null;
  if (shaped(gesture.kind)) {
    if (lassoShape === "polygon") {
      if (cancelled) return;
      const x = gesture.endX ?? gesture.startX;
      const y = gesture.endY ?? gesture.startY;
      const [firstX, firstY] = polygon.length ? canvasToScreen(polygon[0], polygon[1]) : [0, 0];
      const [tapX, tapY] = canvasToScreen(x, y);
      // Tapping the first corner again closes the shape.
      if (polygon.length >= 6 && Math.hypot(tapX - firstX, tapY - firstY) < CLOSE_POLYGON * dpr * uiScale()) {
        gesture.count = writePoints(polygon);
        polygon = [];
        shapePreview = null;
      } else {
        polygon.push(x, y);
        shapePreview = [...polygon];
        drawOverlay();
        return;
      }
    } else {
      const points = boxShape(gesture.startX, gesture.startY, gesture.endX ?? gesture.startX, gesture.endY ?? gesture.startY);
      const big = Math.abs((gesture.endX ?? gesture.startX) - gesture.startX) > 2 && Math.abs((gesture.endY ?? gesture.startY) - gesture.startY) > 2;
      gesture.count = cancelled || !big ? 0 : writePoints(points);
      shapePreview = null;
    }
  }
  if (gesture.kind.mode === "gradient") {
    if (cancelled) {
      engine._cap_set_gradient(0, 0, 0, 0, 0, 0, 0, 0);
    } else {
      engine._cap_commit_gradient();
      recordStroke();
      markUnsaved();
    }
  } else if (gesture.kind.mode === "select") {
    drawOverlay();
    if (!cancelled) finishLasso(gesture.count);
  } else {
    drawOverlay();
    if (!cancelled && gesture.count >= 3) {
      const rgb = hexToRgb(app.color);
      if (engine._cap_fill_polygon(gesture.count, rgb[0], rgb[1], rgb[2], settingsFor(gesture.kind).opacity)) {
        recordStroke();
        markUnsaved();
      }
    }
  }
  queueCompose();
}

function toolCard(icon, title, detail, selected, click, available = true) {
  return h("button", {
    className: `tool-card${selected ? " on" : ""}${available ? "" : " off"}`,
    onClick: available ? click : () => say("Selections come to the web soon"),
  }, svg(icon), h("div", { className: "name" }, title), h("div", { className: "detail" }, detail));
}

export function toolsPanel() {
  const pick = (kind) => () => {
    app.selectionTool = "none";
    selectTool(kind);
    closePanel();
  };
  const selecting = app.selectionTool !== "none";
  const tile = (icon, title, selected, click) => h("button", { className: selected ? "icon-tile on" : "icon-tile", ariaLabel: title, onClick: click },
    svg(icon), h("span", {}, title));
  const paintTools = [
    [TOOLS.smudge, "smudge", "Smudge", "Blend colors"],
    [TOOLS.clone, "clone", "Clone", "Paint with another spot"],
    [TOOLS.fill, "fill", "Fill", "Fill an area"],
    [TOOLS.gradient, "gradient", "Gradient", "Fade a color"],
    [TOOLS.lassoFill, "lasso_fill", "Lasso fill", "Fill a shape you draw"],
  ];
  // One line on what the tool in use does, instead of a caption on every tile.
  const detail = app.selectionTool === "lasso" ? "Draw around an area"
    : app.selectionTool === "wand" ? "Pick a color area"
      : paintTools.find(([kind]) => kind === app.brush)?.[3];
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Tools"),
    gap(h("div", { className: "tile-grid three" },
      paintTools.map(([kind, icon, title]) => tile(icon, title, !selecting && (app.brush === kind || (kind === TOOLS.smudge && app.brush.mode === "smudge")), pick(kind))),
      tile("select", "Lasso", app.selectionTool === "lasso", () => startSelection("lasso")),
      tile("wand", "Magic wand", app.selectionTool === "wand", () => startSelection("wand")))),
    gap(h("div", { className: "wrap-row" }, smallChip(
      app.brush.mode === "smudge" && app.brush !== TOOLS.smudge ? tr("Smudging with %1", tr(app.brush.label)) : "Smudge with a brush", false,
      () => showPanel("tools", () => brushPicker("Smudge with a brush", smudging))))),
    app.brush === TOOLS.clone && gap(h("div", { className: "small" },
      "Drag the ring to where you want to copy from, then paint. It keeps the same distance from your brush.")),
    gap(h("div", { className: "small" }, "Lasso shape")),
    gap(segmented(LASSO_SHAPES.map(([, name]) => name), LASSO_SHAPES.findIndex(([key]) => key === lassoShape), (index) => {
      setLassoShape(LASSO_SHAPES[index][0]);
      rerender();
    })),
    detail && gap(h("div", { className: "small" }, detail)));
}

const FEATHER_SHARE = 4000;

let lastSelectionTool = "lasso";

function startSelection(tool, mode = 0) {
  polygon = [];
  shapePreview = null;
  lastSelectionTool = tool;
  app.selectionMode = mode;
  app.selectionTool = tool;
  markTools();
  closePanel();
  showSelectionBar();
  say(tool === "wand" ? "Tap a color area with your pen" : lassoShape === "polygon" ? "Tap each corner with your pen, then tap the first one again to close"
    : lassoShape === "freehand" ? "Draw around an area with your pen" : "Drag across an area with your pen");
}

// Arms the last selection tool to grow or trim the selection, or puts it away on a second tap.
function armSelection(mode) {
  if (app.selectionTool !== "none" && app.selectionMode === mode) {
    app.selectionTool = "none";
    app.selectionMode = 0;
    markTools();
    showSelectionBar();
  } else {
    startSelection(lastSelectionTool, mode);
  }
}

export function markSelection(active) {
  app.hasSelection = active;
  app.selectionMode = 0;
  markTools();
  showSelectionBar();
}

export function showSelectionBar() {
  selectionBar.hidden = !app.hasSelection;
  if (!app.hasSelection) return;
  const armed = app.selectionTool !== "none";
  const button = (icon, title, click, on = false) => h("button", {
    className: on ? "icon on" : "icon", ariaLabel: title, title, innerHTML: ICONS[icon], onClick: click,
  });
  selectionBar.replaceChildren(h("div", { className: "pill-bar" },
    button("add", "Add to selection", () => armSelection(1), armed && app.selectionMode === 1),
    button("subtract", "Remove from selection", () => armSelection(2), armed && app.selectionMode === 2),
    h("span", { className: "small" }, "Soft edge"),
    h("input", {
      className: "range edge-range", type: "range", min: "0", max: "100", value: String(app.selectionFeather), ariaLabel: "Soft edge",
      onInput: (event) => {
        app.selectionFeather = Number(event.target.value);
        featherSelection(Math.round(app.selectionFeather * Math.max(app.doc.width, app.doc.height) / FEATHER_SHARE));
      },
    }),
    button("transform", "Transform", () => selectionToLayer(true, true)),
    button("copy", "Copy to layer", () => selectionToLayer(false, false)),
    button("cut", "Cut to layer", () => selectionToLayer(true, false)),
    button("invert", "Invert", () => {
      engine._cap_invert_selection();
      queueCompose();
    }),
    button("close", "Clear selection", () => clearSelection())));
}

function finishLasso(count) {
  app.selectionTool = "none";
  engine._cap_set_selection_polygon(count, app.selectionMode);
  markSelection(engine._cap_has_selection() === 1);
  queueCompose();
}

export function finishWand(x, y) {
  app.selectionTool = "none";
  engine._cap_select_color_at(x, y, 40, app.selectionMode);
  markSelection(engine._cap_has_selection() === 1);
  queueCompose();
}

// Selects everything drawn on the layer, so it can be moved, copied, or painted inside.
export function selectWholeLayer(layer) {
  setEditingMask(false);
  closePanel();
  app.selectionTool = "none";
  if (engine._cap_select_layer(layer.id, 0) === 1) markSelection(true);
  else say("This layer is empty");
  queueCompose();
}

function clearSelection() {
  app.selectionTool = "none";
  engine._cap_clear_selection();
  markSelection(false);
  queueCompose();
}

// Fades the selection's edge over about twice radius canvas pixels.
function featherSelection(radius) {
  engine._cap_set_selection_feather(radius);
  queueCompose();
}

function selectionToLayer(cut, transform) {
  if (onAdjustment(!cut)) return;
  if (layerSlots() >= app.maxLayers) return sayFull();
  setEditingMask(false);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_copy_selection_to_layer(id, cut ? 1 : 0);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === app.doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, newLayer(id, `Selection ${id}`));
    app.doc.manifest.activeLayer = id;
  }, { pixels: cut });
  clearSelection();
  if (transform) startTransform();
  else closePanel();
}
