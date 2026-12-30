// Guides over the canvas: drawing assist, perspective, symmetry, and the figure.

import { tr } from "../i18n.js";
import { h, toUi, uiScale } from "../ui.js";
import {
  BODY_JOINTS, FACE_POINTS, analyzeBody, analyzeFace, defaultBody, defaultFace, drawFigureGuide,
  facePlace, moveJoint,
} from "../figure.js";
import { describe } from "../print.js";
import {
  MAX_SAMPLES, SAMPLE_FLOATS, engine, guideHandles, pointsOffset, predictedOffset, samplesOffset,
} from "../app.js";
import { markUnsaved, toggleSmallView } from "./artworks.js";
import { SPEED_FULL, SPEED_SMOOTHING, feltPressure, pressureTable } from "./brush.js";
import { canvasToScreen, drawOverlay, printGuidesShown, setCompanionMood } from "./companion.js";
import { recordStroke } from "./layers.js";
import { openModel } from "./model.js";
import { actionRow, closePanel, gap, rerender, segmented, showPanel, mainChip, smallChip } from "./panels.js";
import { GUIDES, VIEW_CHECKS, app, loadPreference, savePreference } from "./state.js";
import { stabilizerFollow } from "./strokes.js";
import { undoneWarmupStrokes, warmupStrokes } from "./study.js";
import { cloneSource } from "./transform.js";
import { chooseFrame, thumbnailFrames } from "./variants.js";
import {
  dpr, drawTimes, flipCanvas, inputLatencies, queueCompose, record, statsOn, toCanvasX, toCanvasY,
  zoom,
} from "./view.js";

const ASSIST_DECIDE = 14;  // Screen pixels a stroke moves before the line it follows is picked.

// The guide directions a stroke may follow from a canvas point, in radians.
function assistDirections(x, y) {
  const directions = [];
  const points = app.doc?.manifest.perspective || [];
  for (let i = 0; i + 1 < points.length; i += 2) directions.push(Math.atan2(points[i + 1] - y, points[i] - x));
  if (points.length === 2) directions.push(0, Math.PI / 2);
  if (points.length === 4) directions.push(Math.PI / 2);
  if (GUIDES[app.guide] === "Grid") directions.push(0, Math.PI / 2);
  if (GUIDES[app.guide] === "Isometric") directions.push(Math.PI / 6, 5 * Math.PI / 6, Math.PI / 2);
  return directions;
}

// Keeps a stroke on a guide line: it waits at its start until it's clear which way it heads, then
// follows the nearest guide direction through its start. Returns the point to draw.
function assist(x, y) {
  if (!loadPreference("drawingAssist", false) || app.strokeKind?.mode !== "paint") return [x, y];
  if (!app.assistOrigin) {
    app.assistOrigin = [x, y];
    return [x, y];
  }
  const [ox, oy] = app.assistOrigin;
  const dx = x - ox;
  const dy = y - oy;
  if (Number.isNaN(app.assistLine)) {
    if (Math.hypot(dx, dy) * zoom < ASSIST_DECIDE * dpr) return [ox, oy];
    const directions = assistDirections(ox, oy);
    if (!directions.length) {
      app.assistLine = Infinity;
    } else {
      const heading = Math.atan2(dy, dx);
      const apart = (angle) => {
        const turn = (((heading - angle) % Math.PI) + Math.PI) % Math.PI;
        return Math.min(turn, Math.PI - turn);
      };
      app.assistLine = directions.reduce((best, angle) => (apart(angle) < apart(best) ? angle : best));
    }
  }
  if (!Number.isFinite(app.assistLine)) return [x, y];
  const along = dx * Math.cos(app.assistLine) + dy * Math.sin(app.assistLine);
  return [ox + along * Math.cos(app.assistLine), oy + along * Math.sin(app.assistLine)];
}

