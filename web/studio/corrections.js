// Corrections pinned to the canvas.

import { tr } from "../i18n.js";
import { askSheet, h, svg, uiScale } from "../ui.js";
import { PIN_RADIUS, PIN_REACH, markUnsaved } from "./artworks.js";
import { canvasToScreen, drawOverlay } from "./companion.js";
import { closePanel, gap, rerender, showPanel, mainChip, smallChip } from "./panels.js";
import { app, loadPreference, savePreference } from "./state.js";
import { dpr, toCanvasX, toCanvasY } from "./view.js";

export const corrections = () => app.doc?.manifest.corrections || [];

export function drawCorrections(c) {
  if (app.panelKey !== "corrections" && !loadPreference("correctionsShown", true)) return;
  const unit = dpr * uiScale();
  corrections().forEach((correction, index) => {
    if (correction.done) return;
    const [x, y] = canvasToScreen(correction.x, correction.y);
    for (const [radius, color] of [[PIN_RADIUS, "#FFFFFF"], [PIN_RADIUS - 2, "#D85A30"]]) {
      c.beginPath();
      c.arc(x, y, radius * unit, 0, Math.PI * 2);
      c.fillStyle = color;
      c.fill();
    }
    c.fillStyle = "#FFFFFF";
    c.font = `${13 * unit}px Roboto, sans-serif`;
    c.textAlign = "center";
    c.textBaseline = "middle";
    c.fillText(String(index + 1), x, y + unit);
  });
}

function setCorrections(list) {
  app.doc.manifest.corrections = list;
  markUnsaved();
  rerender();
  drawOverlay();
}

function editCorrection(index) {
  askSheet("What needs fixing here?", corrections()[index].text, (text) =>
    setCorrections(corrections().map((item, at) => (at === index ? { ...item, text } : item))));
}

function correctionTouch(event, phase) {
  if (phase !== "up") return true;
  const x = event.clientX * dpr, y = event.clientY * dpr;
  const reach = PIN_REACH * dpr * uiScale();
  const near = corrections().map((item, index) => [Math.hypot(...canvasToScreen(item.x, item.y).map((v, i) => v - [x, y][i])), index, item])
    .filter(([distance, , item]) => !item.done && distance < reach).sort((a, b) => a[0] - b[0])[0];
  if (near) {
    editCorrection(near[1]);
    return true;
  }
  const spot = [toCanvasX(x, y), toCanvasY(x, y)];
  if (spot[0] < 0 || spot[1] < 0 || spot[0] > app.canvasWidth || spot[1] > app.canvasHeight) return true;
  askSheet("What needs fixing here?", "", (text) => setCorrections([...corrections(), { x: spot[0], y: spot[1], text, done: false }]));
  return true;
}

export function openCorrections() {
  closePanel();
  showPanel("corrections", correctionsPanel);
  app.guideTouch = correctionTouch;
  drawOverlay();
}

// What's left to fix, each with a circle to tick once it's done.
function correctionsPanel() {
  const shown = loadPreference("correctionsShown", true);
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Corrections"),
    gap(h("div", { className: "small" }, "Tap the drawing where something needs fixing. These never show in what you export.")),
    corrections().map((item, index) => gap(h("div", { className: item.done ? "correction done" : "correction" },
      h("button", {
        className: "tick", ariaLabel: tr(item.done ? "Mark %1 as still to fix" : "Mark %1 as fixed", index + 1),
        onClick: () => setCorrections(corrections().map((other, at) => (at === index ? { ...other, done: !other.done } : other))),
      }, item.done ? "✓" : String(index + 1)),
      h("button", { className: "words", translate: false, onClick: () => editCorrection(index) }, item.text),
      h("button", {
        className: "icon", ariaLabel: "Delete", onClick: () => setCorrections(corrections().filter((_, at) => at !== index)),
      }, svg("trash"))))),
    gap(h("div", { className: "row" },
      smallChip("Keep showing", shown, () => {
        savePreference("correctionsShown", !shown);
        rerender();
        drawOverlay();
      }), h("div", { className: "grow" }), mainChip("Done", () => closePanel()))));
}
