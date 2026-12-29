// The two toolbars and the sliders.

import ICONS from "../icons.js";
import { BRUSH_FAMILIES, ERASERS, TOOLS, isTool } from "../brushes.js";
import { drawHands } from "../companion.js";
import { h, toUi, uiScale, viewHeight } from "../ui.js";
import { refreshAnimationBar } from "./animation.js";
import {
  animationBar, colorButton, companion, engine, focusTab, opacitySlider, peek, peekCanvas,
  recentColors, recentDots, references, sizeSlider,
} from "../app.js";
import { markUnsaved } from "./artworks.js";
import { customBrushes, settingsFor } from "./brush.js";
import { companionVisible, drawOverlay, handsCanvas, showCompanionState } from "./companion.js";
import { recordStroke } from "./layers.js";
import { closePanel, say } from "./panels.js";
import {
  LEFT_PANELS, MAX_BRUSH, MIN_BRUSH, PANEL_BUTTONS, app, canvas, loadPreference, savePreference,
  studioView,
} from "./state.js";
import { hexToRgb } from "./strokes.js";
import { showWarmupBar, warmupBar } from "./study.js";
import { hideCloneRing, showCloneRing } from "./transform.js";
import { dpr, queueCompose, toCanvasX, toCanvasY } from "./view.js";

const toolsButton = document.getElementById("tools-button");
const moreBar = document.getElementById("more-bar");
const chrome = [document.getElementById("left"), document.getElementById("right"),
  document.getElementById("sliders"), document.getElementById("recent"), document.getElementById("companion"), moreBar];

const BAR_KEYS = ["projects", "more", "references", "view", "tools", "brushes", "eraser", "layers",
  "create", "study", "artwork", "export", "settings", "quick"];
// The bar the companion holds, the one with the color, and the one that opens under More.
const DEFAULT_BARS = [
  ["projects", "more", "references", "view", "tools"],
  ["brushes", "eraser", "layers"],
  ["create", "study", "artwork", "export", "settings", "quick"],
];
const MORE_BAR = 2;
export const LIFT_MS = 380;
const barPills = [document.getElementById("left"), document.getElementById("right"), moreBar];

// Reads saved bars, keeping every button once and no bar empty, as readBars() in Model.kt.
export function readBars(saved) {
  if (!saved) return DEFAULT_BARS.map((bar) => [...bar]);
  const bars = saved.split("|").map((bar) => bar.split(",").filter((key) => BAR_KEYS.includes(key)));
  if (bars.length !== DEFAULT_BARS.length || bars.some((bar) => !bar.length)) return DEFAULT_BARS.map((bar) => [...bar]);
  const seen = new Set();
  const clean = bars.map((bar) => bar.filter((key) => !seen.has(key) && seen.add(key)));
  for (const key of BAR_KEYS) if (!seen.has(key)) clean[DEFAULT_BARS.findIndex((bar) => bar.includes(key))].push(key);
  if (clean.some((bar) => !bar.length) || clean[MORE_BAR].includes("more")) return DEFAULT_BARS.map((bar) => [...bar]);
  return clean;
}

// Moves a button, or returns null when that would empty its bar or put More inside the bar it opens.
function moveBarItem(bars, key, toBar, index) {
  const from = bars.findIndex((bar) => bar.includes(key));
  if (from < 0 || toBar < 0 || toBar >= bars.length) return null;
  if (from !== toBar && bars[from].length === 1) return null;
  if (key === "more" && toBar === MORE_BAR) return null;
  const moved = bars.map((bar) => bar.filter((it) => it !== key));
  moved[toBar].splice(Math.min(Math.max(index, 0), moved[toBar].length), 0, key);
  return moved;
}

const barButton = (key) => document.querySelector(`[data-key="${key}"]`);

// Puts each button on its bar, the color always last on its own.
export function arrangeBars() {
  app.bars.forEach((keys, index) => {
    for (const key of keys) barPills[index].insertBefore(barButton(key), index === 1 ? colorButton : null);
  });
  placeMoreBar();
  showCompanionState();
}

function placeMoreBar() {
  const host = app.bars.findIndex((bar) => bar.includes("more"));
  moreBar.classList.toggle("right", host === 1);
  moreBar.style.top = `${12 + barPills[host].offsetHeight + 8}px`;
}

export function toggleMoreBar() {
  if (moreBar.hidden) showMoreBar();
  else hideMoreBar();
}

function showMoreBar() {
  closePanel();
  moreBar.hidden = false;
  placeMoreBar();
  markBars();
}

