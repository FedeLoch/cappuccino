// Cappuccino's drawing screen on the web, laid out like MainActivity.showChrome() on Android, over
// the shared C++ engine running as WebAssembly on WebGL 2.
//
// Strokes draw straight from the pointer handlers into a desynchronized canvas, the way the
// Android app draws into its front buffer. Pan, zoom, undo, and resizing redraw the whole view
// on the next animation frame. Nothing here allocates per sample or per frame except the arrays
// the browser itself returns from getCoalescedEvents() and getPredictedEvents().

import { installDemos } from "./demos.js";
import { tr, translatePage } from "./i18n.js";
import createEngine from "./engine.js";
import ICONS from "./icons.js";
import { isTool } from "./brushes.js";
import { Companion } from "./companion.js";
import { h, toUi } from "./ui.js";
import { Home } from "./home.js";
import { ArtworkStore } from "./storage.js";
import { HUE_KIND, startValues } from "./studio/adjust.js";
import {
  leaveStudio, markUnsaved, newArtwork, openArtwork, save, setStore,
} from "./studio/artworks.js";
import {
  LIFT_MS, carryDrop, dropColorFrom, fadeChrome, hideMoreBar, landDrop, liftBarButton, lifted,
  placeRecentStrip, readBars, recentStrip, resizeBrush, selectTool, setColor, showRecentColors,
  sizeProgress, toggleInterface, toggleMoreBar,
} from "./studio/bars.js";
import { SLIDER_MAX } from "./studio/marks.js";
import { brushSlider, showBrushCard } from "./studio/sliders.js";
import {
  brushPanel, eraserPanel, importBrushFile, loadCustomBrushes, settingsFor,
} from "./studio/brush.js";
import { colorPanel, pickAt } from "./studio/color.js";
import {
  companionCanvas, companionPanel, napTimer, placeCompanion, restingMood, setCompanionMood,
  setCompanionVisible,
} from "./studio/companion.js";
import { drawSamples, viewPanel } from "./studio/guides.js";
import { capture, fingersMiddle, finishPointer } from "./studio/input.js";
import { layersPanel, recordStroke, redo, undo } from "./studio/layers.js";
import { IDENTITY } from "./studio/matrix.js";
import { importModel, surpriseReference } from "./studio/model.js";
import {
  artworkPanel, closePanel, comingPanel, createPanel, fail, say, studyPanel, togglePanel,
} from "./studio/panels.js";
import { showQuickMenu } from "./studio/quickmenu.js";
import { showReferences } from "./studio/references.js";
import { beginToolGesture, finishWand, moveToolGesture, toolsPanel } from "./studio/selection.js";
import {
  HOLD_REPEAT_MS, KEY_SIZE_STEP, MAX_BRUSH, MIN_BRUSH, TAP_TRAVEL, app, canvas, gl, homeView,
  loadPreference, panel, savePreference, studioView,
} from "./studio/state.js";
import { beginStroke, hexToRgb, hideShapeHandles, waitForSnap } from "./studio/strokes.js";
import { chooseCompanion, exportPanel, posesPanel, settingsPanel, startWarmup } from "./studio/study.js";
import {
  cloneTouch, holdRepeat, liquifyPointer, liquifyPointerEvent, liquifying, moveGesture,
  showCopyMenu, showLiquifyRing, transformPointer, transforming,
} from "./studio/transform.js";
import {
  dpr, fitView, queueCompose, resize, setStats, statsOn, toCanvasX, toCanvasY, writeView, zoomAt,
} from "./studio/view.js";
import { onSketch, sketchDown, sketchMove, sketchUp } from "./studio/sketch.js";

for (const button of document.querySelectorAll("[data-icon]")) button.innerHTML = ICONS[button.dataset.icon];
translatePage();

if (!gl) fail("This browser doesn't support WebGL 2.");

export const engine = await createEngine();
if (!engine._cap_init()) fail("Couldn't start the drawing engine.");