// Writes one pointer sample, in canvas pixels, into the engine's buffer at slot.
function writeSample(offset, slot, event, stabilize) {
  const heap = engine.HEAPF32;
  let x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  let y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  if (stabilize) {
    if (!app.stabilizerStarted) {
      app.stabilizedX = x;
      app.stabilizedY = y;
      app.stabilizerStarted = true;
    } else {
      app.stabilizedX += (x - app.stabilizedX) * stabilizerFollow;
      app.stabilizedY += (y - app.stabilizedY) * stabilizerFollow;
    }
    x = app.stabilizedX;
    y = app.stabilizedY;
    [x, y] = assist(x, y);
  }
  let tilt = 0;
  let azimuth = 0;
  if (event.pointerType === "pen") {
    if (event.altitudeAngle !== undefined) {
      tilt = Math.PI / 2 - event.altitudeAngle;
      azimuth = event.azimuthAngle - app.rotation;
    } else if (event.tiltX || event.tiltY) {
      const tx = Math.tan(event.tiltX * Math.PI / 180);
      const ty = Math.tan(event.tiltY * Math.PI / 180);
      tilt = Math.atan(Math.hypot(tx, ty));
      azimuth = Math.atan2(ty, tx) - app.rotation;
    }
  }
  // A mouse draws like a relaxed pen. Browsers report 0.5 for it, but not all of them do.
  let pressure = event.pointerType === "mouse" ? 0.5 : event.pressure;
  if (pressure === 0) pressure = 0.01;
  if (stabilize) {
    const time = event.timeStamp;
    if (app.speedLast && time > app.speedLast.time) {
      const perMs = Math.hypot(event.clientX - app.speedLast.x, event.clientY - app.speedLast.y) / (time - app.speedLast.time);
      app.speedLevel += (Math.min(perMs / SPEED_FULL, 1) - app.speedLevel) * SPEED_SMOOTHING;
    }
    if (!app.speedLast || time > app.speedLast.time) app.speedLast = { x: event.clientX, y: event.clientY, time };
  }
  const feel = app.strokeKind || app.brush;
  pressure = Math.max(0.01, feltPressure(pressure, pressureTable(feel), loadPreference(`speed-${feel.id}`, 0), app.speedLevel));
  tilt *= loadPreference(`tilt-${feel.id}`, 1);
  if (stabilize && app.strokePath) {
    app.strokePath.push(x, y);
    app.pressureTotal += pressure;
    app.pressureSamples++;
  }
  if (stabilize && app.strokeKind?.mode === "clone" && app.cloneOffset && cloneSource) {
    cloneSource[0] = x + app.cloneOffset[0];
    cloneSource[1] = y + app.cloneOffset[1];
    drawOverlay();
  }
  const i = offset + slot * SAMPLE_FLOATS;
  heap[i] = x;
  heap[i + 1] = y;
  heap[i + 2] = pressure;
  heap[i + 3] = tilt;
  heap[i + 4] = azimuth;
  app.lastPressure = pressure;
  app.lastTilt = tilt;
}

export function drawSamples(event, end) {
  const coalesced = event.getCoalescedEvents ? event.getCoalescedEvents() : null;
  // Like Android, a stabilized line skips prediction, which would run ahead of the smoothing.
  const predicted = !end && stabilizerFollow >= 1 && event.getPredictedEvents ? event.getPredictedEvents() : null;
  let count = 0;
  if (coalesced && coalesced.length > 0) {
    const n = Math.min(coalesced.length, MAX_SAMPLES);
    for (let i = 0; i < n; i++) writeSample(samplesOffset, count++, coalesced[i], true);
  } else {
    writeSample(samplesOffset, count++, event, true);
  }
  let predictedCount = 0;
  if (predicted) {
    const n = Math.min(predicted.length, MAX_SAMPLES);
    for (let i = 0; i < n; i++) writeSample(predictedOffset, predictedCount++, predicted[i], false);
  }

  const start = performance.now();
  engine._cap_draw(count, predictedCount, end ? 1 : 0);
  const done = performance.now();

  app.strokeHadSamples = true;
  app.sampleCount += count;
  app.lastCoalesced = count;
  app.lastPredicted = predictedCount;
  if (statsOn) {
    app.drawIndex = record(drawTimes, app.drawIndex, done - start);
    app.inputIndex = record(inputLatencies, app.inputIndex, done - event.timeStamp);
    app.pendingEventTime = event.timeStamp;
    if (done - app.sampleWindowStart > 1000) {
      app.sampleRate = app.sampleCount * 1000 / (done - app.sampleWindowStart);
      app.sampleCount = 0;
      app.sampleWindowStart = done;
    }
  }
}

export function endStroke() {
  // The lift itself carries no pressure on most pens, so it only closes the stroke.
  engine._cap_draw(0, 0, 1);
  app.strokePointer = -1;
  if (app.strokePath && app.strokePath.length >= 4) checkPerspective(app.strokePath);
  if (app.doc?.warmup && app.strokePath && app.strokePath.length >= 4) {
    warmupStrokes.push(app.strokePath);
    undoneWarmupStrokes.length = 0;
  }
  app.strokePath = null;
  recordStroke();
  markUnsaved();
  queueCompose();  // Clears any predicted ink left past the real end.
}