export function hideMoreBar() {
  if (!lifted) moreBar.hidden = true;
  markBars();
}

// The bar button to light for a panel: its own, or the one whose panel opened it.
const PANEL_MARKS = { ...PANEL_BUTTONS, filter: "layers", adjust: "layers", adjustment: "layers", figure: "study", model: "study", poses: "study" };

// Lights each bar button that's in use: the tool you paint with, the button whose panel is open,
// More while its bar shows, and Layers in the accent while you paint on a mask, as markBars() on Android.
export function markBars() {
  const open = app.panelKey ? PANEL_MARKS[app.panelKey] : null;
  for (const button of document.querySelectorAll("[data-key]")) {
    const key = button.dataset.key;
    const inUse = key === open
      || (key === "brushes" && !app.brush.eraser && !isTool(app.brush))
      || (key === "eraser" && app.brush.eraser)
      || (key === "tools" && (app.hasSelection || isTool(app.brush)))
      // More stays lit while a panel from its bar is open, since that button is tucked away.
      || (key === "more" && (!moreBar.hidden || (open && app.bars[MORE_BAR].includes(open))));
    button.classList.toggle("on", inUse);
  }
}

export function panelOnLeft(key) {
  const button = PANEL_BUTTONS[key];
  if (!button) return LEFT_PANELS.has(key);
  const bar = app.bars.findIndex((keys) => keys.includes(button));
  return bar === MORE_BAR ? app.bars.findIndex((keys) => keys.includes("more")) !== 1 : bar !== 1;
}

// Holding a button lifts it as a drop of ink; it can then be carried to any bar.
export let lifted = null;
const slot = h("div", { className: "bar-slot" });
let slotBar = -1;
let slotIndex = -1;

export function liftBarButton(button, x, y) {
  lifted = button;
  closePanel();
  showMoreBar();
  const drop = h("div", { className: "ink-drop" });
  drop.innerHTML = '<svg class="drop" viewBox="0 0 56 70"><path fill="#D85A30" d="M28 3 C33.9 22.2 51.5 32.4 51.5 42 A23.5 23.5 0 0 1 4.5 42 C4.5 32.4 22.1 22.2 28 3 Z"/>'
    + '<circle cx="18" cy="35" r="3.3" fill="rgba(255,255,255,0.35)"/></svg>';
  drop.append(h("div", { className: "glyph", innerHTML: button.innerHTML }));
  document.body.append(drop);
  lifted.drop = drop;
  // The other buttons close the gap it leaves.
  button.style.display = "none";
  placeMoreBar();
  carryDrop(x, y);
}

export function carryDrop(x, y) {
  const drop = lifted.drop;
  // Above the finger, or below it near the top edge, swaying as it's carried.
  // The page is drawn at the interface scale, so screen points are turned into its units.
  const above = toUi(y) - 70 - 12;
  drop.style.left = `${toUi(x) - 28}px`;
  drop.style.top = `${above >= 0 ? above : toUi(y) + 20}px`;
  drop.style.rotate = `${Math.max(-14, Math.min(14, (x - app.pressStart[0]) * 0.6))}deg`;
  app.pressStart = [x, y];
  let target = -1;
  let index = -1;
  barPills.forEach((pill, bar) => {
    if (target >= 0 || pill.hidden) return;
    const box = pill.getBoundingClientRect();
    if (x < box.left - 28 || x > box.right + 28 || y < box.top - 28 || y > box.bottom + 28) return;
    target = bar;
    index = [...pill.querySelectorAll("[data-key]")].filter((it) => it.style.display !== "none")
      .filter((it) => { const r = it.getBoundingClientRect(); return r.left + r.width / 2 < x; }).length;
  });
  if (target === slotBar && index === slotIndex) return;
  slot.remove();
  slotBar = target;
  slotIndex = index;
  if (target >= 0) {
    const buttons = [...barPills[target].querySelectorAll("[data-key]")].filter((it) => it.style.display !== "none");
    const before = buttons[index] || (target === 1 ? colorButton : null);
    barPills[target].insertBefore(slot, before);
  }
}

export function landDrop(cancelled) {
  const button = lifted;
  lifted = null;
  button.drop.remove();
  button.style.display = "";
  slot.remove();
  if (!cancelled && slotBar >= 0) {
    const moved = moveBarItem(app.bars, button.dataset.key, slotBar, slotIndex);
    if (!moved) {
      say("Each bar keeps at least one tool.");
    } else {
      app.bars = moved;
      try {
        localStorage.setItem("bars", app.bars.map((bar) => bar.join(",")).join("|"));
      } catch {
        // Private windows may refuse; the bars then last for this visit.
      }
    }
  }
  const landedInMore = slotBar === MORE_BAR;
  slotBar = -1;
  slotIndex = -1;
  arrangeBars();
  if (!landedInMore) hideMoreBar();
}