export const SAMPLE_FLOATS = engine._cap_sample_floats();
export const MAX_SAMPLES = engine._cap_max_samples();
export const MAX_POINTS = engine._cap_max_points();
export const samplesOffset = engine._cap_samples() >> 2;
export const predictedOffset = engine._cap_predicted() >> 2;
export const pointsOffset = engine._cap_points() >> 2;
export const viewOffset = engine._cap_view() >> 2;
export const tipPointer = engine._cap_tip();
app.colorBeforePanel = app.color;
export const recentColors = loadPreference("recentColors", []);
app.strokeKind = app.brush;

export const touches = new Map();  // pointerId -> {x, y} in buffer pixels, for pan and zoom.

canvas.addEventListener("pointerdown", (event) => {
  if (!app.ready) return;
  app.lastPointerType = event.pointerType;
  if (!app.guideTouch && app.brush.mode === "clone") app.guideTouch = cloneTouch;
  // A guide being edited takes the touches that land on it, and keeps its panel open.
  if (app.guidePointer === -1 && event.isPrimary && app.guideTouch?.(event, "down")) {
    app.guidePointer = event.pointerId;
    capture(event);
    return;
  }
  if (app.guidePointer !== -1) return;
  closePanel();
  if (transforming) {
    transformPointer(event, "down");
    return;
  }
  if (liquifying && event.pointerType !== "touch" && event.button === 0 && !app.spaceHeld) {
    liquifyPointerEvent(event, "down");
    return;
  }
  if (event.pointerType === "touch") {
    if (app.strokePointer !== -1 || app.toolGesture) return;  // Palm on the screen while the pen draws.
    capture(event);
    // A finger still resting from the last tap doesn't count toward the next one.
    if (touches.size === 0 || app.tapSpent) {
      app.tapStart = event.timeStamp;
      app.tapTravel = 0;
      app.tapFingers = 0;
      app.tapSpent = false;
    }
    sketchUp(null, false);  // A second finger moves the canvas instead.
    touches.set(event.pointerId, { x: event.clientX * dpr, y: event.clientY * dpr });
    app.tapFingers += 1;
    if (touches.size === 2) {
      app.viewGestureStart = event.timeStamp;
      const [a, b] = [...touches.values()];
      app.viewGestureSpan = Math.hypot(b.x - a.x, b.y - a.y);
    }
    clearTimeout(app.holdTimer);
    if (app.tapFingers === 2 || app.tapFingers === 3) app.holdTimer = setTimeout(holdRepeat, HOLD_REPEAT_MS);
    if (touches.size === 3) app.threeStart = { ...fingersMiddle(), swiped: false };
    app.gesture = null;
    clearTimeout(app.pickTimer);
    if (touches.size === 1) {
      const { clientX, clientY } = event;
      // Holding one finger still picks the color under it, as on Android.
      app.pickTimer = setTimeout(() => {
        if (touches.size === 1 && app.tapTravel < TAP_TRAVEL) {
          app.pickPointer = event.pointerId;
          touches.clear();
          pickAt(clientX, clientY);
        }
      }, LONG_PRESS_MS);
    }
    return;
  }
  if (event.button === 1 || (event.button === 0 && app.spaceHeld)) {
    app.panPointer = event.pointerId;
    app.panLastX = event.clientX * dpr;
    app.panLastY = event.clientY * dpr;
    capture(event);
    canvas.style.cursor = "grabbing";
    event.preventDefault();
    return;
  }
  // The pen's barrel button does what Actions sets: pick a color, erase, or undo.
  const barrel = event.pointerType === "pen" && (event.buttons & 2) !== 0;
  if (barrel && app.penButtonAction === 2) {
    undo();
    return;
  }
  if (barrel && app.penButtonAction === 3) {
    showQuickMenu(event.clientX, event.clientY);
    return;
  }
  if ((barrel && app.penButtonAction === 0) || (event.altKey && event.button === 0)) {
    capture(event);
    app.pickPointer = event.pointerId;
    pickAt(event.clientX, event.clientY);
    return;
  }
  if ((event.button !== 0 && !barrel) || app.strokePointer !== -1 || app.toolGesture) return;
  if (app.selectionTool === "wand") {
    finishWand(Math.floor(toCanvasX(event.clientX * dpr, event.clientY * dpr)), Math.floor(toCanvasY(event.clientX * dpr, event.clientY * dpr)));
    return;
  }
  if (app.selectionTool === "lasso") {
    capture(event);
    app.strokePointer = event.pointerId;
    beginToolGesture({ mode: "select" }, event);
    return;
  }
  const eraserEnd = event.pointerType === "pen" && ((event.buttons & 32) !== 0 || (barrel && app.penButtonAction === 1));
  const kind = eraserEnd ? app.lastEraser : app.brush;
  capture(event);
  if (onSketch()) {
    fadeChrome(0.15);
    app.strokePointer = event.pointerId;
    sketchDown(event, kind, true);
    return;
  }
  if (kind.mode === "fill") {
    const rgb = hexToRgb(app.color);
    if (engine._cap_fill_at(Math.floor(toCanvasX(event.clientX * dpr, event.clientY * dpr)), Math.floor(toCanvasY(event.clientX * dpr, event.clientY * dpr)),
      rgb[0], rgb[1], rgb[2])) {
      recordStroke();
      markUnsaved();
    }
    queueCompose();
    return;
  }
  if (kind.mode === "gradient" || kind.mode === "lasso") {
    app.strokePointer = event.pointerId;
    beginToolGesture(kind, event);
    return;
  }
  app.strokePointer = event.pointerId;
  clearTimeout(napTimer);
  if (companion.mood === "nap") setCompanionMood(restingMood());
  fadeChrome(0.15);
  hideShapeHandles();
  app.snapAnchor = null;
  beginStroke(kind, toCanvasX(event.clientX * dpr, event.clientY * dpr), toCanvasY(event.clientX * dpr, event.clientY * dpr));
  drawSamples(event, false);
});