export function viewPanel() {
  const apply = () => {
    const frames = thumbnailFrames(app.canvasWidth, app.canvasHeight).flat();
    engine.HEAPF32.set(frames, pointsOffset);
    engine._cap_set_frames(frames.length / 4);
    engine._cap_set_view_options(app.viewMode, app.guide);
    queueCompose();
  };
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Art direction"),
    gap(h("div", { className: "small" }, "Check your image")),
    h("div", { className: "chip-grid" }, VIEW_CHECKS.map(([mode, name]) => smallChip(name, app.viewMode === mode, () => {
      app.viewMode = mode;
      apply();
      rerender();
    }))),
    app.viewMode > 0 && gap(h("div", { className: "small" }, VIEW_CHECKS.find(([mode]) => mode === app.viewMode)[2])),
    h("div", { className: "chip-grid two" },
      smallChip("Small view", Boolean(app.smallView), () => {
        toggleSmallView();
        rerender();
      }),
      smallChip("Flip canvas", false, flipCanvas)),
    gap(h("div", { className: "small" }, "Composition")),
    gap(h("div", { className: "chips" }, GUIDES.map((name, index) =>
      smallChip(name === "None" ? "Off" : name, app.guide === index, () => {
        app.guide = index;
        apply();
        rerender();
      })))),
    GUIDES[app.guide] === "Frames" && gap(actionRow("transform", "Enlarge a frame", "Continue one thumbnail on its own canvas", () => chooseFrame())),
    gap(h("div", { className: "small" }, "Perspective")),
    segmented(["Off", "1 point", "2 points", "3 points"], (app.doc?.manifest.perspective || []).length / 2, setPerspectiveCount, "Perspective"),
    gap(h("div", { className: "small" }, "Symmetry")),
    segmented(["Off", "↔", "↕", "✛", "✺"], app.symmetry, setSymmetry, "Symmetry"),
    // Only a guide that strokes can follow brings it up.
    canAssist() && gap(h("div", { className: "small" }, "Drawing assist")),
    canAssist() && segmented(["Off", "On"], loadPreference("drawingAssist", false) ? 1 : 0, (index) => {
      savePreference("drawingAssist", index === 1);
      rerender();
    }, "Drawing assist"),
    gap(h("div", { className: "small" }, "Light direction")),
    segmented(LIGHTS.map(([label]) => label), Math.max(0, LIGHTS.findIndex(([, name]) => name === (app.doc?.manifest.light || "OFF"))), (index) => {
      app.doc.manifest.light = LIGHTS[index][1];
      markUnsaved();
      rerender();
    }),
    gap(h("div", { className: "small" }, "Figure height")),
    segmented(["Off", "6 heads", "7.5 heads", "8 heads"],
      Math.max(0, FIGURES.indexOf((app.doc?.manifest.figure || [])[2] ?? 0)), (index) => setFigure(FIGURES[index])),
    ((app.doc?.manifest.perspective || []).length || (app.doc?.manifest.figure || []).length || app.symmetry !== 0) &&
      gap(h("div", { className: "small" }, "Drag the circles to place your guides.")),
    app.doc?.manifest.print && gap(h("div", { className: "small" }, "Book cover")),
    app.doc?.manifest.print && gap(h("div", { className: "row" },
      h("div", { className: "grow" }, describe(app.doc.manifest.print)),
      smallChip(printGuidesShown() ? "Hide guides" : "Show guides", printGuidesShown(), () => {
        localStorage.setItem("printGuides", printGuidesShown() ? "off" : "on");
        drawOverlay();
        rerender();
      }))),
    gap(h("div", { className: "small" }, "These change your view only, never your artwork.")));
}

const LIGHTS = [["Off", "OFF"], ["Left", "LEFT"], ["Top", "TOP"], ["Right", "RIGHT"]];
const FIGURES = [0, 6, 7.5, 8];
const PERSPECTIVE_TOLERANCE = 4;
const HANDLE_COLORS = ["#D85A30", "#1D9E75", "#534AB7"];
export let guideHandleList = [];  // [element, () => [canvasX, canvasY]]

const canAssist = () => (app.doc?.manifest.perspective || []).length > 0 || ["Grid", "Isometric"].includes(GUIDES[app.guide]);