export function selectTool(kind) {
  app.brush = kind;
  if (kind.mode === "clone") showCloneRing();
  else hideCloneRing();
  if (kind.eraser) app.lastEraser = kind;
  else if (!isTool(kind)) {
    app.lastBrush = kind;
    rememberBrush(kind);
  }
  sizeSlider.set(sizeProgress());
  opacitySlider.set(Math.round(settingsFor(kind).opacity * 1000));
  markTools();
}

// The tools button shows the tool in use, and stays lit while there's a selection.
export function markTools() {
  markBars();
  const icon = { smudge: "smudge", clone: "clone", fill: "fill", gradient: "gradient", lasso: "lasso_fill" }[app.brush.mode];
  if (app.selectionTool === "wand") toolsButton.innerHTML = ICONS.wand;
  else if (app.selectionTool === "lasso") toolsButton.innerHTML = ICONS.select;
  else toolsButton.innerHTML = ICONS[isTool(app.brush) ? icon : "select"];
}

export function setColor(next) {
  app.color = next.toUpperCase();
  colorButton.firstElementChild.style.background = app.color;
  companion.setColor(app.color);
  peek.setColor(app.color);
  if (!companionVisible) drawHands(handsCanvas, app.companionLook, app.color);
  if (app.brush.eraser) selectTool(app.lastBrush);
}

export function allBrushes() {
  return [...BRUSH_FAMILIES.flatMap(([, kinds]) => kinds), ...customBrushes, ...ERASERS, ...Object.values(TOOLS)];
}

export function rememberColor() {
  const index = recentColors.indexOf(app.color);
  if (index >= 0) recentColors.splice(index, 1);
  recentColors.unshift(app.color);
  if (recentColors.length > 8) recentColors.pop();
  // Kept between visits, so your colors are still there tomorrow.
  savePreference("recentColors", recentColors);
  showRecentColors();
}

// The last few brushes you drew with, newest first.
export function recentBrushes() {
  const all = allBrushes();
  return loadPreference("recentBrushes", []).map((id) => all.find((kind) => kind.id === id)).filter(Boolean);
}

function rememberBrush(kind) {
  savePreference("recentBrushes", [kind.id, ...recentBrushes().map((it) => it.id).filter((id) => id !== kind.id)].slice(0, 4));
}

export const recentStrip = document.getElementById("recent");

// Dragging a color out of a swatch and letting go over the canvas fills the area there.
export function dropColorFrom(source, pickColor) {
  let start = null;
  let drop = null;
  let dragged = false;
  // The drop sits above the finger, so you can see where it lands.
  const LIFT = 40;
  const place = (event) => {
    drop.style.left = `${toUi(event.clientX) - 14}px`;
    drop.style.top = `${toUi(event.clientY) - LIFT - 14}px`;
  };
  source.addEventListener("pointerdown", (event) => {
    start = { x: event.clientX, y: event.clientY, id: event.pointerId };
    dragged = false;
  });
  source.addEventListener("pointermove", (event) => {
    if (!start || event.pointerId !== start.id) return;
    const value = pickColor();
    if (!value) return;
    if (!drop && Math.hypot(event.clientX - start.x, event.clientY - start.y) > 12) {
      try {
        source.setPointerCapture(event.pointerId);
      } catch {
        // Synthetic pointers can't be captured; the drag still follows while over the swatch.
      }
      closePanel();
      dragged = true;
      drop = h("div", { className: "color-drop", style: { background: value } });
      studioView.append(drop);
    }
    if (drop) place(event);
  });
  const end = (event, keep) => {
    if (!start || event.pointerId !== start.id) return;
    start = null;
    if (!drop) return;
    drop.remove();
    drop = null;
    const value = pickColor();
    const box = canvas.getBoundingClientRect();
    const x = event.clientX;
    // LIFT is in interface units; toUi(100) / 100 turns screen pixels into them.
    const y = event.clientY - LIFT / (toUi(100) / 100);
    if (!keep || !value || x < box.left || x > box.right || y < box.top || y > box.bottom) return;
    const canvasX = Math.floor(toCanvasX(x * dpr, y * dpr));
    const canvasY = Math.floor(toCanvasY(x * dpr, y * dpr));
    if (canvasX < 0 || canvasY < 0 || canvasX >= app.canvasWidth || canvasY >= app.canvasHeight) return;
    setColor(value);
    rememberColor();
    const rgb = hexToRgb(value);
    if (engine._cap_fill_at(canvasX, canvasY, rgb[0], rgb[1], rgb[2])) {
      recordStroke();
      markUnsaved();
    }
    queueCompose();
  };
  source.addEventListener("pointerup", (event) => end(event, true));
  source.addEventListener("pointercancel", (event) => end(event, false));
  // A drag isn't a tap, so it doesn't open the color panel or pick the swatch.
  source.addEventListener("click", (event) => {
    if (!dragged) return;
    dragged = false;
    event.stopImmediatePropagation();
  }, true);
}