canvas.addEventListener("pointermove", (event) => {
  if (event.pointerId === app.guidePointer) {
    app.guideTouch?.(event, "move");
    return;
  }
  if (transforming) {
    transformPointer(event, "move");
    return;
  }
  if (liquifying && event.pointerType !== "touch") {
    if (event.pointerId === liquifyPointer) liquifyPointerEvent(event, "move");
    else if (event.buttons === 0) showLiquifyRing(event);
    if (event.pointerId === liquifyPointer) return;
  }
  if (event.pointerId === app.pickPointer) {
    pickAt(event.clientX, event.clientY);
    return;
  }
  if (sketchMove(event)) return;
  if (event.pointerId === app.strokePointer) {
    if (app.toolGesture) {
      moveToolGesture(event);
    } else {
      drawSamples(event, false);
      waitForSnap(event);
    }
    return;
  }
  if (event.pointerId === app.panPointer) {
    const x = event.clientX * dpr;
    const y = event.clientY * dpr;
    app.panX += x - app.panLastX;
    app.panY += y - app.panLastY;
    app.panLastX = x;
    app.panLastY = y;
    writeView();
    queueCompose();
    return;
  }
  const touch = touches.get(event.pointerId);
  if (!touch) return;
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  app.tapTravel += Math.hypot(x - touch.x, y - touch.y) / dpr;
  touch.x = x;
  touch.y = y;
  // Three fingers don't move the canvas: swiped down, they open cut, copy, and paste.
  if (touches.size === 3 && app.threeStart) {
    const middle = fingersMiddle();
    const down = (middle.y - app.threeStart.y) / dpr;
    if (!app.threeStart.swiped && down > THREE_SWIPE && down > Math.abs(middle.x - app.threeStart.x) / dpr) {
      app.threeStart.swiped = true;
      app.tapSpent = true;
      clearTimeout(app.holdTimer);
      showCopyMenu(middle.x, middle.y);
    }
    return;
  }
  // On a 3D layer, one finger turns the view or carries the surface.
  if (touches.size === 1 && onSketch() && app.tapTravel >= TAP_TRAVEL && app.tapFingers === 1) {
    clearTimeout(app.pickTimer);
    sketchDown(event, app.brush, false);
    return;
  }
  moveGesture();
});

const THREE_SWIPE = 60;  // How far three fingers travel down, in CSS pixels, to open cut, copy, and paste.

canvas.addEventListener("pointerup", (event) => finishPointer(event, false));
canvas.addEventListener("pointercancel", (event) => finishPointer(event, true));
canvas.addEventListener("lostpointercapture", (event) => {
  if (event.pointerId === app.strokePointer) finishPointer(event, false);
});