// Starting vanishing points in canvas coordinates, as x and y pairs.
function defaultVanishingPoints(count, width, height) {
  const horizon = height * 0.45;
  if (count === 0) return [];
  if (count === 1) return [width * 0.5, horizon];
  if (count === 2) return [width * 0.12, horizon, width * 0.88, horizon];
  return [width * 0.12, horizon, width * 0.88, horizon, width * 0.5, height * 0.92];
}

export function setPerspectiveCount(count) {
  const kept = (app.doc.manifest.perspective || []).slice(0, count * 2);
  app.doc.manifest.perspective = kept.concat(defaultVanishingPoints(count, app.doc.width, app.doc.height).slice(kept.length));
  perspectiveLog.reset();
  pushPerspective();
  markUnsaved();
  rerender();
  showViewHandles();
}

function pushPerspective() {
  const points = app.doc?.manifest.perspective || [];
  engine.HEAPF32.set(points, pointsOffset);
  engine._cap_set_perspective(points.length / 2);
  queueCompose();
}

function setSymmetry(index) {
  app.symmetry = index;
  if (app.doc) {
    app.doc.manifest.symmetry = index;
    if ((app.doc.manifest.symmetryCenter || []).length !== 2) app.doc.manifest.symmetryCenter = [app.canvasWidth / 2, app.canvasHeight / 2];
    markUnsaved();
  }
  pushSymmetry();
  rerender();
  showViewHandles();
}

function pushSymmetry() {
  const center = (app.doc?.manifest.symmetryCenter || []).length === 2 ? app.doc.manifest.symmetryCenter : [-1, -1];
  engine._cap_set_symmetry(app.symmetry, center[0], center[1]);
  queueCompose();
}

function setFigure(heads) {
  const height = app.doc.height;
  const figure = app.doc.manifest.figure || [];
  app.doc.manifest.figure = heads <= 0 ? [] : [figure[0] ?? height * 0.08, figure[1] ?? height * 0.92, heads];
  pushFigure();
  markUnsaved();
  rerender();
  showViewHandles();
}

function pushFigure() {
  const figure = app.doc?.manifest.figure || [];
  if (figure.length === 3) engine._cap_set_figure(figure[0], figure[1], figure[2]);
  else engine._cap_set_figure(0, 0, 0);
  queueCompose();
}

export function pushGuides() {
  pushPerspective();
  pushSymmetry();
  pushFigure();
}

// A round handle that drags a guide point. place() gives its canvas point, move(x, y) takes one.
function guideHandle(color, label, place, move) {
  const handle = h("div", { className: "guide-handle", ariaLabel: label, title: label, style: { background: color } });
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
    move(toCanvasX(event.clientX * dpr, event.clientY * dpr), toCanvasY(event.clientX * dpr, event.clientY * dpr));
    positionGuideHandles();
  });
  handle.addEventListener("pointerup", () => markUnsaved());
  guideHandles.append(handle);
  guideHandleList.push([handle, place]);
}

export function showViewHandles() {
  hideViewHandles();
  if (!app.doc || app.panelKey !== "view") return;
  const perspective = app.doc.manifest.perspective || [];
  for (let index = 0; index < perspective.length / 2; index++) {
    guideHandle(HANDLE_COLORS[index], `Vanishing point ${index + 1}`,
      () => [app.doc.manifest.perspective[index * 2], app.doc.manifest.perspective[index * 2 + 1]],
      (x, y) => {
        app.doc.manifest.perspective[index * 2] = x;
        app.doc.manifest.perspective[index * 2 + 1] = y;
        perspectiveLog.reset();
        pushPerspective();
      });
  }
  if ((app.doc.manifest.figure || []).length === 3) {
    for (const index of [0, 1]) {
      guideHandle("#1D9E75", index === 0 ? "Top of head" : "Bottom of feet",
        () => [app.doc.width * 0.95, app.doc.manifest.figure[index]],
        (x, y) => {
          app.doc.manifest.figure[index] = y;
          pushFigure();
        });
    }
  }
  if (app.symmetry !== 0) {
    if ((app.doc.manifest.symmetryCenter || []).length !== 2) app.doc.manifest.symmetryCenter = [app.canvasWidth / 2, app.canvasHeight / 2];
    guideHandle("#D85A30", "Symmetry center", () => app.doc.manifest.symmetryCenter, (x, y) => {
      app.doc.manifest.symmetryCenter = [x, y];
      pushSymmetry();
    });
  }
  positionGuideHandles();
}

