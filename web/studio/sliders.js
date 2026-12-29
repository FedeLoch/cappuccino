// The size and opacity bars, and the card that shows the brush while they move.

import { tr } from "../i18n.js";
import { TIP_SIZE } from "../brushes.js";
import { h, pixelRatio, toUi, uiScale, viewHeight } from "../ui.js";
import { opacitySlider, sizeSlider } from "../app.js";
import { showSizeRing } from "./bars.js";
import { settingsFor, tipFor } from "./brush.js";
import { luminance } from "./color.js";
import { MAX_MARKS, ON_MARK, SLIDER_MAX, markNear, toggleMark } from "./marks.js";
import { app, loadPreference, savePreference, studioView } from "./state.js";
import { dpr, zoom } from "./view.js";

const EDGE = 17;
const FINE_DISTANCE = 40;
const FINE = 0.2;
const SNAP = 25;
const MARK_TAP = 70;
const DRAG_SLOP = 4;
const DOUBLE_TAP_MS = 300;
const KEY_STEP = 20;
const CARD_HEIGHT = 134;
const CARD_TIP = 92;
const CARD_MS = 3000;
// How much of its picture a drawn round tip covers.
const ROUND_TIP_SHARE = 0.84;

// A bar whose handle moves from where it is, so brushing against it changes nothing. Drag away from
// it for finer steps, tap a mark to go to it, and tap twice to reset.
export function brushSlider(element, { change, touched, reset }) {
  const thumb = h("div", { className: "thumb" });
  element.append(thumb);
  const slider = { value: 0, marks: [], element };
  const travel = () => element.clientHeight - EDGE * 2;
  slider.spotOf = (value) => EDGE + travel() * (1 - value / SLIDER_MAX);
  const spot = (value) => `calc(${EDGE}px + (100% - ${EDGE * 2}px) * ${1 - value / SLIDER_MAX})`;
  slider.set = (next) => {
    slider.value = Math.min(SLIDER_MAX, Math.max(0, Math.round(next)));
    thumb.style.top = spot(slider.value);
    element.setAttribute("aria-valuenow", String(slider.value));
  };
  slider.setMarks = (marks) => {
    slider.marks = marks;
    for (const line of element.querySelectorAll(".mark")) line.remove();
    for (const mark of marks) element.prepend(h("div", { className: "mark", style: { top: spot(mark) } }));
  };
  const go = (next) => {
    if (Math.round(next) === slider.value) return;
    slider.set(next);
    change(slider.value);
  };
  let raw = 0;
  let downY = 0;
  let lastY = 0;
  let dragging = false;
  let lastTap = 0;
  // How far past the bar's right edge the pointer is, in interface units.
  const beyond = (event) => toUi(event.clientX - element.getBoundingClientRect().right);
  element.addEventListener("pointerdown", (event) => {
    element.setPointerCapture(event.pointerId);
    raw = slider.value;
    downY = lastY = event.clientY;
    dragging = false;
    touched(beyond(event));
  });
  element.addEventListener("pointermove", (event) => {
    if (!element.hasPointerCapture(event.pointerId)) return;
    if (!dragging) {
      if (Math.abs(event.clientY - downY) < DRAG_SLOP * uiScale()) return;
      dragging = true;
      lastY = event.clientY;
    }
    const past = beyond(event);
    const fine = past > FINE_DISTANCE || past < -element.clientWidth - FINE_DISTANCE;
    const moved = toUi(event.clientY - lastY) / travel() * SLIDER_MAX;
    raw = Math.min(SLIDER_MAX, Math.max(0, raw - moved * (fine ? FINE : 1)));
    lastY = event.clientY;
    go((fine ? null : markNear(slider.marks, raw, SNAP)) ?? raw);
    touched(past);
  });
  element.addEventListener("pointerup", (event) => {
    if (dragging) return;
    const at = (1 - (toUi(event.clientY - element.getBoundingClientRect().top) - EDGE) / travel()) * SLIDER_MAX;
    const mark = markNear(slider.marks, at, MARK_TAP);
    if (mark !== null) {
      lastTap = 0;
      go(mark);
    } else if (event.timeStamp - lastTap < DOUBLE_TAP_MS) {
      lastTap = 0;
      reset();
    } else {
      lastTap = event.timeStamp;
    }
    touched(beyond(event));
  });
  element.addEventListener("keydown", (event) => {
    const step = event.key === "ArrowUp" || event.key === "ArrowRight" ? KEY_STEP
      : event.key === "ArrowDown" || event.key === "ArrowLeft" ? -KEY_STEP : 0;
    if (!step) return;
    event.preventDefault();
    go(Math.min(SLIDER_MAX, Math.max(0, slider.value + step)));
    touched(0);
  });
  return slider;
}