// A wheel zooms around the cursor; a trackpad's two-finger scroll pans and its pinch zooms.
canvas.addEventListener("wheel", (event) => {
  event.preventDefault();
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  const lines = event.deltaMode === 1;
  const pixelScroll = !lines && !event.ctrlKey && event.deltaX !== 0;
  if (pixelScroll || (event.shiftKey && !event.ctrlKey)) {
    app.panX -= (event.shiftKey ? event.deltaY : event.deltaX) * dpr;
    app.panY -= (event.shiftKey ? 0 : event.deltaY) * dpr;
    writeView();
    queueCompose();
    return;
  }
  const delta = lines ? event.deltaY * 16 : event.deltaY;
  zoomAt(x, y, Math.exp(-delta * (event.ctrlKey ? 0.01 : 0.002)));
}, { passive: false });

document.addEventListener("contextmenu", (event) => event.preventDefault());

window.addEventListener("keydown", (event) => {
  if (studioView.hidden || !app.ready) return;
  if (event.target instanceof HTMLInputElement) return;
  const command = event.ctrlKey || event.metaKey;
  const key = event.key.toLowerCase();
  if (command && key === "z") {
    event.preventDefault();
    if (event.shiftKey) redo(); else undo();
  } else if (command && key === "y") {
    event.preventDefault();
    redo();
  } else if (command) {
    return;
  } else if (event.key === " ") {
    event.preventDefault();
    app.spaceHeld = true;
    if (app.panPointer === -1) canvas.style.cursor = "grab";
  } else if (key === "b") {
    closePanel();
    selectTool(app.lastBrush);
  } else if (key === "e") {
    closePanel();
    selectTool(app.lastEraser);
  } else if (event.key === "[") {
    resizeBrush(1 / KEY_SIZE_STEP);
  } else if (event.key === "]") {
    resizeBrush(KEY_SIZE_STEP);
  } else if (event.key === "Tab") {
    event.preventDefault();
    toggleInterface();
  } else if (key === "q") {
    showQuickMenu(innerWidth / 2, innerHeight / 2);
  } else if (event.key === "Escape") {
    closePanel();
  } else if (event.key === "0") {
    fitView();
  } else if (event.key === "`") {
    setStats(!statsOn);
  }
});

window.addEventListener("keyup", (event) => {
  if (studioView.hidden) return;
  if (event.key === " ") {
    app.spaceHeld = false;
    if (app.panPointer === -1) canvas.style.cursor = "";
  }
});

const brushButton = document.getElementById("brush-button");
const eraserButton = document.getElementById("eraser-button");
export const colorButton = document.getElementById("color-button");

app.bars = readBars(localStorage.getItem("bars"));

for (const button of document.querySelectorAll("[data-key]")) {
  button.addEventListener("pointerdown", (event) => {
    app.pressStart = [event.clientX, event.clientY];
    clearTimeout(app.liftTimer);
    try {
      button.setPointerCapture(event.pointerId);
    } catch {
      // Synthetic events have no pointer to capture.
    }
    app.liftTimer = setTimeout(() => liftBarButton(button, app.pressStart[0], app.pressStart[1]), LIFT_MS);
  });
  button.addEventListener("pointermove", (event) => {
    if (lifted === button) carryDrop(event.clientX, event.clientY);
    else if (Math.hypot(event.clientX - app.pressStart[0], event.clientY - app.pressStart[1]) > 10) clearTimeout(app.liftTimer);
  });
  const release = (cancelled) => () => {
    clearTimeout(app.liftTimer);
    if (lifted !== button) return;
    app.swallowClick = true;
    // Only the click that ends this press is swallowed, not the next real tap.
    setTimeout(() => { app.swallowClick = false; }, 0);
    landDrop(cancelled);
  };
  button.addEventListener("pointerup", release(false));
  button.addEventListener("pointercancel", release(true));
  // A drop that was carried isn't a tap.
  button.addEventListener("click", (event) => {
    if (!app.swallowClick) return;
    app.swallowClick = false;
    event.stopImmediatePropagation();
  }, true);
}