export function positionGuideHandles() {
  for (const [handle, place] of guideHandleList) {
    const [x, y] = canvasToScreen(...place());
    handle.style.left = `${toUi(x / dpr) - 18}px`;
    handle.style.top = `${toUi(y / dpr) - 18}px`;
  }
}

export function hideViewHandles() {
  guideHandles.replaceChildren();
  guideHandleList = [];
}

function lineGap(first, second) {
  const gap = Math.abs(first - second) % Math.PI;
  return Math.min(gap, Math.PI - gap) * 180 / Math.PI;
}

// How many degrees a straight stroke is from the nearest allowed perspective direction, or null
// when the stroke is short or curved, as strokeDrift() in Perspective.kt.
function strokeDrift(path, vanishingPoints) {
  if (!vanishingPoints.length || path.length < 4) return null;
  const [startX, startY] = path;
  const endX = path[path.length - 2];
  const endY = path[path.length - 1];
  const length = Math.hypot(endX - startX, endY - startY);
  if (length < 160) return null;
  for (let index = 0; index < path.length; index += 2) {
    const offset = Math.abs((endX - startX) * (startY - path[index + 1]) - (startX - path[index]) * (endY - startY));
    if (offset / length > length * 0.04) return null;
  }
  const direction = Math.atan2(endY - startY, endX - startX);
  const middleX = (startX + endX) / 2;
  const middleY = (startY + endY) / 2;
  let best = Infinity;
  for (let index = 0; index < vanishingPoints.length; index += 2) {
    best = Math.min(best, lineGap(direction, Math.atan2(vanishingPoints[index + 1] - middleY, vanishingPoints[index] - middleX)));
  }
  const pointCount = vanishingPoints.length / 2;
  if (pointCount <= 2) best = Math.min(best, lineGap(direction, Math.PI / 2));
  if (pointCount === 1) best = Math.min(best, lineGap(direction, 0));
  return best;
}

// Remembers recent straight strokes, so the companion can describe them calmly.
export const perspectiveLog = {
  drifts: [],
  driftedLine: null,
  add(drift, line) {
    if (drift > PERSPECTIVE_TOLERANCE && line) this.driftedLine = line;
    this.drifts.push(drift);
    if (this.drifts.length > 10) this.drifts.shift();
  },
  reset() {
    this.drifts = [];
    this.driftedLine = null;
  },
  summary() {
    if (!this.drifts.length) return null;
    const off = this.drifts.filter((drift) => drift > PERSPECTIVE_TOLERANCE);
    if (!off.length) return `Your last ${this.drifts.length} straight lines follow the guide.`;
    return `${off.length} of your last ${this.drifts.length} straight lines drift from the guide, up to ${Math.round(Math.max(...off))}°. That can be a deliberate choice.`;
  },
};

export function checkPerspective(path) {
  const drift = strokeDrift(path, app.doc?.manifest.perspective || []);
  if (drift === null) return;
  perspectiveLog.add(drift, [path[0], path[1], path[path.length - 2], path[path.length - 1]]);
  if (drift > PERSPECTIVE_TOLERANCE) {
    app.unreadTips = true;
    setCompanionMood("tip");
  }
}

let figureFace = false;
let figureLandmarks = true;

export const bodyPlaced = () => (app.doc?.manifest.body || []).length === BODY_JOINTS * 2;
export const facePlaced = () => (app.doc?.manifest.face || []).length === FACE_POINTS * 2;
export const figureShown = () => bodyPlaced() || facePlaced();
const figureKept = () => localStorage.getItem("figureKeep") === "on";

function figureNotes() {
  if (figureFace) return facePlaced() ? analyzeFace(app.doc.manifest.face) : [];
  return bodyPlaced() ? analyzeBody(app.doc.manifest.body) : [];
}

export function drawFigure(c) {
  const editing = app.panelKey === "figure";
  // Shown while it's being edited; while drawing, only if you asked to keep it.
  if (!figureShown() || !(editing || (figureKept() && app.panelKey !== "model"))) return;
  drawFigureGuide(c, {
    body: bodyPlaced() ? app.doc.manifest.body : null,
    face: facePlaced() ? app.doc.manifest.face : null,
    showFace: figureFace,
    flagged: new Set(editing ? figureNotes().filter((it) => it.warning).flatMap((it) => it.joints) : []),
    landmarks: figureLandmarks && editing,
    editing,
  }, canvasToScreen, dpr * uiScale(), (text) => tr(text));
}