export function showRecentColors() {
  recentStrip.style.visibility = recentColors.length === 0 ? "hidden" : "visible";
  recentDots.forEach((dot, index) => {
    const value = recentColors[index];
    dot.classList.toggle("empty", !value);
    if (value) dot.style.background = value;
  });
}

function sizeProgress() {
  const share = (settingsFor(app.brush).diameter - MIN_BRUSH) / (MAX_BRUSH - MIN_BRUSH);
  return Math.round(Math.sqrt(Math.max(0, share)) * 1000);
}

export function resizeBrush(factor) {
  const settings = settingsFor(app.brush);
  settings.diameter = Math.min(MAX_BRUSH, Math.max(MIN_BRUSH, settings.diameter * factor));
  sizeSlider.set(sizeProgress());
}

// A vertical slider from 0 to 1000, drawn like Android's rotated SeekBar.
export function verticalSlider(element, change) {
  const fill = element.querySelector(".fill");
  const thumb = element.querySelector(".thumb");
  let value = 0;
  const travel = () => element.clientHeight - 40;
  const set = (next) => {
    value = Math.min(1000, Math.max(0, Math.round(next)));
    const offset = 20 + travel() * value / 1000;
    fill.style.height = `${offset - 20}px`;
    thumb.style.bottom = `${offset}px`;
    element.setAttribute("aria-valuenow", String(value));
  };
  const pick = (event) => {
    const box = element.getBoundingClientRect();
    const edge = 20 * uiScale();
    set((box.bottom - edge - event.clientY) / (box.height - edge * 2) * 1000);
    change(value);
  };
  element.addEventListener("pointerdown", (event) => {
    element.setPointerCapture(event.pointerId);
    pick(event);
  });
  element.addEventListener("pointermove", (event) => {
    if (element.hasPointerCapture(event.pointerId)) pick(event);
  });
  element.addEventListener("keydown", (event) => {
    const step = event.key === "ArrowUp" || event.key === "ArrowRight" ? 20
      : event.key === "ArrowDown" || event.key === "ArrowLeft" ? -20 : 0;
    if (!step) return;
    event.preventDefault();
    set(value + step);
    change(value);
  });
  return { set };
}

// While the size slider moves, a ring in the middle of the screen shows the brush's real size.
let sizeRingTimer = 0;
export let sizeRingShown = false;

export function showSizeRing() {
  sizeRingShown = true;
  drawOverlay();
  clearTimeout(sizeRingTimer);
  sizeRingTimer = setTimeout(() => {
    sizeRingShown = false;
    drawOverlay();
  }, 700);
}

export function placeRecentStrip() {
  const sliders = document.getElementById("sliders");
  const top = viewHeight() / 2 + sliders.offsetHeight / 2 + 8;
  recentStrip.style.top = `${top}px`;
}

export function toggleInterface() {
  app.interfaceHidden = !app.interfaceHidden;
  closePanel();
  for (const element of chrome) element.hidden = app.interfaceHidden;
  focusTab.hidden = !app.interfaceHidden;
  showCompanionState();
  showWarmupBar();
  refreshAnimationBar();
}

// Chrome steps back while the pen draws, as fadeChrome() does on Android.
export function fadeChrome(opacity) {
  for (const window of references.values()) window.setDrawing(opacity < 1);
  app.smallView?.setDrawing(opacity < 1);
  for (const element of chrome) element.style.opacity = String(opacity);
  warmupBar.style.opacity = String(opacity);
  animationBar.style.opacity = String(opacity);
  peekCanvas.style.opacity = String(opacity);
  handsCanvas.style.opacity = String(opacity);
  companion.still = opacity < 1;
  peek.still = opacity < 1;
}