brushButton.addEventListener("click", () => {
  hideMoreBar();
  if (app.brush.eraser || isTool(app.brush) || app.selectionTool !== "none") {
    closePanel();
    selectTool(app.lastBrush);
  } else {
    togglePanel("brushes", brushPanel);
  }
});

eraserButton.addEventListener("click", () => {
  hideMoreBar();
  if (app.brush.eraser && app.selectionTool === "none") {
    togglePanel("erasers", eraserPanel);
  } else {
    closePanel();
    selectTool(app.lastEraser);
  }
});

colorButton.addEventListener("click", async () => {
  if (app.panelKey !== "color") {
    app.colorBeforePanel = app.color;
    app.savedPalettes = await app.store.palettes();
  }
  togglePanel("color", colorPanel);
});

for (const button of document.querySelectorAll("[data-action]")) {
  const action = button.dataset.action;
  button.addEventListener("click", () => {
    if (action === "more") return toggleMoreBar();
    if (action === "quick") {
      hideMoreBar();
      closePanel();
      return showQuickMenu(innerWidth / 2, innerHeight / 2);
    }
    hideMoreBar();
    const groups = { create: createPanel, study: studyPanel, artwork: artworkPanel, export: exportPanel, settings: settingsPanel };
    if (action === "projects") leaveStudio();
    else if (groups[action]) togglePanel(action, groups[action]);
    else if (action === "view") togglePanel("view", viewPanel);
    else if (action === "tools") togglePanel("tools", toolsPanel);
    else if (action === "layers") togglePanel("layers", layersPanel);
    else if (action === "references") {
      if (app.panelKey === "references") closePanel();
      else showReferences();
    }
    else togglePanel(action, () => comingPanel(button.getAttribute("aria-label")));
  });
}

export const recentDots = [...recentStrip.children];
recentDots.forEach((dot, index) => dot.addEventListener("click", () => {
  if (recentColors[index]) setColor(recentColors[index]);
}));

dropColorFrom(colorButton, () => app.color);
recentDots.forEach((dot, index) => dropColorFrom(dot, () => recentColors[index]));

export const sizeSlider = brushSlider(document.getElementById("size-slider"), {
  change: (value) => {
    const share = value / SLIDER_MAX;
    settingsFor(app.brush).diameter = MIN_BRUSH + (MAX_BRUSH - MIN_BRUSH) * share * share;
  },
  touched: (past) => showBrushCard(true, past),
  reset: () => {
    settingsFor(app.brush).diameter = app.brush.size;
    sizeSlider.set(sizeProgress());
  },
});

export const opacitySlider = brushSlider(document.getElementById("opacity-slider"), {
  change: (value) => {
    settingsFor(app.brush).opacity = Math.max(value, 10) / SLIDER_MAX;
  },
  touched: (past) => showBrushCard(false, past),
  reset: () => {
    settingsFor(app.brush).opacity = 1;
    opacitySlider.set(SLIDER_MAX);
  },
});

// Hides everything but the canvas, with a small tab to bring the tools back.
export const focusTab = h("button", {
  className: "focus-tab icon", ariaLabel: "Show the tools", title: "Show the tools", innerHTML: ICONS.view, hidden: true,
  onClick: () => toggleInterface(),
});
studioView.append(focusTab);

// Keeps what you can do with a selection at hand, under the canvas, while there is one.
export const selectionBar = h("div", { className: "tool-bar", hidden: true });
studioView.append(selectionBar);

export const guideHandles = h("div", { className: "handles" });
studioView.append(guideHandles);

export const brushFilePicker = h("input", {
  type: "file", accept: ".cappbrush,.brush,.brushset,application/json,application/zip", hidden: true,
  onChange: (event) => {
    importBrushFile(event.target.files[0]);
    event.target.value = "";
  },
});
document.body.append(brushFilePicker);

app.layerMatrix = IDENTITY;
export const transformBar = h("div", { className: "tool-bar", hidden: true });
export const handleLayer = h("div", { className: "handles" });
studioView.append(transformBar, handleLayer);