function placeFigureIfMissing() {
  if (figureFace && !facePlaced()) {
    app.doc.manifest.face = defaultFace(app.canvasWidth, app.canvasHeight);
    markUnsaved();
  }
  if (!figureFace && !bodyPlaced()) {
    app.doc.manifest.body = defaultBody(app.canvasWidth, app.canvasHeight);
    markUnsaved();
  }
}

export function openFigureGuide(face = figureFace) {
  figureFace = face;
  placeFigureIfMissing();
  showPanel("figure", figurePanel);
  app.guideTouch = figureTouch;
  drawOverlay();
}

function noteRow(note) {
  return h("div", { className: "figure-note" },
    h("span", { className: note.warning ? "dot warn" : "dot" }),
    h("span", { className: "grow" }, tr(note.text, ...note.values.map((it) => tr(it)))));
}

function figurePanel() {
  const body = h("div", { className: "column" },
    h("div", { className: "title" }, "Figure guide"),
    gap(segmented(["Body", "Face"], figureFace ? 1 : 0, (index) => {
      figureFace = index === 1;
      placeFigureIfMissing();
      drawOverlay();
      rerender();
    })),
    gap(h("div", { className: "small" }, figureFace
      ? "Drag the points onto the face: top of the head, chin, eyes, nose, and mouth. Drag inside the oval to move it all."
      : "Drag the points onto your figure. Drag the hips to move it all.")));
  for (const note of figureNotes()) body.append(gap(noteRow(note)));
  body.append(gap(h("div", { className: "chips wrap" },
    !figureFace && smallChip("Landmarks", figureLandmarks, () => {
      figureLandmarks = !figureLandmarks;
      drawOverlay();
      rerender();
    }),
    smallChip("Keep showing", figureKept(), () => {
      try {
        localStorage.setItem("figureKeep", figureKept() ? "off" : "on");
      } catch {
        // Private windows may refuse; the guide then hides after editing.
      }
      rerender();
    }))));
  body.append(gap(h("div", { className: "chips" },
    smallChip("3D", false, () => {
      closePanel();
      openModel(figureFace ? 1 : 0, true);
    }),
    smallChip("Remove", false, () => {
      if (figureFace) app.doc.manifest.face = [];
      else app.doc.manifest.body = [];
      markUnsaved();
      closePanel();
    }),
    h("span", { className: "grow" }),
    mainChip("Done", () => closePanel()))));
  return body;
}

function insideFace([x, y]) {
  if (!facePlaced()) return false;
  const [down, across] = facePlace([...app.doc.manifest.face, x, y], FACE_POINTS);
  return down >= 0 && down <= 1 && Math.abs(across) < 0.37;
}

function figurePointAt(screenX, screenY) {
  const points = figureFace ? app.doc.manifest.face : app.doc.manifest.body;
  if (!points?.length) return -1;
  const reach = 28 * dpr * uiScale();
  let best = -1;
  let bestDistance = reach;
  for (let index = 0; index < points.length / 2; index++) {
    const [x, y] = canvasToScreen(points[index * 2], points[index * 2 + 1]);
    const distance = Math.hypot(x - screenX, y - screenY);
    if (distance < bestDistance) {
      bestDistance = distance;
      best = index;
    }
  }
  return best;
}

// Drags guide points while the panel is open; touches away from them still draw.
function figureTouch(event, phase) {
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  const spot = [toCanvasX(x, y), toCanvasY(x, y)];
  if (phase === "down") {
    const hit = figurePointAt(x, y);
    if (hit >= 0) app.draggedPoint = hit;
    else if (figureFace && insideFace(spot)) app.draggedPoint = FACE_POINTS;
    else return false;
    app.dragSpot = spot;
    return true;
  }
  if (phase === "move") {
    if (app.draggedPoint < 0) return true;
    const dx = spot[0] - app.dragSpot[0];
    const dy = spot[1] - app.dragSpot[1];
    app.dragSpot = spot;
    if (figureFace) {
      const points = app.doc.manifest.face;
      for (let index = 0; index < FACE_POINTS; index++) {
        if (app.draggedPoint === FACE_POINTS || app.draggedPoint === index) {
          points[index * 2] += dx;
          points[index * 2 + 1] += dy;
        }
      }
    } else {
      moveJoint(app.doc.manifest.body, app.draggedPoint, dx, dy);
    }
    drawOverlay();
    return true;
  }
  if (app.draggedPoint >= 0) {
    app.draggedPoint = -1;
    markUnsaved();
    rerender();
    drawOverlay();
  }
  return true;
}