const marksKey = (size) => `${size ? "sizeMarks" : "opacityMarks"}-${app.brush.id}`;

export function showBrushMarks() {
  hideBrushCard();
  sizeSlider.setMarks(loadPreference(marksKey(true), []));
  opacitySlider.setMarks(loadPreference(marksKey(false), []));
}

let card = null;
let cardTimer = 0;
let cardShowsSize = true;

function createCard() {
  const tip = h("canvas", { className: "brush-card-tip" });
  const value = h("span", {});
  const mark = h("button", { onClick: () => toggleBrushMark() });
  const element = h("div", { className: "brush-card" }, tip, value, mark);
  studioView.append(element);
  return { element, tip, value, mark };
}

function toggleBrushMark() {
  const slider = cardShowsSize ? sizeSlider : opacitySlider;
  slider.setMarks(toggleMark(slider.marks, slider.value));
  savePreference(marksKey(cardShowsSize), slider.marks);
  showBrushCard(cardShowsSize);
}

export function hideBrushCard() {
  clearTimeout(cardTimer);
  card?.element.classList.remove("on");
}

// Shows what the brush looks like now, beside the handle and clear of a finger past the bar.
export function showBrushCard(size, past = 0) {
  const settings = settingsFor(app.brush);
  const diameter = toUi(settings.diameter * zoom / dpr);
  if (size && (app.interfaceHidden || diameter > CARD_TIP)) showSizeRing();
  if (app.interfaceHidden) return;
  cardShowsSize = size;
  card ??= createCard();
  drawTip(card.tip, diameter, settings.opacity);
  card.value.textContent = size ? `${Math.round(settings.diameter)} px` : `${Math.round(settings.opacity * 100)} %`;
  const slider = size ? sizeSlider : opacitySlider;
  const marked = markNear(slider.marks, slider.value, ON_MARK) !== null;
  card.mark.textContent = marked ? "−" : "+";
  card.mark.ariaLabel = tr(marked ? "Remove this mark" : "Mark this value on the bar");
  card.mark.style.visibility = marked || slider.marks.length < MAX_MARKS ? "" : "hidden";
  const box = slider.element.getBoundingClientRect();
  const top = toUi(box.top) + slider.spotOf(slider.value) - CARD_HEIGHT / 2;
  card.element.style.left = `${toUi(box.right) + Math.max(10, past > 0 ? past + FINE_DISTANCE : 0)}px`;
  card.element.style.top = `${Math.max(8, Math.min(viewHeight() - CARD_HEIGHT - 8, top))}px`;
  card.element.classList.add("on");
  clearTimeout(cardTimer);
  cardTimer = setTimeout(hideBrushCard, CARD_MS);
}

// The tip as it paints, at its real size on screen until it outgrows the card.
function drawTip(canvas, diameter, opacity) {
  const { tip, drawn } = tipFor(app.brush);
  const color = app.brush.eraser ? "#6B4226" : app.color;
  const picture = new OffscreenCanvas(TIP_SIZE, TIP_SIZE);
  const context = picture.getContext("2d");
  const image = new ImageData(TIP_SIZE, TIP_SIZE);
  for (let i = 0; i < tip.length; i++) image.data[i * 4 + 3] = tip[i];
  context.putImageData(image, 0, 0);
  context.globalCompositeOperation = "source-in";
  context.fillStyle = color;
  context.fillRect(0, 0, TIP_SIZE, TIP_SIZE);

  const pixels = Math.round(CARD_TIP * pixelRatio());
  canvas.width = canvas.height = pixels;
  const side = Math.min(CARD_TIP, drawn ? diameter / ROUND_TIP_SHARE : diameter) * pixelRatio();
  const c = canvas.getContext("2d");
  c.imageSmoothingQuality = "high";
  c.globalAlpha = opacity;
  c.drawImage(picture, (pixels - side) / 2, (pixels - side) / 2, side, side);
  // On the cream card, light or see-through paint needs an edge to be seen.
  if (opacity < 0.25 || luminance(color) > 0.6) {
    c.globalAlpha = 1;
    c.beginPath();
    c.arc(pixels / 2, pixels / 2, side / 2, 0, Math.PI * 2);
    c.lineWidth = pixelRatio();
    c.strokeStyle = "rgba(74, 52, 38, 0.24)";
    c.stroke();
  }
}