// As FILTERS in Model.kt. A slider is [label, low, high, start, unit]; see filterValueText for units.
export const FILTERS = [
  { label: "Blur", id: 1, icon: "fx_blur", about: "Softens the whole layer.", sliders: [["Radius", 0, 120, 12, "px"]] },
  {
    label: "Motion blur", id: 2, icon: "fx_motion", about: "Smears the layer in one direction, as if it moved.",
    sliders: [["Distance", 0, 240, 40, "px"], ["Angle", 0, 3.1416, 0, "deg"]],
  },
  { label: "Sharpen", id: 3, icon: "fx_sharpen", about: "Crisps up soft edges.", sliders: [["Amount", 0, 3, 1, "times"]] },
  { label: "Noise", id: 4, icon: "fx_noise", about: "Adds a fine grain.", sliders: [["Amount", 0, 0.5, 0.1, "%"]] },
  {
    label: "Gradient map", id: 5, icon: "fx_gradient_map", usesColor: true,
    about: "Recolors the layer: darks to black, midtones to your color, lights to white.", sliders: [["Amount", 0, 1, 1, "%"]],
  },
  {
    label: "Levels", id: 6, icon: "fx_levels", about: "Sets the darkest and lightest points, and how bright the midtones are.",
    sliders: [["Black point", 0, 0.5, 0, "level"], ["Midtones", 0.3, 3, 1, "gamma"], ["White point", 0.5, 1, 1, "level"]],
  },
  {
    label: "Depth fade", id: 7, icon: "fx_depth", usesColor: true,
    about: "Washes the layer toward your color, so it sits farther back.", sliders: [["Amount", 0, 1, 0.3, "%"]],
  },
  {
    label: "Light", id: 8, icon: "fx_light",
    about: "Shades flat shapes as if they were rounded, on a layer of its own clipped to this one.",
    sliders: [["Light from", 0, 6.2832, 2.36, "dir"], ["Light height", 0.1, 1.45, 0.6, "deg"], ["Roundness", 4, 300, 60, "px"], ["Strength", 0, 1, 0.8, "%"]],
  },
  {
    label: "Color balance", id: 10, icon: "fx_balance", about: "Pushes the shadows, midtones, or highlights toward a color.",
    sliders: [["Cyan to red", -1, 1, 0, "signed"], ["Magenta to green", -1, 1, 0, "signed"], ["Yellow to blue", -1, 1, 0, "signed"], ["Tones", 0, 1, 0.5, "tones"]],
  },
  {
    label: "Recolor", id: 11, icon: "fx_recolor", usesColor: true, about: "Swaps one hue in the layer for your color, keeping its light and shade.",
    sliders: [["Hue to change", 0, 1, 0, "hue"], ["Range", 0.02, 0.5, 0.12, "%"], ["Amount", 0, 1, 1, "%"]],
  },
  {
    label: "Bloom", id: 12, icon: "fx_bloom", about: "Makes the bright parts glow.",
    sliders: [["Radius", 2, 120, 30, "px"], ["Threshold", 0, 0.95, 0.6, "%"], ["Strength", 0, 2, 0.8, "times"]],
  },
  {
    label: "Halftone", id: 13, icon: "fx_halftone", about: "Turns tones into printed dots.",
    sliders: [["Dot size", 3, 40, 8, "px"], ["Angle", 0, 1.5708, 0.785, "deg"], ["Color", 0, 1, 0, "%"]],
  },
  {
    label: "Chromatic", id: 14, icon: "fx_chromatic", about: "Splits red and blue apart toward the edges, as a cheap lens does.",
    sliders: [["Amount", 0, 60, 8, "px"], ["Falloff", 0.5, 3, 1.5, "gamma"]],
  },
  {
    label: "Glitch", id: 15, icon: "fx_glitch", about: "Slips bands of the layer sideways and splits their colors.",
    sliders: [["Amount", 0, 200, 40, "px"], ["Band height", 2, 120, 18, "px"], ["Bands", 0, 1, 0.3, "%"]],
  },
  {
    label: "Perspective blur", id: 16, icon: "fx_zoom", about: "Streaks toward a point, as when a camera zooms. Drag on the canvas to move it.",
    sliders: [["Amount", 0, 300, 60, "px"], ["Across", 0, 1, 0.5, "%"], ["Down", 0, 1, 0.5, "%"]],
  },
  {
    label: "Lamp", id: 17, icon: "fx_lamp", usesColor: true,
    about: "Places a light in your color on the canvas. Drag on the canvas to move it.",
    sliders: [
      ["Across", 0, 1, 0.35, "%"], ["Down", 0, 1, 0.3, "%"], ["Radius", 0.05, 1.2, 0.45, "%"],
      ["Brightness", 0, 2, 1, "times"], ["Height", 0.05, 1.5, 0.5, "%"], ["Roundness", 4, 300, 80, "px"],
      ["Darkness around it", 0, 1, 0.7, "%"],
    ],
  },
  {
    label: "Rim light", id: 18, icon: "fx_rim", usesColor: true,
    about: "Lights the edges that face the light with your color, to lift a figure off its background.",
    sliders: [
      ["Light from", 0, 6.2832, 2.36, "dir"], ["Width", 2, 160, 36, "px"], ["Strength", 0, 2, 1, "times"],
      ["Softness", 0, 1, 0.4, "%"],
    ],
  },
  {
    label: "Light rays", id: 19, icon: "fx_rays", usesColor: true,
    about: "The bright parts stream away from a point. Drag on the canvas to move it.",
    sliders: [
      ["Across", 0, 1, 0.5, "%"], ["Down", 0, 1, 0.1, "%"], ["Length", 0.05, 1, 0.6, "%"],
      ["Strength", 0, 2, 1.3, "times"], ["Threshold", 0, 0.95, 0.5, "%"],
    ],
  },
  {
    label: "Cast shadow", id: 20, icon: "fx_shadow", usesColor: true,
    about: "Drops the layer's shape behind it, away from the light.",
    sliders: [
      ["Light from", 0, 6.2832, 2.36, "dir"], ["Length", 0, 400, 60, "px"], ["Softness", 0, 160, 24, "px"],
      ["Strength", 0, 1, 0.6, "%"],
    ],
  },
  {
    label: "Time of day", id: 21, icon: "fx_daylight",
    about: "Relights a scene from sunrise to night, with haze that thickens toward the top.",
    sliders: [
      ["Hour", 0, 1, 0.5, "hour"], ["Haze", 0, 1, 0.15, "%"], ["Strength", 0, 1, 1, "%"],
    ],
  },
  {
    label: "Paper", id: 22, icon: "fx_paper",
    about: "Sets the layer on lit paper or canvas.",
    sliders: [
      ["Surface", 0, 3, 1, "paper"], ["Grain size", 0.5, 4, 1.5, "times"], ["Depth", 0, 1, 0.5, "%"],
      ["Light from", 0, 6.2832, 2.36, "dir"],
    ],
  },
  {
    label: "Impasto", id: 23, icon: "fx_impasto",
    about: "Gives brush marks thickness, so they catch the light like oil paint.",
    sliders: [
      ["Thickness", 0, 3, 1, "times"], ["Ridge width", 0.5, 8, 2, "gamma"], ["Light from", 0, 6.2832, 2.36, "dir"],
      ["Gloss", 0, 1, 0.35, "%"],
    ],
  },
  {
    label: "Watercolor", id: 24, icon: "fx_watercolor",
    about: "Pools pigment at the edges and settles it into the paper.",
    sliders: [
      ["Edge width", 2, 80, 18, "px"], ["Edge darkness", 0, 1, 0.6, "%"], ["Granulation", 0, 1, 0.4, "%"],
      ["Wander", 0, 80, 14, "px"],
    ],
  },
];
FILTERS.push({
  label: "Curves", id: 9, icon: "fx_curves", sliders: [],
  about: "Drag the line up to brighten, down to darken. Tap it to add a point; drag a point off to remove it.",
});

// The filters that can be a layer of their own: the ones that change color a pixel at a time.
export const ADJUSTMENT_KINDS = [HUE_KIND, ...[9, 6, 10, 11, 5, 7, 21].map((id) => FILTERS.find((kind) => kind.id === id))];
app.filter = FILTERS[0];
app.filterValues = startValues(app.filter);
export const modelPicker = h("input", { type: "file", accept: ".obj", hidden: true, onChange: (event) => importModel(event.target.files[0]) });
document.body.append(modelPicker);

const LONG_PRESS_MS = 500;
export const animationBar = h("div", { className: "tool-bar animation-bar", hidden: true });
studioView.append(animationBar);

export const peekCanvas = document.getElementById("peek");
export const companion = new Companion(companionCanvas, { look: app.companionLook });
export const peek = new Companion(peekCanvas, { look: app.companionLook });

peekCanvas.addEventListener("click", () => setCompanionVisible(true));

{
  let startX = 0, startY = 0, originX = 0, originY = 0, dragged = false;
  companionCanvas.addEventListener("pointerdown", (event) => {
    try {
      companionCanvas.setPointerCapture(event.pointerId);
    } catch {
      // Synthetic events in tests.
    }
    [originX, originY] = placeCompanion();
    startX = event.clientX;
    startY = event.clientY;
    dragged = false;
  });
  companionCanvas.addEventListener("pointermove", (event) => {
    if (!companionCanvas.hasPointerCapture(event.pointerId)) return;
    const dx = toUi(event.clientX - startX);
    const dy = toUi(event.clientY - startY);
    if (Math.abs(dx) + Math.abs(dy) > 8) dragged = true;
    if (!dragged) return;
    app.companionX = originX + dx;
    app.companionY = originY + dy;
    placeCompanion();
    if (app.panelKey === "companion") closePanel();
  });
  companionCanvas.addEventListener("pointerup", () => {
    if (dragged) {
      savePreference("companionX", app.companionX);
      savePreference("companionY", app.companionY);
    } else {
      app.unreadTips = false;
      setCompanionMood("idle");
      togglePanel("companion", companionPanel);
    }
  });
}

const panelObserver = new MutationObserver(() => {
  if (!panel.classList.contains("bubble")) {
    panel.style.left = "";
    panel.style.top = "";
  }
});
panelObserver.observe(panel, { attributes: true, attributeFilter: ["class"] });

export const references = new Map();  // File name -> its open ReferenceWindow.

export const projectOf = () => app.doc.manifest.project || "";
export const rectPointer = engine._malloc(16);

window.addEventListener("beforeunload", (event) => {
  if (!app.doc || !(app.unsaved || app.previewStale)) return;
  save(true);
  event.preventDefault();
});

window.addEventListener("resize", () => {
  resize();
  placeRecentStrip();
  placeCompanion();
  for (const window of references.values()) window.refit();
  app.smallView?.refit();
});

// Images dropped on the studio join the sketchbook's references, as sharing them does on Android.
studioView.addEventListener("dragover", (event) => {
  if ([...event.dataTransfer.items].some((item) => item.type.startsWith("image/"))) event.preventDefault();
});
studioView.addEventListener("drop", async (event) => {
  const files = [...event.dataTransfer.files].filter((file) => file.type.startsWith("image/"));
  if (!files.length || !app.doc) return;
  event.preventDefault();
  for (const file of files) await app.store.addReference(projectOf(), file).catch(() => null);
  say(files.length === 1 ? "Added to references" : `Added ${files.length} references`);
  showReferences();
});
resize();
setColor(app.color);
selectTool(app.brush);
showRecentColors();
setStats(statsOn);

({ store: app.store, waiting: app.waitingFolder } = await ArtworkStore.open());
await loadCustomBrushes();
app.home = new Home(homeView, {
  get store() { return app.store; },
  get waiting() { return app.waitingFolder; },
  setStore,
  openArtwork,
  newArtwork,
  startWarmup,
  chooseCompanion,
  startPoseSession: async () => {
    await newArtwork(4096, 2732, tr("Pose session"), "");
    togglePanel("poses", posesPanel);
  },
  startSurprise: async (projectId) => {
    await newArtwork(4096, 2732, tr("Untitled"), projectId);
    surpriseReference();
  },
});
await app.home.render();
installDemos();
window.addEventListener("resize", () => {
  if (!homeView.hidden) app.home.render();
});

// Exposed for checking the page from the console and from automated tests.
window.cappuccino = { engine, fitView, undo, redo, selectTool, setColor, leaveStudio, save: () => { markUnsaved(); return save(true); }, get store() { return app.store; } };
