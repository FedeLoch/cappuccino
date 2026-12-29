// Cappuccino's drawing screen on the web, laid out like MainActivity.showChrome() on Android, over
// the shared C++ engine running as WebAssembly on WebGL 2.
//
// Strokes draw straight from the pointer handlers into a desynchronized canvas, the way the
// Android app draws into its front buffer. Pan, zoom, undo, and resizing redraw the whole view
// on the next animation frame. Nothing here allocates per sample or per frame except the arrays
// the browser itself returns from getCoalescedEvents() and getPredictedEvents().

import { installDemos } from "./demos.js";
import { LANGUAGES, language, saveLanguage, tr, translatePage } from "./i18n.js";
import createEngine from "./engine.js";
import ICONS from "./icons.js";
import {
  BRUSH_FAMILIES, DEFAULT_BRUSH, DEFAULT_ERASER, ERASERS, JavaRandom, TIP_SIZE, TOOLS,
  erasing, findBrush, isTool, javaHash, smudging, stampFlow,
} from "./brushes.js";
import { Companion, LOOKS, drawHands } from "./companion.js";
import { analyzeArtwork, clearestAtASmallSize, finishNote, progressNote, withoutMuted } from "./analysis.js";
import { psdFolder, withPsdGroups, writePsd } from "./psd.js";
import { WARMUPS, WARMUP_TOPICS } from "./warmups.js";
import { WarmupLayout, WarmupWork, drawWarmupGuide, singleSun, warmupReview } from "./practice.js";
import {
  applyUiScale, askSheet, choiceSheet, confirmSheet, creamChip, h, pixelRatio, say as sayNote, sheet, svg, toUi, uiScale, viewHeight, viewWidth,
} from "./ui.js";
import { Home, lessonSheet, warmupPicker } from "./home.js";
import { LEVEL_NAMES, PASSING_SCORE, levelsOf, practice } from "./lessons.js";
import {
  BOARD_PURPOSES, PURPOSE_LABELS, ReferenceWindow, STARRED_FILTER, chooseBoard, chooseSketchbook, decodeReference,
  aspectReferences, extractPalette, filterReferences, fitReferenceWidth, referenceBlocks, referenceOptions, referencePreview,
} from "./references.js";
import { REFERENCE_PROFILE_SIZE, compareWithReferences, profileImage } from "./match.js";
import {
  LIGHT_MOODS, LIGHT_STEPS, fromOklch, lightBall, lightSteps, mixGrid, mostChroma, toOklch,
} from "./pigment.js";
import { reshapeShape, shapeAnchors, snapShape } from "./shapes.js";
import {
  BODY_JOINTS, FACE_POINTS, HAND_POSES, MANNEQUIN_POSES, PoseSession, analyzeBody, analyzeFace, defaultBody, defaultFace, drawFigureGuide,
  facePlace, faceTurn, liftBody, moveJoint, poseView,
} from "./figure.js";
import { DEFAULT_STYLE, SYSTEM_FONTS, cssFont, drawLettering, fontKey, importedFontNames, loadFont } from "./lettering.js";
import {
  coverRead, describe, drawPrintGuides, folds, frontBox, makePdf, preflight, trimmedWidth,
} from "./print.js";
import {
  ArtworkStore, PREVIEW_WIDTH, THUMBNAIL_WIDTH, TILE_SIZE, previewHeight, thumbnailHeight,
} from "./storage.js";

// The defaults and limits from Model.kt and MainActivity.kt.
const AUTOSAVE_DELAY_MS = 2500;
const MIN_BRUSH = 4;
const MAX_BRUSH = 300;
const KEY_SIZE_STEP = 1.2;
const QUICK_COLORS = 4;
const MAX_SMOOTHING = 0.92;
const TAP_TIMEOUT_MS = 300;
const TAP_TRAVEL = 16;
const HOLD_REPEAT_MS = 500;
const REPEAT_MS = 150;
const MIN_ZOOM = 0.02;
const MAX_ZOOM = 32;
const TEXT_COLOR = "#F1EFE8";
// The papers a brush can catch on, in the engine's order.
const PAPERS = ["None", "Sketch", "Cold press", "Canvas", "Rough"];
// Ways to look at the artwork, by the engine's number, and what each one is for.
const VIEW_CHECKS = [
  [0, "Color", ""],
  [5, "Squint", "Only the big shapes stay. If it still reads, the design is strong."],
  [1, "Gray", "Values without color. Most of an image's strength lives here."],
  [2, "2 values", "Light against dark, as in a notan study."],
  [3, "3 values", "Dark, middle, and light: your big value groups."],
  [6, "Value zones", "Eight steps of value, each in its own color, so close values show apart."],
  [7, "Temperature", "Orange leans warm and blue leans cool. Warm light wants cool shadows."],
  [8, "Saturation", "White is strongest. Keep it where you want the eye to land."],
  [4, "Print", "A close guide to CMYK print. Real results depend on the printer and paper."],
];
const GUIDES = ["None", "Thirds", "Golden", "Grid", "Isometric", "Views", "Frames"];
const STARTER_PALETTES = [
  ["Warm dusk", ["#2B1B2E", "#6D2E46", "#C8553D", "#F28F3B", "#FFD5C2"]],
  ["Cool night", ["#0B132B", "#1C2541", "#3A506B", "#5BC0BE", "#D8E2DC"]],
  ["Earth tones", ["#3A2E27", "#6B4F3A", "#A47148", "#C9A66B", "#EFE3C8"]],
  ["Skin range", ["#4A2C22", "#8D5A3B", "#C68863", "#E8B896", "#F9DCC4"]],
];
const LEFT_PANELS = new Set(["references", "view", "tools", "sticker", "variants", "gestures", "history", "versions", "poses"]);
// The bar button each panel opens from, so a panel opens on the side its button now sits.
const PANEL_BUTTONS = {
  brushes: "brushes", erasers: "eraser", layers: "layers", references: "references", view: "view", tools: "tools",
  create: "create", sticker: "create", variants: "create", study: "study", artwork: "artwork", history: "artwork",
  versions: "artwork", export: "export", settings: "settings", gestures: "settings",
};

const canvas = document.getElementById("canvas");
const overlay = document.getElementById("overlay");
const overlayContext = overlay.getContext("2d");
const panel = document.getElementById("panel");
const panelBody = document.getElementById("panel-body");
const studioView = document.getElementById("studio");
const homeView = document.getElementById("home");
const statsBox = document.getElementById("stats");
const message = document.getElementById("message");

for (const button of document.querySelectorAll("[data-icon]")) button.innerHTML = ICONS[button.dataset.icon];
translatePage();

// Created before the engine asks for it, so it gets the attributes Emscripten can't request.
const gl = canvas.getContext("webgl2", {
  alpha: false,
  depth: false,
  stencil: false,
  antialias: false,
  desynchronized: true,
  preserveDrawingBuffer: true,
  powerPreference: "high-performance",
});
if (!gl) fail("This browser doesn't support WebGL 2.");

const engine = await createEngine();
if (!engine._cap_init()) fail("Couldn't start the drawing engine.");

const SAMPLE_FLOATS = engine._cap_sample_floats();
const MAX_SAMPLES = engine._cap_max_samples();
const MAX_POINTS = engine._cap_max_points();
const samplesOffset = engine._cap_samples() >> 2;
const predictedOffset = engine._cap_predicted() >> 2;
const pointsOffset = engine._cap_points() >> 2;
const viewOffset = engine._cap_view() >> 2;
const tipPointer = engine._cap_tip();

// --- Preferences, kept per browser like Android's SharedPreferences --------------------------

function loadPreference(key, fallback) {
  try {
    const value = localStorage.getItem(`cappuccino.${key}`);
    return value === null ? fallback : JSON.parse(value);
  } catch {
    return fallback;
  }
}

function savePreference(key, value) {
  try {
    localStorage.setItem(`cappuccino.${key}`, JSON.stringify(value));
  } catch {
    // Private windows can refuse storage; the setting then lasts for this visit.
  }
}

// --- Brush state, as in MainActivity ---------------------------------------------------------

let brush = DEFAULT_BRUSH;
let lastBrush = DEFAULT_BRUSH;
let lastEraser = DEFAULT_ERASER;
let color = "#2C2C2A";
let colorBeforePanel = color;
const recentColors = loadPreference("recentColors", []);
let pickFromLayer = loadPreference("pickFromLayer", false);
const toolSettings = new Map();  // Brush id -> size, opacity, and stabilizer.
let brushTab = "";
let brushPage = 0;  // 0 library, 1 look, 2 feel.
let colorTab = 0;
let viewMode = 0;
let guide = 0;
let symmetry = 0;
let interfaceHidden = false;
let favorites = new Set(loadPreference("favorites", []));

function settingsFor(kind) {
  let settings = toolSettings.get(kind.id);
  if (!settings) {
    settings = { diameter: kind.size, opacity: 1, stabilizer: 0 };
    toolSettings.set(kind.id, settings);
  }
  return settings;
}

// The pressure curve does what the engine's soft-to-firm setting did, so that stays straight.
function pressureGamma() {
  return 1;
}

// A brush's pressure curve, as pressurePoints() in MainActivity: one never changed starts from its
// old soft-to-firm setting.
function pressurePoints(kind) {
  const saved = loadPreference(`pcurve-${kind.id}`, null);
  if (Array.isArray(saved) && saved.length >= 2) return saved;
  const gamma = loadPreference(`pressure-${kind.id}`, 0.75);
  return [0, 1, 2, 3, 4].map((i) => [i / 4, (i / 4) ** gamma]);
}

const pressureTables = new Map();
function pressureTable(kind) {
  if (!pressureTables.has(kind.id)) pressureTables.set(kind.id, curveTable(pressurePoints(kind)));
  return pressureTables.get(kind.id);
}

// Speed dynamics, as in CanvasView: dp per millisecond at full effect, and how much it can thin.
const SPEED_FULL = 3;
const SPEED_SMOOTHING = 0.25;
const SPEED_MOST = 0.85;
let speedLevel = 0;
let speedLast = null;

// What a brush feels from the pen, as feltPressure() in Model.kt.
function feltPressure(raw, table, dynamics, speed) {
  const clamped = Math.min(1, Math.max(0, raw));
  const curved = table ? table[Math.round(clamped * 255)] / 255 : clamped;
  return curved * (1 - dynamics * speed * SPEED_MOST);
}

// --- View --------------------------------------------------------------------------------------

let canvasWidth = 4096;
let canvasHeight = 2732;
let opened = false;  // Whether the engine holds an artwork yet.
let dpr = 1;
let zoom = 1;
let flipped = false;
let rotation = 0;  // Radians the view is turned, by two fingers.
let panX = 0;
let panY = 0;
let composeQueued = false;

function writeView() {
  const heap = engine.HEAPF32;
  const [a, b, c, d] = viewLinear();
  heap[viewOffset] = a;
  heap[viewOffset + 1] = b;
  heap[viewOffset + 2] = panX;
  heap[viewOffset + 3] = c;
  heap[viewOffset + 4] = d;
  heap[viewOffset + 5] = panY;
  heap[viewOffset + 6] = 0;
  heap[viewOffset + 7] = 0;
  heap[viewOffset + 8] = 1;
  if (guideHandleList.length) positionGuideHandles();
  for (const [, place] of shapeHandleList) place();
}

// The view's scale, turn, and flip, as a 2x2 matrix [a b; c d] from canvas to buffer pixels.
function viewLinear() {
  const cos = Math.cos(rotation) * zoom;
  const sin = Math.sin(rotation) * zoom;
  const fx = flipped ? -1 : 1;
  return [cos * fx, -sin, sin * fx, cos];
}

// Buffer pixels to canvas pixels.
function toCanvasX(x, y) {
  const dx = x - panX;
  const dy = y - panY;
  const along = (Math.cos(rotation) * dx + Math.sin(rotation) * dy) / zoom;
  return flipped ? -along : along;
}

function toCanvasY(x, y) {
  const dx = x - panX;
  const dy = y - panY;
  return (-Math.sin(rotation) * dx + Math.cos(rotation) * dy) / zoom;
}

function fitView() {
  zoom = Math.min(canvas.width / canvasWidth, canvas.height / canvasHeight) * 0.95;
  flipped = false;
  rotation = 0;
  panX = (canvas.width - canvasWidth * zoom) / 2;
  panY = (canvas.height - canvasHeight * zoom) / 2;
  writeView();
  queueCompose();
}

function zoomAt(x, y, factor) {
  const next = Math.min(MAX_ZOOM, Math.max(MIN_ZOOM, zoom * factor));
  panX = x - (x - panX) * (next / zoom);
  panY = y - (y - panY) * (next / zoom);
  zoom = next;
  writeView();
  queueCompose();
}

function flipCanvas() {
  flipped = !flipped;
  rotation = -rotation;
  panX = canvas.width - panX;
  writeView();
  queueCompose();
}

function resize() {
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
    const before = Math.min(canvas.width / canvasWidth, canvas.height / canvasHeight);
    const after = Math.min(width / canvasWidth, height / canvasHeight);
    const scale = after / before;
    panX = width / 2 + (panX - canvas.width / 2) * scale;
    panY = height / 2 + (panY - canvas.height / 2) * scale;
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

function queueCompose() {
  if (composeQueued) return;
  composeQueued = true;
  requestAnimationFrame(composeNow);
}

function composeNow() {
  if (!composeQueued && arguments.length > 0) return;
  composeQueued = false;
  if (!opened) return;
  const start = performance.now();
  engine._cap_compose();
  if (noteMarks.length || printGuidesShown() || shapePreview || figureShown() || modelShown || warpValues) drawOverlay();
  if (transformCorners) moveTransformHandles();
  composeIndex = record(composeTimes, composeIndex, performance.now() - start);
}

// --- Stats, with ?stats or the ` key -----------------------------------------------------------

const STAT_WINDOW = 120;
const drawTimes = new Float64Array(STAT_WINDOW);
const inputLatencies = new Float64Array(STAT_WINDOW);
const frameLatencies = new Float64Array(STAT_WINDOW);
const frameIntervals = new Float64Array(STAT_WINDOW);
const composeTimes = new Float64Array(STAT_WINDOW);
let drawIndex = 0, inputIndex = 0, frameLatencyIndex = 0, frameIndex = 0, composeIndex = 0;
let pendingEventTime = -1;
let lastFrame = 0;
let sampleCount = 0;
let sampleWindowStart = 0;
let sampleRate = 0;
let lastPointerType = "-";
let lastPressure = 0;
let lastTilt = 0;
let lastCoalesced = 0;
let lastPredicted = 0;
let statsOn = new URLSearchParams(location.search).has("stats");
let statsUpdated = 0;

function record(buffer, index, value) {
  buffer[index % STAT_WINDOW] = value;
  return index + 1;
}

function statsFrame() {
  if (!statsOn) return;
  const now = performance.now();
  if (lastFrame) frameIndex = record(frameIntervals, frameIndex, now - lastFrame);
  lastFrame = now;
  if (pendingEventTime >= 0) {
    frameLatencyIndex = record(frameLatencies, frameLatencyIndex, now - pendingEventTime);
    pendingEventTime = -1;
  }
  if (now - statsUpdated > 250) {
    statsUpdated = now;
    showStats();
  }
  requestAnimationFrame(statsFrame);
}

function setStats(on) {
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
  const interval = average(frameIntervals, frameIndex);
  statsBox.textContent =
    `pointer      ${lastPointerType}\n` +
    `pressure     ${lastPressure.toFixed(3)}   tilt ${(lastTilt * 180 / Math.PI).toFixed(0)}°\n` +
    `samples/s    ${sampleRate.toFixed(0)}   (${lastCoalesced} coalesced, ${lastPredicted} predicted)\n` +
    `frame        ${ms(interval)} ms  (${Number.isNaN(interval) ? "-" : (1000 / interval).toFixed(0)} fps)\n` +
    `stroke draw  ${ms(average(drawTimes, drawIndex))} ms avg  ${ms(maximum(drawTimes, drawIndex))} max\n` +
    `full redraw  ${ms(average(composeTimes, composeIndex))} ms avg\n` +
    `event→drawn  ${ms(average(inputLatencies, inputIndex))} ms avg\n` +
    `event→frame  ${ms(average(frameLatencies, frameLatencyIndex))} ms avg\n` +
    `desync       ${attributes && attributes.desynchronized ? "on" : "off"}   zoom ${(zoom * 100).toFixed(0)}%`;
}

// --- Strokes -----------------------------------------------------------------------------------

let strokePointer = -1;  // The pen or mouse drawing right now.
let strokeKind = brush;
let stabilizerFollow = 1;
let stabilizedX = 0;
let stabilizedY = 0;
let stabilizerStarted = false;
let toolGesture = null;  // A gradient or lasso fill being drawn.
let strokeHadSamples = false;

function hexToRgb(hex) {
  const value = parseInt(hex.slice(1), 16);
  return [((value >> 16) & 255) / 255, ((value >> 8) & 255) / 255, (value & 255) / 255];
}

// BrushKind.strokeColor: moves the hue, saturation, and value a little for each stroke.
// How far the brush's strokes thin at their ends, as Android keeps it.
const brushTaper = (kind) => loadPreference(`taper-${kind.id}`, kind.taper || 0);

// The brush's color variety, as Android keeps it: how far strokes and dabs stray into close tones.
const colorVariety = (kind) => loadPreference(`variety-${kind.id}`, 0);

// The color one stroke paints with, as BrushKind.strokeColor(). random gives numbers from 0 to 1.
// Color variety: how far each stroke and dab of this brush strays into close tones of your color,
// with a strip of the tones it can reach.
function varietyRow(kind) {
  const percent = () => Math.round(colorVariety(kind) * 100);
  const value = h("span", {}, `${percent()}%`);
  const strip = h("div", { className: "variety-strip" });
  const showTones = () => {
    // A fixed seed, so the strip doesn't flicker as you slide.
    let seed = 5;
    const random = () => {
      seed = (seed * 16807) % 2147483647;
      return seed / 2147483647;
    };
    strip.replaceChildren(...Array.from({ length: 9 }, () => h("span", { style: { background: strokeColor(kind, color, random) } })));
  };
  showTones();
  return h("div", { className: "column" },
    h("div", { className: "row small" }, h("span", { className: "grow" }, "Color variety"), value),
    h("input", {
      className: "range", type: "range", min: "0", max: "100", value: String(percent()), ariaLabel: "Color variety",
      onInput: (event) => {
        savePreference(`variety-${kind.id}`, Number(event.target.value) / 100);
        value.textContent = `${event.target.value}%`;
        showTones();
      },
    }),
    strip);
}

function strokeColor(kind, base = color, random = Math.random) {
  const jitter = Math.max(kind.strokeJitter, kind.eraser ? 0 : colorVariety(kind));
  if (jitter <= 0 || kind.eraser) return base;
  const hsv = colorToHsv(base);
  const spread = () => random() * 2 - 1;
  hsv[0] = (hsv[0] + spread() * 24 * jitter + 360) % 360;
  hsv[1] = Math.min(1, Math.max(0, hsv[1] + spread() * 0.14 * jitter));
  hsv[2] = Math.min(1, Math.max(0, hsv[2] + spread() * 0.14 * jitter));
  return hsvToColor(hsv);
}

function beginStroke(kind, x = 0, y = 0) {
  const settings = settingsFor(kind);
  const rgb = hexToRgb(strokeColor(kind));
  const tip = shapeTipFor(kind) || kind.tip;
  const surface = surfaceFor(kind);
  if (tip) engine.HEAPU8.set(tip, tipPointer);
  speedLevel = 0;
  speedLast = null;
  // Clone strokes copy from the ring; the first stroke after placing it fixes how far away it is.
  if (kind.mode === "clone" && cloneSource && !cloneOffset) cloneOffset = [cloneSource[0] - x, cloneSource[1] - y];
  const offset = cloneOffset || [0, 0];
  engine._cap_set_clone(kind.mode === "clone" ? 1 : 0, offset[0], offset[1]);
  engine._cap_begin_stroke(
    settings.diameter, rgb[0], rgb[1], rgb[2],
    stampFlow(kind, settings.opacity), kind.minScale, kind.spacing, kind.pressureFlow,
    kind.hardness, kind.grain, kind.eraser ? 1 : 0, kind.mode === "smudge" ? 1 : 0,
    pressureGamma(kind), kind.scatter, kind.sizeJitter, kind.angleJitter,
    // Each dab's lightness and hue change, raised by the brush's color variety.
    kind.eraser ? kind.shadeJitter : Math.max(kind.shadeJitter, colorVariety(kind) * 0.1),
    kind.eraser ? kind.hueJitter : Math.max(kind.hueJitter, colorVariety(kind) * 0.25), tip ? 1 : 0, alphaLocked() ? 1 : 0, followsStroke(kind) ? 1 : 0,
    kind.mode === "paint" ? brushTaper(kind) : 0,
    kind.mode === "paint" && !kind.eraser ? surface.wet : 0, surface.paper, surface.depth,
  );
  strokeKind = kind;
  strokePath = kind.eraser ? null : [];
  pressureTotal = 0;
  pressureSamples = 0;
  stabilizerFollow = kind.eraser ? 1 : 1 - MAX_SMOOTHING * settings.stabilizer;
  stabilizerStarted = false;
  strokeHadSamples = false;
  assistOrigin = null;
  assistLine = NaN;
}

// --- Brush shapes, as shapeTip() in Model.kt ----------------------------------------------------

const BRUSH_SHAPES = ["Own", "Round", "Square", "Flat", "Oval", "Triangle", "Star", "Leaf", "Bristles"];
const BRISTLES = [[-0.88, 0.06, 0.13], [-0.6, -0.08, 0.16], [-0.3, 0.07, 0.14], [0, -0.05, 0.17], [0.3, 0.08, 0.13], [0.58, -0.06, 0.16], [0.86, 0.04, 0.12]];

// How far a point is outside a shape, negative inside, where 1 is the brush's radius.
function shapeDistance(shape, x, y) {
  const ax = Math.abs(x);
  const ay = Math.abs(y);
  switch (shape) {
    case "Square": return Math.max(ax, ay) - 0.82;
    case "Flat": return Math.max(ax - 1, ay - 0.2);
    case "Oval": return (Math.hypot(x, y * 2) - 1) * 0.5;
    case "Triangle": return Math.max(ax * Math.sqrt(3) / 2 + y / 2, -y) - 0.5;
    case "Star": {
      const turn = Math.atan2(y, x) + Math.PI / 2;
      const spoke = 2 * Math.PI / 5;
      const within = Math.abs((((turn % spoke) + spoke) % spoke) - spoke / 2) / (spoke / 2);
      return (Math.hypot(x, y) - (0.42 + 0.58 * within * within)) * 0.6;
    }
    case "Leaf": return Math.max(Math.hypot(x, y - 0.75), Math.hypot(x, y + 0.75)) - 1.25;
    case "Bristles": return Math.min(...BRISTLES.map(([bx, by, r]) => Math.hypot(x - bx, y - by) - r));
    default: return Math.hypot(x, y) - 1;
  }
}

// A tip in one of BRUSH_SHAPES; softness from 0 to 1 blurs its edge, so soft brushes stay soft.
function shapeTip(shape, softness) {
  const edge = 0.04 + Math.min(1, Math.max(0, softness)) * 0.45;
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let i = 0; i < tip.length; i++) {
    const x = ((i % TIP_SIZE) + 0.5 - TIP_SIZE / 2) / (0.42 * TIP_SIZE);
    const y = (Math.floor(i / TIP_SIZE) + 0.5 - TIP_SIZE / 2) / (0.42 * TIP_SIZE);
    const coverage = Math.min(1, Math.max(0, (edge - shapeDistance(shape, x, y)) / (2 * edge)));
    tip[i] = Math.floor(coverage * coverage * (3 - 2 * coverage) * 255);
  }
  return tip;
}

const shapeTips = new Map();
// The shape you picked for a brush, or null to paint with its own tip.
function shapeTipFor(kind) {
  const shape = loadPreference(`shape-${kind.id}`, "Own");
  if (shape === "Own") return null;
  const key = `${shape}:${kind.hardness}`;
  if (!shapeTips.has(key)) shapeTips.set(key, shapeTip(shape, 1 - kind.hardness));
  return shapeTips.get(key);
}

// How a brush meets what's under it: how wet it is, its paper, and how much grain shows, as you set
// it or as the brush comes.
const surfaceFor = (kind) => loadPreference(`surface-${kind.id}`, null)
  || { wet: kind.wet ?? 0, paper: kind.paper ?? 0, depth: kind.paperDepth ?? 0.8 };

const followsStroke = (kind) => loadPreference(`follow-${kind.id}`, !!kind.followStroke);

// The shapes a brush can paint with, each as a small picture of its tip.
function shapeRow(kind) {
  const current = loadPreference(`shape-${kind.id}`, "Own");
  return h("div", { className: "shape-grid" }, BRUSH_SHAPES.map((shape) => {
    const tip = shape === "Own" ? kind.tip || shapeTip("Round", 1 - kind.hardness) : shapeTip(shape, 1 - kind.hardness);
    const picture = h("canvas", { width: TIP_SIZE, height: TIP_SIZE });
    const image = new ImageData(TIP_SIZE, TIP_SIZE);
    for (let i = 0; i < tip.length; i++) image.data.set([241, 239, 232, tip[i]], i * 4);
    picture.getContext("2d").putImageData(image, 0, 0);
    return h("button", {
      className: shape === current ? "shape-tile on" : "shape-tile", ariaLabel: shape,
      onClick: () => {
        savePreference(`shape-${kind.id}`, shape);
        rerender();
      },
    }, picture, h("span", {}, shape));
  }));
}

// --- Drawing Assist, as assist() in CanvasView ------------------------------------------------

const ASSIST_DECIDE = 14;  // Screen pixels a stroke moves before the line it follows is picked.
let assistOrigin = null;
let assistLine = NaN;

// The guide directions a stroke may follow from a canvas point, in radians.
function assistDirections(x, y) {
  const directions = [];
  const points = doc?.manifest.perspective || [];
  for (let i = 0; i + 1 < points.length; i += 2) directions.push(Math.atan2(points[i + 1] - y, points[i] - x));
  if (points.length === 2) directions.push(0, Math.PI / 2);
  if (points.length === 4) directions.push(Math.PI / 2);
  if (GUIDES[guide] === "Grid") directions.push(0, Math.PI / 2);
  if (GUIDES[guide] === "Isometric") directions.push(Math.PI / 6, 5 * Math.PI / 6, Math.PI / 2);
  return directions;
}

// Keeps a stroke on a guide line: it waits at its start until it's clear which way it heads, then
// follows the nearest guide direction through its start. Returns the point to draw.
function assist(x, y) {
  if (!loadPreference("drawingAssist", false) || strokeKind?.mode !== "paint") return [x, y];
  if (!assistOrigin) {
    assistOrigin = [x, y];
    return [x, y];
  }
  const [ox, oy] = assistOrigin;
  const dx = x - ox;
  const dy = y - oy;
  if (Number.isNaN(assistLine)) {
    if (Math.hypot(dx, dy) * zoom < ASSIST_DECIDE * dpr) return [ox, oy];
    const directions = assistDirections(ox, oy);
    if (!directions.length) {
      assistLine = Infinity;
    } else {
      const heading = Math.atan2(dy, dx);
      const apart = (angle) => {
        const turn = (((heading - angle) % Math.PI) + Math.PI) % Math.PI;
        return Math.min(turn, Math.PI - turn);
      };
      assistLine = directions.reduce((best, angle) => (apart(angle) < apart(best) ? angle : best));
    }
  }
  if (!Number.isFinite(assistLine)) return [x, y];
  const along = dx * Math.cos(assistLine) + dy * Math.sin(assistLine);
  return [ox + along * Math.cos(assistLine), oy + along * Math.sin(assistLine)];
}

// Writes one pointer sample, in canvas pixels, into the engine's buffer at slot.
function writeSample(offset, slot, event, stabilize) {
  const heap = engine.HEAPF32;
  let x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  let y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  if (stabilize) {
    if (!stabilizerStarted) {
      stabilizedX = x;
      stabilizedY = y;
      stabilizerStarted = true;
    } else {
      stabilizedX += (x - stabilizedX) * stabilizerFollow;
      stabilizedY += (y - stabilizedY) * stabilizerFollow;
    }
    x = stabilizedX;
    y = stabilizedY;
    [x, y] = assist(x, y);
  }
  let tilt = 0;
  let azimuth = 0;
  if (event.pointerType === "pen") {
    if (event.altitudeAngle !== undefined) {
      tilt = Math.PI / 2 - event.altitudeAngle;
      azimuth = event.azimuthAngle - rotation;
    } else if (event.tiltX || event.tiltY) {
      const tx = Math.tan(event.tiltX * Math.PI / 180);
      const ty = Math.tan(event.tiltY * Math.PI / 180);
      tilt = Math.atan(Math.hypot(tx, ty));
      azimuth = Math.atan2(ty, tx) - rotation;
    }
  }
  // A mouse draws like a relaxed pen. Browsers report 0.5 for it, but not all of them do.
  let pressure = event.pointerType === "mouse" ? 0.5 : event.pressure;
  if (pressure === 0) pressure = 0.01;
  if (stabilize) {
    const time = event.timeStamp;
    if (speedLast && time > speedLast.time) {
      const perMs = Math.hypot(event.clientX - speedLast.x, event.clientY - speedLast.y) / (time - speedLast.time);
      speedLevel += (Math.min(perMs / SPEED_FULL, 1) - speedLevel) * SPEED_SMOOTHING;
    }
    if (!speedLast || time > speedLast.time) speedLast = { x: event.clientX, y: event.clientY, time };
  }
  const feel = strokeKind || brush;
  pressure = Math.max(0.01, feltPressure(pressure, pressureTable(feel), loadPreference(`speed-${feel.id}`, 0), speedLevel));
  tilt *= loadPreference(`tilt-${feel.id}`, 1);
  if (stabilize && strokePath) {
    strokePath.push(x, y);
    pressureTotal += pressure;
    pressureSamples++;
  }
  if (stabilize && strokeKind?.mode === "clone" && cloneOffset && cloneSource) {
    cloneSource[0] = x + cloneOffset[0];
    cloneSource[1] = y + cloneOffset[1];
    drawOverlay();
  }
  const i = offset + slot * SAMPLE_FLOATS;
  heap[i] = x;
  heap[i + 1] = y;
  heap[i + 2] = pressure;
  heap[i + 3] = tilt;
  heap[i + 4] = azimuth;
  lastPressure = pressure;
  lastTilt = tilt;
}

function drawSamples(event, end) {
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

  strokeHadSamples = true;
  sampleCount += count;
  lastCoalesced = count;
  lastPredicted = predictedCount;
  if (statsOn) {
    drawIndex = record(drawTimes, drawIndex, done - start);
    inputIndex = record(inputLatencies, inputIndex, done - event.timeStamp);
    pendingEventTime = event.timeStamp;
    if (done - sampleWindowStart > 1000) {
      sampleRate = sampleCount * 1000 / (done - sampleWindowStart);
      sampleCount = 0;
      sampleWindowStart = done;
    }
  }
}

function endStroke() {
  // The lift itself carries no pressure on most pens, so it only closes the stroke.
  engine._cap_draw(0, 0, 1);
  strokePointer = -1;
  if (strokePath && strokePath.length >= 4) checkPerspective(strokePath);
  if (doc?.warmup && strokePath && strokePath.length >= 4) {
    warmupStrokes.push(strokePath);
    undoneWarmupStrokes.length = 0;
  }
  strokePath = null;
  recordStroke();
  markUnsaved();
  queueCompose();  // Clears any predicted ink left past the real end.
}

// --- Gradient and lasso fill -------------------------------------------------------------------

// How the lasso and lasso fill draw their outline, as LassoShape in CanvasView.kt.
const LASSO_SHAPES = [["freehand", "Freehand"], ["rectangle", "Rectangle"], ["ellipse", "Ellipse"], ["polygon", "Polygon"]];
let lassoShape = localStorage.getItem("lassoShape") || "freehand";
let polygon = [];  // A polygon's corners so far, in canvas pixels, kept between taps.
let shapePreview = null;  // A shaped outline being drawn, in canvas pixels.
const ELLIPSE_POINTS = 72;
const CLOSE_POLYGON = 24;

const isLassoKind = (kind) => kind.mode === "lasso" || kind.mode === "select";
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

function beginToolGesture(kind, event) {
  const x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  const y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  toolGesture = { kind, startX: x, startY: y, count: 0 };
  if (shaped(kind)) {
    shapePreview = lassoShape === "polygon" ? [...polygon, x, y] : boxShape(x, y, x, y);
    drawOverlay();
  } else if (isLassoKind(kind)) {
    addLassoPoint(event);
  }
}

function moveToolGesture(event) {
  if (shaped(toolGesture.kind)) {
    const x = toCanvasX(event.clientX * dpr, event.clientY * dpr);
    const y = toCanvasY(event.clientX * dpr, event.clientY * dpr);
    toolGesture.endX = x;
    toolGesture.endY = y;
    shapePreview = lassoShape === "polygon" ? [...polygon, x, y] : boxShape(toolGesture.startX, toolGesture.startY, x, y);
    drawOverlay();
    return;
  }
  if (toolGesture.kind.mode === "gradient") {
    const rgb = hexToRgb(color);
    engine._cap_set_gradient(1, toolGesture.startX, toolGesture.startY,
      toCanvasX(event.clientX * dpr, event.clientY * dpr), toCanvasY(event.clientX * dpr, event.clientY * dpr), rgb[0], rgb[1], rgb[2]);
    queueCompose();
    return;
  }
  const events = event.getCoalescedEvents ? event.getCoalescedEvents() : [event];
  for (const sample of events.length ? events : [event]) addLassoPoint(sample);
  drawOverlay();
}

function addLassoPoint(event) {
  if (toolGesture.count >= MAX_POINTS) return;
  const heap = engine.HEAPF32;
  const i = pointsOffset + toolGesture.count * 2;
  heap[i] = toCanvasX(event.clientX * dpr, event.clientY * dpr);
  heap[i + 1] = toCanvasY(event.clientX * dpr, event.clientY * dpr);
  toolGesture.count++;
}

// Shows the lasso as you draw it, as LassoOverlay does: a white line under accent dashes.
function drawLasso() {
  const c = overlayContext;
  const heap = engine.HEAPF32;
  // A shaped outline is drawn from its own points; a freehand one from the samples so far.
  const points = shapePreview || (toolGesture ? heap.subarray(pointsOffset, pointsOffset + toolGesture.count * 2) : []);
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

function endToolGesture(cancelled) {
  const gesture = toolGesture;
  toolGesture = null;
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
      const rgb = hexToRgb(color);
      if (engine._cap_fill_polygon(gesture.count, rgb[0], rgb[1], rgb[2], settingsFor(gesture.kind).opacity)) {
        recordStroke();
        markUnsaved();
      }
    }
  }
  queueCompose();
}

// --- Pointer input -----------------------------------------------------------------------------

const touches = new Map();  // pointerId -> {x, y} in buffer pixels, for pan and zoom.
let gesture = null;
let tapStart = 0;
let tapTravel = 0;
let tapFingers = 0;
let tapSpent = false;  // The current fingers already tapped or moved; the next to land start a new tap.
let holdTimer = 0;
let panPointer = -1;  // Middle button or space + drag.
let panLastX = 0;
let panLastY = 0;
let spaceHeld = false;
let pickPointer = -1;

function capture(event) {
  try {
    canvas.setPointerCapture(event.pointerId);
  } catch {
    // Synthetic events from tests have no real pointer to capture.
  }
}

canvas.addEventListener("pointerdown", (event) => {
  if (!ready) return;
  lastPointerType = event.pointerType;
  if (!guideTouch && brush.mode === "clone") guideTouch = cloneTouch;
  // A guide being edited takes the touches that land on it, and keeps its panel open.
  if (guidePointer === -1 && event.isPrimary && guideTouch?.(event, "down")) {
    guidePointer = event.pointerId;
    capture(event);
    return;
  }
  if (guidePointer !== -1) return;
  closePanel();
  if (transforming) {
    transformPointer(event, "down");
    return;
  }
  if (liquifying && event.pointerType !== "touch" && event.button === 0 && !spaceHeld) {
    liquifyPointerEvent(event, "down");
    return;
  }
  if (event.pointerType === "touch") {
    if (strokePointer !== -1 || toolGesture) return;  // Palm on the screen while the pen draws.
    capture(event);
    // A finger still resting from the last tap doesn't count toward the next one.
    if (touches.size === 0 || tapSpent) {
      tapStart = event.timeStamp;
      tapTravel = 0;
      tapFingers = 0;
      tapSpent = false;
    }
    touches.set(event.pointerId, { x: event.clientX * dpr, y: event.clientY * dpr });
    tapFingers += 1;
    if (touches.size === 2) {
      viewGestureStart = event.timeStamp;
      const [a, b] = [...touches.values()];
      viewGestureSpan = Math.hypot(b.x - a.x, b.y - a.y);
    }
    clearTimeout(holdTimer);
    if (tapFingers === 2 || tapFingers === 3) holdTimer = setTimeout(holdRepeat, HOLD_REPEAT_MS);
    if (touches.size === 3) threeStart = { ...fingersMiddle(), swiped: false };
    gesture = null;
    clearTimeout(pickTimer);
    if (touches.size === 1) {
      const { clientX, clientY } = event;
      // Holding one finger still picks the color under it, as on Android.
      pickTimer = setTimeout(() => {
        if (touches.size === 1 && tapTravel < TAP_TRAVEL) {
          pickPointer = event.pointerId;
          touches.clear();
          pickAt(clientX, clientY);
        }
      }, LONG_PRESS_MS);
    }
    return;
  }
  if (event.button === 1 || (event.button === 0 && spaceHeld)) {
    panPointer = event.pointerId;
    panLastX = event.clientX * dpr;
    panLastY = event.clientY * dpr;
    capture(event);
    canvas.style.cursor = "grabbing";
    event.preventDefault();
    return;
  }
  // The pen's barrel button does what Actions sets: pick a color, erase, or undo.
  const barrel = event.pointerType === "pen" && (event.buttons & 2) !== 0;
  if (barrel && penButtonAction === 2) {
    undo();
    return;
  }
  if (barrel && penButtonAction === 3) {
    showQuickMenu(event.clientX, event.clientY);
    return;
  }
  if ((barrel && penButtonAction === 0) || (event.altKey && event.button === 0)) {
    capture(event);
    pickPointer = event.pointerId;
    pickAt(event.clientX, event.clientY);
    return;
  }
  if ((event.button !== 0 && !barrel) || strokePointer !== -1 || toolGesture) return;
  if (selectionTool === "wand") {
    finishWand(Math.floor(toCanvasX(event.clientX * dpr, event.clientY * dpr)), Math.floor(toCanvasY(event.clientX * dpr, event.clientY * dpr)));
    return;
  }
  if (selectionTool === "lasso") {
    capture(event);
    strokePointer = event.pointerId;
    beginToolGesture({ mode: "select" }, event);
    return;
  }
  const eraserEnd = event.pointerType === "pen" && ((event.buttons & 32) !== 0 || (barrel && penButtonAction === 1));
  const kind = eraserEnd ? lastEraser : brush;
  capture(event);
  if (kind.mode === "fill") {
    const rgb = hexToRgb(color);
    if (engine._cap_fill_at(Math.floor(toCanvasX(event.clientX * dpr, event.clientY * dpr)), Math.floor(toCanvasY(event.clientX * dpr, event.clientY * dpr)),
      rgb[0], rgb[1], rgb[2])) {
      recordStroke();
      markUnsaved();
    }
    queueCompose();
    return;
  }
  if (kind.mode === "gradient" || kind.mode === "lasso") {
    strokePointer = event.pointerId;
    beginToolGesture(kind, event);
    return;
  }
  strokePointer = event.pointerId;
  clearTimeout(napTimer);
  if (companion.mood === "nap") setCompanionMood(restingMood());
  fadeChrome(0.15);
  hideShapeHandles();
  snapAnchor = null;
  beginStroke(kind, toCanvasX(event.clientX * dpr, event.clientY * dpr), toCanvasY(event.clientX * dpr, event.clientY * dpr));
  drawSamples(event, false);
});

canvas.addEventListener("pointermove", (event) => {
  if (event.pointerId === guidePointer) {
    guideTouch?.(event, "move");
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
  if (event.pointerId === pickPointer) {
    pickAt(event.clientX, event.clientY);
    return;
  }
  if (event.pointerId === strokePointer) {
    if (toolGesture) {
      moveToolGesture(event);
    } else {
      drawSamples(event, false);
      waitForSnap(event);
    }
    return;
  }
  if (event.pointerId === panPointer) {
    const x = event.clientX * dpr;
    const y = event.clientY * dpr;
    panX += x - panLastX;
    panY += y - panLastY;
    panLastX = x;
    panLastY = y;
    writeView();
    queueCompose();
    return;
  }
  const touch = touches.get(event.pointerId);
  if (!touch) return;
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  tapTravel += Math.hypot(x - touch.x, y - touch.y) / dpr;
  touch.x = x;
  touch.y = y;
  // Three fingers don't move the canvas: swiped down, they open cut, copy, and paste.
  if (touches.size === 3 && threeStart) {
    const middle = fingersMiddle();
    const down = (middle.y - threeStart.y) / dpr;
    if (!threeStart.swiped && down > THREE_SWIPE && down > Math.abs(middle.x - threeStart.x) / dpr) {
      threeStart.swiped = true;
      tapSpent = true;
      clearTimeout(holdTimer);
      showCopyMenu(middle.x, middle.y);
    }
    return;
  }
  moveGesture();
});

function finishPointer(event, cancelled) {
  if (event.pointerId === guidePointer) {
    guidePointer = -1;
    guideTouch?.(event, "up");
    return;
  }
  if (transforming) {
    transformPointer(event, "up");
    return;
  }
  if (event.pointerId === liquifyPointer) {
    liquifyPointerEvent(event, "up");
    return;
  }
  if (event.pointerId === pickPointer) {
    pickPointer = -1;
    endPick();
    return;
  }
  if (event.pointerId === strokePointer) {
    strokePointer = -1;
    clearTimeout(snapTimer);
    if (toolGesture) {
      endToolGesture(cancelled);
    } else if (cancelled) {
      engine._cap_cancel_stroke();
      queueCompose();
    } else {
      endStroke();
    }
    fadeChrome(1);
    const [restX, restY] = placeCompanion();
    companion.glance(toUi(event.clientX) - restX - 28, toUi(event.clientY) - restY - 28);
    scheduleNap();
    return;
  }
  if (event.pointerId === panPointer) {
    panPointer = -1;
    canvas.style.cursor = spaceHeld ? "grab" : "";
    return;
  }
  const lastGesture = gesture;
  if (!touches.delete(event.pointerId)) return;
  if (touches.size === 1 && !cancelled && lastGesture) endViewGesture(event, lastGesture);
  gesture = null;
  clearTimeout(holdTimer);
  // Taps with two, three, and four fingers undo, redo, and hide the interface, as on Android.
  // The first finger to lift ends the tap, so quick taps in a row each count.
  if (tapSpent || tapFingers < 2) return;
  tapSpent = true;
  const isTap = !cancelled && tapTravel < TAP_TRAVEL && event.timeStamp - tapStart < TAP_TIMEOUT_MS;
  if (isTap && tapFingers === 2) undo();
  if (isTap && tapFingers === 3) redo();
  if (isTap && tapFingers === 4) toggleInterface();
}

const THREE_SWIPE = 60;  // How far three fingers travel down, in CSS pixels, to open cut, copy, and paste.
let threeStart = null;

function fingersMiddle() {
  let x = 0, y = 0;
  for (const touch of touches.values()) {
    x += touch.x;
    y += touch.y;
  }
  return { x: x / touches.size, y: y / touches.size };
}

// --- Cut, copy, and paste, as showCopyMenu() in MainActivity ------------------------------------

let copyMenu = null;
let clipboardFull = false;

function hideCopyMenu() {
  copyMenu?.remove();
  copyMenu = null;
}

function showCopyMenu(x, y) {
  hideCopyMenu();
  const layer = layerById(doc?.manifest.activeLayer);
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
  if (!merged && onAdjustment()) return false;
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
  if (layerSlots() >= maxLayers) return sayFull();
  setEditingMask(false);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_paste_clipboard(id);
  editLayers(() => {
    const index = layers().findIndex((it) => it.id === doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, newLayer(id, `Pasted ${id}`));
    doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

// Holding two or three fingers still keeps undoing or redoing until they lift or move.
function holdRepeat() {
  if (tapTravel >= TAP_TRAVEL || touches.size < 2) return;
  tapSpent = true;
  if (tapFingers === 2) undo();
  else if (tapFingers === 3) redo();
  else return;
  holdTimer = setTimeout(holdRepeat, REPEAT_MS);
}
canvas.addEventListener("pointerup", (event) => finishPointer(event, false));
canvas.addEventListener("pointercancel", (event) => finishPointer(event, true));
canvas.addEventListener("lostpointercapture", (event) => {
  if (event.pointerId === strokePointer) finishPointer(event, false);
});

let viewGestureStart = 0;
let viewGestureSpan = 0;

// A quick pinch inward fits the whole canvas again. A slower gesture that leaves the canvas nearly
// straight settles it exactly straight, as endViewGesture() in CanvasView.kt.
function endViewGesture(event, last) {
  if (tapTravel < TAP_TRAVEL || last.count !== 2) return;
  if (event.timeStamp - viewGestureStart < 350 && last.span < viewGestureSpan * 0.6) {
    fitView();
    return;
  }
  const quarter = Math.PI / 2;
  const straight = Math.round(rotation / quarter) * quarter;
  const off = straight - rotation;
  if (off === 0 || Math.abs(off) >= 6 * Math.PI / 180) return;
  const cos = Math.cos(off);
  const sin = Math.sin(off);
  const dx = panX - last.x;
  const dy = panY - last.y;
  panX = last.x + cos * dx - sin * dy;
  panY = last.y + sin * dx + cos * dy;
  rotation = straight;
  writeView();
  queueCompose();
}

// One finger pans; two pan and pinch around their midpoint.
function moveGesture() {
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
  if (gesture && gesture.count === n) {
    panX += x - gesture.x;
    panY += y - gesture.y;
    if (n === 2 && gesture.span > 0) {
      zoomAt(x, y, span / gesture.span);
      // Two fingers also turn the canvas around their midpoint, as on Android.
      let turn = angle - gesture.angle;
      if (turn > Math.PI) turn -= 2 * Math.PI;
      if (turn < -Math.PI) turn += 2 * Math.PI;
      const cos = Math.cos(turn);
      const sin = Math.sin(turn);
      const dx = panX - x;
      const dy = panY - y;
      panX = x + cos * dx - sin * dy;
      panY = y + sin * dx + cos * dy;
      rotation += turn;
    }
    writeView();
    queueCompose();
  } else {
    gesture = gesture || { x: 0, y: 0, span: 0, count: 0, angle: 0 };
  }
  gesture.x = x;
  gesture.y = y;
  gesture.span = span;
  gesture.angle = angle;
  gesture.count = n;
}

// A wheel zooms around the cursor; a trackpad's two-finger scroll pans and its pinch zooms.
canvas.addEventListener("wheel", (event) => {
  event.preventDefault();
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  const lines = event.deltaMode === 1;
  const pixelScroll = !lines && !event.ctrlKey && event.deltaX !== 0;
  if (pixelScroll || (event.shiftKey && !event.ctrlKey)) {
    panX -= (event.shiftKey ? event.deltaY : event.deltaX) * dpr;
    panY -= (event.shiftKey ? 0 : event.deltaY) * dpr;
    writeView();
    queueCompose();
    return;
  }
  const delta = lines ? event.deltaY * 16 : event.deltaY;
  zoomAt(x, y, Math.exp(-delta * (event.ctrlKey ? 0.01 : 0.002)));
}, { passive: false });

document.addEventListener("contextmenu", (event) => event.preventDefault());

// --- History -----------------------------------------------------------------------------------

// Steps back through strokes and layer changes in the order they happened, as undoEdit() does.
function undo() {
  if (strokePointer !== -1 || !ready || liquifying) return;
  const edit = history.undo();
  if (!edit) return;
  if (edit.kind === "stroke") {
    engine._cap_undo();
    const stroke = warmupStrokes.pop();
    if (stroke) undoneWarmupStrokes.push(stroke);
  } else {
    if (edit.pixels) engine._cap_undo();
    restoreLayers(edit.before);
  }
  markUnsaved();
  queueCompose();
}

function redo() {
  if (strokePointer !== -1 || !ready || liquifying) return;
  const edit = history.redo();
  if (!edit) return;
  if (edit.kind === "stroke") {
    engine._cap_redo();
    const stroke = undoneWarmupStrokes.pop();
    if (stroke) warmupStrokes.push(stroke);
  } else {
    if (edit.pixels) engine._cap_redo();
    restoreLayers(edit.after);
  }
  markUnsaved();
  queueCompose();
}

// --- Keyboard, as MainActivity.onKeyDown ------------------------------------------------------

window.addEventListener("keydown", (event) => {
  if (studioView.hidden || !ready) return;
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
    spaceHeld = true;
    if (panPointer === -1) canvas.style.cursor = "grab";
  } else if (key === "b") {
    closePanel();
    selectTool(lastBrush);
  } else if (key === "e") {
    closePanel();
    selectTool(lastEraser);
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
    spaceHeld = false;
    if (panPointer === -1) canvas.style.cursor = "";
  }
});

// --- Chrome: the two toolbars, the sliders, and recent colors ----------------------------------

const brushButton = document.getElementById("brush-button");
const eraserButton = document.getElementById("eraser-button");
const toolsButton = document.getElementById("tools-button");
const colorButton = document.getElementById("color-button");
const moreBar = document.getElementById("more-bar");
const chrome = [document.getElementById("left"), document.getElementById("right"),
  document.getElementById("sliders"), document.getElementById("recent"), document.getElementById("companion"), moreBar];

// --- Bars you arrange, as MainActivity's bar buttons ---------------------------------------------

const BAR_KEYS = ["projects", "more", "references", "view", "tools", "brushes", "eraser", "layers",
  "create", "study", "artwork", "export", "settings", "quick"];
// The bar the companion holds, the one with the color, and the one that opens under More.
const DEFAULT_BARS = [
  ["projects", "more", "references", "view", "tools"],
  ["brushes", "eraser", "layers"],
  ["create", "study", "artwork", "export", "settings", "quick"],
];
const MORE_BAR = 2;
const LIFT_MS = 380;
const barPills = [document.getElementById("left"), document.getElementById("right"), moreBar];

// Reads saved bars, keeping every button once and no bar empty, as readBars() in Model.kt.
function readBars(saved) {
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

let bars = readBars(localStorage.getItem("bars"));

const barButton = (key) => document.querySelector(`[data-key="${key}"]`);

// Puts each button on its bar, the color always last on its own.
function arrangeBars() {
  bars.forEach((keys, index) => {
    for (const key of keys) barPills[index].insertBefore(barButton(key), index === 1 ? colorButton : null);
  });
  placeMoreBar();
  showCompanionState();
}

function placeMoreBar() {
  const host = bars.findIndex((bar) => bar.includes("more"));
  moreBar.classList.toggle("right", host === 1);
  moreBar.style.top = `${12 + barPills[host].offsetHeight + 8}px`;
}

function toggleMoreBar() {
  if (moreBar.hidden) showMoreBar();
  else hideMoreBar();
}

function showMoreBar() {
  closePanel();
  moreBar.hidden = false;
  placeMoreBar();
  markBars();
}

function hideMoreBar() {
  if (!lifted) moreBar.hidden = true;
  markBars();
}

// The bar button to light for a panel: its own, or the one whose panel opened it.
const PANEL_MARKS = { ...PANEL_BUTTONS, filter: "layers", adjust: "layers", adjustment: "layers", figure: "study", model: "study", poses: "study" };

// Lights each bar button that's in use: the tool you paint with, the button whose panel is open,
// More while its bar shows, and Layers in the accent while you paint on a mask, as markBars() on Android.
function markBars() {
  const open = panelKey ? PANEL_MARKS[panelKey] : null;
  for (const button of document.querySelectorAll("[data-key]")) {
    const key = button.dataset.key;
    const inUse = key === open
      || (key === "brushes" && !brush.eraser && !isTool(brush))
      || (key === "eraser" && brush.eraser)
      || (key === "tools" && (hasSelection || isTool(brush)))
      // More stays lit while a panel from its bar is open, since that button is tucked away.
      || (key === "more" && (!moreBar.hidden || (open && bars[MORE_BAR].includes(open))));
    button.classList.toggle("on", inUse);
  }
}

function panelOnLeft(key) {
  const button = PANEL_BUTTONS[key];
  if (!button) return LEFT_PANELS.has(key);
  const bar = bars.findIndex((keys) => keys.includes(button));
  return bar === MORE_BAR ? bars.findIndex((keys) => keys.includes("more")) !== 1 : bar !== 1;
}

// Holding a button lifts it as a drop of ink; it can then be carried to any bar.
let lifted = null;
let liftTimer = 0;
let pressStart = [0, 0];
let swallowClick = false;
const slot = h("div", { className: "bar-slot" });
let slotBar = -1;
let slotIndex = -1;

function liftBarButton(button, x, y) {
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

function carryDrop(x, y) {
  const drop = lifted.drop;
  // Above the finger, or below it near the top edge, swaying as it's carried.
  // The page is drawn at the interface scale, so screen points are turned into its units.
  const above = toUi(y) - 70 - 12;
  drop.style.left = `${toUi(x) - 28}px`;
  drop.style.top = `${above >= 0 ? above : toUi(y) + 20}px`;
  drop.style.rotate = `${Math.max(-14, Math.min(14, (x - pressStart[0]) * 0.6))}deg`;
  pressStart = [x, y];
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

function landDrop(cancelled) {
  const button = lifted;
  lifted = null;
  button.drop.remove();
  button.style.display = "";
  slot.remove();
  if (!cancelled && slotBar >= 0) {
    const moved = moveBarItem(bars, button.dataset.key, slotBar, slotIndex);
    if (!moved) {
      say("Each bar keeps at least one tool.");
    } else {
      bars = moved;
      try {
        localStorage.setItem("bars", bars.map((bar) => bar.join(",")).join("|"));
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

for (const button of document.querySelectorAll("[data-key]")) {
  button.addEventListener("pointerdown", (event) => {
    pressStart = [event.clientX, event.clientY];
    clearTimeout(liftTimer);
    try {
      button.setPointerCapture(event.pointerId);
    } catch {
      // Synthetic events have no pointer to capture.
    }
    liftTimer = setTimeout(() => liftBarButton(button, pressStart[0], pressStart[1]), LIFT_MS);
  });
  button.addEventListener("pointermove", (event) => {
    if (lifted === button) carryDrop(event.clientX, event.clientY);
    else if (Math.hypot(event.clientX - pressStart[0], event.clientY - pressStart[1]) > 10) clearTimeout(liftTimer);
  });
  const release = (cancelled) => () => {
    clearTimeout(liftTimer);
    if (lifted !== button) return;
    swallowClick = true;
    // Only the click that ends this press is swallowed, not the next real tap.
    setTimeout(() => { swallowClick = false; }, 0);
    landDrop(cancelled);
  };
  button.addEventListener("pointerup", release(false));
  button.addEventListener("pointercancel", release(true));
  // A drop that was carried isn't a tap.
  button.addEventListener("click", (event) => {
    if (!swallowClick) return;
    swallowClick = false;
    event.stopImmediatePropagation();
  }, true);
}

brushButton.addEventListener("click", () => {
  hideMoreBar();
  if (brush.eraser || isTool(brush)) {
    closePanel();
    selectTool(lastBrush);
  } else {
    togglePanel("brushes", brushPanel);
  }
});

eraserButton.addEventListener("click", () => {
  hideMoreBar();
  if (brush.eraser) {
    togglePanel("erasers", eraserPanel);
  } else {
    closePanel();
    selectTool(lastEraser);
  }
});

colorButton.addEventListener("click", async () => {
  if (panelKey !== "color") {
    colorBeforePanel = color;
    savedPalettes = await store.palettes();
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
      if (panelKey === "references") closePanel();
      else showReferences();
    }
    else togglePanel(action, () => comingPanel(button.getAttribute("aria-label")));
  });
}

function selectTool(kind) {
  brush = kind;
  if (kind.mode === "clone") showCloneRing();
  else hideCloneRing();
  if (kind.eraser) lastEraser = kind;
  else if (!isTool(kind)) {
    lastBrush = kind;
    rememberBrush(kind);
  }
  sizeSlider.set(sizeProgress());
  opacitySlider.set(Math.round(settingsFor(kind).opacity * 1000));
  markTools();
}

// The tools button shows the tool in use, and stays lit while there's a selection.
function markTools() {
  markBars();
  const icon = { smudge: "smudge", clone: "clone", fill: "fill", gradient: "gradient", lasso: "lasso_fill" }[brush.mode];
  if (selectionTool === "wand") toolsButton.innerHTML = ICONS.wand;
  else if (selectionTool === "lasso") toolsButton.innerHTML = ICONS.select;
  else toolsButton.innerHTML = ICONS[isTool(brush) ? icon : "select"];
}

function setColor(next) {
  color = next.toUpperCase();
  colorButton.firstElementChild.style.background = color;
  companion.setColor(color);
  peek.setColor(color);
  if (!companionVisible) drawHands(handsCanvas, companionLook, color);
  if (brush.eraser) selectTool(lastBrush);
}

function allBrushes() {
  return [...BRUSH_FAMILIES.flatMap(([, kinds]) => kinds), ...customBrushes, ...ERASERS, ...Object.values(TOOLS)];
}

function rememberColor() {
  const index = recentColors.indexOf(color);
  if (index >= 0) recentColors.splice(index, 1);
  recentColors.unshift(color);
  if (recentColors.length > 8) recentColors.pop();
  // Kept between visits, so your colors are still there tomorrow.
  savePreference("recentColors", recentColors);
  showRecentColors();
}

// The last few brushes you drew with, newest first.
function recentBrushes() {
  const all = allBrushes();
  return loadPreference("recentBrushes", []).map((id) => all.find((kind) => kind.id === id)).filter(Boolean);
}

function rememberBrush(kind) {
  savePreference("recentBrushes", [kind.id, ...recentBrushes().map((it) => it.id).filter((id) => id !== kind.id)].slice(0, 4));
}

const recentStrip = document.getElementById("recent");
const recentDots = [...recentStrip.children];
recentDots.forEach((dot, index) => dot.addEventListener("click", () => {
  if (recentColors[index]) setColor(recentColors[index]);
}));

// Dragging a color out of a swatch and letting go over the canvas fills the area there.
function dropColorFrom(source, pickColor) {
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
    if (canvasX < 0 || canvasY < 0 || canvasX >= canvasWidth || canvasY >= canvasHeight) return;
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

dropColorFrom(colorButton, () => color);
recentDots.forEach((dot, index) => dropColorFrom(dot, () => recentColors[index]));

function showRecentColors() {
  recentStrip.style.visibility = recentColors.length === 0 ? "hidden" : "visible";
  recentDots.forEach((dot, index) => {
    const value = recentColors[index];
    dot.classList.toggle("empty", !value);
    if (value) dot.style.background = value;
  });
}

function sizeProgress() {
  const share = (settingsFor(brush).diameter - MIN_BRUSH) / (MAX_BRUSH - MIN_BRUSH);
  return Math.round(Math.sqrt(Math.max(0, share)) * 1000);
}

function resizeBrush(factor) {
  const settings = settingsFor(brush);
  settings.diameter = Math.min(MAX_BRUSH, Math.max(MIN_BRUSH, settings.diameter * factor));
  sizeSlider.set(sizeProgress());
}

// A vertical slider from 0 to 1000, drawn like Android's rotated SeekBar.
function verticalSlider(element, change) {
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

const sizeSlider = verticalSlider(document.getElementById("size-slider"), (value) => {
  const share = value / 1000;
  settingsFor(brush).diameter = MIN_BRUSH + (MAX_BRUSH - MIN_BRUSH) * share * share;
  showSizeRing();
});

// While the size slider moves, a ring in the middle of the screen shows the brush's real size.
let sizeRingTimer = 0;
let sizeRingShown = false;
function showSizeRing() {
  sizeRingShown = true;
  drawOverlay();
  clearTimeout(sizeRingTimer);
  sizeRingTimer = setTimeout(() => {
    sizeRingShown = false;
    drawOverlay();
  }, 700);
}
const opacitySlider = verticalSlider(document.getElementById("opacity-slider"), (value) => {
  settingsFor(brush).opacity = Math.max(value, 10) / 1000;
});

function placeRecentStrip() {
  const sliders = document.getElementById("sliders");
  const top = viewHeight() / 2 + sliders.offsetHeight / 2 + 8;
  recentStrip.style.top = `${top}px`;
}

// Hides everything but the canvas, with a small tab to bring the tools back.
const focusTab = h("button", {
  className: "focus-tab icon", ariaLabel: "Show the tools", title: "Show the tools", innerHTML: ICONS.view, hidden: true,
  onClick: () => toggleInterface(),
});
studioView.append(focusTab);

function toggleInterface() {
  interfaceHidden = !interfaceHidden;
  closePanel();
  for (const element of chrome) element.hidden = interfaceHidden;
  focusTab.hidden = !interfaceHidden;
  showCompanionState();
  showWarmupBar();
  refreshAnimationBar();
}

// Chrome steps back while the pen draws, as fadeChrome() does on Android.
function fadeChrome(opacity) {
  for (const window of references.values()) window.setDrawing(opacity < 1);
  for (const element of chrome) element.style.opacity = String(opacity);
  warmupBar.style.opacity = String(opacity);
  animationBar.style.opacity = String(opacity);
  peekCanvas.style.opacity = String(opacity);
  handsCanvas.style.opacity = String(opacity);
  companion.still = opacity < 1;
  peek.still = opacity < 1;
}

// --- Panels, as MainActivity.togglePanel and showPanel ------------------------------------------

let panelKey = "";
let panelBuilder = null;

function togglePanel(key, build) {
  const reopen = panelKey !== key;
  closePanel();
  if (!reopen) return;
  showPanel(key, build);
  // A panel grows softly out of the corner its button is in.
  if (key !== "companion") {
    panel.style.transformOrigin = panel.classList.contains("left") ? "top left" : "top right";
    panel.animate([{ opacity: 0, transform: "scale(0.96)" }, { opacity: 1, transform: "none" }],
      { duration: matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 150, easing: "ease-out" });
  }
}

function showPanel(key, build) {
  panelKey = key;
  panelBuilder = build;
  panel.className = key === "companion" ? "bubble" : panelOnLeft(key) ? "left" : "right";
  if (key === "layers") panel.classList.add("layers");
  panelBody.replaceChildren(build());
  panel.hidden = false;
  const list = panelBody.querySelector(".layer-list");
  if (list) {
    list.scrollTop = layerListScroll;
    revealActiveLayer(list);
  }
  markBars();
  if (key === "companion") placeBubble();
  if (key === "view") showViewHandles();
}

// Builds the open panel again in place, keeping its scroll.
function rerender() {
  if (!panelBuilder) return;
  const scroll = panel.scrollTop;
  panelBody.replaceChildren(panelBuilder());
  panel.scrollTop = scroll;
  const list = panelBody.querySelector(".layer-list");
  if (list) {
    list.scrollTop = layerListScroll;
    revealActiveLayer(list);
  }
  if (panelKey === "companion") placeBubble();
}

function closePanel() {
  if (!panelKey) return;
  if (panelKey === "layers") finishRename(false);
  // Opening the panel again brings the layer you're on into view.
  revealedLayer = 0;
  hideViewHandles();
  if (panelKey === "color") rememberColor();
  if (panelKey === "companion") showNoteMarks([]);
  if (panelKey === "adjust") {
    engine.HEAPF32.fill(0, pointsOffset, pointsOffset + 6);
    engine._cap_set_adjustment(0);
    queueCompose();
  }
  if (panelKey === "filter") {
    stopPlacingFilter();
    engine._cap_set_filter(0, 0, 0, 0, 0);
    queueCompose();
  }
  if (panelKey === "figure") {
    guideTouch = null;
    draggedPoint = -1;
  }
  if (panelKey === "model") hideModel();
  panel.hidden = true;
  panelKey = "";
  panelBuilder = null;
  drawOverlay();
  markBars();
}

const gap = (element) => {
  element.classList.add("gap");
  return element;
};

// demo names the demo that every option of the control shows.
function segmented(options, selected, pick, demo) {
  return h("div", { className: "segmented", role: "tablist", ...(demo && { "data-demo": demo }) },
    options.map((option, index) => h("button", {
      className: index === selected ? "on" : "",
      role: "tab",
      ariaSelected: String(index === selected),
      onClick: () => pick(index),
    }, option)));
}

function explained(element, demo) {
  element.dataset.demo = demo;
  return element;
}

function smallChip(text, selected, click) {
  return h("button", { className: selected ? "chip on" : "chip", onClick: click }, text);
}

function toolSlider(name, value, change) {
  return h("div", { className: "column" },
    gap(h("div", { className: "small" }, name)),
    h("input", {
      className: "range", type: "range", min: "0", max: "100", value: String(value), ariaLabel: name,
      onInput: (event) => change(Number(event.target.value)),
    }));
}

function comingPanel(title) {
  return h("div", { className: "column" },
    h("div", { className: "title" }, title),
    gap(h("div", { className: "caption" }, "Coming to the web version soon.")));
}

// --- Brushes and erasers --------------------------------------------------------------------

function brushFamilies() {
  const all = [...BRUSH_FAMILIES.flatMap(([, kinds]) => kinds), ...customBrushes];
  const families = [];
  if (favorites.size > 0) families.push(["★", all.filter((kind) => favorites.has(kind.id))]);
  families.push(...BRUSH_FAMILIES);
  if (customBrushes.length) families.push(["Mine", customBrushes.slice()]);
  return families;
}

function brushPanel() {
  const families = brushFamilies();
  const family = families.find(([name]) => name === brushTab)
    || families.find(([, kinds]) => kinds.includes(brush))
    || families[0];
  const previewColor = luminance(color) < 0.08 ? TEXT_COLOR : color;
  // Picking a brush and tuning it are side by side, so neither waits at the bottom of a scroll.
  const body = h("div", { className: "column" },
    h("div", { className: "row header" },
      h("div", { className: "title grow" }, "Brushes"),
      h("button", {
        className: "icon", ariaLabel: "New brush", innerHTML: ICONS.add,
        onClick: () => openBrushEditor(null),
      })),
    segmented(["Library", "Look", "Feel"], brushPage, (index) => {
      brushPage = index;
      rerender();
    }));
  if (brushPage > 0) {
    body.append(...(brushPage === 1 ? brushLook(brush) : brushFeel(brush)));
    return body;
  }
  body.append(
    recentBrushes().length > 1 ? gap(h("div", { className: "chips scroll" }, recentBrushes().map((kind) =>
      smallChip(kind.label, kind === brush, () => {
        selectTool(kind);
        rerender();
      })))) : "",
    gap(segmented(families.map(([name]) => name), families.indexOf(family), (index) => {
      brushTab = families[index][0];
      rerender();
    })),
    gap(toolGrid(family[1], previewColor, true)),
    gap(h("div", { className: "small" }, "Hold a brush to add it to ★.")));
  return body;
}

// What the brush you're on puts down: its color variety, tip, wetness, and paper.
function brushLook(kind) {
  const surface = { ...surfaceFor(kind) };
  const change = () => savePreference(`surface-${kind.id}`, surface);
  return [
    gap(h("div", { className: "subtitle" }, kind.label)),
    gap(varietyRow(kind)),
    gap(h("div", { className: "small" }, "Shape")),
    shapeRow(kind),
    gap(segmented(["Turn with the pen", "Turn with the stroke"], followsStroke(kind) ? 1 : 0, (index) => {
      savePreference(`follow-${kind.id}`, index === 1);
      rerender();
    })),
    kind.mode === "paint" && !kind.eraser ? toolSlider("Wet: mixes with the paint under it", Math.round(surface.wet * 100), (value) => {
      surface.wet = value / 100;
      change();
    }) : "",
    gap(h("div", { className: "small" }, "Paper")),
    segmented(PAPERS, surface.paper, (index) => {
      surface.paper = index;
      change();
      rerender();
    }),
    surface.paper > 0 ? toolSlider("Grain: press harder to fill it in", Math.round(surface.depth * 100), (value) => {
      surface.depth = value / 100;
      change();
    }) : "",
  ];
}

// How the brush you're on answers your hand: steadiness, taper, speed, tilt, and pressure.
function brushFeel(kind) {
  const settings = settingsFor(kind);
  const points = pressurePoints(kind).map((point) => point.slice());
  const chips = [
    smallChip("Export", false, () => exportBrush(kind)),
    smallChip("Import", false, () => brushFilePicker.click()),
  ];
  if (kind.custom) chips.push(smallChip("Edit", false, () => openBrushEditor(kind)), smallChip("Delete", false, () => deleteBrush(kind)));
  return [
    gap(h("div", { className: "subtitle" }, kind.label)),
    toolSlider("Stabilizer", Math.round(settings.stabilizer * 100), (value) => {
      settings.stabilizer = value / 100;
    }),
    toolSlider("Taper", Math.round(brushTaper(kind) * 100), (value) => {
      savePreference(`taper-${kind.id}`, value / 100);
    }),
    toolSlider("Speed: faster strokes get thinner", Math.round(loadPreference(`speed-${kind.id}`, 0) * 100), (value) => {
      savePreference(`speed-${kind.id}`, value / 100);
    }),
    toolSlider("Tilt: leaning the pen widens the mark", Math.round(loadPreference(`tilt-${kind.id}`, 1) * 100), (value) => {
      savePreference(`tilt-${kind.id}`, value / 100);
    }),
    gap(h("div", { className: "row" },
      h("div", { className: "small grow" }, "Pressure curve"),
      smallChip("Reset", false, () => {
        localStorage.removeItem(`pcurve-${kind.id}`);
        localStorage.removeItem(`pressure-${kind.id}`);
        pressureTables.delete(kind.id);
        rerender();
      }))),
    h("div", { className: "center" }, curvesEditor(() => points, () => "#D85A30", () => {
      savePreference(`pcurve-${kind.id}`, points);
      pressureTables.delete(kind.id);
    }, 180)),
    gap(h("div", { className: "small" }, "Up from the middle: light touches paint fuller. Down: you press harder for the same mark.")),
    gap(h("div", { className: "small" }, "Snap shapes")),
    segmented(["Off", "On"], snapShapes ? 1 : 0, (index) => {
      snapShapes = index === 1;
      savePreference("snapShapes", snapShapes);
      rerender();
    }),
    gap(h("div", { className: "small" }, "Hold at the end of a stroke for a clean line, ellipse, or box.")),
    gap(h("div", { className: "wrap-row" }, ...chips)),
  ];
}

function eraserPanel() {
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Erasers"),
    gap(toolGrid(ERASERS, TEXT_COLOR, false)),
    gap(h("div", { className: "caption" },
      "Every brush shape can erase, and each one remembers its own size and opacity.")),
    gap(h("div", { className: "wrap-row" }, smallChip("Erase with any brush", false, () => {
      showPanel("eraser", () => brushPicker("Erase with any brush", erasing));
    }))));
}

let pickerTab = "";

// Every brush, by family, to use as something else: an eraser or a smudge, with its texture.
function brushPicker(title, derive) {
  const families = [...BRUSH_FAMILIES, ...(customBrushes.length ? [["Mine", customBrushes.slice()]] : [])];
  const index = Math.max(0, families.findIndex(([name]) => name === pickerTab));
  return h("div", { className: "column" },
    h("div", { className: "title" }, title),
    gap(segmented(families.map(([name]) => name), index, (at) => {
      pickerTab = families[at][0];
      rerender();
    })),
    gap(toolGrid(families[index][1].map(derive), TEXT_COLOR, false)));
}

function toolGrid(kinds, previewColor, favoritable) {
  return h("div", { className: "grid" }, kinds.map((kind) => {
    const preview = h("canvas", { width: 130 * pixelRatio(), height: 48 * pixelRatio(), ariaLabel: `${kind.label} preview` });
    drawBrushPreview(preview, kind, previewColor);
    let held = 0;
    let holdTimer = 0;
    const card = h("button", {
      className: brush === kind ? "card on" : "card",
      onPointerdown: () => {
        if (!favoritable) return;
        held = 0;
        holdTimer = setTimeout(() => {
          held = 1;
          toggleFavorite(kind);
        }, 500);
      },
      onPointerup: () => clearTimeout(holdTimer),
      onPointerleave: () => clearTimeout(holdTimer),
      onClick: () => {
        if (held) return;
        selectTool(kind);
        closePanel();
      },
    }, preview, favorites.has(kind.id) && favoritable ? `★ ${kind.label}` : kind.label);
    return card;
  }));
}

function toggleFavorite(kind) {
  if (!favorites.delete(kind.id)) favorites.add(kind.id);
  savePreference("favorites", [...favorites]);
  rerender();
}

const tintedTips = new WeakMap();  // Tip bytes -> tint -> a canvas of that tip in that color.

// Paints a sample stroke with a rough match of the brush, as BrushPreview in Ui.kt does.
function drawBrushPreview(element, kind, tint) {
  const c = element.getContext("2d");
  const width = element.width;
  const height = element.height;
  const random = new JavaRandom(javaHash(kind.id));
  const scattered = kind.scatter > 0;
  const maxRadius = height * (scattered ? 0.1 : 0.22);
  const softness = (1 - kind.hardness) * maxRadius;
  c.filter = softness > 0.5 ? `blur(${softness * 0.57735 + 0.5}px)` : "none";
  const steps = scattered ? 36 : 90;
  const spread = Math.min(kind.scatter, 0.5) * height;
  const stamp = kind.tip ? tintedTip(kind, tint) : null;
  c.fillStyle = tint;
  for (let step = 0; step <= steps; step++) {
    const t = step / steps;
    const pressure = Math.sin(t * Math.PI);
    const scale = kind.minScale + (1 - kind.minScale) * pressure;
    const x = width * (0.1 + 0.8 * t) + spread * (random.nextFloat() - 0.5);
    const y = height * (0.5 + 0.26 * Math.sin(t * 2 * Math.PI)) + spread * (random.nextFloat() - 0.5);
    const grainHole = kind.grain * 0.55 > random.nextFloat();
    if (grainHole) continue;
    const flow = kind.flow * (1 - kind.pressureFlow * (1 - pressure));
    c.globalAlpha = Math.floor(255 * Math.min(1, flow * 1.6 + 0.05)) / 255;
    const radius = Math.max(1.5, maxRadius * scale * (1 - kind.sizeJitter * 0.5 * random.nextFloat()));
    if (stamp) {
      c.drawImage(stamp, x - radius, y - radius, radius * 2, radius * 2);
    } else {
      c.beginPath();
      c.arc(x, y, radius, 0, Math.PI * 2);
      c.fill();
    }
  }
}

function tintedTip(kind, tint) {
  if (!tintedTips.has(kind.tip)) tintedTips.set(kind.tip, new Map());
  const cache = tintedTips.get(kind.tip);
  let tip = cache.get(tint);
  if (tip) return tip;
  tip = document.createElement("canvas");
  tip.width = TIP_SIZE;
  tip.height = TIP_SIZE;
  const c = tip.getContext("2d");
  const pixels = c.createImageData(TIP_SIZE, TIP_SIZE);
  const [r, g, b] = hexToRgb(tint).map((v) => Math.round(v * 255));
  for (let i = 0; i < kind.tip.length; i++) {
    pixels.data[i * 4] = r;
    pixels.data[i * 4 + 1] = g;
    pixels.data[i * 4 + 2] = b;
    pixels.data[i * 4 + 3] = kind.tip[i];
  }
  c.putImageData(pixels, 0, 0);
  cache.set(tint, tip);
  return tip;
}

// --- Tools ---------------------------------------------------------------------------------

function toolCard(icon, title, detail, selected, click, available = true) {
  return h("button", {
    className: `tool-card${selected ? " on" : ""}${available ? "" : " off"}`,
    onClick: available ? click : () => say("Selections come to the web soon"),
  }, svg(icon), h("div", { className: "name" }, title), h("div", { className: "detail" }, detail));
}

function toolsPanel() {
  const pick = (kind) => () => {
    selectionTool = "none";
    selectTool(kind);
    closePanel();
  };
  const selecting = selectionTool !== "none";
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
  const detail = selectionTool === "lasso" ? "Draw around an area"
    : selectionTool === "wand" ? "Pick a color area"
      : paintTools.find(([kind]) => kind === brush)?.[3];
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Tools"),
    gap(h("div", { className: "tile-grid three" },
      paintTools.map(([kind, icon, title]) => tile(icon, title, !selecting && (brush === kind || (kind === TOOLS.smudge && brush.mode === "smudge")), pick(kind))),
      tile("select", "Lasso", selectionTool === "lasso", () => startSelection("lasso")),
      tile("wand", "Magic wand", selectionTool === "wand", () => startSelection("wand")))),
    gap(h("div", { className: "wrap-row" }, smallChip(
      brush.mode === "smudge" && brush !== TOOLS.smudge ? tr("Smudging with %1", tr(brush.label)) : "Smudge with a brush", false,
      () => showPanel("tools", () => brushPicker("Smudge with a brush", smudging))))),
    brush === TOOLS.clone && gap(h("div", { className: "small" },
      "Drag the ring to where you want to copy from, then paint. It keeps the same distance from your brush.")),
    gap(h("div", { className: "small" }, "Lasso shape")),
    gap(segmented(LASSO_SHAPES.map(([, name]) => name), LASSO_SHAPES.findIndex(([key]) => key === lassoShape), (index) => {
      setLassoShape(LASSO_SHAPES[index][0]);
      rerender();
    })),
    detail && gap(h("div", { className: "small" }, detail)));
}

// --- Selection, as MainActivity's lasso, magic wand, and selection actions -----------------------

const FEATHER_SHARE = 4000;
let selectionTool = "none";
let hasSelection = false;
let selectionMode = 0;  // 0 new, 1 add, 2 remove.
let selectionFeather = 0;

let lastSelectionTool = "lasso";

function startSelection(tool, mode = 0) {
  polygon = [];
  shapePreview = null;
  lastSelectionTool = tool;
  selectionMode = mode;
  selectionTool = tool;
  markTools();
  closePanel();
  showSelectionBar();
  say(tool === "wand" ? "Tap a color area with your pen" : lassoShape === "polygon" ? "Tap each corner with your pen, then tap the first one again to close"
    : lassoShape === "freehand" ? "Draw around an area with your pen" : "Drag across an area with your pen");
}

// Arms the last selection tool to grow or trim the selection, or puts it away on a second tap.
function armSelection(mode) {
  if (selectionTool !== "none" && selectionMode === mode) {
    selectionTool = "none";
    selectionMode = 0;
    markTools();
    showSelectionBar();
  } else {
    startSelection(lastSelectionTool, mode);
  }
}

function markSelection(active) {
  hasSelection = active;
  selectionMode = 0;
  markTools();
  showSelectionBar();
}

// Keeps what you can do with a selection at hand, under the canvas, while there is one.
const selectionBar = h("div", { className: "tool-bar", hidden: true });
studioView.append(selectionBar);

function showSelectionBar() {
  selectionBar.hidden = !hasSelection;
  if (!hasSelection) return;
  const armed = selectionTool !== "none";
  const button = (icon, title, click, on = false) => h("button", {
    className: on ? "icon on" : "icon", ariaLabel: title, title, innerHTML: ICONS[icon], onClick: click,
  });
  selectionBar.replaceChildren(h("div", { className: "pill-bar" },
    button("add", "Add to selection", () => armSelection(1), armed && selectionMode === 1),
    button("subtract", "Remove from selection", () => armSelection(2), armed && selectionMode === 2),
    h("span", { className: "small" }, "Soft edge"),
    h("input", {
      className: "range edge-range", type: "range", min: "0", max: "100", value: String(selectionFeather), ariaLabel: "Soft edge",
      onInput: (event) => {
        selectionFeather = Number(event.target.value);
        featherSelection(Math.round(selectionFeather * Math.max(doc.width, doc.height) / FEATHER_SHARE));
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
  selectionTool = "none";
  engine._cap_set_selection_polygon(count, selectionMode);
  markSelection(engine._cap_has_selection() === 1);
  queueCompose();
}

function finishWand(x, y) {
  selectionTool = "none";
  engine._cap_select_color_at(x, y, 40, selectionMode);
  markSelection(engine._cap_has_selection() === 1);
  queueCompose();
}

// Selects everything drawn on the layer, so it can be moved, copied, or painted inside.
function selectWholeLayer(layer) {
  setEditingMask(false);
  closePanel();
  selectionTool = "none";
  if (engine._cap_select_layer(layer.id, 0) === 1) markSelection(true);
  else say("This layer is empty");
  queueCompose();
}

function clearSelection() {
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
  if (onAdjustment()) return;
  if (layerSlots() >= maxLayers) return sayFull();
  setEditingMask(false);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_copy_selection_to_layer(id, cut ? 1 : 0);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, newLayer(id, `Selection ${id}`));
    doc.manifest.activeLayer = id;
  }, { pixels: cut });
  clearSelection();
  if (transform) startTransform();
  else closePanel();
}

// --- Art direction ---------------------------------------------------------------------------

function viewPanel() {
  const apply = () => {
    const frames = thumbnailFrames(canvasWidth, canvasHeight).flat();
    engine.HEAPF32.set(frames, pointsOffset);
    engine._cap_set_frames(frames.length / 4);
    engine._cap_set_view_options(viewMode, guide);
    queueCompose();
  };
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Art direction"),
    gap(h("div", { className: "small" }, "Check your image")),
    h("div", { className: "chip-grid" }, VIEW_CHECKS.map(([mode, name]) => smallChip(name, viewMode === mode, () => {
      viewMode = mode;
      apply();
      rerender();
    }))),
    viewMode > 0 && gap(h("div", { className: "small" }, VIEW_CHECKS.find(([mode]) => mode === viewMode)[2])),
    gap(h("div", { className: "small" }, "Composition")),
    gap(h("div", { className: "chips" }, GUIDES.map((name, index) =>
      smallChip(name === "None" ? "Off" : name, guide === index, () => {
        guide = index;
        apply();
        rerender();
      })))),
    gap(h("div", { className: "small" }, "Perspective")),
    segmented(["Off", "1 point", "2 points", "3 points"], (doc?.manifest.perspective || []).length / 2, setPerspectiveCount, "Perspective"),
    gap(h("div", { className: "small" }, "Symmetry")),
    segmented(["Off", "↔", "↕", "✛", "✺"], symmetry, setSymmetry, "Symmetry"),
    gap(h("div", { className: "small" }, "Drawing assist")),
    segmented(["Off", "On"], loadPreference("drawingAssist", false) ? 1 : 0, (index) => {
      savePreference("drawingAssist", index === 1);
      rerender();
    }, "Drawing assist"),
    gap(h("div", { className: "small" }, "Strokes follow the perspective, grid, or isometric guide.")),
    gap(h("div", { className: "small" }, "Light direction")),
    segmented(LIGHTS.map(([label]) => label), Math.max(0, LIGHTS.findIndex(([, name]) => name === (doc?.manifest.light || "OFF"))), (index) => {
      doc.manifest.light = LIGHTS[index][1];
      markUnsaved();
      rerender();
    }),
    gap(h("div", { className: "small" }, "Figure height")),
    segmented(["Off", "6 heads", "7.5 heads", "8 heads"],
      Math.max(0, FIGURES.indexOf((doc?.manifest.figure || [])[2] ?? 0)), (index) => setFigure(FIGURES[index])),
    ((doc?.manifest.perspective || []).length || (doc?.manifest.figure || []).length || symmetry !== 0) &&
      gap(h("div", { className: "small" }, "Drag the circles to place your guides.")),
    doc?.manifest.print && gap(h("div", { className: "small" }, "Book cover")),
    doc?.manifest.print && gap(h("div", { className: "row" },
      h("div", { className: "grow" }, describe(doc.manifest.print)),
      smallChip(printGuidesShown() ? "Hide guides" : "Show guides", printGuidesShown(), () => {
        localStorage.setItem("printGuides", printGuidesShown() ? "off" : "on");
        drawOverlay();
        rerender();
      }))),
    gap(h("button", { className: "action-row", onClick: flipCanvas },
      svg("flip"),
      h("div", { className: "text" }, h("div", {}, "Flip canvas"),
        h("div", { className: "detail" }, "A fresh look at your drawing")))),
    gap(h("div", { className: "small" }, "These change your view only, never your artwork.")));
}

// --- Guides with handles: perspective, symmetry, and figure height, as in MainActivity -----------

const LIGHTS = [["Off", "OFF"], ["Left", "LEFT"], ["Top", "TOP"], ["Right", "RIGHT"]];
const FIGURES = [0, 6, 7.5, 8];
const PERSPECTIVE_TOLERANCE = 4;
const HANDLE_COLORS = ["#D85A30", "#1D9E75", "#534AB7"];
const guideHandles = h("div", { className: "handles" });
studioView.append(guideHandles);
let guideHandleList = [];  // [element, () => [canvasX, canvasY]]

// Starting vanishing points in canvas coordinates, as x and y pairs.
function defaultVanishingPoints(count, width, height) {
  const horizon = height * 0.45;
  if (count === 0) return [];
  if (count === 1) return [width * 0.5, horizon];
  if (count === 2) return [width * 0.12, horizon, width * 0.88, horizon];
  return [width * 0.12, horizon, width * 0.88, horizon, width * 0.5, height * 0.92];
}

function setPerspectiveCount(count) {
  const kept = (doc.manifest.perspective || []).slice(0, count * 2);
  doc.manifest.perspective = kept.concat(defaultVanishingPoints(count, doc.width, doc.height).slice(kept.length));
  perspectiveLog.reset();
  pushPerspective();
  markUnsaved();
  rerender();
  showViewHandles();
}

function pushPerspective() {
  const points = doc?.manifest.perspective || [];
  engine.HEAPF32.set(points, pointsOffset);
  engine._cap_set_perspective(points.length / 2);
  queueCompose();
}

function setSymmetry(index) {
  symmetry = index;
  if (doc) {
    doc.manifest.symmetry = index;
    if ((doc.manifest.symmetryCenter || []).length !== 2) doc.manifest.symmetryCenter = [canvasWidth / 2, canvasHeight / 2];
    markUnsaved();
  }
  pushSymmetry();
  rerender();
  showViewHandles();
}

function pushSymmetry() {
  const center = (doc?.manifest.symmetryCenter || []).length === 2 ? doc.manifest.symmetryCenter : [-1, -1];
  engine._cap_set_symmetry(symmetry, center[0], center[1]);
  queueCompose();
}

function setFigure(heads) {
  const height = doc.height;
  const figure = doc.manifest.figure || [];
  doc.manifest.figure = heads <= 0 ? [] : [figure[0] ?? height * 0.08, figure[1] ?? height * 0.92, heads];
  pushFigure();
  markUnsaved();
  rerender();
  showViewHandles();
}

function pushFigure() {
  const figure = doc?.manifest.figure || [];
  if (figure.length === 3) engine._cap_set_figure(figure[0], figure[1], figure[2]);
  else engine._cap_set_figure(0, 0, 0);
  queueCompose();
}

function pushGuides() {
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

function showViewHandles() {
  hideViewHandles();
  if (!doc || panelKey !== "view") return;
  const perspective = doc.manifest.perspective || [];
  for (let index = 0; index < perspective.length / 2; index++) {
    guideHandle(HANDLE_COLORS[index], `Vanishing point ${index + 1}`,
      () => [doc.manifest.perspective[index * 2], doc.manifest.perspective[index * 2 + 1]],
      (x, y) => {
        doc.manifest.perspective[index * 2] = x;
        doc.manifest.perspective[index * 2 + 1] = y;
        perspectiveLog.reset();
        pushPerspective();
      });
  }
  if ((doc.manifest.figure || []).length === 3) {
    for (const index of [0, 1]) {
      guideHandle("#1D9E75", index === 0 ? "Top of head" : "Bottom of feet",
        () => [doc.width * 0.95, doc.manifest.figure[index]],
        (x, y) => {
          doc.manifest.figure[index] = y;
          pushFigure();
        });
    }
  }
  if (symmetry !== 0) {
    if ((doc.manifest.symmetryCenter || []).length !== 2) doc.manifest.symmetryCenter = [canvasWidth / 2, canvasHeight / 2];
    guideHandle("#D85A30", "Symmetry center", () => doc.manifest.symmetryCenter, (x, y) => {
      doc.manifest.symmetryCenter = [x, y];
      pushSymmetry();
    });
  }
  positionGuideHandles();
}

function positionGuideHandles() {
  for (const [handle, place] of guideHandleList) {
    const [x, y] = canvasToScreen(...place());
    handle.style.left = `${toUi(x / dpr) - 18}px`;
    handle.style.top = `${toUi(y / dpr) - 18}px`;
  }
}

function hideViewHandles() {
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
const perspectiveLog = {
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

function checkPerspective(path) {
  const drift = strokeDrift(path, doc?.manifest.perspective || []);
  if (drift === null) return;
  perspectiveLog.add(drift, [path[0], path[1], path[path.length - 2], path[path.length - 1]]);
  if (drift > PERSPECTIVE_TOLERANCE) {
    unreadTips = true;
    setCompanionMood("tip");
  }
}

// --- Your own brushes, as openBrushEditor() and brushEditor() in MainActivity ---------------------

let customBrushes = [];
let editingBrush = null;
let draftTip = null;

async function loadCustomBrushes() {
  customBrushes = await store.customBrushes().catch(() => []);
}

function deleteBrush(kind) {
  store.deleteBrush(kind.id);
  customBrushes = customBrushes.filter((other) => other.id !== kind.id);
  selectTool(DEFAULT_BRUSH);
  rerender();
}

function openBrushEditor(base) {
  editingBrush = base;
  draftTip = base?.tip || null;
  closePanel();
  showPanel("brushEditor", () => brushEditor(base || DEFAULT_BRUSH, !!base));
}

const BRUSH_SHAPE = [
  ["Size taper", "minScale", 1], ["Spacing", "spacing", 0.5], ["Flow", "flow", 1], ["Pressure fade", "pressureFlow", 1],
  ["Hardness", "hardness", 1], ["Grain", "grain", 1], ["Scatter", "scatter", 2], ["Size variation", "sizeJitter", 1],
  ["Angle variation", "angleJitter", 1], ["Shade variation", "shadeJitter", 1], ["Hue variation", "hueJitter", 1],
  ["Color per stroke", "strokeJitter", 1],
];

function draftBrush(source, name, shape) {
  const surface = surfaceFor(source);
  return {
    ...source, ...shape, wet: surface.wet, paper: surface.paper, paperDepth: surface.depth,
    id: editingBrush?.id || crypto.randomUUID(), label: name.trim() || "My brush",
    size: source.size, eraser: false, mode: "paint", tip: draftTip, custom: true,
  };
}

function brushEditor(source, editing) {
  const shape = Object.fromEntries(BRUSH_SHAPE.map(([, field]) => [field, source[field]]));
  const name = h("input", { className: "field dark", value: editing ? source.label : "", placeholder: "Brush name" });
  const preview = h("canvas", { className: "brush-preview", width: 300 * pixelRatio(), height: 64 * pixelRatio(), ariaLabel: "Brush preview" });
  const refresh = () => {
    preview.getContext("2d").clearRect(0, 0, preview.width, preview.height);
    drawBrushPreview(preview, draftBrush(source, name.value, shape), TEXT_COLOR);
  };
  const body = h("div", { className: "column" },
    h("div", { className: "title" }, editing ? "Edit brush" : "New brush"),
    gap(name), gap(preview));
  for (const [title, field, range] of BRUSH_SHAPE) {
    body.append(toolSlider(title, Math.round(shape[field] / range * 100), (value) => {
      const index = BRUSH_SHAPE.findIndex(([, other]) => other === field);
      shape[field] = Math.max(index >= 6 ? 0 : 0.02, value / 100 * range);
      refresh();
    }));
  }
  body.append(gap(h("div", { className: "wrap-row" },
    smallChip(draftTip ? "Replace tip" : "Import tip", false, () => {
      const input = h("input", { type: "file", accept: "image/*" });
      input.addEventListener("change", async () => {
        const file = input.files[0];
        if (!file) return;
        try {
          draftTip = tipFrom(await createImageBitmap(file));
        } catch {
          say("Couldn't read this image");
          return;
        }
        const label = name.value;
        const saved = { ...shape };
        showPanel("brushEditor", () => {
          const next = brushEditor({ ...source, ...saved, label }, editing);
          next.querySelector("input.field").value = label;
          return next;
        });
      });
      input.click();
    }),
    smallChip("Save", true, async () => {
      const kind = draftBrush(source, name.value, shape);
      await store.saveBrush(kind);
      customBrushes = [...customBrushes.filter((other) => other.id !== kind.id), kind];
      closePanel();
      selectTool(kind);
    }))));
  requestAnimationFrame(refresh);
  return body;
}

// A brush tip from an image: dark, opaque parts paint, as tipFrom() in MainActivity.
function tipFrom(image) {
  const surface = new OffscreenCanvas(TIP_SIZE, TIP_SIZE);
  const c = surface.getContext("2d");
  c.drawImage(image, 0, 0, TIP_SIZE, TIP_SIZE);
  const pixels = c.getImageData(0, 0, TIP_SIZE, TIP_SIZE).data;
  const tip = new Uint8Array(TIP_SIZE * TIP_SIZE);
  for (let i = 0; i < tip.length; i++) {
    const [r, g, b, a] = [pixels[i * 4] / 255, pixels[i * 4 + 1] / 255, pixels[i * 4 + 2] / 255, pixels[i * 4 + 3]];
    const linear = (v) => (v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4);
    const lum = 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
    tip[i] = Math.floor((1 - lum) * a);
  }
  return tip;
}

// --- Clone, as showCloneRing() in MainActivity ---------------------------------------------------

let cloneSource = null;  // Where the clone tool copies from, in canvas pixels.
let cloneOffset = null;  // How far, once the first stroke after placing the source sets it.
let cloneDragging = false;

function showCloneRing() {
  if (!cloneSource && opened) {
    cloneSource = [toCanvasX(overlay.width / 2 - 140 * dpr, overlay.height / 2), toCanvasY(overlay.width / 2 - 140 * dpr, overlay.height / 2)];
    cloneOffset = null;
  }
  if (!guideTouch || guideTouch === cloneTouch) guideTouch = cloneTouch;
  drawOverlay();
}

function hideCloneRing() {
  if (guideTouch === cloneTouch) guideTouch = null;
  drawOverlay();
}

function cloneTouch(event, phase) {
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
    cloneOffset = null;
    drawOverlay();
  }
  if (phase === "up") cloneDragging = false;
  return true;
}

function drawCloneRing(c) {
  if (brush.mode !== "clone" || !cloneSource) return;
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

// --- Brush files, as BrushFiles.kt -----------------------------------------------------------------

const BRUSH_FORMAT = "cappuccino-brush";
const BRUSH_FIELDS = ["minScale", "spacing", "flow", "pressureFlow", "hardness", "grain", "scatter", "sizeJitter",
  "angleJitter", "shadeJitter", "hueJitter", "strokeJitter", "taper", "wet", "paper", "paperDepth"];

function exportBrush(kind) {
  const json = { format: BRUSH_FORMAT, version: 1, label: kind.label, size: kind.size, followStroke: !!kind.followStroke };
  for (const field of BRUSH_FIELDS) json[field] = kind[field] ?? 0;
  if (kind.tip) json.tip = btoa(String.fromCharCode(...kind.tip));
  const link = h("a", {
    href: URL.createObjectURL(new Blob([JSON.stringify(json)], { type: "application/json" })),
    download: `${tr(kind.label)}.cappbrush`,
  });
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}

function brushFromJson(text) {
  let item;
  try {
    item = JSON.parse(text);
  } catch {
    return null;
  }
  if (item?.format !== BRUSH_FORMAT) return null;
  const tip = item.tip ? Uint8Array.from(atob(item.tip), (ch) => ch.charCodeAt(0)) : null;
  const kind = {
    id: crypto.randomUUID(), label: item.label || "Brush", size: item.size ?? 40, eraser: false, mode: "paint", custom: true,
    tip: tip && tip.length === TIP_SIZE * TIP_SIZE ? tip : null, followStroke: !!item.followStroke,
  };
  for (const field of BRUSH_FIELDS) kind[field] = Number(item[field] ?? 0);
  kind.paper = Math.min(PAPERS.length - 1, Math.max(0, Math.round(kind.paper)));
  kind.paperDepth = Number(item.paperDepth ?? 0.8);
  kind.minScale ||= 0.3;
  kind.spacing = Math.max(0.02, kind.spacing || 0.1);
  kind.flow ||= 1;
  return kind;
}

// The Shape.png of each brush in a Procreate .brush or .brushset, which are zip files, with whether
// it has a grain too. Reads the zip's directory and inflates with the browser's own decompressor.
async function procreateShapes(buffer) {
  const bytes = new Uint8Array(buffer);
  const view = new DataView(buffer);
  let end = -1;
  for (let i = bytes.length - 22; i >= Math.max(0, bytes.length - 66000); i--) {
    if (view.getUint32(i, true) === 0x06054b50) {
      end = i;
      break;
    }
  }
  if (end < 0) return [];
  const count = view.getUint16(end + 10, true);
  let at = view.getUint32(end + 16, true);
  const shapes = new Map();
  const grains = new Set();
  for (let n = 0; n < count && at + 46 <= bytes.length; n++) {
    const method = view.getUint16(at + 10, true);
    const size = view.getUint32(at + 20, true);
    const nameLength = view.getUint16(at + 28, true);
    const extra = view.getUint16(at + 30, true);
    const comment = view.getUint16(at + 32, true);
    const local = view.getUint32(at + 42, true);
    const name = new TextDecoder().decode(bytes.subarray(at + 46, at + 46 + nameLength));
    at += 46 + nameLength + extra + comment;
    const file = name.split("/").pop().toLowerCase();
    const folder = name.includes("/") ? name.slice(0, name.lastIndexOf("/")) : "";
    if (file === "grain.png") grains.add(folder);
    if (file !== "shape.png") continue;
    const start = local + 30 + view.getUint16(local + 26, true) + view.getUint16(local + 28, true);
    const data = bytes.subarray(start, start + size);
    const png = method === 0 ? data
      : new Uint8Array(await new Response(new Blob([data]).stream().pipeThrough(new DecompressionStream("deflate-raw"))).arrayBuffer());
    shapes.set(folder, png);
  }
  return [...shapes].map(([folder, png]) => ({ folder, png, grain: grains.has(folder) }));
}

// A tip where light paints, as Procreate shapes do.
function lightTip(image) {
  const tip = tipFrom(image);
  for (let i = 0; i < tip.length; i++) tip[i] = 255 - tip[i];
  return tip;
}

async function importBrushFile(file) {
  if (!file) return;
  const buffer = await file.arrayBuffer();
  const name = file.name.replace(/\.[^.]*$/, "") || "Imported brush";
  const found = [];
  const fromJson = brushFromJson(new TextDecoder().decode(buffer));
  if (fromJson) found.push(fromJson);
  else {
    const shapes = await procreateShapes(buffer).catch(() => []);
    for (const [index, shape] of shapes.entries()) {
      const image = await createImageBitmap(new Blob([shape.png])).catch(() => null);
      if (!image) continue;
      found.push({
        id: crypto.randomUUID(), label: shapes.length === 1 ? name : `${name} ${index + 1}`,
        minScale: 0.3, spacing: 0.1, flow: 1, pressureFlow: 0.3, hardness: 1, grain: shape.grain ? 0.5 : 0, size: 40,
        eraser: false, mode: "paint", custom: true, tip: lightTip(image),
        scatter: 0, sizeJitter: 0, angleJitter: 0, shadeJitter: 0, hueJitter: 0, strokeJitter: 0, taper: 0,
      });
    }
  }
  if (!found.length) {
    say("Couldn't read this brush. Pick a .cappbrush, .brush, or .brushset file.", true);
    return;
  }
  for (const kind of found) {
    await store.saveBrush(kind);
    customBrushes.push(kind);
  }
  selectTool(found[0]);
  brushTab = "Mine";
  brushPage = 0;
  say(found.length === 1 ? tr("Added %1 to Mine", found[0].label) : tr("Added %1 brushes to Mine", found.length));
  rerender();
}

const brushFilePicker = h("input", {
  type: "file", accept: ".cappbrush,.brush,.brushset,application/json,application/zip", hidden: true,
  onChange: (event) => {
    importBrushFile(event.target.files[0]);
    event.target.value = "";
  },
});
document.body.append(brushFilePicker);

// --- Snap shapes: holding still at the end of a stroke draws the clean shape it resembles -------

const SNAP_HOLD_MS = 600;
const SNAP_TRAVEL = 8;
let snapShapes = loadPreference("snapShapes", true);
let snapTimer = 0;
let snapAnchor = null;
let pressureTotal = 0;
let pressureSamples = 0;
let shapeHandleList = [];

function waitForSnap(event) {
  if (!snapShapes || strokeKind.mode !== "paint" || strokeKind.eraser) return;
  if (snapAnchor && Math.hypot(event.clientX - snapAnchor[0], event.clientY - snapAnchor[1]) <= SNAP_TRAVEL) return;
  snapAnchor = [event.clientX, event.clientY];
  clearTimeout(snapTimer);
  snapTimer = setTimeout(snapStroke, SNAP_HOLD_MS);
}

function snapStroke() {
  if (strokePointer === -1 || !strokePath) return;
  const shape = snapShape(strokePath, doc?.manifest.perspective || []);
  if (!shape) return;
  const kind = strokeKind;
  const pressure = pressureSamples > 0 ? pressureTotal / pressureSamples : 0.5;
  strokePointer = -1;  // The pen stays down, but this stroke is finished.
  snapAnchor = null;
  engine._cap_cancel_stroke();
  drawShape(kind, shape, pressure);
  fadeChrome(1);
  scheduleNap();
  showShapeHandles(kind, shape, pressure);
}

// Draws a shape as one stroke, with the stroke's average pressure all along it.
function drawShape(kind, shape, pressure) {
  beginStroke(kind);
  strokePath = null;
  const heap = engine.HEAPF32;
  const count = shape.length / 2;
  for (let start = 0; start < count; start += MAX_SAMPLES) {
    const n = Math.min(MAX_SAMPLES, count - start);
    for (let i = 0; i < n; i++) {
      const at = samplesOffset + i * SAMPLE_FLOATS;
      heap.fill(0, at, at + SAMPLE_FLOATS);
      heap[at] = shape[(start + i) * 2];
      heap[at + 1] = shape[(start + i) * 2 + 1];
      heap[at + 2] = pressure;
    }
    engine._cap_draw(n, 0, start + n >= count ? 1 : 0);
  }
  recordStroke();
  markUnsaved();
  queueCompose();
  checkPerspective(shape);
}

function hideShapeHandles() {
  for (const [handle] of shapeHandleList) handle.remove();
  shapeHandleList = [];
}

// Two handles that stay on a snapped shape until the next stroke, so it can still be adjusted.
function showShapeHandles(kind, shape, pressure) {
  hideShapeHandles();
  let current = shape;
  let anchors = shapeAnchors(shape);
  const place = (handle, end) => {
    const [x, y] = canvasToScreen(anchors[end], anchors[end + 1]);
    handle.style.left = `${toUi(x / dpr) - 18}px`;
    handle.style.top = `${toUi(y / dpr) - 18}px`;
  };
  for (const end of [0, 2]) {
    const handle = h("div", { className: "quiet-handle shape-handle", ariaLabel: "Adjust shape" });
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
      anchors = anchors.slice();
      anchors[end] = toCanvasX(event.clientX * dpr, event.clientY * dpr);
      anchors[end + 1] = toCanvasY(event.clientX * dpr, event.clientY * dpr);
      place(handle, end);
    });
    handle.addEventListener("pointerup", () => {
      current = reshapeShape(current, shapeAnchors(current), anchors);
      undo();
      drawShape(kind, current, pressure);
    });
    guideHandles.append(handle);
    shapeHandleList.push([handle, () => place(handle, end)]);
    place(handle, end);
  }
}

// --- Print colors, as Cmyk.kt: how cyan, magenta, yellow, and black ink look on coated paper ----

let pickerMode = 0;  // 0 RGB, 1 by eye, 2 CMYK.
let mixerColors = null;
let lightBase = null;
let lightMood = 0;
let inks = null;  // The last ink amounts set with the CMYK sliders.
const BLACK_INK = 0.13;
const DULLER_BY = 0.14;
const INKS = [
  [1, 1, 1], [0, 0.68, 0.94], [0.93, 0, 0.55], [0.18, 0.19, 0.57],
  [1, 0.95, 0], [0, 0.65, 0.32], [0.93, 0.11, 0.14], [0.23, 0.21, 0.21],
];
const mix = (a, b, t) => a + (b - a) * t;

function toCmyk(hex) {
  const [red, green, blue] = hexToRgb(hex);
  const black = 1 - Math.max(red, green, blue);
  if (black >= 1) return [0, 0, 0, 1];
  const left = 1 - black;
  return [(1 - red - black) / left, (1 - green - black) / left, (1 - blue - black) / left, black];
}

function inkColor([cyan, magenta, yellow, black]) {
  const channel = (index) => {
    const noYellow = mix(mix(INKS[0][index], INKS[1][index], cyan), mix(INKS[2][index], INKS[3][index], cyan), magenta);
    const withYellow = mix(mix(INKS[4][index], INKS[5][index], cyan), mix(INKS[6][index], INKS[7][index], cyan), magenta);
    return Math.min(255, Math.max(0, Math.round(mix(noYellow, withYellow, yellow) * mix(1, BLACK_INK, black) * 255)));
  };
  return `#${[0, 1, 2].map((index) => channel(index).toString(16).padStart(2, "0")).join("").toUpperCase()}`;
}

const printedColor = (hex) => inkColor(toCmyk(hex));

// True when a color will look clearly different once printed.
function printsDuller(hex) {
  const before = hexToRgb(hex);
  const after = hexToRgb(printedColor(hex));
  return Math.max(...before.map((value, index) => Math.abs(value - after[index]))) > DULLER_BY;
}

// --- Color, as MainActivity.colorPanel and ColorPicker.kt ----------------------------------------

function colorToHsv(hex) {
  const [r, g, b] = hexToRgb(hex);
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const delta = max - min;
  let hue = 0;
  if (delta > 0) {
    if (max === r) hue = ((g - b) / delta) % 6;
    else if (max === g) hue = (b - r) / delta + 2;
    else hue = (r - g) / delta + 4;
    hue *= 60;
    if (hue < 0) hue += 360;
  }
  return [hue, max === 0 ? 0 : delta / max, max];
}

function hsvToColor([hue, saturation, value]) {
  const chroma = value * saturation;
  const part = chroma * (1 - Math.abs(((hue / 60) % 2) - 1));
  const sector = Math.floor(hue / 60) % 6;
  const [r, g, b] = [
    [chroma, part, 0], [part, chroma, 0], [0, chroma, part],
    [0, part, chroma], [part, 0, chroma], [chroma, 0, part],
  ][sector].map((channel) => Math.round((channel + value - chroma) * 255));
  return `#${((1 << 24) | (r << 16) | (g << 8) | b).toString(16).slice(1).toUpperCase()}`;
}

function luminance(hex) {
  const linear = (s) => (s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4));
  const [r, g, b] = hexToRgb(hex);
  return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
}

function rotateHue(hsv, degrees) {
  return hsvToColor([(hsv[0] + degrees + 360) % 360, hsv[1], hsv[2]]);
}

function harmoniesFor(base) {
  const hsv = colorToHsv(base);
  return [
    ["Complementary", [base, rotateHue(hsv, 180)]],
    ["Analogous", [rotateHue(hsv, -30), base, rotateHue(hsv, 30)]],
    ["Split complementary", [base, rotateHue(hsv, 150), rotateHue(hsv, 210)]],
    ["Triadic", [base, rotateHue(hsv, 120), rotateHue(hsv, 240)]],
  ];
}

function valueScale(base, steps = 7) {
  const hsv = colorToHsv(base);
  return Array.from({ length: steps }, (_, step) => {
    const t = (step + 1) / (steps + 1);
    return hsvToColor([hsv[0], hsv[1] * (1 - t * 0.6), t]);
  });
}

function swatchRow(colors, short = false) {
  return h("div", { className: short ? "swatches short" : "swatches" }, colors.map((value) =>
    h("button", {
      ariaLabel: "Color swatch",
      style: { background: value },
      onClick: () => {
        setColor(value);
        rerender();
      },
    })));
}

function colorPanel() {
  const body = h("div", { className: "column" },
    segmented(["Picker", "Mixer", "Light", "Harmony", "Palettes"], colorTab, (index) => {
      lightBase = color;
      colorTab = index;
      rerender();
    }));
  if (colorTab === 0) {
    const current = h("span", { className: "swatch", style: { background: color } });
    const hex = h("span", { className: "hex" }, color);
    const printed = h("span", { className: "printed" });
    const printNote = h("div", { className: "print-note" }, printed,
      h("span", { className: "small grow" }, "Prints duller"),
      smallChip("Use this", false, () => {
        setColor(printedColor(color));
        rerender();
      }));
    const show = (value) => {
      current.style.background = value;
      hex.textContent = value;
      printed.style.background = printedColor(value);
      printNote.style.visibility = printsDuller(value) ? "visible" : "hidden";
    };
    body.append(gap(h("div", { className: "compare" },
      h("button", {
        className: "swatch", ariaLabel: "Previous color", style: { background: colorBeforePanel },
        onClick: () => {
          setColor(colorBeforePanel);
          rerender();
        },
      }),
      current, hex)));
    body.append(gap(segmented(["RGB", "By eye", "CMYK"], pickerMode, (index) => {
      pickerMode = index;
      rerender();
    })));
    if (pickerMode === 2) {
      const amounts = inks && inkColor(inks) === color ? inks : toCmyk(color);
      inks = amounts;
      ["Cyan", "Magenta", "Yellow", "Black"].forEach((name, index) => {
        body.append(toolSlider(name, Math.round(amounts[index] * 100), (value) => {
          amounts[index] = value / 100;
          const next = inkColor(amounts);
          setColor(next);
          show(next);
        }));
      });
    } else {
      const picker = pickerMode === 1 ? lightnessPicker : colorPicker;
      body.append(gap(picker((value) => {
        setColor(value);
        show(value);
      })));
      if (pickerMode === 1) body.append(gap(h("div", { className: "small" }, "Every color on a row looks equally light.")));
      body.append(gap(printNote));
      show(color);
    }
    body.append(gap(h("div", { className: "caption" }, "Values of this hue")), swatchRow(valueScale(color)));
    if (recentColors.length > 0) {
      body.append(gap(h("div", { className: "caption" }, "Recent")), swatchRow(recentColors, true));
    }
  } else if (colorTab === 1) {
    body.append(...colorMixer());
  } else if (colorTab === 2) {
    body.append(...colorInLight());
  } else if (colorTab === 3) {
    for (const [name, colors] of harmoniesFor(color)) {
      body.append(gap(h("div", { className: "caption" }, name)), swatchRow(colors));
    }
  } else {
    body.append(gap(h("div", { className: "wrap-row" },
      smallChip("From artwork", false, paletteFromArtwork),
      smallChip("From reference", false, () => {
        const reference = [...references.values()].pop();
        if (reference) referencePalette(reference);
        else say("Open a reference first");
      }),
      smallChip("Save recent", false, async () => {
        if (recentColors.length < 2) return say("Use at least two colors first");
        await store.addPalette("Recent colors", [...recentColors]);
        savedPalettes = await store.palettes();
        rerender();
      }))));
    for (const palette of savedPalettes) {
      const row = swatchRow(palette.colors);
      row.addEventListener("contextmenu", (event) => {
        event.preventDefault();
        confirmSheet(`Delete ${palette.name}?`, null, async () => {
          await store.deletePalette(palette.id);
          savedPalettes = await store.palettes();
          rerender();
        });
      });
      holdToRun(row, () => row.dispatchEvent(new MouseEvent("contextmenu", { cancelable: true })));
      body.append(gap(h("div", { className: "caption" }, palette.name)), row);
    }
    for (const [name, colors] of STARTER_PALETTES) {
      body.append(gap(h("div", { className: "caption" }, name)), swatchRow(colors));
    }
  }
  body.append(
    gap(h("div", { className: "small" }, "Eyedropper picks from")),
    segmented(["Everything", "This layer"], pickFromLayer ? 1 : 0, (index) => {
      pickFromLayer = index === 1;
      savePreference("pickFromLayer", pickFromLayer);
      rerender();
    }));
  return body;
}

let savedPalettes = [];

// Two paints and everything between them, mixed as pigment, with tints above and shades below.
function colorMixer() {
  mixerColors ||= [color, recentColors.find((value) => value !== color) || "#F2C230"];
  const paint = (index) => h("button", {
    className: "paint", ariaLabel: "Put your color here", title: "Put your color here", style: { background: mixerColors[index] },
    onClick: () => {
      mixerColors[index] = color;
      rerender();
    },
  });
  return [
    gap(h("div", { className: "row" }, paint(0), h("span", { className: "grow" }), paint(1))),
    ...mixGrid(...mixerColors).map((row, index) => {
      const swatches = swatchRow(row, index !== 1);
      if (index === 1) swatches.classList.add("tall");
      return gap(swatches);
    }),
    gap(h("div", { className: "small" },
      "These mix like paint: blue and yellow make green. Tap a circle to put your color in it, and a square to use it.")),
  ];
}

const LIGHT_BALL_SIZE = 176;

// Your color lit: its highlight, light, halftone, and shadows under six kinds of light.
function colorInLight() {
  lightBase ||= color;
  const mood = LIGHT_MOODS[lightMood];
  const steps = lightSteps(lightBase, mood);
  const ball = h("canvas", { className: "light-ball", width: LIGHT_BALL_SIZE, height: LIGHT_BALL_SIZE, role: "img", ariaLabel: "A ball of your color in this light" });
  ball.getContext("2d").putImageData(lightBall(lightBase, mood, LIGHT_BALL_SIZE), 0, 0);
  return [
    gap(h("div", { className: "chip-grid" }, LIGHT_MOODS.map(({ name }, index) => smallChip(name, index === lightMood, () => {
      lightMood = index;
      rerender();
    })))),
    gap(h("div", { className: "row light-study" }, ball, h("div", { className: "column grow" }, steps.map((value, index) =>
      h("button", {
        className: value === color ? "light-step on" : "light-step", ariaLabel: LIGHT_STEPS[index],
        onClick: () => {
          setColor(value);
          rerender();
        },
      }, h("span", { className: "tone", style: { background: value } }), h("span", {}, LIGHT_STEPS[index])))))),
    gap(h("div", { className: "small" }, mood.about)),
    gap(h("div", { className: "wrap-row" },
      smallChip("Light my color", false, () => {
        lightBase = color;
        rerender();
      }),
      smallChip("Save as palette", false, async () => {
        await store.addPalette(mood.name, [lightBase, ...steps]);
        savedPalettes = await store.palettes();
        say("Saved in Palettes");
      }))),
  ];
}

// Calls run after a half-second hold, like a long press on Android.
function holdToRun(element, run) {
  let timer = 0;
  element.addEventListener("pointerdown", () => {
    timer = setTimeout(run, 500);
  });
  for (const type of ["pointerup", "pointerleave", "pointercancel"]) element.addEventListener(type, () => clearTimeout(timer));
}

// A saturation and value square above a hue bar.
function colorPicker(pick) {
  const hsv = colorToHsv(color);
  const element = h("canvas", { ariaLabel: "Color picker" });
  const holder = h("div", { className: "picker" }, element);
  const barHeight = 28;
  const gapHeight = 12;
  let draggingHue = false;
  const draw = () => {
    const width = holder.clientWidth;
    const height = holder.clientHeight;
    if (!width) return;
    element.width = width * pixelRatio();
    element.height = height * pixelRatio();
    const c = element.getContext("2d");
    c.scale(pixelRatio(), pixelRatio());
    const square = height - barHeight - gapHeight;
    let gradient = c.createLinearGradient(0, 0, width, 0);
    gradient.addColorStop(0, "#FFFFFF");
    gradient.addColorStop(1, hsvToColor([hsv[0], 1, 1]));
    c.fillStyle = gradient;
    c.fillRect(0, 0, width, square);
    gradient = c.createLinearGradient(0, 0, 0, square);
    gradient.addColorStop(0, "rgba(0,0,0,0)");
    gradient.addColorStop(1, "#000000");
    c.fillStyle = gradient;
    c.fillRect(0, 0, width, square);
    gradient = c.createLinearGradient(0, 0, width, 0);
    for (let n = 0; n <= 6; n++) gradient.addColorStop(n / 6, hsvToColor([(n * 60) % 360, 1, 1]));
    c.fillStyle = gradient;
    c.fillRect(0, height - barHeight, width, barHeight);
    c.strokeStyle = "#FFFFFF";
    c.lineWidth = 2;
    c.beginPath();
    c.arc(hsv[1] * width, (1 - hsv[2]) * square, gapHeight * 0.7, 0, Math.PI * 2);
    c.stroke();
    c.beginPath();
    c.arc(hsv[0] / 360 * width, height - barHeight / 2, gapHeight * 0.7, 0, Math.PI * 2);
    c.stroke();
  };
  const move = (event) => {
    const box = holder.getBoundingClientRect();
    const square = box.height - (barHeight + gapHeight) * uiScale();
    const x = Math.min(1, Math.max(0, (event.clientX - box.left) / box.width));
    if (draggingHue) {
      hsv[0] = x * 359.9;
    } else {
      hsv[1] = x;
      hsv[2] = 1 - Math.min(1, Math.max(0, (event.clientY - box.top) / square));
    }
    draw();
    pick(hsvToColor(hsv));
  };
  holder.addEventListener("pointerdown", (event) => {
    holder.setPointerCapture(event.pointerId);
    const box = holder.getBoundingClientRect();
    draggingHue = event.clientY - box.top > box.height - (barHeight + gapHeight) * uiScale();
    move(event);
  });
  holder.addEventListener("pointermove", (event) => {
    if (holder.hasPointerCapture(event.pointerId)) move(event);
  });
  requestAnimationFrame(draw);
  return holder;
}

// Picks by lightness as the eye sees it, as LightnessPicker on Android: every color on a row looks
// equally light. Strength runs across, from gray to the strongest a screen shows.
function lightnessPicker(pick) {
  const TURN = 2 * Math.PI;
  const PLANE = 40;
  const HUES = 64;
  let [light, chroma, hue] = toOklch(color);
  hue = (hue + TURN) % TURN;
  let strength = Math.min(1, chroma / Math.max(mostChroma(light, hue), 0.001));
  const picture = (width, height, at) => {
    const surface = h("canvas", { width, height });
    const image = new ImageData(width, height);
    for (let i = 0; i < width * height; i++) image.data.set([...hexToRgb(at(i % width, Math.floor(i / width))).map((v) => v * 255), 255], i * 4);
    surface.getContext("2d").putImageData(image, 0, 0);
    return surface;
  };
  const fillPlane = () => {
    const most = Array.from({ length: PLANE }, (_, y) => mostChroma(1 - (y + 0.5) / PLANE, hue));
    return picture(PLANE, PLANE, (x, y) => fromOklch(1 - (y + 0.5) / PLANE, most[y] * x / (PLANE - 1), hue));
  };
  let plane = fillPlane();
  const hues = picture(HUES, 1, (x) => fromOklch(0.74, 0.13, x * TURN / (HUES - 1)));
  const element = h("canvas", { ariaLabel: "Color picker" });
  const holder = h("div", { className: "picker" }, element);
  const barHeight = 28;
  const gapHeight = 12;
  let draggingHue = false;
  const draw = () => {
    const width = holder.clientWidth;
    const height = holder.clientHeight;
    if (!width) return;
    element.width = width * pixelRatio();
    element.height = height * pixelRatio();
    const c = element.getContext("2d");
    c.scale(pixelRatio(), pixelRatio());
    c.imageSmoothingQuality = "high";
    const square = height - barHeight - gapHeight;
    c.drawImage(plane, 0, 0, width, square);
    c.drawImage(hues, 0, height - barHeight, width, barHeight);
    c.lineWidth = 2;
    const ring = (x, y, tint) => {
      c.strokeStyle = tint;
      c.beginPath();
      c.arc(x, y, gapHeight * 0.7, 0, TURN);
      c.stroke();
    };
    ring(strength * width, (1 - light) * square, light > 0.7 ? "#000000" : "#FFFFFF");
    ring(hue / TURN * width, height - barHeight / 2, "#FFFFFF");
  };
  const move = (event) => {
    const box = holder.getBoundingClientRect();
    const square = box.height - (barHeight + gapHeight) * uiScale();
    const x = Math.min(1, Math.max(0, (event.clientX - box.left) / box.width));
    if (draggingHue) {
      hue = x * TURN * 0.999;
      plane = fillPlane();
    } else {
      strength = x;
      light = 1 - Math.min(1, Math.max(0, (event.clientY - box.top) / square));
    }
    draw();
    pick(fromOklch(light, strength * mostChroma(light, hue), hue));
  };
  holder.addEventListener("pointerdown", (event) => {
    holder.setPointerCapture(event.pointerId);
    const box = holder.getBoundingClientRect();
    draggingHue = event.clientY - box.top > box.height - (barHeight + gapHeight) * uiScale();
    move(event);
  });
  holder.addEventListener("pointermove", (event) => {
    if (holder.hasPointerCapture(event.pointerId)) move(event);
  });
  requestAnimationFrame(draw);
  return holder;
}

// --- 3x3 matrices, row-major like android.graphics.Matrix ---------------------------------------

const IDENTITY = [1, 0, 0, 0, 1, 0, 0, 0, 1];

function multiply3(a, b) {
  const out = new Array(9);
  for (let row = 0; row < 3; row++) {
    for (let column = 0; column < 3; column++) {
      out[row * 3 + column] = a[row * 3] * b[column] + a[row * 3 + 1] * b[3 + column] + a[row * 3 + 2] * b[6 + column];
    }
  }
  return out;
}

function invert3(m) {
  const [a, b, c, d, e, f, g, h2, i] = m;
  const A = e * i - f * h2;
  const B = -(d * i - f * g);
  const C = d * h2 - e * g;
  const det = a * A + b * B + c * C;
  if (Math.abs(det) < 1e-12) return null;
  return [A / det, -(b * i - c * h2) / det, (b * f - c * e) / det,
    B / det, (a * i - c * g) / det, -(a * f - c * d) / det,
    C / det, -(a * h2 - b * g) / det, (a * e - b * d) / det];
}

function mapPoint(m, x, y) {
  const w = m[6] * x + m[7] * y + m[8];
  return [(m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w];
}

function viewMatrix() {
  const [a, b, c, d] = viewLinear();
  return [a, b, panX, c, d, panY, 0, 0, 1];
}
const translate3 = (x, y) => [1, 0, x, 0, 1, y, 0, 0, 1];
const scaleAround = (s, x, y) => [s, 0, x - s * x, 0, s, y - s * y, 0, 0, 1];
function rotateAround(angle, x, y) {
  const c = Math.cos(angle);
  const s = Math.sin(angle);
  return [c, -s, x - c * x + s * y, s, c, y - s * x - c * y, 0, 0, 1];
}

// The matrix that maps four points onto four others, as Matrix.setPolyToPoly() does.
function polyToPoly(src, dst) {
  const rows = [];
  const values = [];
  for (let i = 0; i < 4; i++) {
    const [x, y] = [src[i * 2], src[i * 2 + 1]];
    const [u, v] = [dst[i * 2], dst[i * 2 + 1]];
    rows.push([x, y, 1, 0, 0, 0, -u * x, -u * y]);
    values.push(u);
    rows.push([0, 0, 0, x, y, 1, -v * x, -v * y]);
    values.push(v);
  }
  // Gaussian elimination with partial pivoting.
  for (let col = 0; col < 8; col++) {
    let pivot = col;
    for (let r = col + 1; r < 8; r++) if (Math.abs(rows[r][col]) > Math.abs(rows[pivot][col])) pivot = r;
    if (Math.abs(rows[pivot][col]) < 1e-12) return null;
    [rows[col], rows[pivot]] = [rows[pivot], rows[col]];
    [values[col], values[pivot]] = [values[pivot], values[col]];
    for (let r = 0; r < 8; r++) {
      if (r === col) continue;
      const factor = rows[r][col] / rows[col][col];
      for (let c = col; c < 8; c++) rows[r][c] -= factor * rows[col][c];
      values[r] -= factor * values[col];
    }
  }
  const h8 = values.map((value, i) => value / rows[i][i]);
  return [h8[0], h8[1], h8[2], h8[3], h8[4], h8[5], h8[6], h8[7], 1];
}

// --- Transform, as CanvasView's transform mode and MainActivity.startTransform() ------------------

const TEXT_FIND_WIDTH = 512;
let transforming = false;
let transformLayer = 0;
let layerMatrix = IDENTITY;
let transformCorners = null;
let distorting = false;
const transformTouches = new Map();
let transformGesture = null;
const transformBar = h("div", { className: "tool-bar", hidden: true });
const handleLayer = h("div", { className: "handles" });
studioView.append(transformBar, handleLayer);

function publishTransform() {
  engine.HEAPF32.set(layerMatrix, pointsOffset);
  engine._cap_set_layer_transform(transformLayer);
  queueCompose();
  moveTransformHandles();
}

function startTransform() {
  if (onAdjustment()) return;
  const layer = activeLayer();
  if (!layer) return;
  closePanel();
  setEditingMask(false);
  transforming = true;
  transformLayer = layer.id;
  layerMatrix = IDENTITY;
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
    h("button", { className: "chip-dark on", onClick: () => finishTransform(true) }, "Done")));
  transformBar.hidden = false;
  say("Drag to move. Drag a corner to resize. Pinch to rotate.");
  showTransformHandles(layer.id);
}

// --- Warp, as on Android: a 4 by 4 grid over the layer's drawing bends it smoothly -----------

let warpValues = null;  // The box, left, top, right, bottom, then 16 points, while warping.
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
  const right = Math.min(canvasWidth, x1 + margin);
  const bottom = Math.min(canvasHeight, y1 + margin);
  warpValues = [left, top, right, bottom];
  for (let row = 0; row < 4; row++) {
    for (let column = 0; column < 4; column++) warpValues.push(left + (right - left) * column / 3, top + (bottom - top) * row / 3);
  }
  engine._cap_begin_liquify(layer.id);
  pushWarp();
  transformBar.replaceChildren(h("div", { className: "pill-bar" },
    h("span", { className: "small" }, "Drag the points to bend the layer"),
    h("button", { className: "chip-dark", onClick: () => finishWarp(false) }, "Cancel"),
    h("button", { className: "chip-dark on", onClick: () => finishWarp(true) }, "Done")));
  transformBar.hidden = false;
  guideTouch = warpTouch;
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

function drawWarp(c) {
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
  guideTouch = null;
  transformBar.hidden = true;
  queueCompose();
  drawOverlay();
}

function finishTransform(keep) {
  if (!transforming) return;
  transforming = false;
  if (keep) {
    engine.HEAPF32.set(layerMatrix, pointsOffset);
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
  const height = Math.max(1, Math.floor(width * doc.height / doc.width));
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
  const scale = doc.width / width;
  transformCorners = [left * scale, top * scale, right * scale, top * scale, right * scale, bottom * scale, left * scale, bottom * scale];
  handleLayer.replaceChildren(...[0, 1, 2, 3].map((corner) => transformHandle(corner)));
  moveTransformHandles();
}

function transformedToScreen(x, y) {
  const [lx, ly] = mapPoint(layerMatrix, x, y);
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

function moveTransformHandles() {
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
  layerMatrix = multiply3(inverse, multiply3(change, multiply3(view, layerMatrix)));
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
  layerMatrix = bent;
  publishTransform();
}

// One pointer moves the layer; two pinch, turn, and move it together.
function transformPointer(event, type) {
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

// --- Liquify, as MainActivity.startLiquify() ------------------------------------------------------

const LIQUIFY_TOOLS = ["Push", "Grow", "Shrink", "Restore"];
let liquifying = false;
let liquifyTool = 0;
let liquifyStrength = 0.5;
let liquifyPointer = -1;
let liquifyLast = [0, 0];
let liquifyRing = null;

function startLiquify() {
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
      h("button", { className: "chip-dark on", onClick: () => finishLiquify(true) }, "Done")));
  };
  build();
  transformBar.hidden = false;
  say("Push the image with your pen. Your size slider sets the brush.", true);
  queueCompose();
}

function finishLiquify(keep) {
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
function showLiquifyRing(event) {
  liquifyRing = [event.clientX * dpr, event.clientY * dpr, settingsFor(brush).diameter / 2 * zoom];
  drawOverlay();
}

function liquifyPointerEvent(event, type) {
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
    engine._cap_liquify_dab(liquifyLast[0], liquifyLast[1], sx, sy, settingsFor(brush).diameter / 2, strength, liquifyTool);
    liquifyLast = [sx, sy];
  }
  queueCompose();
}

// --- Adjust and filters, as MainActivity.adjustPanel() and filterPanel() ---------------------------

// As FILTERS in Model.kt. A slider is [label, low, high, start, unit]; see filterValueText for units.
const FILTERS = [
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
// Hue and saturation as a layer. On a layer's own paint, the Adjust panel does this.
const HUE_KIND = {
  label: "Hue", id: 25, icon: "fx_hue", about: "Turns, strengthens, or lightens every color.",
  sliders: [["Hue", -0.5, 0.5, 0, "hue"], ["Saturation", 0, 2, 1, "times"], ["Brightness", -0.5, 0.5, 0, "signed"]],
};
// The filters that can be a layer of their own: the ones that change color a pixel at a time.
const ADJUSTMENT_KINDS = [HUE_KIND, ...[9, 6, 10, 11, 5, 7, 21].map((id) => FILTERS.find((kind) => kind.id === id))];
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
function curveTable(points) {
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
function curvesEditor(pointsOf = () => curves[curveChannel], lineColor = () => CURVE_COLORS[curveChannel], changed = pushFilter, side = 272) {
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
let filter = FILTERS[0];
let filterGroup = 0;
let filterValues = startValues(filter);
let touchBeforeFilter = null;  // Whatever followed touches before the filters opened.

function startValues(kind) {
  const values = new Array(FILTER_VALUES).fill(0);
  kind.sliders.forEach(([, , , start], index) => { values[index] = start; });
  return values;
}

// Moves a filter's lamp, or whatever else it places, with one finger while its panel is open.
function filterTouch(event, phase) {
  const place = filterPlace(filter);
  if (panelKey !== "filter" || place < 0) return touchBeforeFilter?.(event, phase) ?? false;
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  filterValues[place] = Math.min(1, Math.max(0, toCanvasX(x, y) / canvasWidth));
  filterValues[place + 1] = Math.min(1, Math.max(0, toCanvasY(x, y) / canvasHeight));
  pushFilter();
  return true;
}

function stopPlacingFilter() {
  if (guideTouch === filterTouch) guideTouch = touchBeforeFilter;
  touchBeforeFilter = null;
}

function pushAdjustment() {
  engine.HEAPF32.set(adjustment, pointsOffset);
  engine._cap_set_adjustment(1);
  queueCompose();
}

function adjustPanel() {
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
      panelKey = "";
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
  if (filter.id === CURVES_FILTER) pushCurves();
  engine.HEAPF32.set(engineFilterValues(filter, filterValues), pointsOffset);
  // The light filter reads its color slot as a switch: shading alone, for its own layer.
  const rgb = filter.id === LIGHT_FILTER ? [0, shadeOnly ? 1 : 0, 0] : hexToRgb(color);
  engine._cap_set_filter(shown ? 1 : 0, filter.id, rgb[0], rgb[1], rgb[2]);
  queueCompose();
}

function chooseFilter(kind) {
  if (kind.id === CURVES_FILTER) {
    curves = CURVE_CHANNELS.map(straightCurve);
    curveChannel = 0;
  }
  filter = kind;
  filterGroup = Math.max(0, FILTER_GROUPS.findIndex(([, ids]) => ids.includes(kind.id)));
  filterValues = startValues(kind);
  pushFilter();
  rerender();
}

function openFilters() {
  if (activeLayer()?.adjust) return openAdjustment();
  setEditingMask(false);
  closePanel();
  chooseFilter(filter);
  touchBeforeFilter = guideTouch;
  guideTouch = filterTouch;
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
  const colors = [...new Set([current, color, ...recentColors].map((it) => it.toUpperCase()))].slice(0, 8);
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
  const tile = (kind) => h("button", { className: kind === filter ? "icon-tile on" : "icon-tile", ariaLabel: kind.label, onClick: () => chooseFilter(kind) },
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
    gap(h("div", { className: "small" }, filter.about)));
  if (filter.id === CURVES_FILTER) {
    body.append(
      gap(segmented(CURVE_CHANNELS, curveChannel, (index) => {
        curveChannel = index;
        rerender();
      })),
      gap(curvesEditor()));
  }
  const place = filterPlace(filter);
  filter.sliders.forEach((slider, index) => {
    // Its place on the canvas is set by dragging there, so those two need no sliders.
    if (place >= 0 && (index === place || index === place + 1)) return;
    body.append(filterSlider(slider, index, filterValues, pushFilter));
  });
  if (filter.usesColor) {
    body.append(gap(h("div", { className: "small" }, "Color")), gap(colorRow(color, (value) => {
      setColor(value);
      pushFilter();
      rerender();
    })));
  }
  body.append(gap(h("div", { className: "chips" },
    compareChip("Hold to see the layer without the filter", (shown) => pushFilter(shown)),
    smallChip("Reset", false, () => chooseFilter(filter)),
    h("span", { className: "grow" }),
    smallChip("Cancel", false, () => closePanel()),
    smallChip("Apply", true, () => {
      panelKey = "";
      panel.hidden = true;
      stopPlacingFilter();
      commitFilter();
    }))));
  return body;
}

function commitFilter() {
  if (filter.id === LIGHT_FILTER) return commitLight();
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

// --- Adjustment layers, as in MainActivity ---------------------------------------------------------

const startAdjustment = (kind, tint) => ({
  kind: kind.id, values: kind.sliders.map(([, , , start]) => start), color: tint,
  curves: kind.id === CURVES_FILTER ? CURVE_CHANNELS.map(straightCurve) : [],
});

// Adds a layer that recolors everything below it and stays editable. A selection limits where it
// shows, as with masks: its own paint hides it.
function addAdjustment(kind = HUE_KIND) {
  if (layerSlots() >= maxLayers) return sayFull();
  setEditingMask(false);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  engine._cap_hide_outside_selection(id);
  engine._cap_clear_selection();
  markSelection(false);
  editLayers(() => {
    const active = activeLayer();
    const index = layers().indexOf(active) + 1;
    layers().splice(index, 0, { ...newLayer(id, tr(kind.label)), group: active?.group || 0, adjust: startAdjustment(kind, colorInt(color)) });
    doc.manifest.activeLayer = id;
  });
  openAdjustment();
}

function openAdjustment() {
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
function onAdjustment() {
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
function pushLayerAdjustment(layer) {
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
function readAdjustedLayer(id, width, height, clipped) {
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_adjusted_layer(id, width, height, clipped ? 1 : 0, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

// --- Figure guide, as MainActivity's figure guide --------------------------------------------------

let figureFace = false;
let figureLandmarks = true;
let guideTouch = null;  // While a guide is edited, it's offered each touch on the canvas first.
let guidePointer = -1;
let draggedPoint = -1;
let dragSpot = [0, 0];

const bodyPlaced = () => (doc?.manifest.body || []).length === BODY_JOINTS * 2;
const facePlaced = () => (doc?.manifest.face || []).length === FACE_POINTS * 2;
const figureShown = () => bodyPlaced() || facePlaced();
const figureKept = () => localStorage.getItem("figureKeep") === "on";

function figureNotes() {
  if (figureFace) return facePlaced() ? analyzeFace(doc.manifest.face) : [];
  return bodyPlaced() ? analyzeBody(doc.manifest.body) : [];
}

function drawFigure(c) {
  const editing = panelKey === "figure";
  // Shown while it's being edited; while drawing, only if you asked to keep it.
  if (!figureShown() || !(editing || (figureKept() && panelKey !== "model"))) return;
  drawFigureGuide(c, {
    body: bodyPlaced() ? doc.manifest.body : null,
    face: facePlaced() ? doc.manifest.face : null,
    showFace: figureFace,
    flagged: new Set(editing ? figureNotes().filter((it) => it.warning).flatMap((it) => it.joints) : []),
    landmarks: figureLandmarks && editing,
    editing,
  }, canvasToScreen, dpr * uiScale(), (text) => tr(text));
}

function placeFigureIfMissing() {
  if (figureFace && !facePlaced()) {
    doc.manifest.face = defaultFace(canvasWidth, canvasHeight);
    markUnsaved();
  }
  if (!figureFace && !bodyPlaced()) {
    doc.manifest.body = defaultBody(canvasWidth, canvasHeight);
    markUnsaved();
  }
}

function openFigureGuide(face = figureFace) {
  figureFace = face;
  placeFigureIfMissing();
  showPanel("figure", figurePanel);
  guideTouch = figureTouch;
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
      if (figureFace) doc.manifest.face = [];
      else doc.manifest.body = [];
      markUnsaved();
      closePanel();
    }),
    h("span", { className: "grow" }),
    smallChip("Done", true, () => closePanel()))));
  return body;
}

function insideFace([x, y]) {
  if (!facePlaced()) return false;
  const [down, across] = facePlace([...doc.manifest.face, x, y], FACE_POINTS);
  return down >= 0 && down <= 1 && Math.abs(across) < 0.37;
}

function figurePointAt(screenX, screenY) {
  const points = figureFace ? doc.manifest.face : doc.manifest.body;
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
    if (hit >= 0) draggedPoint = hit;
    else if (figureFace && insideFace(spot)) draggedPoint = FACE_POINTS;
    else return false;
    dragSpot = spot;
    return true;
  }
  if (phase === "move") {
    if (draggedPoint < 0) return true;
    const dx = spot[0] - dragSpot[0];
    const dy = spot[1] - dragSpot[1];
    dragSpot = spot;
    if (figureFace) {
      const points = doc.manifest.face;
      for (let index = 0; index < FACE_POINTS; index++) {
        if (draggedPoint === FACE_POINTS || draggedPoint === index) {
          points[index * 2] += dx;
          points[index * 2 + 1] += dy;
        }
      }
    } else {
      moveJoint(doc.manifest.body, draggedPoint, dx, dy);
    }
    drawOverlay();
    return true;
  }
  if (draggedPoint >= 0) {
    draggedPoint = -1;
    markUnsaved();
    rerender();
    drawOverlay();
  }
  return true;
}

// --- 3D model, as MainActivity's 3D panel ------------------------------------------------------

const MODEL_PREVIEW_SIZE = 1024;
const MODEL_DRAG_PREVIEW_SIZE = 480;
let modelDragging = false;
let modelLayer = 0;
let modelLive = false;
let modelTouching = false;
let modelSettle = 0;
const MODEL_SETTLE_MS = 300;
let modelRendered = [0, 0];
// Each shape's number in model3d.h, its icon, and its name.
const MODEL_SHAPES = [
  [0, "figure", "Figure"], [1, "head", "Head"], [6, "hand", "Hand"], [2, "cube", "Box"],
  [3, "sphere", "Sphere"], [4, "cylinder", "Cylinder"], [7, "cone", "Cone"], [5, "model_file", "Your model"],
];
// How tall a shape starts out, as a share of the canvas.
const modelShare = (shape) => (shape === 0 ? 0.85 : shape === 1 || shape === 6 ? 0.55 : 0.45);
let modelBody = 0;  // Whose body the figure, head, and hand are, 0 a woman's or 1 a man's.
let modelHand = 0;
let modelShape = 0;
let modelPose = 0;
let modelMoving = false;
// Yaw, pitch, lens, center x, center y, size, light direction, light height, style.
const modelView = [0, 0, 0, 0, 0, 0, 0, 0, 0];
const modelCanvas = document.createElement("canvas");
let modelScale = 1;
let modelShown = false;
let modelQueued = false;
const modelPicker = h("input", { type: "file", accept: ".obj", hidden: true, onChange: (event) => importModel(event.target.files[0]) });
document.body.append(modelPicker);

function resetModelView() {
  modelView.splice(0, 9, 0.4, 0.12, 0.35, canvasWidth / 2, canvasHeight / 2, canvasHeight * modelShare(modelShape), 2.36, 0.6, 0);
}

function applyPose(pose = MANNEQUIN_POSES[Math.max(0, modelPose)][1]) {
  engine.HEAPF32.set(pose, pointsOffset);
  engine._cap_model_pose();
}

// Takes the figure guide's pose and place, or the face guide's turn and place.
function matchGuide() {
  if (modelShape === 0 && bodyPlaced()) {
    const points = doc.manifest.body;
    applyPose(liftBody(points));
    const head = Math.hypot(points[2] - points[0], points[3] - points[1]);
    const xs = points.filter((_, i) => i % 2 === 0);
    const ys = points.filter((_, i) => i % 2 === 1);
    modelView[0] = 0;
    modelView[1] = 0;
    modelView[3] = (Math.min(...xs) + Math.max(...xs)) / 2;
    modelView[4] = (Math.min(...ys) + Math.max(...ys)) / 2 + head * 0.05;
    modelView[5] = head * 7.6;
  } else if (modelShape === 1 && facePlaced()) {
    const points = doc.manifest.face;
    const [yaw, pitch] = faceTurn(points);
    const length = Math.hypot(points[2] - points[0], points[3] - points[1]);
    modelView[0] = yaw;
    modelView[1] = pitch;
    modelView[3] = (points[0] + points[2]) / 2;
    modelView[4] = (points[1] + points[3]) / 2 + length * 0.19;
    modelView[5] = length * 1.38;
  } else {
    applyPose();
  }
}

function openModel(shape = modelShape, match = false) {
  endPoses(true);  // Both draw with the one 3D model.
  setEditingMask(false);
  modelShape = shape;
  if (modelView[5] === 0) resetModelView();
  engine._cap_model_shape(shape);
  engine._cap_model_body(modelBody, modelHand);
  if (match) matchGuide();
  else applyPose();
  if (!ensureModelLayer()) return;
  showPanel("model", modelPanel);
  guideTouch = modelTouch;
  modelShown = true;
  drawModelLayer();
}

// The model lives on a layer of its own: the one it was drawn on when that's the active layer, or a new one.
function ensureModelLayer() {
  if (modelLayer && activeLayer()?.id === modelLayer) return true;
  const before = activeLayer()?.id;
  addLayer({ name: tr("3D model") });
  const layer = activeLayer();
  if (!layer || layer.id === before) return false;
  modelLayer = layer.id;
  refreshLayers();
  return true;
}

// While a finger or slider moves the model, a light preview floats over the canvas and the layer
// waits empty; once it settles, the model is drawn into its layer at full size.
function changeModel(now = false) {
  clearTimeout(modelSettle);
  if (now) return drawModelLayer();
  if (!modelLive) {
    modelLive = true;
    engine._cap_clear_layer_pixels(modelLayer);
    // Without a new frame, the figure would also stay on screen where it was.
    queueCompose();
  }
  modelDragging = true;
  showModelPreview();
  if (!modelTouching) modelSettle = setTimeout(drawModelLayer, MODEL_SETTLE_MS);
}

function drawModelLayer() {
  clearTimeout(modelSettle);
  if (!modelLayer || !layerById(modelLayer)) return;
  engine.HEAPF32.set(modelView, pointsOffset);
  engine._cap_model_place(modelLayer, 1);
  modelLive = false;
  modelDragging = false;
  markUnsaved();
  queueCompose();
  drawOverlay();
  refreshLayers();
}

function modelPanel() {
  const tile = ([shape, icon, title]) => h("button", {
    className: shape === modelShape ? "icon-tile on" : "icon-tile", ariaLabel: title,
    onClick: () => {
      if (shape === 5) {
        modelPicker.value = "";
        modelPicker.click();
        return;
      }
      if (modelShare(modelShape) !== modelShare(shape)) modelView[5] = canvasHeight * modelShare(shape);
      modelShape = shape;
      engine._cap_model_shape(shape);
      changeModel(true);
      rerender();
    },
  }, svg(icon), h("span", {}, title));
  const applyBody = () => {
    engine._cap_model_body(modelBody, modelHand);
    changeModel(true);
    rerender();
  };
  // Small pictures cut out of one sheet, with a column for each and a row for each body.
  const pictures = (sheet, names, selected, pick) => gap(h("div", { className: "model-pictures", style: { gridTemplateColumns: `repeat(${Math.min(7, names.length)}, 1fr)` } },
    names.map((name, index) => h("button", {
      className: index === selected ? "on" : "", ariaLabel: name, title: name, onClick: () => pick(index),
    }, h("span", { style: {
      backgroundImage: `url(${sheet})`, backgroundSize: `${names.length * 100}% 200%`,
      backgroundPosition: `${index / (names.length - 1) * 100}% ${modelBody * 100}%`,
    } })))));
  const slider = (name, index, low, high) => toolSlider(name, Math.min(100, Math.max(0, Math.round((modelView[index] - low) / (high - low) * 100))), (value) => {
    modelView[index] = low + (high - low) * value / 100;
    changeModel();
  });
  const body = h("div", { className: "column" },
    h("div", { className: "title" }, "3D model"),
    gap(h("div", { className: "tile-grid" }, MODEL_SHAPES.map(tile))),
    [0, 1, 6].includes(modelShape) && gap(segmented(["Woman", "Man"], modelBody, (index) => {
      modelBody = index;
      applyBody();
    })));
  if (modelShape === 0) {
    body.append(pictures("model_poses.png", MANNEQUIN_POSES.map(([name]) => name), modelPose, (index) => {
      modelPose = index;
      applyPose();
      changeModel(true);
      rerender();
    }));
    if (bodyPlaced()) {
      body.append(gap(h("div", { className: "chips" }, smallChip("Match my figure guide", false, () => {
        modelPose = -1;
        matchGuide();
        changeModel(true);
        rerender();
      }))));
    }
  }
  if (modelShape === 6) {
    body.append(pictures("model_hands.png", HAND_POSES, modelHand, (index) => {
      modelHand = index;
      applyBody();
    }));
  }
  if (modelShape === 1 && facePlaced()) {
    body.append(gap(h("div", { className: "chips" }, smallChip("Match my face guide", false, () => {
      matchGuide();
      changeModel(true);
    }))));
  }
  body.append(
    gap(h("div", { className: "small" }, modelMoving ? "Drag on the canvas to move it." : "Drag on the canvas to turn it.")),
    gap(segmented(["Turn", "Move"], modelMoving ? 1 : 0, (index) => {
      modelMoving = index === 1;
      rerender();
    })),
    h("div", { className: "slider-pair" }, slider("Size", 5, canvasHeight * 0.1, canvasHeight * 1.6), slider("Perspective", 2, 0, 1)),
    h("div", { className: "slider-pair" }, slider("Light from", 6, 0, Math.PI * 2), slider("Light height", 7, 0.1, 1.45)),
    gap(segmented(["Shaded", "Lines"], modelView[8], (index) => {
      modelView[8] = index;
      changeModel(true);
      rerender();
    })),
    gap(h("div", { className: "chips" },
      smallChip("Remove", false, () => {
        const layer = layerById(modelLayer);
        modelLayer = 0;
        closePanel();
        if (layer) deleteLayer(layer);
      }),
      h("span", { className: "grow" }),
      smallChip("Done", true, () => placeModel()))));
  return body;
}

// Turns or moves the model with one finger while its panel is open.
function modelTouch(event, phase) {
  const x = event.clientX * dpr;
  const y = event.clientY * dpr;
  if (phase === "move") {
    const dx = x - dragSpot[0];
    const dy = y - dragSpot[1];
    if (modelMoving) {
      modelView[3] += dx / zoom;
      modelView[4] += dy / zoom;
    } else {
      modelView[0] += dx * 0.01 / dpr;
      modelView[1] = Math.min(1.5, Math.max(-1.5, modelView[1] + dy * 0.01 / dpr));
    }
    changeModel();
    if (modelMoving) drawOverlay();
  }
  if (phase === "down") modelTouching = true;
  if (phase === "up") {
    modelTouching = false;
    changeModel(true);
  }
  dragSpot = [x, y];
  return true;
}

// The 3D scene as it stands, drawn with a view into an image.
function modelImage(view, width, height) {
  engine.HEAPF32.set(view, pointsOffset);
  const address = engine._cap_model_render(width, height);
  const premultiplied = engine.HEAPU8.subarray(address, address + width * height * 4);
  const image = new ImageData(width, height);
  // Canvas images take straight alpha.
  for (let i = 0; i < premultiplied.length; i += 4) {
    const alpha = premultiplied[i + 3];
    if (alpha === 0) continue;
    const lift = 255 / alpha;
    image.data[i] = premultiplied[i] * lift;
    image.data[i + 1] = premultiplied[i + 1] * lift;
    image.data[i + 2] = premultiplied[i + 2] * lift;
    image.data[i + 3] = alpha;
  }
  return image;
}

// Draws a small preview once a frame at most; the overlay places it on the canvas.
function showModelPreview() {
  if (modelQueued) return;
  modelQueued = true;
  requestAnimationFrame(() => {
    modelQueued = false;
    if (panelKey !== "model") return;
    // Lighter while dragging, so it keeps up with the finger.
    modelScale = Math.min(1, (modelDragging ? MODEL_DRAG_PREVIEW_SIZE : MODEL_PREVIEW_SIZE) / Math.max(canvasWidth, canvasHeight));
    modelRendered = [modelView[3], modelView[4]];
    const width = Math.round(canvasWidth * modelScale);
    const height = Math.round(canvasHeight * modelScale);
    const view = modelView.map((value, index) => (index >= 3 && index <= 5 ? value * modelScale : value));
    const image = modelImage(view, width, height);
    modelCanvas.width = width;
    modelCanvas.height = height;
    modelCanvas.getContext("2d").putImageData(image, 0, 0);
    drawOverlay();
  });
}

function drawModel(c) {
  if (!modelShown || !modelLive || panelKey !== "model" || !modelCanvas.width) return;
  const [a, b, cc, d] = viewLinear();
  c.save();
  c.setTransform(a, cc, b, d, panX, panY);
  // The last frame slides to wherever the model has moved since it was drawn.
  c.translate(modelView[3] - modelRendered[0], modelView[4] - modelRendered[1]);
  c.scale(1 / modelScale, 1 / modelScale);
  c.imageSmoothingEnabled = true;
  c.drawImage(modelCanvas, 0, 0);
  c.restore();
}

function hideModel() {
  guideTouch = null;
  modelTouching = false;
  // A model still moving lands where it is.
  if (modelLive) drawModelLayer();
  modelShown = false;
}

// Leaves the model on its layer. Opening 3D again with that layer active keeps editing it.
function placeModel() {
  closePanel();
}

async function importModel(file) {
  if (!file) return;
  const bytes = new Uint8Array(await file.arrayBuffer());
  const address = engine._malloc(bytes.length + 1);
  engine.HEAPU8.set(bytes, address);
  const loaded = engine._cap_model_load_obj(address, bytes.length) === 1;
  engine._free(address);
  if (!loaded) {
    say("Couldn't read this model. Pick an .obj file.");
    return;
  }
  modelShape = 5;
  if (modelView[5] === 0) resetModelView();
  modelView[5] = canvasHeight * 0.6;
  if (panelKey === "model") {
    changeModel(true);
    rerender();
  } else {
    openModel(5);
  }
}

// --- Actions, as MainActivity.actionsPanel() -----------------------------------------------------

const FINISH_NOTE_DELAY_MS = 3500;
let penButtonAction = loadPreference("penButton", 0);  // 0 picks a color, 1 erases, 2 undoes.
let variationFamily = [];

const actionRow = (icon, title, detail, click) => h("button", { className: "action-row", onClick: click },
  svg(icon), h("div", { className: "text" }, h("div", {}, title), detail && h("div", { className: "detail" }, detail)));

// The artwork itself: its name, variations, size, and history.
function artworkPanel() {
  const row = actionRow;
  const body = h("div", { className: "column" },
    h("div", { className: "title" }, doc.manifest.name),
    h("div", { className: "small" }, `${doc.width} x ${doc.height} pixels · ${layerSlots()} of ${maxLayers} layers`),
    gap(row("rename", "Rename artwork", null, () => {
      closePanel();
      askSheet("Rename artwork", doc.manifest.name, (name) => {
        doc.manifest.name = name;
        markUnsaved();
      });
    })),
    gap(h("div", { className: "caption" }, "Variations")),
    gap(row("duplicate", "Make a variation", "Try another version, keeping this one", () => makeVariation())));
  if (variationFamily.length > 1) {
    body.append(gap(h("div", { className: "variation-grid" }, variationFamily.map((art) => {
      const image = h("img", { className: art.id === doc.id ? "variation-thumb on" : "variation-thumb", alt: `${art.name} preview` });
      store.imageUrl(art.id, false).then((url) => { if (url) image.src = url; });
      return h("button", { className: "variation-cell", onClick: () => { if (art.id !== doc.id) openVariation(art.id); } },
        image, h("span", { className: "small", translate: false }, art.name));
    }))));
  }
  body.append(
    gap(row("transform", "Canvas size", "Crop, extend, or scale, as a new variation", () => showCanvasSize())),
    gap(row("actions", "History", "Step back through your strokes and changes", () => { closePanel(); showPanel("history", historyPanel); })),
    gap(row("duplicate", "Earlier versions", "How this artwork looked in past sittings", () => { closePanel(); showPanel("versions", versionsPanel); })));
  if (doc && !doc.warmup) {
    store.variations(doc.id).then((family) => {
      const changed = family.map((art) => art.id).join() !== variationFamily.map((art) => art.id).join();
      variationFamily = family;
      if (changed && panelKey === "artwork") rerender();
    }).catch(() => {});
  }
  return body;
}

function createPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Create"),
    gap(row("text", "Add text", "Label a design sheet", () => {
      closePanel();
      askForText();
    })),
    gap(row("copy", "Make a sticker", "Add a die-cut border around your drawing", () => openStickerPanel())),
    gap(row("palette", "Color variants", "Try this design in new colors", () => {
      closePanel();
      showPanel("variants", variantsPanel);
    })),
    gap(row("video", doc.manifest.animation ? "Stop animating" : "Animate", "Each layer becomes a frame", () => {
      closePanel();
      setAnimation(!doc.manifest.animation);
    })));
}

function studyPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Study"),
    gap(row("figure", "Figure guide", "Place a body or face and check its proportions", () => {
      closePanel();
      openFigureGuide();
    })),
    gap(row("cube", "3D model", "Turn a figure, head, or shape to draw from", () => {
      closePanel();
      openModel();
    })),
    gap(row("timer", "Pose session", "Draw a new pose each time the clock runs out", () => {
      closePanel();
      showPanel("poses", posesPanel);
    })),
    gap(h("div", { className: "small" }, "Start with layers")),
    gap(row("head", "Character", "Sketch, line art, flat colors, shadows, and lights", () => addSetup("Character", CHARACTER_LAYERS))),
    gap(row("landscape", "Environment", "Near, middle, far, and sky, with a perspective guide", () => {
      if (addSetup("Environment", ENVIRONMENT_LAYERS) && !(doc.manifest.perspective || []).length) setPerspectiveCount(2);
    })));
}

// Layers for a character and for a place, from the bottom up: name, blend, opacity, and whether each
// clips to the one below.
const CHARACTER_LAYERS = [
  ["Flat colors"], ["Shadows", "Multiply", 0.7, true], ["Lights", "Soft light", 0.9, true], ["Line art"], ["Sketch", "Normal", 0.4],
];
const ENVIRONMENT_LAYERS = [["Sky"], ["Far"], ["Middle"], ["Near"], ["Glow", "Screen", 0.8], ["Sketch", "Normal", 0.4]];

// Adds a group of named layers above the active one, ready to sketch on. One undo takes them all back.
function addSetup(name, setup) {
  if (layerSlots() + setup.length > maxLayers) {
    sayFull();
    return false;
  }
  closePanel();
  setEditingMask(false);
  const ids = setup.map(() => doc.manifest.nextLayerId++);
  for (const id of ids) {
    engineLayers.add(id);
    engine._cap_create_layer(id);
  }
  editLayers(() => {
    // Above the active layer's whole group, so the new group doesn't split it.
    const active = activeLayer();
    const index = layers().findLastIndex((it) => it.id === active?.id || (active?.group && it.group === active.group)) + 1;
    const group = doc.manifest.nextGroupId++;
    groupsOf().push({ id: group, name: tr(name), visible: true, opacity: 1, collapsed: false });
    layers().splice(index, 0, ...setup.map(([title, blend = "Normal", opacity = 1, clip = false], i) => (
      { ...newLayer(ids[i], tr(title)), blend: BLEND_MODES.indexOf(blend), opacity, clip, group })));
    doc.manifest.activeLayer = ids.at(-1);
  });
  refreshLayers();
  say("Layers ready. You're on Sketch.");
  return true;
}

// --- Pose sessions, as MainActivity's ------------------------------------------------------------

const POSE_SIZE = 440;
const POSE_TICK_MS = 200;
const POSE_TIMES = [30, 60, 120, 300];
let poseSubject = 0;
let poseSeconds = 60;
let poseLayers = true;
let poseSession = null;
let poseWindow = null;  // Its card, picture, clock, and bar.
let poseTimer = 0;

function posesPanel() {
  const choice = (title, options, selected, pick) => [
    gap(h("div", { className: "small" }, title)),
    segmented(options, selected, (index) => {
      pick(index);
      rerender();
    }),
  ];
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Pose session"),
    gap(h("div", { className: "small" }, "A pose floats beside your canvas until its time is up, then a new one takes its place.")),
    ...choice("Draw", ["Figures", "Heads", "Hands", "Forms"], poseSubject, (index) => { poseSubject = index; }),
    ...choice("Time for each", ["30 s", "1 min", "2 min", "5 min"], POSE_TIMES.indexOf(poseSeconds), (index) => { poseSeconds = POSE_TIMES[index]; }),
    ...choice("New layer for each", ["Off", "On"], poseLayers ? 1 : 0, (index) => { poseLayers = index === 1; }),
    gap(h("div", { className: "chips" }, smallChip("Start", true, () => {
      closePanel();
      startPoses();
    }))));
}

function startPoses() {
  endPoses(true);
  poseSession = new PoseSession(poseSubject, poseSeconds);
  showPoseWindow();
  nextPose();
  poseTimer = setInterval(() => {
    // Time stands still while the page is hidden.
    if (document.hidden) return poseSession.rest();
    poseSession.tick(performance.now());
    showPoseClock();
    // The pose waits for the pen, so a stroke is never cut in two.
    if (poseSession.finished && strokePointer === -1) nextPose();
  }, POSE_TICK_MS);
}

function showPoseWindow() {
  const picture = h("canvas", { width: POSE_SIZE, height: POSE_SIZE, role: "img", ariaLabel: "Pose to draw. Drag it to move it." });
  const clock = h("span", { className: "grow", translate: false });
  const bar = h("span");
  const pause = smallChip("Pause", false, () => {
    poseSession.paused = !poseSession.paused;
    pause.textContent = tr(poseSession.paused ? "Resume" : "Pause");
  });
  const card = h("div", { className: "pose-window" },
    picture, h("div", { className: "pose-bar" }, bar),
    h("div", { className: "row" }, clock, pause,
      smallChip("Next", false, () => { if (strokePointer === -1) nextPose(); }),
      smallChip("End", false, () => endPoses())));
  let grab = null;
  picture.addEventListener("pointerdown", (event) => {
    picture.setPointerCapture(event.pointerId);
    grab = [toUi(event.clientX) - card.offsetLeft, toUi(event.clientY) - card.offsetTop];
  });
  picture.addEventListener("pointermove", (event) => {
    if (!grab || !picture.hasPointerCapture(event.pointerId)) return;
    card.style.left = `${Math.min(Math.max(0, toUi(event.clientX) - grab[0]), Math.max(0, viewWidth() - card.offsetWidth))}px`;
    card.style.top = `${Math.min(Math.max(0, toUi(event.clientY) - grab[1]), Math.max(0, viewHeight() - card.offsetHeight))}px`;
  });
  studioView.append(card);
  poseWindow = { card, picture, clock, bar };
}

function showPoseClock() {
  const left = poseSession.secondsLeft;
  poseWindow.clock.textContent = `${poseSession.count} · ${Math.floor(left / 60)}:${String(left % 60).padStart(2, "0")}`;
  poseWindow.bar.style.width = `${poseSession.share * 100}%`;
}

function nextPose() {
  const session = poseSession;
  if (!session) return;
  const layerNeeded = poseLayers && session.needsLayer;
  const pose = session.next(performance.now());
  showPoseClock();
  if (layerNeeded) {
    if (layerSlots() < maxLayers) {
      const before = session.layer && activeLayer()?.id === session.layer ? session.layer : 0;
      addLayer({ name: tr("Pose %1", session.drawn + 1) });
      session.layer = doc.manifest.activeLayer;
      if (before) editLayers(() => { layerById(before).visible = false; }, { structural: false });
      refreshLayers();
    } else if (!session.toldFull) {
      session.toldFull = true;
      say("No room for more layers, so the next poses share this one.", true);
    }
  }
  engine._cap_model_shape(pose.shape);
  engine._cap_model_body(pose.body, pose.hand);
  if (pose.joints) applyPose(pose.joints);
  poseWindow.picture.getContext("2d").putImageData(modelImage(poseView(pose, POSE_SIZE), POSE_SIZE, POSE_SIZE), 0, 0);
}

function endPoses(quiet = false) {
  if (!poseSession) return;
  const { drawn } = poseSession;
  clearInterval(poseTimer);
  poseSession = null;
  poseWindow.card.remove();
  poseWindow = null;
  if (quiet || drawn === 0) return;
  companion.cheer();
  say(drawn === 1 ? "One pose drawn." : tr("%1 poses drawn.", drawn));
}

function exportPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Export"),
    gap(row("layers", "Design sheet", "All variations on one page", () => { closePanel(); exportSheet(); })),
    gap(row("export", "Frames as PNGs", "One image per thumbnail frame", () => { closePanel(); exportFrames(); })),
    gap(row("export", "Print-ready PDF", doc.manifest.print ? "With bleed at 300 dpi" : "At 300 dpi", () => { closePanel(); exportPrintPdf(); })),
    doc.manifest.print && gap(row("export", "Front cover JPEG", "Trimmed, for online stores and ebooks", () => { closePanel(); exportFrontCover(); })),
    gap(row("export", "PNG image", store.folderName ? `Flattened, saved to ${store.folderName}/Exports` : "Flattened, saved to your downloads", () => { closePanel(); exportPng(); })),
    gap(row("layersfile", "PSD file", "Keeps your layers", () => { closePanel(); exportPsd(); })),
    gap(row("video", "Time-lapse", "A video of your progress", () => { closePanel(); askTimelapseLength(); })));
}

function settingsPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Settings"),
    gap(row("view", "Focus mode", "Only the canvas, with a tab to bring the tools back", () => { if (!interfaceHidden) toggleInterface(); })),
    gap(row("companion", "Gestures and shortcuts", "Every tap, hold, and key the app knows", () => { closePanel(); showPanel("gestures", gesturesPanel); })),
    gap(h("div", { className: "caption" }, "Toolbars")),
    gap(h("div", { className: "small" }, "Hold a button to lift it, then drop it on another bar.")),
    gap(row("settings", "Reset bars", null, () => {
      try {
        localStorage.removeItem("bars");
      } catch {
        // Nothing saved to clear.
      }
      bars = readBars(null);
      closePanel();
      arrangeBars();
    })),
    gap(h("div", { className: "caption" }, "Language")),
    gap(segmented(LANGUAGES.map(([, label]) => label), LANGUAGES.findIndex(([code]) => code === language), async (index) => {
      const [code] = LANGUAGES[index];
      if (code === language) return;
      saveLanguage(code);
      await leaveStudio();
      location.reload();
    })),
    gap(h("div", { className: "caption" }, "Pen button")),
    gap(segmented(["Pick color", "Eraser", "Undo", "QuickMenu"], penButtonAction, (action) => {
      penButtonAction = action;
      savePreference("penButton", action);
      rerender();
    })),
    gap(h("div", { className: "caption" }, "Companion")),
    gap(row("companion", companionVisible ? "Hide companion" : "Wake companion", null, () => setCompanionVisible(!companionVisible))));
}

// --- Text layers ------------------------------------------------------------------------------

let lastTextStyle = { ...DEFAULT_STYLE };
let fontsLoaded = null;

// Loads the fonts you imported once, so text sheets and layers can use them.
function loadSavedFonts() {
  fontsLoaded ||= store.fonts().then((fonts) => Promise.all(fonts.map(([name, data]) => loadFont(name, data).catch(() => {}))));
  return fontsLoaded;
}

// Sets text with a live preview: font, weight, size, spacing, alignment, direction, outline, and shadow.
async function askForText(editing = null) {
  await loadSavedFonts();
  const draft = {
    text: editing?.text || "",
    style: { ...DEFAULT_STYLE, ...(editing ? editing.textStyle || {} : lastTextStyle) },
    size: editing?.textSize > 0 ? editing.textSize : 0.05,
    color: editing ? colorHex(editing.textColor) : color,
  };
  const preview = h("canvas", { className: "text-preview" });
  const refreshPreview = () => {
    const width = preview.clientWidth || 440;
    const height = 110;
    const ratio = window.devicePixelRatio || 1;
    preview.width = Math.round(width * ratio);
    preview.height = Math.round(height * ratio);
    const c = preview.getContext("2d");
    const text = draft.text.trim() ? draft.text : "Your title";
    const lines = text.split("\n").length;
    drawLettering(c, text, draft.style, preview.height * 0.5 / Math.max(1, lines * draft.style.leading), draft.color, preview.width / 2, preview.height / 2);
  };
  const input = h("textarea", {
    className: "field text-field", placeholder: "Your text", value: draft.text, rows: 2,
    onInput: (event) => {
      draft.text = event.target.value;
      refreshPreview();
    },
  });
  const options = h("div", { className: "column" });
  const slider = (name, min, max, value, show, change) => {
    const shown = h("span", { className: "slider-value" }, show(value));
    return h("div", { className: "column gap10" },
      h("div", { className: "row" }, h("div", { className: "label grow" }, name), shown),
      h("input", {
        className: "range light", type: "range", min: String(min), max: String(max), value: String(value),
        onInput: (event) => {
          const next = Number(event.target.value);
          shown.textContent = show(next);
          change(next);
          refreshPreview();
        },
      }));
  };
  const restyle = (change) => {
    draft.style = { ...draft.style, ...change };
    refreshPreview();
    showOptions();
  };
  const fontInput = h("input", {
    type: "file", accept: ".ttf,.otf,font/ttf,font/otf", hidden: true,
    onChange: async (event) => {
      const file = event.target.files[0];
      if (!file) return;
      if (!/\.(ttf|otf)$/i.test(file.name)) return say("Couldn't read this font. Pick a .ttf or .otf file.");
      const data = await file.arrayBuffer();
      try {
        await loadFont(file.name, data.slice(0));
        await store.saveFont(file.name, data);
        restyle({ font: fontKey(file.name) });
      } catch {
        say("Couldn't read this font. Pick a .ttf or .otf file.");
      }
    },
  });
  const showOptions = () => {
    const fonts = [...SYSTEM_FONTS.map(([key, name]) => [key, name]), ...importedFontNames().map((name) => [fontKey(name), name.replace(/\.(ttf|otf)$/i, "")])];
    const turns = [0, 90, -90];
    options.replaceChildren(
      h("div", { className: "label gap14" }, "Font"),
      h("div", { className: "row gap6 chips-row scroll" },
        fonts.map(([key, name]) => {
          const chip = creamChip(name, draft.style.font === key, () => restyle({ font: key }));
          chip.style.font = cssFont({ ...DEFAULT_STYLE, font: key }, 14);
          return chip;
        }),
        creamChip("+ Font file", false, () => fontInput.click())),
      h("div", { className: "row gap10 chips-row" },
        creamChip("Bold", draft.style.bold, () => restyle({ bold: !draft.style.bold })),
        creamChip("Italic", draft.style.italic, () => restyle({ italic: !draft.style.italic })),
        h("div", { className: "grow" }, segmentedLight(["Left", "Center", "Right"], draft.style.align, (index) => restyle({ align: index })))),
      h("div", { className: "label gap14" }, "Direction"),
      h("div", { className: "gap6" }, segmentedLight(["Across", "Down the spine", "Up the spine"], Math.max(0, turns.indexOf(draft.style.turn)), (index) => restyle({ turn: turns[index] }))),
      slider("Size", 10, 300, Math.round(draft.size * 1000), (value) => `${(value / 10).toFixed(1)}%`, (value) => { draft.size = value / 1000; }),
      slider("Letter spacing", -10, 60, Math.round(draft.style.tracking * 100), (value) => (value >= 0 ? `+${value}` : `${value}`), (value) => { draft.style = { ...draft.style, tracking: value / 100 }; }),
      slider("Line spacing", 70, 200, Math.round(draft.style.leading * 100), (value) => `${(value / 100).toFixed(2)}×`, (value) => { draft.style = { ...draft.style, leading: value / 100 }; }),
      slider("Outline", 0, 10, Math.round(draft.style.outline * 100), (value) => (value ? String(value) : "Off"), (value) => { draft.style = { ...draft.style, outline: value / 100 }; }),
      h("div", { className: "row gap10 chips-row" },
        [[-16777216, "Dark outline"], [-1, "Light outline"]].map(([tone, name]) =>
          creamChip(name, draft.style.outline > 0 && draft.style.outlineColor === tone, () => restyle({ outlineColor: tone, outline: draft.style.outline || 0.03 }))),
        creamChip("Shadow", draft.style.shadow, () => restyle({ shadow: !draft.style.shadow }))));
  };
  showOptions();
  let close;
  const body = h("div", { className: "sheet-body text-body" },
    h("div", { className: "row" }, h("div", { className: "grow" }, serifTitle(editing ? "Edit text" : "Add text")),
      h("button", { className: "chip-cream", onClick: () => close() }, "Cancel")),
    h("div", { className: "gap14" }, input),
    h("div", { className: "gap10" }, preview),
    options, fontInput,
    h("div", { className: "end gap16" }, h("button", {
      className: "sheet-button",
      onClick: () => {
        const text = input.value;
        if (!text.trim()) return;
        close();
        lastTextStyle = draft.style;
        if (editing) replaceText(editing, text, draft.size, draft.style);
        else addText(text, draft.size, draft.style);
      },
    }, editing ? "Save" : "Add")));
  close = sheet(body);
  requestAnimationFrame(refreshPreview);
  input.focus();
}

function serifTitle(text) {
  return h("div", { className: "serif", style: { fontSize: "22px" } }, text);
}

// The cream sheets' segmented choice.
function segmentedLight(options, selected, pick) {
  return h("div", { className: "segmented light" }, options.map((option, index) =>
    h("button", { className: index === selected ? "on" : "", onClick: () => pick(index) }, option)));
}

function drawTextPage(text, style, size, textColor, centerX, centerY) {
  const surface = new OffscreenCanvas(doc.width, doc.height);
  const c = surface.getContext("2d");
  drawLettering(c, text, style, size, textColor, centerX, centerY);
  return premultiplied(c.getImageData(0, 0, doc.width, doc.height).data);
}

function addText(text, heightShare, style = { ...DEFAULT_STYLE }) {
  if (layerSlots() >= maxLayers) return sayFull();
  setEditingMask(false);
  // On a book cover, new text starts where it belongs: the spine for turned text, otherwise the front.
  const print = doc.manifest.print;
  const spine = print && style.turn !== 0 ? folds(print) : null;
  const front = !print ? [0, 0, doc.width, doc.height]
    : spine ? [spine[0], frontBox(print)[1], spine[1], frontBox(print)[3]] : frontBox(print);
  const pixels = drawTextPage(text, style, doc.height * heightShare, color, (front[0] + front[2]) / 2, (front[1] + front[3]) / 2);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, { ...newLayer(id, text.split("\n")[0].slice(0, 24)), text, textSize: heightShare, textColor: colorInt(color), textStyle: style });
    doc.manifest.activeLayer = id;
  });
  startTransform();
}

// Swaps in freshly set text where the old text now sits, so editing it keeps your placement.
function replaceText(layer, text, heightShare, style = layer.textStyle || { ...DEFAULT_STYLE }) {
  const width = TEXT_FIND_WIDTH;
  const height = Math.max(1, Math.floor(width * doc.height / doc.width));
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer_thumbnail(layer.id, width, height, pointer);
  const small = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  let left = width;
  let top = height;
  let right = -1;
  let bottom = -1;
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (small[(y * width + x) * 4 + 3] <= 8) continue;
      left = Math.min(left, x);
      right = Math.max(right, x);
      top = Math.min(top, y);
      bottom = Math.max(bottom, y);
    }
  }
  const found = right >= 0;
  const centerX = found ? (left + right + 1) / 2 / width * doc.width : doc.width / 2;
  const centerY = found ? (top + bottom + 1) / 2 / height * doc.height : doc.height / 2;
  const pixels = drawTextPage(text, style, doc.height * heightShare, colorHex(layer.textColor), centerX, centerY);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    const index = layers().findIndex((it) => it.id === layer.id);
    layers()[index] = { ...structuredClone(layer), id, name: text.split("\n")[0].slice(0, 24), text, textSize: heightShare, textStyle: style, file: "", tiles: null, mask: 0, maskFile: "", maskTiles: null };
    doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

// Android keeps colors as signed ARGB ints in the manifest.
function colorInt(hex) {
  return (0xFF000000 | parseInt(hex.slice(1), 16)) | 0;
}

function colorHex(value) {
  return `#${((value >>> 0) & 0xFFFFFF).toString(16).padStart(6, "0").toUpperCase()}`;
}

// --- Variations -------------------------------------------------------------------------------

async function makeVariation() {
  closePanel();
  await save(true);
  const id = await store.makeVariation(doc.id);
  say("Saved a variation. This one stays as it was.");
  await openArtwork(id);
}

async function openVariation(id) {
  closePanel();
  if (unsaved || previewStale) await save(true);
  await openArtwork(id);
}

// --- Exports ----------------------------------------------------------------------------------

function safeName(name) {
  return (name || "Untitled").replace(/[\\/:*?"<>|]/g, "-").trim() || "Untitled";
}

function readComposite(width, height) {
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(width, height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

function readFullComposite() {
  const size = doc.width * doc.height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(doc.width, doc.height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

async function pngBlob(pixels, width, height) {
  const surface = new OffscreenCanvas(width, height);
  surface.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(pixels.buffer, pixels.byteOffset, pixels.length), width, height), 0, 0);
  return surface.convertToBlob({ type: "image/png" });
}

// The art on white, as paper has no transparency. pixels: RGBA bytes. Returns RGB bytes.
function onWhite(pixels) {
  const rgb = new Uint8Array(pixels.length / 4 * 3);
  for (let from = 0, to = 0; from < pixels.length; from += 4, to += 3) {
    const alpha = pixels[from + 3] / 255;
    rgb[to] = pixels[from] * alpha + 255 * (1 - alpha);
    rgb[to + 1] = pixels[from + 1] * alpha + 255 * (1 - alpha);
    rgb[to + 2] = pixels[from + 2] * alpha + 255 * (1 - alpha);
  }
  return rgb;
}

// The edges of what's drawn on a layer, in canvas pixels, or null if it's empty.
function layerInkBox(id) {
  const width = TEXT_FIND_WIDTH;
  const height = Math.max(1, Math.floor(width * doc.height / doc.width));
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer_thumbnail(id, width, height, pointer);
  const small = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  let [left, top, right, bottom] = [width, height, -1, -1];
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) {
      if (small[(y * width + x) * 4 + 3] <= 8) continue;
      left = Math.min(left, x);
      right = Math.max(right, x + 1);
      top = Math.min(top, y);
      bottom = Math.max(bottom, y + 1);
    }
  }
  if (right < 0) return null;
  const scale = doc.width / width;
  return { left: left * scale, top: top * scale, right: right * scale, bottom: bottom * scale };
}

// Checks a book cover for print problems first, and asks before exporting one that has any.
function exportPrintPdf() {
  const print = doc.manifest.print;
  if (!print) return writePrintPdf();
  const width = 800;
  const height = Math.max(1, Math.floor(width * doc.height / doc.width));
  const texts = layers().filter((layer) => layer.visible && layer.text)
    .map((layer) => ({ name: layer.name, ...layerInkBox(layer.id) }))
    .filter((box) => box.right !== undefined);
  const issues = preflight(print, readComposite(width, height), width, height, texts,
    (r, g, b) => printsDuller(`#${((r << 16) | (g << 8) | b).toString(16).padStart(6, "0")}`));
  if (!issues.length) return writePrintPdf();
  let close;
  const body = h("div", { className: "sheet-body small-body" },
    serifTitle("Before you print"),
    issues.map((issue) => h("div", { className: "gap10" }, `• ${issue}`)),
    h("div", { className: "end gap16" },
      h("button", { className: "chip-cream", onClick: () => close() }, "Fix first"),
      h("button", { className: "sheet-button", onClick: () => { close(); writePrintPdf(); } }, "Export anyway")));
  close = sheet(body, { small: true });
}

// One page at the cover's exact print size, bleed included, or the canvas at 300 dpi.
async function writePrintPdf() {
  const print = doc.manifest.print;
  const widthInches = print ? trimmedWidth(print) + print.bleed * 2 : doc.width / 300;
  const heightInches = print ? print.trimHeight + print.bleed * 2 : doc.height / 300;
  say("Making your PDF");
  try {
    const pdf = await makePdf(onWhite(readFullComposite()), doc.width, doc.height, widthInches, heightInches);
    const where = await store.saveExport(`${safeName(doc.manifest.name)}.pdf`, pdf);
    say(`Saved to ${where}`, true);
    celebrateFinish();
  } catch (error) {
    console.error(error);
    say("Couldn't export this PDF", true);
  }
}

// The front panel alone, trimmed, as shops and ebooks show it.
async function exportFrontCover() {
  const print = doc.manifest.print;
  if (!print) return;
  const [left, top, right, bottom] = frontBox(print);
  const pixels = readFullComposite();
  const surface = new OffscreenCanvas(doc.width, doc.height);
  surface.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(pixels.buffer, pixels.byteOffset, pixels.length), doc.width, doc.height), 0, 0);
  const crop = new OffscreenCanvas(right - left, bottom - top);
  const c = crop.getContext("2d");
  c.fillStyle = "#FFFFFF";
  c.fillRect(0, 0, crop.width, crop.height);
  c.drawImage(surface, -left, -top);
  try {
    const blob = await crop.convertToBlob({ type: "image/jpeg", quality: 0.95 });
    const where = await store.saveExport(`${safeName(doc.manifest.name)} front cover.jpg`, blob);
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this image", true);
  }
}

async function exportPng() {
  const name = doc.manifest.name;
  try {
    const where = await store.saveExport(`${safeName(name)}.png`, await pngBlob(readFullComposite(), doc.width, doc.height));
    say(`Saved to ${where}`, true);
    celebrateFinish();
  } catch (error) {
    console.error(error);
    say("Couldn't export this PNG", true);
  }
}

// PSD layers carry their masks baked in, so they look the same in other apps.
function applyMaskPixels(pixels, mask) {
  for (let index = 0; index < pixels.length; index += 4) {
    const hidden = mask[index + 3];
    if (hidden === 0) continue;
    for (let channel = 0; channel < 4; channel++) pixels[index + channel] = Math.floor(pixels[index + channel] * (255 - hidden) / 255);
  }
}

function readLayerPixels(id) {
  const size = doc.width * doc.height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer(id, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

async function exportPsd() {
  say("Exporting PSD");
  await new Promise((resolve) => setTimeout(resolve, 30));
  try {
    const parts = layers().map((layer) => {
      // Other apps don't have every adjustment, so each one goes out as the picture it makes.
      const pixels = layer.adjust ? readAdjustedLayer(layer.id, doc.width, doc.height, false) : readLayerPixels(layer.id);
      if (layer.mask && layer.maskEnabled !== false) applyMaskPixels(pixels, readLayerPixels(layer.mask));
      return { layer, pixels };
    });
    const flat = readFullComposite();
    const psdLayers = withPsdGroups(
      parts.map(({ layer, pixels }) => ({ name: layer.name, opacity: layer.opacity, visible: layer.visible, blend: layer.blend || 0, clipped: !!layer.clip, rgba: pixels, section: 0 })),
      (index) => groupsOf().find((group) => group.id === parts[index].layer.group) || null,
      (group) => psdFolder(group.name, group.opacity, group.visible),
    );
    const bytes = writePsd(doc.width, doc.height, psdLayers, flat);
    const where = await store.saveExport(`${safeName(doc.manifest.name)}.psd`, new Blob([bytes], { type: "image/vnd.adobe.photoshop" }));
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this PSD", true);
  }
}

// After an export, the companion looks back at how far the piece came.
async function celebrateFinish() {
  const now = latestSnapshot;
  if (!now || !doc) return;
  const first = await store.firstSnapshot(doc).catch(() => null);
  if (!first) return;
  const note = finishNote(first, now);
  setTimeout(() => {
    if (!doc) return;
    companion.cheer();
    say(note, true);
  }, FINISH_NOTE_DELAY_MS);
}

// --- Picking a color, with a loupe ring that shows the new color over the previous one ---------

const LONG_PRESS_MS = 500;
let pickRing = null;
let pickedColor = null;
let pickTimer = 0;

function pickAt(clientX, clientY) {
  const x = Math.floor(toCanvasX(clientX * dpr, clientY * dpr));
  const y = Math.floor(toCanvasY(clientX * dpr, clientY * dpr));
  if (x < 0 || y < 0 || x >= canvasWidth || y >= canvasHeight) return;
  // A clear spot on the layer keeps the color you had.
  const value = pickFromLayer ? engine._cap_pick_layer_color(x, y) >>> 0 : engine._cap_pick_color(x, y) >>> 0;
  if (pickFromLayer && value === 0) return;
  pickedColor = `#${(value & 0xFFFFFF).toString(16).padStart(6, "0").toUpperCase()}`;
  showPickRing(pickedColor, clientX, clientY);
}

function showPickRing(next, x, y) {
  if (!pickRing) {
    pickRing = h("canvas", { className: "pick-ring", width: 96 * pixelRatio(), height: 96 * pixelRatio() });
    studioView.append(pickRing);
  }
  pickRing.style.left = `${toUi(x) - 48}px`;
  pickRing.style.top = `${toUi(y) - 120}px`;
  const c = pickRing.getContext("2d");
  const size = pickRing.width;
  const thickness = size * 0.16;
  const radius = size / 2 - thickness / 2 - 2;
  c.clearRect(0, 0, size, size);
  c.lineWidth = thickness + 4;
  c.strokeStyle = "#FFFFFF";
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI * 2);
  c.stroke();
  c.lineWidth = thickness;
  c.strokeStyle = next;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, Math.PI, Math.PI * 2);
  c.stroke();
  c.strokeStyle = color;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI);
  c.stroke();
}

function endPick() {
  clearTimeout(pickTimer);
  if (!pickRing) return;
  pickRing.remove();
  pickRing = null;
  if (pickedColor) {
    setColor(pickedColor);
    rememberColor();
  }
  pickedColor = null;
}

// --- Stickers, as Sticker.kt and MainActivity's sticker panel -------------------------------------

const STICKER_SIDE = 1024;
const STICKER_PREVIEW = 300;
const STICKER_PREVIEW_STEP = 4;
const MAX_BORDER = 0.05;
const SHADOW_ALPHA = 90;
const SOLID_ALPHA = 24;
const FULL_CANVAS_SHARE = 0.97;
const FAR = 1e12;
let stickerBorder = 0.35;
let stickerColor = "#FFFFFF";
let stickerShadow = true;
let sticker = null;  // {alpha, small, art, width, height}

// Squared distance along one row or column to the nearest cell in cost.
function nearestAlong(cost, size, output, sites, edges) {
  let top = 0;
  sites[0] = 0;
  edges[0] = -FAR;
  edges[1] = FAR;
  for (let cell = 1; cell < size; cell++) {
    let crossing;
    for (;;) {
      const site = sites[top];
      crossing = ((cost[cell] + cell * cell) - (cost[site] + site * site)) / (2 * (cell - site));
      if (crossing > edges[top] || top === 0) break;
      top--;
    }
    top++;
    sites[top] = cell;
    edges[top] = crossing;
    edges[top + 1] = FAR;
  }
  top = 0;
  for (let cell = 0; cell < size; cell++) {
    while (edges[top + 1] < cell) top++;
    const away = cell - sites[top];
    output[cell] = away * away + cost[sites[top]];
  }
}

function distances(solid, width, height) {
  const squared = new Float64Array(solid.length);
  for (let i = 0; i < solid.length; i++) squared[i] = solid[i] ? 0 : FAR;
  const longest = Math.max(width, height);
  const line = new Float64Array(longest);
  const result = new Float64Array(longest);
  const sites = new Int32Array(longest + 1);
  const edges = new Float64Array(longest + 2);
  for (let x = 0; x < width; x++) {
    for (let y = 0; y < height; y++) line[y] = squared[y * width + x];
    nearestAlong(line, height, result, sites, edges);
    for (let y = 0; y < height; y++) squared[y * width + x] = result[y];
  }
  for (let y = 0; y < height; y++) {
    for (let x = 0; x < width; x++) line[x] = squared[y * width + x];
    nearestAlong(line, width, result, sites, edges);
    for (let x = 0; x < width; x++) squared[y * width + x] = result[x];
  }
  return squared;
}

// The die-cut shape: everything within radius of the drawing, with holes filled.
function stickerShape(alpha, width, height, radius) {
  const solid = new Uint8Array(alpha.length);
  let any = false;
  for (let i = 0; i < alpha.length; i++) if (alpha[i] >= SOLID_ALPHA) { solid[i] = 1; any = true; }
  if (!any) return null;
  const squared = distances(solid, width, height);
  const shape = new Uint8Array(alpha.length);
  for (let i = 0; i < shape.length; i++) shape[i] = Math.trunc(Math.min(1, Math.max(0, radius - Math.sqrt(squared[i]) + 0.5)) * 255);
  const outside = new Uint8Array(alpha.length);
  const pending = [];
  const visit = (index) => {
    if (!outside[index] && shape[index] === 0) {
      outside[index] = 1;
      pending.push(index);
    }
  };
  for (let x = 0; x < width; x++) {
    visit(x);
    visit((height - 1) * width + x);
  }
  for (let y = 0; y < height; y++) {
    visit(y * width);
    visit(y * width + width - 1);
  }
  while (pending.length) {
    const index = pending.pop();
    const x = index % width;
    if (x > 0) visit(index - 1);
    if (x < width - 1) visit(index + 1);
    if (index >= width) visit(index - width);
    if (index < alpha.length - width) visit(index + width);
  }
  for (let i = 0; i < shape.length; i++) if (shape[i] === 0 && !outside[i]) shape[i] = 255;
  return shape;
}

// Shrinks a drawing's alpha, keeping thin marks, so the preview can follow a slider.
function shrinkAlpha(alpha, width, height, step) {
  const outWidth = Math.floor(width / step);
  const outHeight = Math.floor(height / step);
  const result = new Uint8Array(outWidth * outHeight);
  for (let y = 0; y < outHeight * step; y++) {
    for (let x = 0; x < outWidth * step; x++) {
      const target = Math.floor(y / step) * outWidth + Math.floor(x / step);
      result[target] = Math.max(result[target], alpha[y * width + x]);
    }
  }
  return result;
}

const stickerLayers = () => layers().filter((layer) => layer.visible && !layer.sticker && !groupsOf().some((group) => group.id === layer.group && !group.visible));

// Turns a premultiplied engine thumbnail into an image a 2D canvas can draw.
function unpremultipliedImage(pixels, width, height) {
  const out = new Uint8ClampedArray(pixels.length);
  for (let i = 0; i < pixels.length; i += 4) {
    const alpha = pixels[i + 3];
    const scale = alpha ? 255 / alpha : 0;
    out[i] = pixels[i] * scale;
    out[i + 1] = pixels[i + 1] * scale;
    out[i + 2] = pixels[i + 2] * scale;
    out[i + 3] = alpha;
  }
  const surface = new OffscreenCanvas(width, height);
  surface.getContext("2d").putImageData(new ImageData(out, width, height), 0, 0);
  return surface;
}

function readThumbnail(id, width, height) {
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer_thumbnail(id, width, height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

// Lays an adjustment's picture over the art drawn so far, only where there's art.
function recolorSticker(painter, layer, width, height) {
  painter.globalAlpha = layer.opacity;
  painter.globalCompositeOperation = "source-atop";
  painter.drawImage(unpremultipliedImage(readAdjustedLayer(layer.id, width, height, true), width, height), 0, 0);
  painter.globalCompositeOperation = "source-over";
}

// Reads a small copy of the drawing once, so the border slider can answer right away.
function openStickerPanel() {
  const longest = Math.max(doc.width, doc.height);
  const width = Math.max(1, Math.floor(doc.width * STICKER_SIDE / longest));
  const height = Math.max(1, Math.floor(doc.height * STICKER_SIDE / longest));
  const art = new OffscreenCanvas(width, height);
  const painter = art.getContext("2d");
  const alpha = new Uint8Array(width * height);
  for (const layer of stickerLayers()) {
    if (layer.adjust) {
      recolorSticker(painter, layer, width, height);
      continue;
    }
    const pixels = readThumbnail(layer.id, width, height);
    for (let i = 0; i < alpha.length; i++) alpha[i] = Math.max(alpha[i], Math.trunc(pixels[i * 4 + 3] * layer.opacity));
    painter.globalAlpha = layer.opacity;
    painter.drawImage(unpremultipliedImage(pixels, width, height), 0, 0);
  }
  sticker = { alpha, small: null, art, width, height };
  closePanel();
  showPanel("sticker", stickerPanel);
}

const stickerRadius = () => Math.max(1, stickerBorder * MAX_BORDER * STICKER_SIDE);

// The border, with its shadow behind it, drawn at any size.
function paintSticker(target, shape, shapeWidth, shapeHeight, outputWidth, outputHeight) {
  const [r, g, b] = hexToRgb(stickerColor).map((value) => Math.round(value * 255));
  const scale = outputWidth / shapeWidth;
  const small = new OffscreenCanvas(shapeWidth, shapeHeight);
  const pixels = new Uint8ClampedArray(shape.length * 4);
  // Sharpens an enlarged edge, so a small shape still cuts a clean line.
  const enlarged = scale > 1;
  for (let i = 0; i < shape.length; i++) {
    pixels[i * 4] = r;
    pixels[i * 4 + 1] = g;
    pixels[i * 4 + 2] = b;
    pixels[i * 4 + 3] = shape[i];
  }
  small.getContext("2d").putImageData(new ImageData(pixels, shapeWidth, shapeHeight), 0, 0);
  if (stickerShadow) {
    const blur = 6 * scale;
    const shadow = new OffscreenCanvas(outputWidth, outputHeight);
    const c = shadow.getContext("2d");
    c.drawImage(small, 0, 0, outputWidth, outputHeight);
    c.globalCompositeOperation = "source-in";
    c.fillStyle = "#000000";
    c.fillRect(0, 0, outputWidth, outputHeight);
    target.save();
    target.filter = `blur(${blur * 0.57735 + 0.5}px)`;
    target.globalAlpha = SHADOW_ALPHA / 255;
    target.drawImage(shadow, 0, blur * 0.6);
    target.restore();
  }
  if (enlarged) {
    const edge = new OffscreenCanvas(outputWidth, outputHeight);
    const c = edge.getContext("2d");
    c.imageSmoothingEnabled = true;
    c.drawImage(small, 0, 0, outputWidth, outputHeight);
    const data = c.getImageData(0, 0, outputWidth, outputHeight);
    for (let i = 3; i < data.data.length; i += 4) data.data[i] = Math.min(255, Math.max(0, data.data[i] * 5 - 510));
    c.putImageData(data, 0, 0);
    target.drawImage(edge, 0, 0);
  } else {
    target.drawImage(small, 0, 0, outputWidth, outputHeight);
  }
}

function stickerPanel() {
  const body = h("div", { className: "column" }, h("div", { className: "title" }, "Make a sticker"));
  const filled = sticker ? sticker.alpha.filter((value) => value > 24).length / sticker.alpha.length : 0;
  if (filled === 0) {
    body.append(gap(h("div", { className: "caption" }, "Draw something first.")));
    return body;
  }
  const preview = h("canvas", { className: "sticker-preview", ariaLabel: "Sticker preview" });
  body.append(gap(preview));
  if (filled >= FULL_CANVAS_SHARE) {
    body.append(gap(h("div", { className: "small" }, "Your drawing fills the canvas. Keep the background on its own hidden layer for a shaped sticker.")));
  }
  body.append(toolSlider("Border size", Math.round(stickerBorder * 100), (value) => {
    stickerBorder = value / 100;
    drawStickerPreview(preview);
  }));
  body.append(gap(h("div", { className: "chips wrap" },
    [["White", "#FFFFFF"], ["Black", "#000000"], ["Your color", color]].map(([name, value]) => smallChip(name, stickerColor === value, () => {
      stickerColor = value;
      rerender();
    })),
    smallChip("Shadow", stickerShadow, () => {
      stickerShadow = !stickerShadow;
      rerender();
    }))));
  body.append(gap(h("div", { className: "chips wrap" },
    smallChip("Add sticker layer", true, () => makeSticker(false)),
    smallChip("Save as PNG", false, () => makeSticker(true)))));
  requestAnimationFrame(() => drawStickerPreview(preview));
  return body;
}

function drawStickerPreview(preview) {
  if (!sticker) return;
  const radius = stickerRadius() / STICKER_PREVIEW_STEP;
  const shapeWidth = Math.floor(sticker.width / STICKER_PREVIEW_STEP);
  const shapeHeight = Math.floor(sticker.height / STICKER_PREVIEW_STEP);
  sticker.small ||= shrinkAlpha(sticker.alpha, sticker.width, sticker.height, STICKER_PREVIEW_STEP);
  const shape = stickerShape(sticker.small, shapeWidth, shapeHeight, radius);
  if (!shape) return;
  const height = Math.floor(STICKER_PREVIEW * sticker.height / sticker.width);
  preview.width = STICKER_PREVIEW;
  preview.height = height;
  const c = preview.getContext("2d");
  c.fillStyle = "#3A291F";
  c.fillRect(0, 0, STICKER_PREVIEW, height);
  paintSticker(c, shape, shapeWidth, shapeHeight, STICKER_PREVIEW, height);
  c.drawImage(sticker.art, 0, 0, STICKER_PREVIEW, height);
}

// Puts the drawing and its border together on one new top layer, replacing an older sticker.
async function makeSticker(exportIt) {
  if (!sticker) return;
  const old = layers().filter((layer) => layer.sticker);
  if (!old.length && layerSlots() >= maxLayers) return sayFull();
  closePanel();
  say("Making your sticker");
  await new Promise((resolve) => setTimeout(resolve, 30));
  const shape = stickerShape(sticker.alpha, sticker.width, sticker.height, stickerRadius());
  if (!shape) return;
  const page = new OffscreenCanvas(doc.width, doc.height);
  const painter = page.getContext("2d");
  paintSticker(painter, shape, sticker.width, sticker.height, doc.width, doc.height);
  // The art gathers on its own page, so an adjustment never recolors the border.
  const art = new OffscreenCanvas(doc.width, doc.height);
  const artist = art.getContext("2d");
  for (const layer of stickerLayers()) {
    if (layer.adjust) {
      recolorSticker(artist, layer, doc.width, doc.height);
      continue;
    }
    artist.globalAlpha = layer.opacity;
    artist.drawImage(unpremultipliedImage(readThumbnail(layer.id, doc.width, doc.height), doc.width, doc.height), 0, 0);
  }
  painter.globalAlpha = 1;
  painter.drawImage(art, 0, 0);
  const image = painter.getImageData(0, 0, doc.width, doc.height);
  const pixels = premultiplied(new Uint8Array(image.data.buffer.slice(0)));
  setEditingMask(false);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    doc.manifest.layers = layers().filter((layer) => !layer.sticker);
    layers().push({ ...newLayer(id, "Sticker"), sticker: true });
    doc.manifest.activeLayer = id;
  });
  if (exportIt) {
    try {
      const blob = await page.convertToBlob({ type: "image/png" });
      const where = await store.saveExport(`${safeName(doc.manifest.name)} sticker.png`, blob);
      say(`Saved to ${where}`, true);
    } catch {
      say("Couldn't export this PNG", true);
    }
  }
}

// --- Color variants, design sheets, and frames, as DesignSheet.kt -------------------------------

const COLOR_VARIANTS = [1 / 12, 1 / 6, 1 / 3, 1 / 2, 2 / 3, 5 / 6];
const FRAME_COLUMNS = 3;
const FRAME_ROWS = 2;
const FRAME_GAP_SHARE = 0.04;

// Evenly spaced frames for thumbnail sketches, as left, top, right, bottom in canvas pixels.
function thumbnailFrames(width, height, columns = FRAME_COLUMNS, rows = FRAME_ROWS) {
  const space = Math.min(width, height) * FRAME_GAP_SHARE;
  const frameWidth = (width - space * (columns + 1)) / columns;
  const frameHeight = (height - space * (rows + 1)) / rows;
  const frames = [];
  for (let row = 0; row < rows; row++) {
    for (let column = 0; column < columns; column++) {
      const left = space + column * (frameWidth + space);
      const top = space + row * (frameHeight + space);
      frames.push([left, top, left + frameWidth, top + frameHeight]);
    }
  }
  return frames;
}

// Turns the hue of RGBA pixels, keeping saturation, value, and alpha.
function shiftHue(pixels, turn) {
  const out = new Uint8ClampedArray(pixels.length);
  for (let i = 0; i < pixels.length; i += 4) {
    const red = pixels[i] / 255;
    const green = pixels[i + 1] / 255;
    const blue = pixels[i + 2] / 255;
    out[i + 3] = pixels[i + 3];
    const high = Math.max(red, green, blue);
    const low = Math.min(red, green, blue);
    const range = high - low;
    if (range === 0) {
      out[i] = pixels[i];
      out[i + 1] = pixels[i + 1];
      out[i + 2] = pixels[i + 2];
      continue;
    }
    let hue;
    if (high === red) hue = ((green - blue) / range + 6) % 6;
    else if (high === green) hue = (blue - red) / range + 2;
    else hue = (red - green) / range + 4;
    const turned = (hue + turn * 6) % 6;
    const spread = range * (1 - Math.abs(turned % 2 - 1));
    const [r, g, b] = [[range, spread, 0], [spread, range, 0], [0, range, spread], [0, spread, range], [spread, 0, range], [range, 0, spread]][Math.trunc(turned)];
    out[i] = Math.trunc((r + low) * 255 + 0.5);
    out[i + 1] = Math.trunc((g + low) * 255 + 0.5);
    out[i + 2] = Math.trunc((b + low) * 255 + 0.5);
  }
  return out;
}

function variantsPanel() {
  const body = h("div", { className: "column" }, h("div", { className: "title" }, "Color variants"));
  const width = THUMBNAIL_WIDTH / 2;
  const height = Math.max(1, Math.floor(width * doc.height / doc.width));
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(width, height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  body.append(gap(h("div", { className: "variant-grid" }, COLOR_VARIANTS.map((turn) => {
    const tile = h("canvas", { className: "variant", width, height, ariaLabel: "Color variants" });
    tile.getContext("2d").putImageData(new ImageData(shiftHue(pixels, turn), width, height), 0, 0);
    return h("button", { className: "variant-button", onClick: () => applyColorVariant(turn) }, tile);
  }))));
  body.append(gap(h("div", { className: "small" }, "Tap one to recolor every layer. Make a variation first to keep this version.")));
  return body;
}

// Turns the hue of every layer. One undo restores them all.
function applyColorVariant(turn) {
  closePanel();
  const target = paintTarget();
  layers().filter((layer) => !layer.adjust).forEach((layer, index) => {
    engine._cap_set_active_layer(layer.id);
    engine.HEAPF32.set([turn, 1, 0, 0, 0, 0], pointsOffset);
    engine._cap_set_adjustment(1);
    engine._cap_commit_adjustment(index > 0 ? 1 : 0);
  });
  engine._cap_set_active_layer(target);
  recordStroke();
  markUnsaved();
  queueCompose();
}

const SHEET_CELL = 1000;
const SHEET_MARGIN = 80;
const SHEET_LABEL = 90;
const SHEET_COLUMNS = 3;

// Lays out named images on a white page, ready to send to a client.
function contactSheet(title, images) {
  const columns = Math.min(SHEET_COLUMNS, Math.max(1, images.length));
  const rows = Math.ceil(images.length / columns);
  const tallest = Math.max(...images.map(([, image]) => Math.floor(SHEET_CELL * image.height / image.width)));
  const rowHeight = tallest + SHEET_LABEL;
  const page = new OffscreenCanvas(SHEET_MARGIN + columns * (SHEET_CELL + SHEET_MARGIN), SHEET_MARGIN * 2 + SHEET_LABEL + rows * (rowHeight + SHEET_MARGIN));
  const c = page.getContext("2d");
  c.fillStyle = "#FFFFFF";
  c.fillRect(0, 0, page.width, page.height);
  c.fillStyle = "#2C2C2A";
  c.font = 'bold 64px Roboto, "Segoe UI", system-ui, sans-serif';
  c.fillText(title, SHEET_MARGIN, SHEET_MARGIN + 64);
  c.font = '44px Roboto, "Segoe UI", system-ui, sans-serif';
  images.forEach(([name, image], index) => {
    const left = SHEET_MARGIN + index % columns * (SHEET_CELL + SHEET_MARGIN);
    const top = SHEET_MARGIN + SHEET_LABEL + Math.floor(index / columns) * (rowHeight + SHEET_MARGIN);
    const height = Math.floor(SHEET_CELL * image.height / image.width);
    c.drawImage(image, left, top, SHEET_CELL, height);
    c.fillText(name, left, top + height + 60);
  });
  return page;
}

async function exportSheet() {
  say("Making your design sheet");
  try {
    await save(true);
    const family = await store.variations(doc.id);
    const images = [];
    for (const art of family) {
      const url = await store.imageUrl(art.id, true);
      if (!url) continue;
      const image = await createImageBitmap(await (await fetch(url)).blob());
      URL.revokeObjectURL(url);
      images.push([art.name, image]);
    }
    const page = contactSheet(doc.manifest.name, images);
    const where = await store.saveExport(`${safeName(doc.manifest.name)} design sheet.png`, await page.convertToBlob({ type: "image/png" }));
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this PNG", true);
  }
}

async function exportFrames() {
  try {
    const whole = unpremultipliedImage(readFullComposite(), doc.width, doc.height);
    let where = "";
    for (const [index, frame] of thumbnailFrames(doc.width, doc.height).entries()) {
      const left = Math.trunc(frame[0]);
      const top = Math.trunc(frame[1]);
      const width = Math.trunc(frame[2]) - left;
      const height = Math.trunc(frame[3]) - top;
      const crop = new OffscreenCanvas(width, height);
      crop.getContext("2d").drawImage(whole, left, top, width, height, 0, 0, width, height);
      where = await store.saveExport(`${safeName(doc.manifest.name)} ${index + 1}.png`, await crop.convertToBlob({ type: "image/png" }));
    }
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this PNG", true);
  }
}

// --- Animation, as Animation.kt and MainActivity's animation bar ----------------------------------

const ONION_SHARE = 0.25;
const ANIMATION_SPEEDS = [4, 8, 12, 24];
const ANIMATION_SIDE = 1280;
const ANIMATION_SECONDS = 6;
let onionSkin = true;
let playingFrame = -1;
let playTimer = 0;
const animationBar = h("div", { className: "tool-bar animation-bar", hidden: true });
studioView.append(animationBar);

// How much of each frame shows: the current one fully, the depth frames on each side faintly with
// onion skin, fainter the farther they are. As Animation.kt.
function frameShares(count, current, onion, depth = 1, share = ONION_SHARE) {
  return Array.from({ length: count }, (_, index) => {
    const apart = Math.abs(index - current);
    if (index === current) return 1;
    if (onion && apart <= depth) return share * (depth - apart + 1) / depth;
    return 0;
  });
}

const ONION_DEPTHS = [1, 2, 3];
const ONION_STRENGTHS = [0.15, 0.25, 0.4];
const MOST_HOLD = 4;
const PLAY_MODES = [["LOOP", "Loop"], ["PING_PONG", "Ping-pong"], ["ONCE", "Once"]];
const playMode = () => doc?.manifest.playMode || "LOOP";

// The frames in the order one pass plays them, each repeated as long as it holds.
function playOrder(holds, mode) {
  const forward = holds.map((_, i) => i);
  const frames = mode === "PING_PONG" && holds.length > 2 ? [...forward, ...forward.slice(1, -1).reverse()] : forward;
  return frames.flatMap((frame) => Array(Math.min(MOST_HOLD, Math.max(1, holds[frame] || 1))).fill(frame));
}

function animationTimeline(holds, mode, loops) {
  const pass = playOrder(holds, mode);
  return Array.from({ length: mode === "ONCE" ? 1 : loops }, () => pass).flat();
}

function animationShare(layer) {
  if (!doc?.manifest.animation) return 1;
  const list = layers();
  const current = playingFrame >= 0 ? playingFrame : list.findIndex((it) => it.id === doc.manifest.activeLayer);
  return frameShares(list.length, current, onionSkin && playingFrame < 0,
    loadPreference("onionDepth", 1), loadPreference("onionStrength", ONION_SHARE))[list.indexOf(layer)] ?? 1;
}

function setAnimation(on) {
  stopPlaying();
  doc.manifest.animation = on;
  doc.manifest.fps ||= 8;
  markUnsaved();
  syncLayers(false);
  if (on) say("Each layer is a frame now. Add frames with +, and the frames beside this one show faintly.", true);
  refreshAnimationBar();
}

function refreshAnimationBar() {
  const on = !!doc?.manifest.animation && !interfaceHidden;
  animationBar.hidden = !on;
  if (!on) return;
  const list = layers();
  const current = playingFrame >= 0 ? playingFrame : list.findIndex((it) => it.id === doc.manifest.activeLayer);
  animationBar.replaceChildren(h("div", { className: "pill-bar scroll-bar" },
    h("button", { className: playingFrame >= 0 ? "chip-dark on" : "chip-dark", onClick: () => togglePlaying() }, playingFrame >= 0 ? "Stop" : "Play"),
    ...list.map((layer, index) => h("button", {
      className: index === current ? "chip frame-chip on" : "chip frame-chip",
      style: (layer.hold || 1) > 1 ? "min-width: 44px" : "",
      onClick: () => {
        stopPlaying();
        selectLayer(layer);
        syncLayers(false);
        refreshLayers();
        refreshAnimationBar();
      },
    }, (layer.hold || 1) > 1 ? `${index + 1}·${layer.hold}` : String(index + 1))),
    h("button", { className: "chip frame-chip", onClick: () => { addLayer(); refreshAnimationBar(); } }, "+"),
    h("button", {
      className: onionSkin ? "chip-dark on" : "chip-dark",
      onClick: () => {
        onionSkin = !onionSkin;
        syncLayers(false);
        refreshAnimationBar();
      },
    }, "Onion skin"),
    onionSkin && h("button", {
      className: "chip-dark", ariaLabel: "Frames onion skin shows",
      onClick: () => {
        const depth = loadPreference("onionDepth", 1);
        savePreference("onionDepth", ONION_DEPTHS[(ONION_DEPTHS.indexOf(depth) + 1) % ONION_DEPTHS.length]);
        syncLayers(false);
        refreshAnimationBar();
      },
    }, `±${loadPreference("onionDepth", 1)}`),
    onionSkin && h("button", {
      className: "chip-dark", ariaLabel: "Onion skin strength",
      onClick: () => {
        const at = ONION_STRENGTHS.findIndex((it) => Math.abs(it - loadPreference("onionStrength", ONION_SHARE)) < 0.01);
        savePreference("onionStrength", ONION_STRENGTHS[(Math.max(0, at) + 1) % ONION_STRENGTHS.length]);
        syncLayers(false);
        refreshAnimationBar();
      },
    }, `${Math.round(loadPreference("onionStrength", ONION_SHARE) * 100)}%`),
    list[current] && h("button", {
      className: (list[current].hold || 1) > 1 ? "chip-dark on" : "chip-dark", ariaLabel: "How long this frame stays",
      onClick: () => {
        list[current].hold = (list[current].hold || 1) % MOST_HOLD + 1;
        markUnsaved();
        refreshAnimationBar();
      },
    }, tr("Hold ×%1", list[current].hold || 1)),
    h("button", {
      className: "chip-dark",
      onClick: () => {
        const at = PLAY_MODES.findIndex(([key]) => key === playMode());
        doc.manifest.playMode = PLAY_MODES[(at + 1) % PLAY_MODES.length][0];
        markUnsaved();
        refreshAnimationBar();
      },
    }, PLAY_MODES.find(([key]) => key === playMode())[1]),
    h("button", {
      className: "chip-dark",
      onClick: () => {
        const at = ANIMATION_SPEEDS.indexOf(doc.manifest.fps);
        doc.manifest.fps = ANIMATION_SPEEDS[(at + 1) % ANIMATION_SPEEDS.length];
        markUnsaved();
        if (playingFrame >= 0) {
          stopPlaying();
          togglePlaying();
        }
        refreshAnimationBar();
      },
    }, `${doc.manifest.fps} fps`),
    h("button", { className: "chip-dark", onClick: () => exportAnimation(false) }, "Video"),
    h("button", { className: "chip-dark", onClick: () => exportAnimation(true) }, "GIF")));
}

function togglePlaying() {
  if (playingFrame >= 0) {
    stopPlaying();
    syncLayers(false);
    refreshAnimationBar();
    return;
  }
  if (layers().length < 2) {
    say("Add a second frame to make an animation");
    return;
  }
  playingFrame = Math.max(0, layers().findIndex((it) => it.id === doc.manifest.activeLayer));
  let step = Math.max(0, playOrder(layers().map((it) => it.hold || 1), playMode()).indexOf(playingFrame));
  playTimer = setInterval(() => {
    const order = playOrder(layers().map((it) => it.hold || 1), playMode());
    step += 1;
    if (step >= order.length) {
      if (playMode() === "ONCE") {
        stopPlaying();
        syncLayers(false);
        refreshAnimationBar();
        return;
      }
      step = 0;
    }
    playingFrame = order[step] ?? 0;
    syncLayers(false);
  }, 1000 / doc.manifest.fps);
  refreshAnimationBar();
}

function stopPlaying() {
  playingFrame = -1;
  clearInterval(playTimer);
}

// Renders each frame alone, then plays them a few times in a video.
async function exportAnimation(gif) {
  stopPlaying();
  const list = layers();
  if (list.length < 2) {
    say("Add a second frame to make an animation");
    return;
  }
  const scale = Math.min(1, ANIMATION_SIDE / Math.max(doc.width, doc.height));
  const width = Math.floor(doc.width * scale) & ~1;
  const height = Math.floor(doc.height * scale) & ~1;
  const fps = doc.manifest.fps || 8;
  say("Exporting animation");
  const frames = [];
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  for (let frame = 0; frame < list.length; frame++) {
    const shares = frameShares(list.length, frame, false);
    list.forEach((layer, index) => applyLayerProperties(layer, shares[index]));
    engine._cap_read_composite(width, height, pointer);
    frames.push(unpremultipliedImage(engine.HEAPU8.slice(pointer, pointer + size), width, height));
  }
  engine._free(pointer);
  syncLayers(false);
  const holds = list.map((it) => it.hold || 1);
  if (gif) {
    // Frames that hold become one longer frame, so the file stays small.
    const runs = [];
    for (const frame of animationTimeline(holds, playMode(), 1)) {
      if (runs.length && runs[runs.length - 1][0] === frame) runs[runs.length - 1][1] += 1;
      else runs.push([frame, 1]);
    }
    try {
      const bytes = encodeGif(runs.map(([frame]) => frames[frame].getContext("2d").getImageData(0, 0, width, height).data), width, height,
        runs.map(([, count]) => Math.round(count * 100 / fps)), playMode() !== "ONCE");
      const where = await store.saveExport(`${safeName(doc.manifest.name)} animation.gif`, new Blob([bytes], { type: "image/gif" }));
      say(`Saved to ${where}`, true);
    } catch (error) {
      console.error(error);
      say("Couldn't export this animation", true);
    }
    return;
  }
  const pass = playOrder(holds, playMode()).length;
  const loops = Math.max(1, Math.ceil(ANIMATION_SECONDS * fps / pass));
  const timeline = animationTimeline(holds, playMode(), loops);
  try {
    const video = await encodeVideo(frames, width, height, timeline, fps);
    const where = await store.saveExport(`${safeName(doc.manifest.name)} animation.${video.extension}`, video.blob);
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this animation", true);
  }
}

// --- GIF, as GifEncoder.kt: one palette of the most used colors, shared by every frame -------------

function encodeGif(frames, width, height, delays, loop) {
  const count = new Uint32Array(1 << 15);
  const sums = new Float64Array((1 << 15) * 3);
  const key = (data, i) => ((data[i] >> 3) << 10) | ((data[i + 1] >> 3) << 5) | (data[i + 2] >> 3);
  for (const data of frames) {
    const step = Math.max(1, Math.floor(data.length / 4 / 200000));
    for (let p = 0; p < data.length / 4; p += step) {
      const i = p * 4;
      const k = key(data, i);
      count[k]++;
      sums[k * 3] += data[i];
      sums[k * 3 + 1] += data[i + 1];
      sums[k * 3 + 2] += data[i + 2];
    }
  }
  const used = [];
  for (let k = 0; k < count.length; k++) if (count[k]) used.push(k);
  used.sort((a, b) => count[b] - count[a]);
  const palette = used.slice(0, 256).map((k) => [0, 1, 2].map((c) => Math.floor(sums[k * 3 + c] / count[k])));
  const lookup = new Int16Array(1 << 15).fill(-1);
  const nearest = (r, g, b) => {
    let best = 0;
    let bestDistance = Infinity;
    palette.forEach(([pr, pg, pb], i) => {
      const distance = 2 * (r - pr) ** 2 + 4 * (g - pg) ** 2 + 3 * (b - pb) ** 2;
      if (distance < bestDistance) {
        bestDistance = distance;
        best = i;
      }
    });
    return best;
  };
  const out = [];
  const short = (v) => out.push(v & 255, (v >> 8) & 255);
  out.push(...new TextEncoder().encode("GIF89a"));
  short(width);
  short(height);
  out.push(0xF7, 0, 0);
  for (let i = 0; i < 256; i++) out.push(...(palette[i] || [0, 0, 0]));
  if (loop) out.push(0x21, 0xFF, 11, ...new TextEncoder().encode("NETSCAPE2.0"), 3, 1, 0, 0, 0);
  frames.forEach((data, frame) => {
    out.push(0x21, 0xF9, 4, 0);
    short(Math.max(2, delays[frame]));
    out.push(0, 0, 0x2C);
    short(0);
    short(0);
    short(width);
    short(height);
    out.push(0, 8);
    const indices = new Uint8Array(width * height);
    for (let p = 0; p < indices.length; p++) {
      const k = key(data, p * 4);
      if (lookup[k] < 0) lookup[k] = nearest(data[p * 4], data[p * 4 + 1], data[p * 4 + 2]);
      indices[p] = lookup[k];
    }
    const packed = gifLzw(indices);
    for (let at = 0; at < packed.length; at += 255) {
      const size = Math.min(255, packed.length - at);
      out.push(size);
      for (let i = 0; i < size; i++) out.push(packed[at + i]);
    }
    out.push(0);
  });
  out.push(0x3B);
  return new Uint8Array(out);
}

function gifLzw(indices) {
  const data = [];
  let bits = 0, bitCount = 0, codeSize = 9, next = 258;
  const put = (code) => {
    bits |= code << bitCount;
    bitCount += codeSize;
    while (bitCount >= 8) {
      data.push(bits & 255);
      bits >>>= 8;
      bitCount -= 8;
    }
  };
  const table = new Map();
  put(256);
  let prefix = indices[0];
  for (let i = 1; i < indices.length; i++) {
    const symbol = indices[i];
    const k = prefix * 256 + symbol;
    const found = table.get(k);
    if (found !== undefined) {
      prefix = found;
      continue;
    }
    put(prefix);
    if (next < 4096) {
      table.set(k, next++);
      if (next > (1 << codeSize) && codeSize < 12) codeSize++;
    } else {
      put(256);
      table.clear();
      next = 258;
      codeSize = 9;
    }
    prefix = symbol;
  }
  put(prefix);
  put(257);
  if (bitCount > 0) data.push(bits & 255);
  return data;
}

// --- Videos, as TimelapseEncoder.kt --------------------------------------------------------------

const TIMELAPSE_RATE = 15;
const HOLD_LAST_FRAMES = 45;
const OUTRO_DELAY_FRAMES = 5;
const OUTRO_POP_FRAMES = 8;
const OUTRO_HEIGHT = 0.11;
const OUTRO_MARGIN = 0.035;

// Picks evenly spread frames for a video of seconds, or keeps them all, then holds the last one.
function timelapseTimeline(count, seconds) {
  if (!count) return [];
  const wanted = seconds ? Math.min(seconds * TIMELAPSE_RATE, count) : count;
  const picked = Array.from({ length: wanted }, (_, i) => (wanted === 1 ? count - 1 : Math.floor(i * (count - 1) / (wanted - 1))));
  return [...picked, ...Array(HOLD_LAST_FRAMES).fill(count - 1)];
}

// Plays frames in the order of the timeline into a video. Browsers record in real time, so a
// video takes as long to export as it runs.
async function encodeVideo(frames, width, height, timeline, frameRate, outro = null) {
  const surface = h("canvas", { width, height });
  const c = surface.getContext("2d");
  const types = ["video/mp4;codecs=avc1", "video/mp4", "video/webm;codecs=vp9", "video/webm"];
  const type = types.find((it) => window.MediaRecorder?.isTypeSupported(it));
  if (!type) throw new Error("This browser can't record video");
  const stream = surface.captureStream(0);
  const track = stream.getVideoTracks()[0];
  const recorder = new MediaRecorder(stream, { mimeType: type, videoBitsPerSecond: 3_000_000 });
  const chunks = [];
  recorder.ondataavailable = (event) => { if (event.data.size) chunks.push(event.data); };
  const stopped = new Promise((resolve) => { recorder.onstop = resolve; });
  recorder.start();
  const step = 1000 / frameRate;
  const start = performance.now();
  for (const [position, index] of timeline.entries()) {
    c.fillStyle = "#FFFFFF";
    c.fillRect(0, 0, width, height);
    c.drawImage(frames[index], 0, 0, width, height);
    if (outro && position >= outro.start) outro.draw(c, width, height, position - outro.start);
    track.requestFrame();
    const wait = start + (position + 1) * step - performance.now();
    if (wait > 0) await new Promise((resolve) => setTimeout(resolve, wait));
  }
  recorder.stop();
  await stopped;
  return { blob: new Blob(chunks, { type: type.split(";")[0] }), extension: type.startsWith("video/mp4") ? "mp4" : "webm" };
}

// A small dark note in the corner, like the app's own, that grows in with a little bounce.
function timelapseOutro(start) {
  const face = new OffscreenCanvas(128, 128);
  const signature = "Made with Cappuccino";
  return {
    start,
    draw(c, width, height, frame) {
      const t = (frame + 1) / OUTRO_POP_FRAMES;
      const pop = t >= 1 ? 1 : 1 + 2.7 * (t - 1) ** 3 + 1.7 * (t - 1) ** 2;
      const tall = Math.min(width, height) * OUTRO_HEIGHT;
      c.save();
      c.font = `${tall * 0.32}px Roboto, "Segoe UI", system-ui, sans-serif`;
      const wide = tall * 1.05 + c.measureText(signature).width + tall * 0.4;
      const margin = Math.min(width, height) * OUTRO_MARGIN;
      const right = width - margin;
      const bottom = height - margin;
      const left = right - wide;
      const top = bottom - tall;
      c.translate(right, bottom);
      c.scale(pop, pop);
      c.translate(-right, -bottom);
      c.fillStyle = "#3A291F";
      c.beginPath();
      c.roundRect(left, top, wide, tall, tall / 2);
      c.fill();
      const size = Math.floor(tall * 0.9);
      const pal = new Companion(face, { look: companionLook, blink: false, still: true });
      pal.motionTime = frame / TIMELAPSE_RATE;
      pal.setColor(color);
      c.drawImage(face, left + tall * 0.12, top + (tall - size) / 2, size, size);
      c.fillStyle = TEXT_COLOR;
      c.textBaseline = "middle";
      c.fillText(signature, left + tall * 1.05, top + tall / 2);
      c.restore();
    },
  };
}

function askTimelapseLength() {
  choiceSheet("Time-lapse length", [
    ...[15, 30, 60].map((seconds) => ({ label: `${seconds} seconds`, run: () => exportTimelapse(seconds) })),
    { label: "Every saved moment", run: () => exportTimelapse(null) },
  ]);
}

async function exportTimelapse(seconds) {
  await save(false);
  const files = await store.timelapseFrames(doc).catch(() => []);
  if (files.length < 2) {
    say("Draw a little more to build a time-lapse");
    return;
  }
  say("Exporting time-lapse");
  try {
    const frames = [];
    for (const file of files) frames.push(await createImageBitmap(file));
    const width = THUMBNAIL_WIDTH * 2;
    const height = thumbnailHeight(doc.width, doc.height) * 2 & ~1;
    const timeline = timelapseTimeline(frames.length, seconds);
    const outro = timelapseOutro(timeline.length - HOLD_LAST_FRAMES + OUTRO_DELAY_FRAMES);
    const video = await encodeVideo(frames, width, height, timeline, TIMELAPSE_RATE, outro);
    const where = await store.saveExport(`${safeName(doc.manifest.name)} time-lapse.${video.extension}`, video.blob);
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this time-lapse", true);
  }
}

// --- Layers, as MainActivity's layer panel and EditHistory.kt ------------------------------------

const MAX_EDITS = 300;
const RETIRED_LAYERS = 6;
const LAYER_ROW = 56;
const LAYER_GAP = 4;
const THUMBNAIL_WIDTH_DP = 72;
const THUMBNAIL_HEIGHT_DP = 48;
// In the engine's order. The last nine read the colors underneath.
const BLEND_MODES = [
  "Normal", "Multiply", "Screen", "Additive", "Darken", "Lighten", "Soft light", "Subtract", "Exclusion",
  "Overlay", "Hard light", "Color dodge", "Color burn", "Difference", "Hue", "Saturation", "Color", "Luminosity",
  "Linear burn", "Darker color", "Lighter color", "Vivid light", "Linear light", "Pin light", "Hard mix", "Divide",
];
// How the blend list groups them: darkening, lightening, contrast, difference, and color parts.
const BLEND_GROUPS = [[0], [1, 4, 12, 18, 19, 7], [2, 5, 11, 3, 20], [9, 6, 10, 21, 22, 23, 24], [13, 8, 25], [14, 15, 16, 17]];

// One timeline for strokes and layer changes, so undo always steps back in drawing order.
class EditHistory {
  constructor() {
    this.undoStack = [];
    this.redoStack = [];
  }

  record(edit) {
    this.redoStack.length = 0;
    const last = this.undoStack[this.undoStack.length - 1];
    if (edit.kind === "layers" && edit.mergeKey && last?.kind === "layers" && last.mergeKey === edit.mergeKey) {
      this.undoStack[this.undoStack.length - 1] = { kind: "layers", before: last.before, after: edit.after, pixels: false, mergeKey: edit.mergeKey };
      return;
    }
    this.undoStack.push(edit);
    if (this.undoStack.length > MAX_EDITS) this.undoStack.shift();
  }

  undo() {
    const edit = this.undoStack.pop();
    if (edit) this.redoStack.push(edit);
    return edit;
  }

  redo() {
    const edit = this.redoStack.pop();
    if (edit) this.undoStack.push(edit);
    return edit;
  }

  clear() {
    this.undoStack.length = 0;
    this.redoStack.length = 0;
  }

  get undoCount() { return this.undoStack.length; }

  get redoCount() { return this.redoStack.length; }
}

const history = new EditHistory();
const engineLayers = new Set();
let editingMask = false;
let maxLayers = 12;
let pickingLayers = false;
const pickedLayers = new Set();
const layersButton = document.querySelector('[data-action="layers"]');

const layers = () => doc.manifest.layers;
const layerById = (id) => layers().find((layer) => layer.id === id);
const activeLayer = () => layerById(doc.manifest.activeLayer);
const groupsOf = () => (doc.manifest.groups ||= []);
const layerSlots = () => layers().length + layers().filter((layer) => layer.mask).length;

function newLayer(id, name) {
  return {
    id, name, opacity: 1, visible: true, blend: 0, alphaLock: false, clip: false, group: 0,
    file: "", tiles: null, mask: 0, maskEnabled: true, maskFile: "", text: "", textSize: 0, textColor: 0,
    sticker: false, maskTiles: null,
  };
}

function captureLayers() {
  return {
    layers: structuredClone(layers()),
    activeLayer: doc.manifest.activeLayer,
    groups: structuredClone(groupsOf()),
  };
}

// The engine layer that strokes land on: the layer itself, or its mask.
function paintTarget() {
  const layer = activeLayer();
  return layer?.mask && editingMask ? layer.mask : doc.manifest.activeLayer;
}

function alphaLocked() {
  return activeLayer()?.alphaLock === true && !editingMask;
}

function markMaskEditing() {
  layersButton.classList.toggle("mask-on", editingMask);
}

function setEditingMask(editing) {
  if (editingMask === editing) return;
  editingMask = editing;
  engine._cap_set_active_layer(paintTarget());
  markMaskEditing();
}

function applyLayerProperties(layer, share = animationShare(layer)) {
  const group = groupsOf().find((it) => it.id === layer.group);
  engine._cap_set_layer_properties(layer.id, layer.opacity * (group ? group.opacity : 1) * share,
    layer.visible && (!group || group.visible) && share > 0 ? 1 : 0, layer.blend || 0, layer.clip ? 1 : 0);
  engine._cap_set_layer_mask(layer.id, layer.mask || 0, layer.maskEnabled === false ? 0 : 1);
  pushLayerAdjustment(layer);
}

function applyLayerOrder() {
  const ids = layers().map((layer) => layer.id);
  const pointer = engine._malloc(ids.length * 4);
  engine.HEAP32.set(ids, pointer >> 2);
  engine._cap_set_layer_order(pointer, ids.length);
  engine._free(pointer);
}

// Sends the document's layers to the engine. Light edits skip the active layer copy.
function syncLayers(structural) {
  if (doc?.manifest.animation && typeof refreshAnimationBar === "function") queueMicrotask(refreshAnimationBar);
  if (structural) applyLayerOrder();
  layers().forEach((layer) => applyLayerProperties(layer));
  if (structural) engine._cap_set_active_layer(paintTarget());
  engine._cap_set_reference_layer(layers().find((it) => it.reference)?.id || 0);
  queueCompose();
}

// Makes a layer the reference: fill and the magic wand find edges on it alone, as toggleReference() on Android.
function toggleReferenceLayer(layer) {
  const on = !layer.reference;
  editLayers(() => layers().forEach((it) => { it.reference = on && it.id === layer.id; }), { structural: false });
  if (on) say("Fill and the magic wand now follow this layer's lines.");
  refreshLayers();
}

function editLayers(change, { mergeKey = null, structural = true, pixels = false } = {}) {
  const before = captureLayers();
  change();
  history.record({ kind: "layers", before, after: captureLayers(), pixels, mergeKey });
  syncLayers(structural);
  markUnsaved();
  releaseRetiredLayers();
}

// Layers removed from the document stay in the engine for undo, within a memory limit.
function releaseRetiredLayers() {
  if (engineLayers.size <= maxLayers + RETIRED_LAYERS) return;
  const current = new Set(layers().flatMap((layer) => [layer.id, layer.mask]));
  history.clear();
  for (const id of [...engineLayers]) {
    if (current.has(id)) continue;
    engineLayers.delete(id);
    engine._cap_delete_layer(id);
  }
  say("Older undo steps were cleared to free memory", true);
}

function restoreLayers(state) {
  const previous = new Set(layers().flatMap((layer) => [layer.id, layer.mask]));
  doc.manifest.layers = structuredClone(state.layers);
  doc.manifest.activeLayer = state.activeLayer;
  doc.manifest.groups = structuredClone(state.groups);
  // Only layers coming back need saving again. Their old tiles may already be gone.
  for (const layer of layers()) {
    for (const id of [layer.id, layer.mask]) if (id && !previous.has(id)) engine._cap_mark_layer_dirty(id);
  }
  if (!activeLayer()?.mask) setEditingMask(false);
  syncLayers(true);
  refreshLayers();
  if (panelKey === "adjustment") {
    if (activeLayer()?.adjust) rerender(); else closePanel();
  }
}

function recordStroke() {
  history.record({ kind: "stroke" });
  poseSession?.mark();
}

function refreshLayers() {
  if (panelKey === "layers") rerender();
}

function selectLayer(layer) {
  editingMask = false;
  markMaskEditing();
  doc.manifest.activeLayer = layer.id;
  engine._cap_set_active_layer(layer.id);
  if (doc.manifest.animation) {
    syncLayers(false);
    refreshAnimationBar();
  }
  markUnsaved();
}

function sayFull() {
  say(`This canvas can hold ${maxLayers} layers`, true);
}

// Adds a layer above the active one, as MainActivity.addLayer() does.
function addLayer({ blend = 0, name = null } = {}) {
  if (!doc) return;
  if (layerSlots() >= maxLayers) return sayFull();
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, { ...newLayer(id, name || `Layer ${id}`), blend });
    doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

function duplicateLayer(layer) {
  if (layerSlots() >= maxLayers) return sayFull();
  setEditingMask(false);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  const mask = layer.mask ? doc.manifest.nextLayerId++ : 0;
  if (mask) engineLayers.add(mask);
  engine._cap_duplicate_layer(layer.id, id);
  if (mask) engine._cap_duplicate_layer(layer.mask, mask);
  editLayers(() => {
    const copy = { ...structuredClone(layer), id, name: `${layer.name} copy`, file: "", tiles: null, mask, maskFile: "", maskTiles: null };
    layers().splice(layers().indexOf(layerById(layer.id)) + 1, 0, copy);
    doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

function mergeDown(layer) {
  const index = layers().findIndex((it) => it.id === layer.id);
  if (index === 0) {
    say("There isn't a layer below this one");
    return;
  }
  const below = layers()[index - 1];
  if (below.adjust) {
    say("The layer below only changes color. Merge that one down first.");
    return;
  }
  setEditingMask(false);
  engine._cap_merge_layer_down(layer.id, below.id);
  editLayers(() => {
    layers().splice(index, 1);
    if (below.maskEnabled) below.mask = 0;
    doc.manifest.activeLayer = below.id;
  }, { pixels: true });
  refreshLayers();
}

// Merges every visible layer into the lowest one, in drawing order. Hidden layers stay as they are.
function mergeVisible() {
  const visible = layers().filter((layer) => layer.visible);
  if (visible.length < 2) return say("Show at least two layers to merge them");
  if (visible[0].adjust) return say("The lowest layer only changes color, so there's nothing to merge into.");
  // Hidden layers between them don't change the picture, so the visible ones gather together first.
  const base = layers().indexOf(visible[0]);
  visible.slice(1).forEach((layer, offset) => moveLayerTo(layer.id, base + 1 + offset));
  visible.slice(1).forEach((layer) => {
    const current = layerById(layer.id);
    if (current) mergeDown(current);
  });
}

// Shows only one layer, or brings the others back when it's already shown alone.
let soloRestore = null;
let soloLayer = 0;
function toggleSolo(layer) {
  if (soloRestore && soloLayer === layer.id) {
    const restore = soloRestore;
    soloRestore = null;
    editLayers(() => layers().forEach((it) => { it.visible = restore.has(it.id); }), { structural: false });
  } else {
    soloRestore = new Set(layers().filter((it) => it.visible).map((it) => it.id));
    soloLayer = layer.id;
    editLayers(() => layers().forEach((it) => { it.visible = it.id === layer.id; }), { structural: false });
    say("Showing only this layer. Tap its picture again to bring the others back.");
  }
  refreshLayers();
}

function moveLayerTo(id, target) {
  const layer = layerById(id);
  if (!layer) return;
  const to = clampIndex(target, layers().length);
  if (to === layers().indexOf(layer)) return;
  editLayers(() => {
    layers().splice(layers().indexOf(layer), 1);
    layers().splice(to, 0, layer);
  });
  refreshLayers();
}

const clampIndex = (value, size) => Math.min(size - 1, Math.max(0, value));

function deleteLayer(layer) {
  if (layers().length === 1) {
    say("An artwork needs at least one layer");
    return;
  }
  editingMask = false;
  markMaskEditing();
  editLayers(() => {
    const index = layers().findIndex((it) => it.id === layer.id);
    layers().splice(index, 1);
    doc.manifest.activeLayer = layers()[Math.max(0, index - 1)].id;
  });
  refreshLayers();
}

let renamingLayer = 0;
let renameInput = null;
let layerListScroll = 0;
let revealedLayer = 0;

function renameField(layer) {
  const input = h("input", {
    className: "layer-rename", value: layer.name, ariaLabel: "Rename layer", translate: false,
    onClick: (event) => event.stopPropagation(),
    onKeydown: (event) => {
      event.stopPropagation();
      if (event.key === "Enter") finishRename(true);
      if (event.key === "Escape") finishRename(false);
    },
    onBlur: () => finishRename(true),
  });
  renameInput = input;
  requestAnimationFrame(() => {
    input.focus();
    input.select();
  });
  return input;
}

function startRename(layer) {
  if (pickingLayers) return;
  finishRename(true);
  renamingLayer = layer.id;
  refreshLayers();
}

// Keeps the typed name on Enter or tapping away; Escape or closing the panel without typing drops it.
function finishRename(keep) {
  const input = renameInput;
  const id = renamingLayer;
  renameInput = null;
  renamingLayer = 0;
  if (!id || !input) return;
  const name = input.value.trim();
  const layer = layerById(id);
  if (keep && layer && name && name !== layer.name) {
    editLayers(() => { layerById(id).name = name; }, { structural: false });
  }
  refreshLayers();
}

function setClip(layer, clip) {
  editLayers(() => { layerById(layer.id).clip = clip; }, { structural: false });
}

// Adds a mask to the active layer. Any selection stays visible and the rest is hidden.
function addMask() {
  if (onAdjustment()) return;
  const layer = activeLayer();
  if (!layer) return;
  if (layerSlots() >= maxLayers) return sayFull();
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_mask(layer.id, id);
  engine._cap_clear_selection();
  markSelection(false);
  editLayers(() => {
    layer.mask = id;
    layer.maskEnabled = true;
  }, { structural: false });
  setEditingMask(true);
  say("Paint to hide. Erase to bring it back.");
}

function applyMask(layer) {
  setEditingMask(false);
  engine._cap_apply_mask(layer.id);
  editLayers(() => { layerById(layer.id).mask = 0; }, { structural: false, pixels: true });
}

function deleteMask(layer) {
  setEditingMask(false);
  editLayers(() => { layerById(layer.id).mask = 0; }, { structural: false });
}

function setMaskEnabled(layer, enabled) {
  if (!enabled) setEditingMask(false);
  editLayers(() => { layerById(layer.id).maskEnabled = enabled; }, { structural: false });
}

function toggleGroup(layer) {
  if (layer.group) {
    const id = layer.group;
    editLayers(() => {
      layers().filter((it) => it.group === id).forEach((it) => { it.group = 0; });
      doc.manifest.groups = groupsOf().filter((group) => group.id !== id);
    });
  } else {
    const index = layers().findIndex((it) => it.id === layer.id);
    const below = layers()[index - 1];
    const id = below?.group || doc.manifest.nextGroupId++;
    editLayers(() => {
      if (!groupsOf().some((group) => group.id === id)) groupsOf().push({ id, name: `Group ${id}`, visible: true, opacity: 1, collapsed: false });
      layerById(layer.id).group = id;
      if (below) below.group = id;
    });
  }
  refreshLayers();
}

// Places an image in the middle of a new layer, as MainActivity.addImage() does.
function importLayerImage() {
  const input = h("input", { type: "file", accept: "image/*" });
  input.addEventListener("change", async () => {
    const file = input.files[0];
    if (!file) return;
    try {
      const image = await createImageBitmap(file);
      const shrink = Math.min(1, doc.width / image.width, doc.height / image.height);
      const width = Math.max(1, Math.floor(image.width * shrink));
      const height = Math.max(1, Math.floor(image.height * shrink));
      addImage(image, width, height, file.name.replace(/\.[^.]*$/, "").slice(0, 24) || "Image");
    } catch {
      say("Couldn't read this image");
    }
  });
  input.click();
}

function addImage(image, width, height, name, transform = true) {
  if (layerSlots() >= maxLayers) return sayFull();
  setEditingMask(false);
  const surface = new OffscreenCanvas(doc.width, doc.height);
  const c = surface.getContext("2d");
  c.drawImage(image, (doc.width - width) / 2, (doc.height - height) / 2, width, height);
  const pixels = premultiplied(c.getImageData(0, 0, doc.width, doc.height).data);
  const id = doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, newLayer(id, name));
    doc.manifest.activeLayer = id;
  });
  if (transform) startTransform();
}

// The engine keeps layers with premultiplied alpha, as Android's bitmaps do.
function premultiplied(pixels) {
  for (let i = 0; i < pixels.length; i += 4) {
    const alpha = pixels[i + 3] / 255;
    pixels[i] = Math.round(pixels[i] * alpha);
    pixels[i + 1] = Math.round(pixels[i + 1] * alpha);
    pixels[i + 2] = Math.round(pixels[i + 2] * alpha);
  }
  return pixels;
}

function writeLayerPixels(id, pixels) {
  const pointer = engine._malloc(pixels.length);
  engine.HEAPU8.set(pixels, pointer);
  engine._cap_write_layer(id, pointer);
  engine._free(pointer);
}

// A layer's preview on white, read straight from the engine.
function soloThumbnail(layer) {
  const thumbnail = layerThumbnail(layer.id);
  thumbnail.addEventListener("click", (event) => {
    event.stopPropagation();
    finishRename(true);
    toggleSolo(layer);
  });
  return thumbnail;
}

// An adjustment has no picture of its own: it shows what it does, and a tap opens it.
function adjustmentThumbnail(layer) {
  return h("button", {
    className: "layer-thumb adjust-thumb", ariaLabel: tr("Edit %1", layer.name), innerHTML: ICONS[ADJUSTMENT_KINDS.find((kind) => kind.id === layer.adjust.kind).icon],
    onClick: (event) => {
      event.stopPropagation();
      finishRename(true);
      selectLayer(layer);
      openAdjustment();
    },
  });
}

function layerThumbnail(id) {
  const width = THUMBNAIL_WIDTH_DP * 2;
  const height = THUMBNAIL_HEIGHT_DP * 2;
  const element = h("canvas", { className: "layer-thumb", width, height });
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer_thumbnail(id, width, height, pointer);
  const pixels = new Uint8ClampedArray(engine.HEAPU8.buffer, pointer, size).slice();
  engine._free(pointer);
  for (let i = 0; i < pixels.length; i += 4) {
    const clear = 255 - pixels[i + 3];
    pixels[i] += clear;
    pixels[i + 1] += clear;
    pixels[i + 2] += clear;
    pixels[i + 3] = 255;
  }
  element.getContext("2d").putImageData(new ImageData(pixels, width, height), 0, 0);
  return element;
}

// Scrolls just enough to show the layer you're on, when it changed or the panel just opened.
function revealActiveLayer(list) {
  if (revealedLayer === doc.manifest.activeLayer) return;
  revealedLayer = doc.manifest.activeLayer;
  const row = list.querySelector(`[data-layer="${revealedLayer}"]`);
  if (!row) return;
  const edge = 28;
  const top = row.offsetTop - list.offsetTop;
  if (top - edge < list.scrollTop) list.scrollTop = Math.max(0, top - edge);
  else if (top + row.offsetHeight + edge > list.scrollTop + list.clientHeight) list.scrollTop = top + row.offsetHeight + edge - list.clientHeight;
}

// Starts choosing several layers, with this one already chosen, or chooses or drops one more.
function pickLayer(layer) {
  finishRename(true);
  pickingLayers = true;
  if (layer && !pickedLayers.delete(layer.id)) pickedLayers.add(layer.id);
  refreshLayers();
}

function stopPickingLayers() {
  pickingLayers = false;
  pickedLayers.clear();
  refreshLayers();
}

// With transparency locked, paint only lands where the layer already has some.
function toggleAlphaLock(layer) {
  editLayers(() => { layerById(layer.id).alphaLock = !layer.alphaLock; }, { structural: false });
  refreshLayers();
}

function layersPanel() {
  const active = activeLayer();
  const body = h("div", { className: "column" },
    pickingLayers ? h("div", { className: "row header picking" },
      h("div", { className: "title grow" }, tr("Chosen layers: %1", pickedLayers.size)),
      smallChip("Done", true, stopPickingLayers)) : h("div", { className: "row header" },
      h("div", { className: "title grow" }, "Layers"),
      h("button", { className: "icon", ariaLabel: "Select layers", innerHTML: ICONS.check_layers, onClick: () => pickLayer(null) }),
      // In an animation every layer is a frame, so there's nothing below for it to change.
      !doc.manifest.animation && h("button", { className: "icon", ariaLabel: "Add adjustment layer", innerHTML: ICONS.adjust, onClick: () => addAdjustment() }),
      h("button", { className: "icon", ariaLabel: "Add layer", innerHTML: ICONS.add, onClick: () => addLayer() })));
  const list = h("div", { className: "column gap layer-list", onScroll: (event) => { layerListScroll = event.target.scrollTop; } });
  let shownGroup = 0;
  for (const layer of [...layers()].reverse()) {
    const group = groupsOf().find((it) => it.id === layer.group);
    if (group && group.id !== shownGroup) list.append(groupRow(group, list));
    shownGroup = group?.id || 0;
    if (group?.collapsed) continue;
    const row = layerRow(layer);
    row.dataset.block = group ? `g${group.id}` : `l${layer.id}`;
    row.dataset.layer = String(layer.id);
    row.style.marginLeft = `${(group ? 12 : 0) + (layer.clip ? 20 : 0)}px`;
    list.append(row);
  }
  body.append(list);
  if (pickingLayers) {
    body.append(gap(layerPickActions()));
    return body;
  }
  if (!active) return body;
  // The list scrolls on its own, so the layer's tools stay in reach however many layers there are.
  body.append(gap(h("div", { className: "layer-divider" })));
  const blendChip = smallChip(`${BLEND_MODES[active.blend || 0]} ▾`, false, () => chooseBlend(blendChip, active));
  body.append(gap(h("div", { className: "row" },
    h("div", { className: "small" }, "Opacity"),
    h("input", {
      className: "range grow", type: "range", min: "0", max: "100", value: String(Math.round(active.opacity * 100)), ariaLabel: "Layer opacity",
      onInput: (event) => {
        const value = Number(event.target.value) / 100;
        editLayers(() => { layerById(active.id).opacity = value; }, { mergeKey: `opacity${active.id}`, structural: false });
      },
    }),
    !active.adjust && blendChip)));
  const tile = (icon, title, click, selected = false) => h("button", { className: selected ? "icon-tile on" : "icon-tile", ariaLabel: title, onClick: click },
    svg(icon), h("span", {}, title));
  if (active.adjust) {
    body.append(gap(h("div", { className: "tile-grid six" },
      tile("adjust", "Edit", () => openAdjustment()),
      tile("clip", "Clip", () => {
        setClip(active, !active.clip);
        refreshLayers();
      }, active.clip),
      tile("duplicate", "Duplicate", () => duplicateLayer(active)),
      tile("merge", "Merge", () => mergeDown(active)),
      tile("group", active.group ? "Ungroup" : "Group", () => toggleGroup(active)),
      tile("trash", "Delete", () => deleteLayer(active)))),
    gap(h("div", { className: "small" }, "Paint on it to hide the effect. Erase to bring it back.")));
    return body;
  }
  body.append(gap(h("div", { className: "tile-grid six" },
    tile("transform", "Transform", () => startTransform()),
    tile("select", "Select", () => selectWholeLayer(active)),
    tile("liquify", "Liquify", () => startLiquify()),
    tile("filter", "Filters", () => openFilters()),
    tile("adjust", "Adjust", () => {
      setEditingMask(false);
      closePanel();
      showPanel("adjust", adjustPanel);
    }),
    tile("mask", "Mask", () => {
      if (!active.mask) addMask(); else setEditingMask(!editingMask);
      refreshLayers();
    }, editingMask),
    tile("clip", "Clip", () => {
      setClip(active, !active.clip);
      refreshLayers();
    }, active.clip),
    tile("lock", "Lock", () => toggleAlphaLock(active), active.alphaLock),
    tile("duplicate", "Duplicate", () => duplicateLayer(active)),
    tile("merge", "Merge", () => mergeDown(active)),
    tile("group", active.group ? "Ungroup" : "Group", () => toggleGroup(active)),
    tile("trash", "Delete", () => deleteLayer(active)))));
  if (active.mask) {
    body.append(gap(h("div", { className: "chips wrap" },
      smallChip(active.maskEnabled ? "Turn mask off" : "Turn mask on", false, () => {
        setMaskEnabled(active, !active.maskEnabled);
        refreshLayers();
      }),
      smallChip("Apply mask", false, () => {
        applyMask(active);
        refreshLayers();
      }),
      smallChip("Delete mask", false, () => {
        deleteMask(active);
        refreshLayers();
      }))));
  }
  if (active.text) body.append(gap(h("div", { className: "chips" }, smallChip("Edit text", false, () => askForText(active)))));
  body.append(gap(h("div", { className: "chips" },
    layers().filter((layer) => layer.visible).length >= 2 && smallChip("Merge visible", false, () => mergeVisible()),
    explained(smallChip("Reference", Boolean(active.reference), () => toggleReferenceLayer(layerById(active.id))), "Reference"),
    smallChip("Import", false, () => importLayerImage()))));
  if (editingMask) body.append(gap(h("div", { className: "small accent" }, "Painting on the mask. Tap Mask to return to the layer.")));
  return body;
}

function layerPickActions() {
  const picked = layers().filter((layer) => pickedLayers.has(layer.id));
  if (!picked.length) return h("div", { className: "small" }, "Tap the layers you want.");
  const hide = picked.some((layer) => layer.visible);
  const tile = (icon, title, click) => h("button", { className: "icon-tile", ariaLabel: title, onClick: click }, svg(icon), h("span", {}, title));
  return h("div", { className: "tile-grid" },
    tile("group", "Group", () => {
      const id = doc.manifest.nextGroupId++;
      editLayers(() => {
        groupsOf().push({ id, name: `Group ${id}`, visible: true, opacity: 1, collapsed: false });
        picked.forEach((layer) => { layerById(layer.id).group = id; });
      });
      stopPickingLayers();
    }),
    tile(hide ? "hidden" : "visible", hide ? "Hide" : "Show", () => {
      editLayers(() => picked.forEach((layer) => { layerById(layer.id).visible = !hide; }), { structural: false });
      refreshLayers();
    }),
    tile("merge", "Merge", () => {
      const places = picked.map((layer) => layers().indexOf(layer)).sort((a, b) => a - b);
      if (places[places.length - 1] - places[0] !== places.length - 1) {
        say("Pick layers next to each other");
      } else if (layers()[places[0]].adjust) {
        say("The lowest layer only changes color, so there's nothing to merge into.");
      } else {
        picked.slice(1).reverse().forEach((layer) => mergeDown(layerById(layer.id)));
        stopPickingLayers();
      }
    }),
    tile("trash", "Delete", () => {
      if (picked.length >= layers().length) {
        say("An artwork needs at least one layer");
        return;
      }
      setEditingMask(false);
      editLayers(() => {
        const first = layers().indexOf(picked[0]);
        doc.manifest.layers = layers().filter((layer) => !pickedLayers.has(layer.id));
        doc.manifest.activeLayer = layers()[Math.max(0, first - 1)].id;
      });
      stopPickingLayers();
    }));
}

function groupRow(group, list) {
  const key = `g${group.id}`;
  const handle = h("span", { className: "layer-handle", ariaLabel: `Reorder ${group.name}`, innerHTML: ICONS.handle });
  const row = h("div", {
    className: "group-row", role: "button", tabIndex: 0,
    onClick: () => {
      group.collapsed = !group.collapsed;
      markUnsaved();
      refreshLayers();
    },
    onContextmenu: (event) => {
      event.preventDefault();
      askSheet("Rename group", group.name, (name) => {
        editLayers(() => { groupsOf().find((it) => it.id === group.id).name = name; }, { structural: false });
        refreshLayers();
      });
    },
  }, handle, h("span", { className: "grow" }, `${group.collapsed ? "▸" : "▾"} ${group.name}`),
  h("button", {
    className: "icon", ariaLabel: `Show or hide ${group.name}`, innerHTML: ICONS[group.visible ? "visible" : "hidden"],
    onClick: (event) => {
      event.stopPropagation();
      editLayers(() => {
        const it = groupsOf().find((g) => g.id === group.id);
        it.visible = !it.visible;
      }, { structural: false });
      refreshLayers();
    },
  }));
  row.dataset.block = key;
  // Dragging the handle carries the group header and all its layers together.
  const block = () => [...list.children].filter((it) => it.dataset.block === key);
  let startY = 0;
  let scrolled = 0;
  handle.addEventListener("pointerdown", (event) => {
    event.stopPropagation();
    handle.setPointerCapture(event.pointerId);
    startY = event.clientY;
    scrolled = 0;
    block().forEach((it) => it.classList.add("dragging"));
  });
  handle.addEventListener("pointermove", (event) => {
    if (!handle.hasPointerCapture(event.pointerId)) return;
    scrolled += scrollWhileCarrying(list, event.clientY);
    const shift = toUi(event.clientY - startY) + scrolled;
    const carried = block();
    carried.forEach((it) => { it.style.transform = `translateY(${shift}px)`; });
    makeRoom(list, carried, shift);
  });
  const drop = (event, keep) => {
    if (!handle.hasPointerCapture(event.pointerId)) return;
    if (keep) dropBlock(list, key, toUi(event.clientY - startY) + scrolled);
    refreshLayers();
  };
  handle.addEventListener("pointerup", (event) => drop(event, true));
  handle.addEventListener("pointercancel", (event) => drop(event, false));
  handle.addEventListener("click", (event) => event.stopPropagation());
  return row;
}

// Places the list block tagged key (a group with its layers, or one loose layer) wherever its
// middle lands after moving shift, among the other blocks.
// While a row or a group is carried, the rows it passes slide aside to show where it will land.
function makeRoom(list, carried, shift) {
  const first = Math.min(...carried.map((it) => it.offsetTop));
  const last = Math.max(...carried.map((it) => it.offsetTop + it.offsetHeight));
  const room = last - first + LAYER_GAP;
  const middle = (first + last) / 2 + shift;
  for (const row of list.children) {
    if (carried.includes(row)) continue;
    const top = row.offsetTop;
    const bottom = top + row.offsetHeight;
    const center = (top + bottom) / 2;
    const target = top >= last && center < middle ? -room : bottom <= first && center > middle ? room : 0;
    row.style.transform = target ? `translateY(${target}px)` : "";
  }
}

// Scrolls the list when a carried row nears its top or bottom, and returns how far it went.
function scrollWhileCarrying(list, clientY) {
  const box = list.getBoundingClientRect();
  const edge = 36 * uiScale();
  const step = clientY < box.top + edge ? -10 : clientY > box.bottom - edge ? 10 : 0;
  const before = list.scrollTop;
  if (step) list.scrollTop += step;
  return list.scrollTop - before;
}

// Where a dragged layer lands, as dropLayer() in Model.kt: just under an open group's header or
// between two of its layers it joins that group; anywhere else it's on its own.
function dropLayerOrder(order, groupOf, layerId, rows, slot) {
  const topFirst = [...order].reverse().filter((id) => id !== layerId);
  const above = rows[slot - 1];
  const below = rows[slot];
  let group = 0;
  if (above?.header && !above.collapsed) group = above.group;
  else if (above && !above.header && above.group && below && !below.header && below.group === above.group) group = above.group;
  const members = (id) => topFirst.map((it, index) => (groupOf.get(it) === id ? index : -1)).filter((index) => index >= 0);
  let at = 0;
  if (above?.header) {
    const found = members(above.group);
    at = above.collapsed ? (found.length ? Math.max(...found) + 1 : 0) : (found.length ? Math.min(...found) : topFirst.length);
  } else if (above) {
    at = topFirst.indexOf(above.id) + 1;
  }
  topFirst.splice(Math.min(Math.max(at, 0), topFirst.length), 0, layerId);
  return [topFirst.reverse(), group];
}

function dropLayerRow(list, layer, row, shift) {
  const middle = row.offsetTop + row.offsetHeight / 2 + shift;
  const others = [...list.children].filter((it) => it !== row);
  const rows = others.map((view) => {
    if (view.dataset.layer) {
      const id = Number(view.dataset.layer);
      return { id, group: layerById(id)?.group || 0 };
    }
    const id = Number(view.dataset.block.slice(1));
    return { header: true, group: id, collapsed: Boolean(groupsOf().find((it) => it.id === id)?.collapsed) };
  });
  const slot = others.filter((it) => it.offsetTop + it.offsetHeight / 2 < middle).length;
  const before = layers().map((it) => it.id);
  const [bottomFirst, group] = dropLayerOrder(before, new Map(layers().map((it) => [it.id, it.group || 0])), layer.id, rows, slot);
  if (bottomFirst.join() === before.join() && group === (layer.group || 0)) {
    refreshLayers();
    return;
  }
  editLayers(() => {
    const byId = new Map(layers().map((it) => [it.id, it]));
    layers().splice(0, layers().length, ...bottomFirst.map((id) => byId.get(id)));
    byId.get(layer.id).group = group;
    // A group its last layer left goes too.
    const kept = groupsOf().filter((candidate) => layers().some((it) => it.group === candidate.id));
    groupsOf().splice(0, groupsOf().length, ...kept);
  });
  refreshLayers();
}

function dropBlock(list, key, shift) {
  const spans = new Map();
  for (const view of list.children) {
    const tag = view.dataset.block;
    if (!tag) continue;
    const top = view.offsetTop;
    const bottom = top + view.offsetHeight;
    const span = spans.get(tag);
    spans.set(tag, span ? [Math.min(span[0], top), Math.max(span[1], bottom)] : [top, bottom]);
  }
  const own = spans.get(key);
  if (!own) return;
  spans.delete(key);
  const middle = (own[0] + own[1]) / 2 + shift;
  const order = [...spans.keys()];
  order.splice([...spans.values()].filter(([top, bottom]) => (top + bottom) / 2 < middle).length, 0, key);
  moveBlocks(order);
}

// Puts the layers in the order of the blocks, listed top first as the panel shows them.
function moveBlocks(order) {
  const topFirst = order.flatMap((tag) => {
    const id = Number(tag.slice(1));
    return tag[0] === "g" ? layers().filter((it) => it.group === id).reverse() : [layerById(id)].filter(Boolean);
  });
  const reordered = topFirst.reverse();
  if (reordered.length !== layers().length || reordered.every((it, index) => it === layers()[index])) return;
  editLayers(() => { layers().splice(0, layers().length, ...reordered); });
  refreshLayers();
}

// --- QuickMenu and quick opacity, as on Android ----------------------------------------------

const QUICK_ACTIONS = {
  undo: ["undo", "Undo", () => undo()],
  redo: ["redo", "Redo", () => redo()],
  brush: ["brush", "Brush", () => selectTool(lastBrush)],
  eraser: ["eraser", "Eraser", () => selectTool(lastEraser)],
  layer: ["add", "New layer", () => addLayer()],
  merge: ["merge", "Merge down", () => activeLayer() && mergeDown(activeLayer())],
  flip: ["flip", "Flip canvas", () => flipCanvas()],
  fit: ["fit", "Fit canvas", () => fitView()],
  hide: ["view", "Hide tools", () => { if (!interfaceHidden) toggleInterface(); }],
  select: ["select", "Select layer", () => activeLayer() && selectWholeLayer(activeLayer())],
  opacity: ["opacity", "Layer opacity", () => activeLayer() && quickOpacity(activeLayer())],
};
const DEFAULT_QUICK = ["undo", "redo", "eraser", "layer", "flip", "opacity"];
const quickSlots = () => {
  const saved = String(loadPreference("quickMenu", "")).split(",").filter((key) => QUICK_ACTIONS[key]);
  return saved.length === DEFAULT_QUICK.length ? saved : [...DEFAULT_QUICK];
};
let quickMenu = null;

function hideQuickMenu() {
  quickMenu?.remove();
  quickMenu = null;
}

// Six shortcuts in a ring around x, y on the screen. Tap one to use it; hold one to choose what it does.
function showQuickMenu(x, y, choosing = -1) {
  hideQuickMenu();
  const slots = quickSlots();
  const menu = h("div", { className: choosing >= 0 ? "quick-menu choosing" : "quick-menu" });
  menu.style.left = `${toUi(x)}px`;
  menu.style.top = `${toUi(y)}px`;
  if (choosing >= 0) {
    menu.append(h("div", { className: "tile-grid" }, Object.entries(QUICK_ACTIONS).map(([key, [icon, title]]) =>
      h("button", {
        className: key === slots[choosing] ? "icon-tile on" : "icon-tile", ariaLabel: title,
        onClick: () => {
          slots[choosing] = key;
          savePreference("quickMenu", slots.join(","));
          showQuickMenu(x, y);
        },
      }, svg(icon), h("span", {}, title)))));
  } else {
    menu.append(h("span", { className: "quick-center" }));
    slots.forEach((key, index) => {
      const [icon, title, run] = QUICK_ACTIONS[key];
      const angle = -Math.PI / 2 + index * 2 * Math.PI / slots.length;
      let held = 0;
      const button = h("button", {
        className: "quick-slot", ariaLabel: title, innerHTML: ICONS[icon],
        onClick: () => {
          if (held === -1) return;
          hideQuickMenu();
          run();
        },
      });
      button.style.left = `${Math.cos(angle) * 68}px`;
      button.style.top = `${Math.sin(angle) * 68}px`;
      button.addEventListener("pointerdown", () => {
        held = setTimeout(() => {
          held = -1;
          showQuickMenu(x, y, index);
        }, 450);
      });
      button.addEventListener("pointerup", () => { if (held > 0) clearTimeout(held); });
      button.addEventListener("pointerleave", () => { if (held > 0) clearTimeout(held); });
      menu.append(button);
    });
  }
  document.body.append(menu);
  quickMenu = menu;
  // A tap anywhere else closes it.
  setTimeout(() => {
    const away = (event) => {
      if (quickMenu !== menu || menu.contains(event.target)) return;
      hideQuickMenu();
      document.removeEventListener("pointerdown", away, true);
    };
    document.addEventListener("pointerdown", away, true);
  }, 0);
}

let opacityPill = null;

// Changes a layer's opacity by sliding anywhere on the canvas, as a two-finger tap on its row starts it.
function quickOpacity(layer) {
  closePanel();
  hideMoreBar();
  opacityPill?.remove();
  const text = h("div", {});
  const show = () => { text.textContent = tr("%1 · %2%", layer.name, Math.round(layerById(layer.id).opacity * 100)); };
  show();
  opacityPill = h("div", { className: "opacity-pill" }, text, h("div", { className: "small" }, "Slide left or right. Tap to finish."));
  document.body.append(opacityPill);
  let startX = 0;
  let startOpacity = 1;
  let travelled = 0;
  guideTouch = (event, phase) => {
    if (phase === "down") {
      startX = event.clientX;
      startOpacity = layerById(layer.id).opacity;
      travelled = 0;
    } else if (phase === "move") {
      travelled = Math.max(travelled, Math.abs(event.clientX - startX));
      const opacity = Math.min(1, Math.max(0, startOpacity + (event.clientX - startX) / (innerWidth * 0.6)));
      editLayers(() => { layerById(layer.id).opacity = opacity; }, { mergeKey: `opacity-${layer.id}`, structural: false });
      show();
    } else if (travelled < 8) {
      guideTouch = null;
      opacityPill?.remove();
      opacityPill = null;
    }
    return true;
  };
}

function layerRow(layer) {
  const selected = layer.id === doc.manifest.activeLayer;
  const highlighted = pickingLayers ? pickedLayers.has(layer.id) : selected;
  const handle = h("span", { className: "layer-handle", ariaLabel: `Reorder ${layer.name}`, innerHTML: ICONS.handle });
  const detail = [layer.blend ? tr(BLEND_MODES[layer.blend]) : null, layer.opacity < 0.995 ? `${Math.round(layer.opacity * 100)}%` : null,
    layer.reference ? tr("Reference") : null].filter(Boolean).join(" · ");
  const content = h("div", {
    className: highlighted ? "layer-row on" : "layer-row", role: "button", tabIndex: 0,
    onClick: () => {
      finishRename(true);
      if (pickingLayers) {
        if (!pickedLayers.delete(layer.id)) pickedLayers.add(layer.id);
      } else {
        selectLayer(layer);
      }
      refreshLayers();
    },
    onContextmenu: (event) => {
      event.preventDefault();
      startRename(layer);
    },
  }, handle, layer.adjust ? adjustmentThumbnail(layer) : soloThumbnail(layer),
  renamingLayer === layer.id ? renameField(layer) : h("span", {
    className: "layer-name", translate: false,
    // Tapping the name of the layer you're on renames it right there.
    onClick: (event) => {
      if (!selected || pickingLayers) return;
      event.stopPropagation();
      startRename(layer);
    },
  }, layer.mask ? `◐ ${layer.name}` : layer.name,
  // A quiet second line sums up the layer, so you don't have to open it to know.
  detail ? h("span", { className: "layer-blend" }, detail) : null),
  // The lock sits with the layer's tools, and shows here only while it's on.
  layer.alphaLock && h("button", {
    className: "icon", ariaLabel: "Lock transparency", innerHTML: ICONS.lock,
    onClick: (event) => {
      event.stopPropagation();
      toggleAlphaLock(layer);
    },
  }),
  h("button", {
    className: "icon", ariaLabel: `Show or hide ${layer.name}`, innerHTML: ICONS[layer.visible ? "visible" : "hidden"],
    onClick: (event) => {
      event.stopPropagation();
      editLayers(() => { layerById(layer.id).visible = !layer.visible; }, { structural: false });
      refreshLayers();
    },
  }));
  const action = (icon, name, className, click) => h("button", { className: `layer-action ${className}`, ariaLabel: name, innerHTML: ICONS[icon], onClick: click });
  const actions = h("div", { className: "layer-actions" },
    action("duplicate", "Duplicate", "", () => duplicateLayer(layer)),
    action("trash", "Delete", "delete", () => deleteLayer(layer)));
  const mark = h("span", { className: "layer-pick", innerHTML: ICONS.check_layers });
  const row = h("div", { className: "layer-slot" }, actions, mark, content);
  rowGestures(layer, row, content, handle);
  return row;
}

const LAYER_ACTIONS_WIDTH = 112;
const LAYER_PICK_WIDTH = 56;
const ROW_SLOP = 8;

// Slide a row left for its quick actions, right to pick it, or hold it and carry it, as LayerRowFrame.kt.
function rowGestures(layer, row, content, handle) {
  const fingers = new Set();
  let twoFingers = 0;
  let mode = "";
  let startX = 0;
  let startY = 0;
  let scrolled = 0;
  let shift = 0;
  let timer = 0;
  let swallow = false;
  const slide = (x) => {
    shift = x;
    content.style.transform = x ? `translateX(${x}px)` : "";
    if (x) row.dataset.slid = x < 0 ? "left" : "right";
    else delete row.dataset.slid;
  };
  const carryBy = (event) => {
    const list = row.parentElement;
    scrolled += scrollWhileCarrying(list, event.clientY);
    const by = toUi(event.clientY - startY) + scrolled;
    row.style.transform = `translateY(${by}px)`;
    makeRoom(list, [row], by);
  };
  const lift = (event) => {
    mode = "carry";
    startY = event.clientY;
    scrolled = 0;
    row.classList.add("dragging");
  };
  row.addEventListener("pointerdown", (event) => {
    swallow = false;
    if (event.button || event.target.closest(".layer-rename, .layer-actions")) return;
    for (const other of row.parentElement.querySelectorAll(".layer-slot")) {
      if (other !== row) other.dispatchEvent(new Event("closerow"));
    }
    if (event.pointerType === "touch") {
      fingers.add(event.pointerId);
      if (fingers.size === 2) {
        twoFingers = event.timeStamp;
        clearTimeout(timer);
        mode = "";
        return;
      }
    }
    startX = event.clientX;
    startY = event.clientY;
    if (handle.contains(event.target)) {
      row.setPointerCapture(event.pointerId);
      lift(event);
      return;
    }
    if (shift) {
      // A tap on the slid row only puts it back.
      slide(0);
      swallow = true;
      return;
    }
    mode = "down";
    timer = setTimeout(() => {
      if (mode !== "down") return;
      mode = "held";
      row.setPointerCapture(event.pointerId);
      content.classList.add("held");
    }, 500);
  });
  row.addEventListener("pointermove", (event) => {
    if (!mode) return;
    const dx = toUi(event.clientX - startX);
    const dy = toUi(event.clientY - startY);
    if (mode === "down") {
      if (Math.abs(dx) > ROW_SLOP && Math.abs(dx) > Math.abs(dy) * 1.5) {
        clearTimeout(timer);
        mode = "swipe";
        row.setPointerCapture(event.pointerId);
        content.classList.add("sliding");
      } else if (Math.hypot(dx, dy) > ROW_SLOP) {
        clearTimeout(timer);
        mode = "";
      }
    }
    if (mode === "held" && Math.abs(dy) > ROW_SLOP) {
      const from = startY;
      content.classList.remove("held");
      lift(event);
      startY = from;
    }
    if (mode === "carry") carryBy(event);
    if (mode === "swipe") slide(Math.min(LAYER_PICK_WIDTH, Math.max(pickingLayers ? 0 : -LAYER_ACTIONS_WIDTH, dx)));
  });
  const finish = (event, lifted) => {
    clearTimeout(timer);
    fingers.delete(event.pointerId);
    const done = mode;
    mode = "";
    content.classList.remove("held", "sliding");
    if (lifted && twoFingers && event.timeStamp - twoFingers < 350) {
      twoFingers = 0;
      fingers.clear();
      selectLayer(layer);
      quickOpacity(layer);
      return;
    }
    if (!lifted) twoFingers = 0;
    if (!done || done === "down") return;
    swallow = true;
    if (done === "carry") {
      const by = toUi(event.clientY - startY) + scrolled;
      if (lifted) dropLayerRow(row.parentElement, layer, row, by);
      else refreshLayers();
    } else if (done === "held") {
      if (lifted) startRename(layer);
    } else {
      const picked = lifted && shift > LAYER_PICK_WIDTH * 0.6;
      slide(lifted && shift < -LAYER_ACTIONS_WIDTH / 2 ? -LAYER_ACTIONS_WIDTH : 0);
      if (picked) pickLayer(layer);
    }
  };
  row.addEventListener("pointerup", (event) => finish(event, true));
  row.addEventListener("pointercancel", (event) => finish(event, false));
  row.addEventListener("closerow", () => { if (shift) slide(0); });
  // The click that ends a gesture isn't a tap on the row.
  row.addEventListener("click", (event) => {
    if (!swallow) return;
    swallow = false;
    event.stopPropagation();
    event.preventDefault();
  }, true);
}

// The blend modes in a small list under their chip.
function chooseBlend(anchor, layer) {
  document.querySelector(".blend-list")?.remove();
  const box = anchor.getBoundingClientRect();
  const list = h("div", { className: "blend-list" }, BLEND_GROUPS.map((indices, group) => [
    group > 0 ? h("div", { className: "blend-divider" }) : null,
    indices.map((index) => h("button", {
      className: index === (layer.blend || 0) ? "on" : "",
      onClick: () => {
        list.remove();
        editLayers(() => { layerById(layer.id).blend = index; }, { structural: false });
        refreshLayers();
      },
    }, BLEND_MODES[index])),
  ]).flat(2));
  // The chip sits low in the layers panel, so the list opens above it when that has more room.
  const below = toUi(window.innerHeight - box.bottom);
  const above = toUi(box.top);
  if (above > below) {
    list.style.bottom = `${below + toUi(box.height) + 4}px`;
    list.style.maxHeight = `${above - 16}px`;
    list.style.right = `${toUi(window.innerWidth - box.right)}px`;
    studioView.append(list);
    const awayAbove = (event) => {
      if (!list.contains(event.target)) {
        list.remove();
        document.removeEventListener("pointerdown", awayAbove, true);
      }
    };
    document.addEventListener("pointerdown", awayAbove, true);
    return;
  }
  list.style.maxHeight = `${below - 16}px`;
  list.style.top = `${toUi(box.bottom) + 4}px`;
  list.style.right = `${toUi(window.innerWidth - box.right)}px`;
  studioView.append(list);
  const away = (event) => {
    if (!list.contains(event.target)) {
      list.remove();
      document.removeEventListener("pointerdown", away, true);
    }
  };
  document.addEventListener("pointerdown", away, true);
}

// --- Companion, as MainActivity's companion, peek, and notes -------------------------------------

const PEEK_SIZE = 60;
const PEEK_OVERLAP = 24;
const PEEK_TILT = 10;
const HANDS_OVERLAP = 19;
const HANDS_OVERHANG = 1;
const HIDE_MS = 480;
const HIDE_HOP = 26;
const NAP_DELAY_MS = 90_000;
const NEW_SITTING_MS = 6 * 60 * 60 * 1000;
const BUBBLE_TAIL = 10;

const companionCanvas = document.getElementById("companion");
const peekCanvas = document.getElementById("peek");
const handsCanvas = document.getElementById("hands");
let companionLook = loadPreference("mascot", "PAINT_DROP");
const companion = new Companion(companionCanvas, { look: companionLook });
const peek = new Companion(peekCanvas, { look: companionLook });
let companionX = loadPreference("companionX", null);
let companionY = loadPreference("companionY", null);
let companionVisible = loadPreference("companion", true);
let unreadTips = false;
let report = null;  // The latest analysis of the open artwork.
let progress = null;  // A note on how far the artwork came since the last sitting.
let referenceMatch = null;  // How close the artwork is to its references, from match.js.
let matchedFiles = [];  // The references it was compared with, as {name, file, time}.
let matchedScope = "NEWEST";
let matchedBoards = {};
const referenceProfiles = new Map();  // Reference file name and time -> its profile.
let tipIndex = 0;
let ideaIndex = 0;
let companionSection = 0;  // 1 why, 2 companion settings, 5 idea, 6 comparison.
let comparison = null;
let earlier = null;
let earlierLoaded = false;
let latestSnapshot = null;
let napTimer = 0;

function restingMood() {
  return unreadTips ? "tip" : "idle";
}

function setCompanionMood(mood) {
  companion.setMood(mood);
  peek.setMood(mood === "thinking" ? restingMood() : mood);
}

function scheduleNap() {
  clearTimeout(napTimer);
  napTimer = setTimeout(() => {
    if (!unreadTips) setCompanionMood("nap");
  }, NAP_DELAY_MS);
}

function placeCompanion() {
  const size = 56;
  const x = companionX === null ? 12 : Math.min(Math.max(0, companionX), viewWidth() - size);
  const y = companionY === null ? viewHeight() - size - 12 : Math.min(Math.max(0, companionY), viewHeight() - size);
  companionCanvas.style.left = `${x}px`;
  companionCanvas.style.top = `${y}px`;
  companionCanvas.style.bottom = "auto";
  return [x, y];
}

// Where the resting companion peeks from behind the toolbar's right end, and where its hands hold on.
function peekSpot() {
  const left = document.getElementById("left");
  const x = 12 + left.offsetWidth - PEEK_OVERLAP;
  const y = 12 + left.offsetHeight / 2 - PEEK_SIZE / 2;
  handsCanvas.style.left = `${12 + left.offsetWidth - HANDS_OVERLAP}px`;
  handsCanvas.style.top = `${12 - HANDS_OVERHANG}px`;
  handsCanvas.style.height = `${left.offsetHeight + HANDS_OVERHANG * 2}px`;
  return [x, y];
}

function placePeek(x, y, share) {
  peekCanvas.style.left = `${x}px`;
  peekCanvas.style.top = `${y}px`;
  peekCanvas.style.transform = `rotate(${PEEK_TILT * share}deg)`;
  peek.setPeek(share);
}

function showCompanionState() {
  const [x, y] = peekSpot();
  companionCanvas.hidden = !companionVisible || interfaceHidden;
  peekCanvas.hidden = companionVisible || interfaceHidden;
  handsCanvas.hidden = companionVisible || interfaceHidden;
  if (!companionVisible) {
    placePeek(x, y, 1);
    drawHands(handsCanvas, companionLook, color);
  }
}

// Hops between the corner and the toolbar, as moveCompanion() does on Android.
function setCompanionVisible(visible) {
  companionVisible = visible;
  savePreference("companion", visible);
  closePanel();
  const [restX, restY] = placeCompanion().map((v) => v - (PEEK_SIZE - 56) / 2);
  const [peekX, peekY] = peekSpot();
  companionCanvas.hidden = true;
  handsCanvas.hidden = true;
  peekCanvas.hidden = false;
  peek.setColor(color);
  peek.setMood(restingMood());
  const start = performance.now();
  const step = (now) => {
    const t = Math.min(1, (now - start) / HIDE_MS);
    const eased = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
    const share = visible ? 1 - eased : eased;
    const hop = Math.sin(t * Math.PI) * HIDE_HOP;
    placePeek(restX + (peekX - restX) * share, restY + (peekY - restY) * share - hop, share);
    if (t < 1) {
      requestAnimationFrame(step);
    } else {
      showCompanionState();
    }
  };
  requestAnimationFrame(step);
}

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
    companionX = originX + dx;
    companionY = originY + dy;
    placeCompanion();
    if (panelKey === "companion") closePanel();
  });
  companionCanvas.addEventListener("pointerup", () => {
    if (dragged) {
      savePreference("companionX", companionX);
      savePreference("companionY", companionY);
    } else {
      unreadTips = false;
      setCompanionMood("idle");
      togglePanel("companion", companionPanel);
    }
  });
}

// --- What the companion notices ---------------------------------------------------------------

// Runs after each save on the new thumbnail, as MainActivity.analyze() does.
async function analyze(target, pixels, width, height) {
  const lightDegrees = { LEFT: 180, TOP: 270, RIGHT: 0 }[target.manifest.light] ?? null;
  const result = analyzeArtwork(pixels, width, height, lightDegrees);
  const now = { time: Date.now(), contrast: result.contrast, coverage: result.coverage, colored: result.colored };
  latestSnapshot = now;
  if (!earlierLoaded) {
    earlierLoaded = true;
    await store.saveFirstSnapshot(target, now).catch(() => {});
    const saved = await store.snapshot(target).catch(() => null);
    if (!saved || now.time - saved.time >= NEW_SITTING_MS) {
      await store.saveSnapshot(target, now).catch(() => {});
      earlier = saved;
    }
  }
  const matched = await matchReferences(target, pixels, width, height).catch((error) => {
    console.error(error);
    return null;
  });
  if (doc !== target) return;
  const note = earlier ? progressNote(earlier, now) : null;
  const cover = target.manifest.print ? coverRead(target.manifest.print, pixels, width, height) : null;
  const changed = JSON.stringify(result.tips.map((tip) => tip.text)) !== JSON.stringify((report?.tips || []).map((tip) => tip.text)) ||
    cover?.text !== coverNote?.text;
  coverNote = cover;
  const matchChanged = matched?.match?.summary !== referenceMatch?.summary;
  report = result;
  progress = note;
  referenceMatch = matched?.match || null;
  matchedFiles = matched?.files || [];
  matchedScope = matched?.scope || "NEWEST";
  matchedBoards = matched?.boards || {};
  if ((changed || matchChanged) && result.tips.length) unreadTips = true;
  const topic = result.tips.find((tip) => WARMUP_TOPICS.includes(tip.topic));
  if (topic) savePreference("warmupTopic", topic.topic);
  if (panelKey === "companion") {
    rerender();
  } else {
    setCompanionMood(restingMood());
  }
}

// Compares the artwork with the references the companion reads, as MainActivity.referenceChoice()
// and analyze() do.
async function matchReferences(target, pixels, width, height) {
  const project = target.manifest.project || "";
  const all = await store.references(project);
  if (!all.length) return null;
  const open = doc === target ? new Set(references.keys()) : new Set();
  const choice = aspectReferences(all.map((reference) => reference.name), open, await store.referenceNotes(project),
    await store.boardPurposes(project), target.manifest.followedBoards || []);
  const byName = new Map(all.map((reference) => [reference.name, reference]));
  const files = choice.names.map((name) => byName.get(name));
  const profiles = [];
  for (const reference of files) {
    const key = `${reference.name}:${reference.time}`;
    if (!referenceProfiles.has(key)) {
      const bitmap = await decodeReference(reference.file, REFERENCE_PROFILE_SIZE).catch(() => null);
      if (!bitmap) continue;
      const smallHeight = Math.max(1, Math.round(REFERENCE_PROFILE_SIZE * bitmap.height / bitmap.width));
      const surface = new OffscreenCanvas(REFERENCE_PROFILE_SIZE, smallHeight);
      const c = surface.getContext("2d");
      c.fillStyle = "#FFFFFF";
      c.fillRect(0, 0, REFERENCE_PROFILE_SIZE, smallHeight);
      c.drawImage(bitmap, 0, 0, REFERENCE_PROFILE_SIZE, smallHeight);
      bitmap.close?.();
      referenceProfiles.set(key, profileImage(c.getImageData(0, 0, REFERENCE_PROFILE_SIZE, smallHeight).data, REFERENCE_PROFILE_SIZE, smallHeight));
    }
    profiles.push(referenceProfiles.get(key));
  }
  const art = profileImage(pixels, width, height);
  const match = profiles.length === files.length ? compareWithReferences(art, profiles, choice.aspects) : compareWithReferences(art, profiles);
  return { match, files, scope: choice.scope, boards: choice.boards };
}

function mutedNotes() {
  return new Set(loadPreference("mutedNotes", []));
}

function mutedTopics() {
  return loadPreference("mutedTopics", {});
}

function muteNote(tip) {
  const topics = mutedTopics();
  topics[tip.topic] = (topics[tip.topic] || 0) + 1;
  savePreference("mutedNotes", [...mutedNotes(), tip.text]);
  savePreference("mutedTopics", topics);
  companionSection = 0;
  rerender();
}

let coverNote = null;

function companionTips() {
  const all = [];
  if (progress) all.push({ topic: "Progress", text: progress, why: "", marks: [], action: null });
  if (coverNote) all.push(coverNote);
  if (referenceMatch) {
    const match = referenceMatch;
    const board = matchedBoards[match.weakest]?.[0];
    all.push({
      topic: "Your references",
      text: [match.summary, match.advice, board && `From your ${board} references.`].filter(Boolean).join(" "),
      why: match.why,
      marks: match.marksCanvas
        ? [{ label: "Furthest from your reference", shape: "RING", x1: match.farthest[0], y1: match.farthest[1], x2: 0.07, y2: 0 }]
        : [],
      action: "OPEN_REFERENCE",
    });
  }
  const perspectiveNote = perspectiveLog.summary();
  if (perspectiveNote) {
    const line = perspectiveLog.driftedLine;
    all.push({
      topic: "Perspective", text: perspectiveNote, why: "A straight line counts as drifted when it's over 4° from the guide.",
      marks: line ? [{ label: "This line drifts", shape: "LINE", x1: line[0] / doc.width, y1: line[1] / doc.height, x2: line[2] / doc.width, y2: line[3] / doc.height }] : [],
      action: "OPEN_GUIDES",
    });
  }
  return withoutMuted(all.concat(report?.tips || []), mutedNotes(), mutedTopics());
}

function currentTip() {
  const tips = companionTips();
  return tips.length ? tips[((tipIndex % tips.length) + tips.length) % tips.length] : null;
}

function companionPanel() {
  return h("div", { className: "companion-note" },
    h("button", { className: "hide-companion", ariaLabel: "Hide companion", title: "Hide companion", onClick: () => setCompanionVisible(false) }, svg("hidden")),
    companionNote());
}

const TOPIC_ICONS = {
  Palette: "palette", Values: "adjust", Light: "fx_light", Silhouette: "figure", "Your references": "references",
  "Next step": "brush", Composition: "view", Perspective: "view",
};

// What the note is about, and a dot for each note there is, with this one lit.
function noteHeader(tip, tips) {
  const current = tips.indexOf(tip);
  return h("div", { className: "note-header" },
    h("span", { className: "note-icon", innerHTML: ICONS[TOPIC_ICONS[tip.topic] || "companion"] }),
    h("span", { className: "caption" }, tip.topic),
    tips.length > 1 && h("span", { className: "note-dots", role: "img", ariaLabel: `Note ${current + 1} of ${tips.length}` },
      tips.map((_, index) => h("span", { className: index === current ? "on" : "" }))));
}

function companionNote() {
  const feedback = warmupFeedbackNote();
  if (feedback) return feedback;
  const body = h("div", { className: "column" });
  const beside = (element) => {
    element.classList.add("beside");
    return element;
  };
  const tips = companionTips();
  const tip = currentTip();
  if (!tip) {
    body.append(beside(h("div", { className: "note-text" }, "Draw a little more, then pause. I'll have a note for you.")));
  } else {
    body.append(beside(noteHeader(tip, tips)), gap(h("div", { className: "note-text" }, tip.text)));
    // What to do about the note comes first; everything else about it sits quietly below.
    const next = tips.length > 1 && smallChip("Next", false, () => {
      tipIndex++;
      rerender();
    });
    const chip = noteChip(tip);
    if (chip || next) body.append(gap(h("div", { className: "chips" }, chip, next)));
    body.append(gap(h("div", { className: "note-line" })));
  }
  const actions = [];
  const toggleSection = (section) => () => {
    companionSection = companionSection === section ? 0 : section;
    rerender();
  };
  if (tip?.why) actions.push(smallChip("Why", companionSection === 1, toggleSection(1)));
  if (referenceMatch) actions.push(smallChip("Match", companionSection === 3, toggleSection(3)));
  if (report?.ideas?.length) {
    actions.push(smallChip("Idea", companionSection === 5, () => {
      if (companionSection === 5) ideaIndex++;
      companionSection = 5;
      rerender();
    }));
  }
  actions.push(smallChip("Companion", companionSection === 2, toggleSection(2)));
  body.append(gap(h("div", { className: "chips wrap" }, actions)));

  if (companionSection === 5 && report?.ideas?.length) {
    const idea = report.ideas[ideaIndex % report.ideas.length];
    body.append(gap(h("div", { className: "small" }, "Idea")), h("div", { className: "note-text" }, idea.text));
    const brushKind = allBrushes().find((kind) => kind.id === idea.brushId);
    if (brushKind || idea.accentHue !== undefined) {
      body.append(gap(h("div", { className: "chips" }, smallChip("Try it", true, () => {
        if (brushKind) selectTool(brushKind);
        if (idea.accentHue !== undefined) {
          const [x, y] = placeCompanion();
          flashPickRing(hsvToColor([idea.accentHue, 0.7, 0.85]), x + 28, y);
        }
        closePanel();
      }))));
    }
  }
  const match = referenceMatch;
  if (companionSection === 3 && match) {
    const scope = {
      OPEN: "Compared with your open references",
      BOARDS: `Compared with: ${[...new Set(Object.values(matchedBoards).flat())].join(", ")}`,
      STARRED: "Compared with your starred references",
      NEWEST: `Compared with your ${matchedFiles.length} newest references`,
    }[matchedScope];
    body.append(gap(h("div", { className: "small" }, scope)));
    for (const area of match.areas) {
      body.append(gap(h("div", { className: "match-row" },
        h("div", { className: "caption match-name" }, area.name),
        h("div", { className: "match-bar", role: "progressbar", ariaLabel: `${area.name} match`, ariaValueNow: String(Math.round(area.score * 100)) },
          h("span", { style: { width: `${Math.round(area.score * 100)}%` } })))));
    }
    if (match.colors.length) {
      body.append(gap(h("div", { className: "caption" }, "Colors to try")),
        h("div", { className: "match-colors" }, match.colors.map((value) => h("button", {
          ariaLabel: "Use this color", style: { background: value },
          onClick: (event) => {
            const box = event.currentTarget.getBoundingClientRect();
            flashPickRing(value, box.left + box.width / 2, box.top);
          },
        }))));
    }
  }
  if (companionSection === 1 && tip) {
    body.append(gap(h("div", { className: "caption" }, tip.why)));
    if (tip.topic === "Your references" && match) {
      const closest = matchedFiles[match.closest];
      const pair = h("div", { className: "why-pair" });
      store.imageUrl(doc.id).then((url) => {
        if (url) pair.prepend(h("div", { className: "column" }, h("div", { className: "small" }, "Yours"), h("img", { src: url, alt: "Yours" })));
      }).catch(() => {});
      if (closest) {
        pair.append(h("div", { className: "column" }, h("div", { className: "small" }, "Closest reference"),
          h("img", { src: referencePreview(projectOf(), closest), alt: "Closest reference" })));
      }
      body.append(gap(pair));
    }
    if (report && (tip.topic === "Values" || tip.topic === "Silhouette")) {
      const preview = h("canvas", { className: "why-preview", width: report.width, height: report.height, ariaLabel: "Preview" });
      preview.getContext("2d").putImageData(new ImageData(tip.topic === "Values" ? report.values : report.silhouette, report.width, report.height), 0, 0);
      body.append(gap(h("div", { className: "column" }, h("div", { className: "small" }, "Preview"), preview)));
    }
  }
  if (companionSection === 6 && comparison) body.append(gap(h("div", { className: "note-text" }, comparison)));
  if (companionSection === 2) {
    const extras = [];
    if (tip) extras.push(smallChip("Not useful", false, () => muteNote(tip)));
    if (doc) {
      const compare = smallChip("Compare", false, () => compareVariations());
      compare.hidden = true;
      store.variations(doc.id).then((family) => { compare.hidden = family.length < 2; }).catch(() => {});
      extras.push(compare);
    }
    if (mutedNotes().size) {
      extras.push(smallChip("Bring notes back", false, () => {
        savePreference("mutedNotes", []);
        savePreference("mutedTopics", {});
        rerender();
      }));
    }
    if (extras.length) body.append(gap(h("div", { className: "chips wrap" }, extras)));
    body.append(gap(h("div", { className: "looks" }, LOOKS.map(([look, label]) => {
      const face = h("canvas", { className: "look-face" });
      const button = h("button", {
        className: look === companionLook ? "look on" : "look", ariaLabel: label, title: label,
        onClick: () => chooseCompanion(look),
      }, face);
      requestAnimationFrame(() => {
        const preview = new Companion(face, { look, blink: false, still: true });
        preview.setColor(color);
      });
      return button;
    }))));
  }
  showNoteMarks(tip?.marks || []);
  return body;
}

// --- Warm-ups, as MainActivity's warm-up bar and feedback -------------------------------------

const WARMUP_SIZE = 2048;
const WARMUP_READ_WIDTH = 512;
const WARMUP_NOTE_DELAY_MS = 900;
const warmupBar = document.getElementById("warmup-bar");
const warmupStrokes = [];
const undoneWarmupStrokes = [];
let strokePath = null;  // The stroke being drawn, as canvas x and y pairs.
let warmupScore = null;
let scoreBefore = 0;
let lastWarmupNote = null;
let lastWarmupMarks = [];

function sunLine(warmup, layout) {
  const sun = singleSun(warmup.kind, layout);
  return sun ? `The sun is at the ${sun.name}.` : null;
}

// Opens a fresh square canvas for one exercise: the guide underneath, a practice layer on top.
async function startWarmup(warmup, level = 2, seed = Math.floor(Math.random() * 2 ** 31)) {
  const layout = new WarmupLayout(seed, level);
  const next = await store.create("Warm-up", "", WARMUP_SIZE, WARMUP_SIZE);
  next.warmup = warmup;
  next.layout = layout;
  next.manifest.layers[0].name = "Guide";
  next.manifest.layers.push({ ...next.manifest.layers[0], id: 2, name: "Practice" });
  next.manifest.activeLayer = 2;
  next.manifest.nextLayerId = 3;
  warmupStrokes.length = 0;
  undoneWarmupStrokes.length = 0;
  warmupScore = null;
  lastWarmupNote = null;
  lastWarmupMarks = [];
  await openDocument(next);
  const surface = new OffscreenCanvas(WARMUP_SIZE, WARMUP_SIZE);
  const c = surface.getContext("2d");
  drawWarmupGuide(c, warmup.kind, WARMUP_SIZE, WARMUP_SIZE, layout);
  const pixels = c.getImageData(0, 0, WARMUP_SIZE, WARMUP_SIZE).data;
  // The engine keeps layers with premultiplied alpha, as Android's bitmaps do.
  for (let i = 0; i < pixels.length; i += 4) {
    const alpha = pixels[i + 3] / 255;
    pixels[i] = Math.round(pixels[i] * alpha);
    pixels[i + 1] = Math.round(pixels[i + 1] * alpha);
    pixels[i + 2] = Math.round(pixels[i + 2] * alpha);
  }
  const pointer = engine._malloc(pixels.length);
  engine.HEAPU8.set(pixels, pointer);
  engine._cap_write_layer(1, pointer);
  engine._free(pointer);
  queueCompose();
  showWarmupBar();
  const steps = [sunLine(warmup, layout), warmup.steps].filter(Boolean).join(" ");
  setTimeout(() => {
    if (doc === next) say(steps, true);
  }, WARMUP_NOTE_DELAY_MS);
}

// A slim bar at the bottom right with the exercise, its feedback, and where to go next.
function showWarmupBar() {
  const warmup = doc?.warmup;
  warmupBar.hidden = !warmup || interfaceHidden;
  if (!warmup) return;
  const sun = sunLine(warmup, doc.layout);
  warmupBar.replaceChildren(
    h("div", { className: "column" }, h("div", { className: "warmup-name" }, warmup.title), sun && h("div", { className: "warmup-sun" }, sun)),
    h("div", { className: "chips" },
      smallChip(lastWarmupNote === null ? "How did I do?" : "Look again", true, () => warmupFeedbackNow()),
      smallChip("Show me how", false, () => lessonSheet(warmup, { level: doc.layout.level })),
      smallChip("Again", false, () => startWarmup(warmup, doc.layout.level)),
      smallChip("Another", false, () => warmupPicker(companionLook, WARMUPS[(WARMUPS.indexOf(warmup) + 1) % WARMUPS.length], startWarmup)),
      smallChip("Finish", false, () => leaveStudio())));
}

// Reads what you drew and lets the companion comment on just what the exercise practices.
async function warmupFeedbackNow() {
  const target = doc;
  if (!target?.warmup) return;
  closePanel();
  setCompanionMood("thinking");
  const strokes = warmupStrokes.map((path) => path.map((value, index) => (index % 2 === 0 ? value / target.width : value / target.height)));
  const width = WARMUP_READ_WIDTH;
  const height = Math.max(1, Math.floor(width * target.height / target.width));
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(width, height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  await new Promise((resolve) => setTimeout(resolve, 0));
  const review = warmupReview(target.warmup.kind, new WarmupWork(strokes, pixels, width, height, target.layout));
  if (doc !== target) return;
  lastWarmupNote = review.text;
  warmupScore = review.score;
  scoreBefore = review.score === null ? 0 : practice.record(target.warmup.kind, target.layout.level, review.score);
  lastWarmupMarks = review.marks;
  setCompanionMood("idle");
  if (review.score >= PASSING_SCORE) companion.cheer();
  showWarmupBar();
  if (!companionVisible) setCompanionVisible(true);
  showPanel("companion", companionPanel);
}

// In a warm-up, the companion's bubble tells you how the exercise went.
function warmupFeedbackNote() {
  const warmup = doc?.warmup;
  if (!warmup || !lastWarmupNote) return null;
  showNoteMarks(lastWarmupMarks);
  const score = warmupScore;
  const harder = doc.layout.level + 1;
  const about = score >= PASSING_SCORE && scoreBefore < PASSING_SCORE ? "Passed!"
    : score > scoreBefore && scoreBefore > 0 ? "Your best yet"
      : scoreBefore > 0 ? `Your best: ${Math.max(score, scoreBefore)}`
        : `${PASSING_SCORE} or more passes it.`;
  return h("div", { className: "column" },
    score === null ? h("div", { className: "caption beside" }, warmup.title)
      : h("div", { className: "warmup-score beside" }, h("span", { className: "serif" }, `${score}`), h("span", { className: "caption" }, about)),
    h("div", { className: "note-text" }, lastWarmupNote),
    score !== null && score >= PASSING_SCORE && levelsOf(warmup.kind).includes(harder)
      && h("div", { className: "chips warmup-next" }, smallChip(`Try it on ${LEVEL_NAMES[harder - 1]}`, true, () => startWarmup(warmup, harder))));
}

// One tap from a note to the tool that helps with it.
function noteChip(tip) {
  const toggle = (active, on, off, change) => smallChip(active ? off : on, true, () => {
    change();
    engine._cap_set_view_options(viewMode, guide);
    queueCompose();
    rerender();
  });
  const open = (name, run) => smallChip(name, true, () => {
    closePanel();
    run();
  });
  switch (tip.action) {
    case "SEE_VALUES": return toggle(viewMode === 1, "See in gray", "Back to color", () => { viewMode = viewMode === 1 ? 0 : 1; });
    case "CHECK_SHAPES": return toggle(viewMode === 2, "See big shapes", "Back to color", () => { viewMode = viewMode === 2 ? 0 : 2; });
    case "SHOW_THIRDS": return toggle(guide === 1, "Show thirds", "Hide thirds", () => { guide = guide === 1 ? 0 : 1; });
    case "OPEN_COLORS": return open("Open colors", () => {
      colorBeforePanel = color;
      showPanel("color", colorPanel);
    });
    case "OPEN_GUIDES": return open("Open guides", () => showPanel("view", viewPanel));
    case "BLOCK_IN": return open("Use Chalk", () => {
      const chalk = allBrushes().find((kind) => kind.id === "chalk");
      if (chalk) selectTool(chalk);
    });
    case "SHADOW_LAYER": return open("Add a shadow layer", () => addLayer({ blend: 1 }));
    case "OPEN_REFERENCE": {
      const file = referenceMatch && matchedFiles[referenceMatch.closest];
      if (!file || references.has(file.name)) return null;
      return open("Open this reference", () => toggleReference(file));
    }
    default: return null;
  }
}

function chooseCompanion(look) {
  companionLook = look;
  savePreference("mascot", look);
  companion.setLook(look);
  peek.setLook(look);
  rerender();
}

// Finds which variation of this artwork reads clearest at a small size.
async function compareVariations() {
  const family = await store.variations(doc.id);
  const reports = [];
  for (const art of family) {
    const url = await store.imageUrl(art.id, false);
    if (!url) continue;
    const image = new Image();
    image.src = url;
    await image.decode().catch(() => {});
    URL.revokeObjectURL(url);
    if (!image.naturalWidth) continue;
    const surface = new OffscreenCanvas(image.naturalWidth, image.naturalHeight);
    const c = surface.getContext("2d");
    c.drawImage(image, 0, 0);
    const pixels = c.getImageData(0, 0, surface.width, surface.height).data;
    reports.push([art, analyzeArtwork(pixels, surface.width, surface.height)]);
  }
  const best = reports[clearestAtASmallSize(reports.map(([, result]) => result))]?.[0];
  comparison = best ? `${best.name} reads clearest at a small size. Its lights and darks separate the most.` : null;
  companionSection = 6;
  rerender();
}

// --- The marks a note points at, drawn on the overlay above the canvas ------------------------

let noteMarks = [];

function showNoteMarks(marks) {
  noteMarks = marks;
  drawOverlay();
}

function canvasToScreen(x, y) {
  const [a, b, c, d] = viewLinear();
  return [a * x + b * y + panX, c * x + d * y + panY];
}

// Book cover guides show unless turned off under Art direction.
const printGuidesShown = () => Boolean(doc?.manifest?.print) && localStorage.getItem("printGuides") !== "off";

function drawOverlay() {
  const c = overlayContext;
  c.clearRect(0, 0, overlay.width, overlay.height);
  if (printGuidesShown()) drawPrintGuides(c, doc.manifest.print, canvasWidth, canvasHeight, canvasToScreen, dpr * uiScale());
  if (opened) {
    drawModel(c);
    drawFigure(c);
    drawWarp(c);
    drawCloneRing(c);
  }
  if (sizeRingShown && opened) {
    c.beginPath();
    c.arc(overlay.width / 2, overlay.height / 2, settingsFor(brush).diameter / 2 * zoom, 0, Math.PI * 2);
    c.lineWidth = 3 * dpr * uiScale();
    c.strokeStyle = "rgba(0, 0, 0, 0.43)";
    c.stroke();
    c.lineWidth = dpr * uiScale();
    c.strokeStyle = "#FFFFFF";
    c.stroke();
  }
  if (shapePreview || (toolGesture && isLassoKind(toolGesture.kind))) drawLasso();
  if (liquifyRing) {
    const [x, y, radius] = liquifyRing;
    c.beginPath();
    c.arc(x, y, radius, 0, Math.PI * 2);
    c.lineWidth = 3 * dpr * uiScale();
    c.strokeStyle = "rgba(0, 0, 0, 0.43)";
    c.stroke();
    c.lineWidth = 1 * dpr * uiScale();
    c.strokeStyle = "#FFFFFF";
    c.stroke();
  }
  if (!noteMarks.length) return;
  const place = (x, y) => canvasToScreen(x * canvasWidth, y * canvasHeight);
  c.lineCap = "round";
  for (const mark of noteMarks) {
    const shape = new Path2D();
    let anchor;
    if (mark.shape === "RING") {
      const center = place(mark.x1, mark.y1);
      const edge = place(mark.x1 + mark.x2, mark.y1);
      const radius = Math.hypot(edge[0] - center[0], edge[1] - center[1]);
      shape.arc(center[0], center[1], radius, 0, Math.PI * 2);
      anchor = [center[0], center[1] + radius];
    } else if (mark.shape === "BOX") {
      const corners = [[mark.x1, mark.y1], [mark.x2, mark.y1], [mark.x2, mark.y2], [mark.x1, mark.y2]].map(([x, y]) => place(x, y));
      shape.moveTo(...corners[0]);
      corners.slice(1).forEach((corner) => shape.lineTo(...corner));
      shape.closePath();
      anchor = [(corners[2][0] + corners[3][0]) / 2, (corners[2][1] + corners[3][1]) / 2];
    } else {
      const start = place(mark.x1, mark.y1);
      const end = place(mark.x2, mark.y2);
      shape.moveTo(...start);
      shape.lineTo(...end);
      anchor = [(start[0] + end[0]) / 2, (start[1] + end[1]) / 2];
    }
    c.lineWidth = 4 * dpr * uiScale();
    c.strokeStyle = "rgba(0, 0, 0, 0.35)";
    c.stroke(shape);
    c.lineWidth = 2 * dpr * uiScale();
    c.strokeStyle = "#FFFFFF";
    c.stroke(shape);
    drawMarkLabel(c, mark.label, anchor[0], anchor[1] + 8 * dpr * uiScale());
  }
}

function drawMarkLabel(c, label, x, y) {
  const unit = dpr * uiScale();
  c.font = `${12 * unit}px Roboto, "Segoe UI", system-ui, sans-serif`;
  const padding = 8 * unit;
  const width = c.measureText(label).width + padding * 2;
  const height = 24 * unit;
  const edge = 72 * unit;
  const left = Math.min(Math.max(edge, x - width / 2), Math.max(edge, overlay.width - width - edge));
  const top = Math.min(Math.max(edge, y), Math.max(edge, overlay.height - height));
  c.fillStyle = "#2C2C2A";
  c.beginPath();
  c.roundRect(left, top, width, height, height / 2);
  c.fill();
  c.fillStyle = TEXT_COLOR;
  c.textBaseline = "middle";
  c.fillText(label, left + padding, top + height / 2);
}

// A loupe ring at a spot: the new color on top and the previous one below, for a moment.
function flashPickRing(next, x, y) {
  const previous = color;
  const ring = h("canvas", { className: "pick-ring", width: 96 * pixelRatio(), height: 96 * pixelRatio() });
  ring.style.left = `${x - 48}px`;
  ring.style.top = `${y - 96}px`;
  const c = ring.getContext("2d");
  const size = ring.width;
  const thickness = size * 0.16;
  const radius = size / 2 - thickness / 2 - 2;
  c.lineWidth = thickness + 4;
  c.strokeStyle = "#FFFFFF";
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI * 2);
  c.stroke();
  c.lineWidth = thickness;
  c.strokeStyle = next;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, Math.PI, Math.PI * 2);
  c.stroke();
  c.strokeStyle = previous;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI);
  c.stroke();
  studioView.append(ring);
  setColor(next);
  rememberColor();
  setTimeout(() => ring.remove(), 700);
}

// Places the bubble beside the companion, with a tail pointing at it.
function placeBubble() {
  const [x, y] = placeCompanion();
  const size = 56;
  const width = panel.offsetWidth;
  const height = panel.offsetHeight;
  const right = x + size + 2;
  const tailLeft = right + width <= viewWidth();
  const left = tailLeft ? right : Math.max(0, x - 2 - width);
  const top = Math.min(Math.max(0, y + size / 2 - height / 2), Math.max(0, viewHeight() - height));
  panel.style.left = `${left}px`;
  panel.style.top = `${top}px`;
  panel.classList.toggle("tail-left", tailLeft);
  panel.classList.toggle("tail-right", !tailLeft);
  const tailY = Math.min(Math.max(16 + BUBBLE_TAIL, y + 28 - top), height - 16 - BUBBLE_TAIL);
  panel.style.setProperty("--tail-y", `${tailY}px`);
}

const panelObserver = new MutationObserver(() => {
  if (!panel.classList.contains("bubble")) {
    panel.style.left = "";
    panel.style.top = "";
  }
});
panelObserver.observe(panel, { attributes: true, attributeFilter: ["class"] });

// --- Messages ----------------------------------------------------------------------------------

// Notes come from the studio's companion, in the brush color, as on Android.
function say(text, long = false) {
  sayNote(text, { long, look: companionLook, color });
}

function fail(text) {
  message.textContent = text;
  message.hidden = false;
  throw new Error(text);
}

// --- Artworks: opening, saving, and going home, as MainActivity -------------------------------

let store = null;
let waitingFolder = null;
// --- References, as referencesPanel() and the ReferenceHost in MainActivity ------------------------

const references = new Map();  // File name -> its open ReferenceWindow.
let referenceFilter = "";
let pickingReferences = false;
const pickedReferences = new Set();

const projectOf = () => doc.manifest.project || "";

const referenceHost = {
  changed: () => rememberReferences(),
  closed: (window) => {
    references.delete(window.state.file);
    window.dismiss();
    rememberReferences();
    if (panelKey === "references") showReferences();
  },
  pick: (value, x, y) => {
    pickedColor = value;
    showPickRing(value, x, y);
  },
  pickEnd: () => endPick(),
  palette: (window) => referencePalette(window),
  toLayer: (window) => referenceToLayer(window),
};

function rememberReferences() {
  doc.manifest.references = [...references.values()].map((window) => ({ ...window.state }));
  markUnsaved();
}

function closeReferences() {
  for (const window of references.values()) window.dismiss();
  references.clear();
}

async function restoreReferences() {
  closeReferences();
  const opening = doc;
  for (const state of doc.manifest.references || []) {
    const file = await store.referenceFile(projectOf(), state.file).catch(() => null);
    if (!file || doc !== opening) continue;
    const bitmap = await decodeReference(file).catch(() => null);
    if (bitmap && doc === opening) openReference({ ...state }, bitmap);
  }
}

function openReference(state, bitmap) {
  const window = new ReferenceWindow(studioView, state, bitmap, referenceHost);
  references.set(state.file, window);
}

async function toggleReference(reference) {
  const open = references.get(reference.name);
  if (open) return referenceHost.closed(open);
  const bitmap = await decodeReference(reference.file).catch(() => null);
  if (!bitmap) return say("Couldn't open this image");
  const width = fitReferenceWidth(bitmap.width, bitmap.height, viewWidth(), viewHeight());
  const offset = 32 * references.size;
  openReference({
    file: reference.name, x: 90 + offset, y: 90 + offset, width, zoom: 1, panX: 0, panY: 0,
    grayscale: false, flipped: false, opacity: 1, pinned: false, rotation: 0,
  }, bitmap);
  rememberReferences();
}

function referencePalette(window) {
  const { bitmap } = window;
  const width = 240;
  const height = Math.max(1, Math.round(240 * bitmap.height / bitmap.width));
  const surface = new OffscreenCanvas(width, height);
  const c = surface.getContext("2d");
  c.drawImage(bitmap, 0, 0, width, height);
  savePalette("Reference colors", extractPalette(c.getImageData(0, 0, width, height).data));
}

function referenceToLayer(window) {
  const { bitmap } = window;
  const scale = Math.min(doc.width / bitmap.width, doc.height / bitmap.height);
  addImage(bitmap, bitmap.width * scale, bitmap.height * scale, `Reference ${doc.manifest.nextLayerId}`, false);
}

async function savePalette(name, colors) {
  if (!colors.length) return say("There aren't any colors to collect yet");
  await store.addPalette(name, colors);
  savedPalettes = await store.palettes();
  say("Palette saved");
  if (panelKey === "color") rerender();
}

function paletteFromArtwork() {
  const width = THUMBNAIL_WIDTH;
  const height = thumbnailHeight(doc.width, doc.height);
  savePalette(`${doc.manifest.name} colors`, extractPalette(readComposite(width, height)));
}

function pickReferenceFiles() {
  const input = h("input", { type: "file", accept: "image/*", multiple: true });
  const project = projectOf();
  const block = referenceFilter && referenceFilter !== STARRED_FILTER ? referenceFilter : null;
  input.addEventListener("change", async () => {
    for (const file of input.files) {
      try {
        const name = await store.addReference(project, file);
        if (block) await store.updateReferenceNote(project, name, (note) => ({ ...note, board: block }));
      } catch (error) {
        console.error(error);
      }
    }
    showReferences();
  });
  input.click();
}

// Reads the library, then shows the panel; the panel itself is built from what was read.
async function showReferences() {
  const project = projectOf();
  const [all, notes, purposes] = await Promise.all([
    store.references(project), store.referenceNotes(project), store.boardPurposes(project),
  ]);
  const build = () => referencesPanel(all, notes, purposes);
  if (panelKey === "references") {
    panelBuilder = build;
    rerender();
  } else {
    showPanel("references", build);
  }
}

function referencesPanel(all, notes, purposes) {
  const blocks = referenceBlocks(notes);
  if (referenceFilter && referenceFilter !== STARRED_FILTER && !blocks.includes(referenceFilter)) referenceFilter = "";
  const inside = referenceFilter !== "";
  const project = projectOf();
  const body = h("div", { className: "column" });
  const header = h("div", { className: "row header" });
  if (inside) {
    header.append(smallChip("‹", false, () => {
      referenceFilter = "";
      pickingReferences = false;
      pickedReferences.clear();
      showReferences();
    }));
    header.lastChild.style.marginRight = "8px";
  }
  header.append(h("div", { className: "title grow" },
    referenceFilter === STARRED_FILTER ? "★" : inside ? referenceFilter : "References"));
  if (all.length) {
    header.append(smallChip("Select", pickingReferences, () => {
      pickingReferences = !pickingReferences;
      pickedReferences.clear();
      showReferences();
    }));
  }
  header.append(h("button", { className: "icon", ariaLabel: "Add references", innerHTML: ICONS.add, onClick: pickReferenceFiles }));
  body.append(header);
  if (!all.length) {
    body.append(gap(h("div", { className: "small" }, "Add images, or drop them here from another app.")));
    return body;
  }
  const names = inside
    ? new Set(filterReferences(all.map((reference) => reference.name), notes, referenceFilter))
    : new Set(all.filter((reference) => !notes[reference.name]?.board).map((reference) => reference.name));
  const files = all.filter((reference) => names.has(reference.name));
  if (!inside) {
    const full = blocks.filter((block) => all.some((reference) => notes[reference.name]?.board === block));
    if (full.length) {
      body.append(gap(h("div", { className: "reference-blocks" }, full.map((block) => {
        const inBlock = all.filter((reference) => notes[reference.name]?.board === block);
        return h("button", {
          className: "reference-block", ariaLabel: block,
          onClick: () => {
            referenceFilter = block;
            showReferences();
          },
        },
        h("div", { className: "peeks" }, inBlock.slice(0, 3).map((reference) => h("img", { src: referencePreview(project, reference), alt: "" }))),
        h("div", { className: "name" }, `${block} · ${inBlock.length}`));
      }))));
    }
    const quiet = [];
    if (all.some((reference) => notes[reference.name]?.starred)) quiet.push(STARRED_FILTER);
    quiet.push(...blocks.filter((block) => !full.includes(block)));
    body.append(gap(h("div", { className: "wrap-row" }, quiet.map((block) => smallChip(block === STARRED_FILTER ? "★" : block, false, () => {
      referenceFilter = block;
      showReferences();
    })))));
    if (files.length) body.append(gap(h("div", { className: "small" }, "Not sorted")));
  }
  if (pickingReferences) body.append(gap(h("div", { className: "wrap-row" }, referencePickActions(files))));
  if (blocks.includes(referenceFilter)) boardControls(body, referenceFilter, purposes);
  if (files.length) {
    body.append(gap(h("div", { className: "reference-grid" }, files.map((reference) => {
      const open = references.has(reference.name);
      const marked = pickingReferences ? pickedReferences.has(reference.name) : open;
      const note = notes[reference.name];
      const image = h("img", { src: referencePreview(project, reference), alt: open ? "Close reference" : "Open reference" });
      const cell = h("button", { className: marked ? "reference-cell on" : "reference-cell", ariaLabel: image.alt }, image,
        note?.board && h("span", { className: "block" }, note.board),
        note?.starred && h("span", { className: "star" }, "★"));
      let held = false;
      let timer = 0;
      cell.addEventListener("pointerdown", () => {
        held = false;
        timer = setTimeout(() => {
          held = true;
          manageReference(reference);
        }, 500);
      });
      for (const type of ["pointerup", "pointerleave", "pointercancel"]) cell.addEventListener(type, () => clearTimeout(timer));
      cell.addEventListener("contextmenu", (event) => {
        event.preventDefault();
        clearTimeout(timer);
        if (!held) manageReference(reference);
        held = true;
      });
      cell.addEventListener("click", async () => {
        if (held) return;
        if (pickingReferences) {
          if (!pickedReferences.delete(reference.name)) pickedReferences.add(reference.name);
        } else {
          await toggleReference(reference);
        }
        showReferences();
      });
      return cell;
    }))));
  }
  return body;
}

// What the companion uses this board for, and whether this artwork follows it.
function boardControls(body, board, purposes) {
  const project = projectOf();
  const uses = purposes[board] || [];
  body.append(gap(h("div", { className: "small" }, "Your companion reads this block for")));
  body.append(gap(h("div", { className: "wrap-row" }, BOARD_PURPOSES.map((purpose) =>
    smallChip(PURPOSE_LABELS[purpose], uses.includes(purpose), async () => {
      let next;
      if (uses.includes(purpose)) next = uses.filter((use) => use !== purpose);
      else if (purpose === "INSPIRATION") next = [purpose];
      else next = [...uses.filter((use) => use !== "INSPIRATION"), purpose];
      await store.setBoardPurposes(project, board, next);
      markUnsaved();
      showReferences();
    })))));
  const followed = doc.manifest.followedBoards || [];
  const following = followed.includes(board);
  body.append(gap(h("div", { className: "wrap-row" }, smallChip("Only for this artwork", following, () => {
    doc.manifest.followedBoards = following ? followed.filter((name) => name !== board) : [...followed, board];
    markUnsaved();
    showReferences();
  }))));
}

function referencePickActions(files) {
  const picked = files.filter((reference) => pickedReferences.has(reference.name)).map((reference) => reference.name);
  const project = projectOf();
  const finish = () => {
    pickingReferences = false;
    pickedReferences.clear();
    showReferences();
  };
  const actions = [smallChip("All", false, () => {
    for (const reference of files) pickedReferences.add(reference.name);
    showReferences();
  })];
  if (!picked.length) return actions;
  actions.push(smallChip("★", false, async () => {
    for (const name of picked) await store.updateReferenceNote(project, name, (note) => ({ ...note, starred: true }));
    finish();
  }));
  actions.push(smallChip("Block", false, () => chooseBoard(store, project, picked, finish)));
  actions.push(smallChip("Move", false, () => chooseSketchbook(store, project, picked, () => {
    for (const name of picked) references.get(name)?.dismiss();
    for (const name of picked) references.delete(name);
    rememberReferences();
    finish();
  })));
  actions.push(smallChip("Delete", false, () => confirmSheet(`Delete ${picked.length} references?`,
    "They're removed from this project and every artwork using them.", async () => {
      for (const name of picked) {
        references.get(name)?.dismiss();
        references.delete(name);
        await store.deleteReference(project, name);
      }
      rememberReferences();
      finish();
    })));
  return actions;
}

function manageReference(reference) {
  const project = projectOf();
  const forget = () => {
    references.get(reference.name)?.dismiss();
    references.delete(reference.name);
    rememberReferences();
  };
  referenceOptions(store, project, reference.name, {
    changed: showReferences,
    moved: () => {
      forget();
      showReferences();
    },
    remove: () => confirmSheet("Delete this reference?", "It's removed from this project and every artwork using it.", async () => {
      forget();
      await store.deleteReference(project, reference.name);
      showReferences();
    }),
  });
}

let home = null;
let doc = null;  // The open artwork: {id, dir, manifest, width, height, fresh}.
let ready = false;
let unsaved = false;
let previewStale = false;
let saveTimer = 0;
let saving = Promise.resolve();
const rectPointer = engine._malloc(16);

function markUnsaved() {
  // A warm-up is only practice, so it never reaches the library.
  if (!doc || doc.warmup) return;
  unsaved = true;
  previewStale = true;
  clearTimeout(saveTimer);
  saveTimer = setTimeout(autosave, AUTOSAVE_DELAY_MS);
}

function autosave() {
  // Waits for the pen to lift, so saving never lands in the middle of a stroke.
  if (strokePointer !== -1) {
    saveTimer = setTimeout(autosave, AUTOSAVE_DELAY_MS);
    return;
  }
  save(false);
}

async function encodeComposite(width, height, type) {
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(width, height, pointer);
  const pixels = new Uint8ClampedArray(engine.HEAPU8.buffer, pointer, size).slice();
  engine._free(pointer);
  const surface = new OffscreenCanvas(width, height);
  surface.getContext("2d").putImageData(new ImageData(pixels, width, height), 0, 0);
  const blob = await surface.convertToBlob(type === "image/jpeg" ? { type, quality: 0.92 } : { type });
  return { blob, pixels };
}

// Reads every layer's changes now, while the engine holds them, then writes in the background.
function save(withPreview) {
  if (!doc || doc.warmup) return saving;
  const target = doc;
  const regions = new Map();
  for (const layer of target.manifest.layers) {
    for (const id of [layer.id, layer.mask || 0]) {
      if (!id || !engine._cap_take_layer_dirty(id, rectPointer)) continue;
      const rect = engine.HEAP32.subarray(rectPointer >> 2, (rectPointer >> 2) + 4);
      const left = Math.floor(rect[0] / TILE_SIZE) * TILE_SIZE;
      const top = Math.floor(rect[1] / TILE_SIZE) * TILE_SIZE;
      const right = Math.min(target.width, Math.ceil(rect[2] / TILE_SIZE) * TILE_SIZE);
      const bottom = Math.min(target.height, Math.ceil(rect[3] / TILE_SIZE) * TILE_SIZE);
      const size = (right - left) * (bottom - top) * 4;
      const pointer = engine._malloc(size);
      engine._cap_read_layer_region(id, left, top, right, bottom, pointer);
      regions.set(id, { left, top, width: right - left, height: bottom - top, pixels: engine.HEAPU8.slice(pointer, pointer + size) });
      engine._free(pointer);
    }
  }
  const thumbnail = encodeComposite(THUMBNAIL_WIDTH, thumbnailHeight(target.width, target.height), "image/png");
  const preview = withPreview ? encodeComposite(PREVIEW_WIDTH, previewHeight(target.width, target.height), "image/jpeg") : null;
  unsaved = false;
  if (withPreview) previewStale = false;
  target.fresh = false;
  setCompanionMood("thinking");
  const saveStore = store;
  saving = saving.then(async () => {
    const small = await thumbnail;
    await saveStore.save(target, regions, small.blob, preview && (await preview).blob);
    await saveStore.addTimelapseFrame(target, small.pixels, THUMBNAIL_WIDTH, thumbnailHeight(target.width, target.height)).catch(() => {});
    await analyze(target, small.pixels, THUMBNAIL_WIDTH, thumbnailHeight(target.width, target.height));
  }).catch((error) => {
    console.error(error);
    // Those changes never reached disk, so the next save has to include them.
    if (doc === target) {
      for (const id of regions.keys()) engine._cap_mark_layer_dirty(id);
      unsaved = true;
    }
    say("Couldn't save your artwork", true);
  }).finally(() => {
    if (companion.mood === "thinking") setCompanionMood(restingMood());
  });
  return saving;
}

// Puts an artwork in the engine: its layers bottom first, their masks, and their settings.
async function openDocument(next) {
  ready = false;
  doc = next;
  report = null;
  progress = null;
  earlier = null;
  earlierLoaded = false;
  latestSnapshot = null;
  unreadTips = false;
  tipIndex = 0;
  comparison = null;
  referenceMatch = null;
  matchedFiles = [];
  canvasWidth = next.width;
  canvasHeight = next.height;
  showStudio();
  engine._cap_open(canvasWidth, canvasHeight);
  opened = true;
  fitView();
  const manifest = next.manifest;
  const groups = new Map((manifest.groups || []).map((group) => [group.id, group]));
  const size = canvasWidth * canvasHeight * 4;
  const pixels = new Uint8Array(size);
  const pointer = engine._malloc(size);
  const ids = [];
  history.clear();
  engineLayers.clear();
  selectionTool = "none";
  hasSelection = false;
  selectionMode = 0;
  selectionFeather = 0;
  editingMask = false;
  markMaskEditing();
  pickingLayers = false;
  maxLayers = Math.min(64, Math.max(8, Math.floor((navigator.deviceMemory || 8) * 1024 ** 3 / 5 / (canvasWidth * canvasHeight * 4))));
  try {
    for (const layer of manifest.layers) {
      engine._cap_create_layer(layer.id);
      engineLayers.add(layer.id);
      ids.push(layer.id);
      if (!next.fresh && await store.readLayer(next, layer.tiles, layer.file, pixels)) {
        engine.HEAPU8.set(pixels, pointer);
        engine._cap_write_layer(layer.id, pointer);
      }
      if (layer.mask) {
        engine._cap_create_layer(layer.mask);
        engineLayers.add(layer.mask);
        engine._cap_set_layer_mask(layer.id, layer.mask, layer.maskEnabled === false ? 0 : 1);
        if (await store.readLayer(next, layer.maskTiles, layer.maskFile, pixels)) {
          engine.HEAPU8.set(pixels, pointer);
          engine._cap_write_layer(layer.mask, pointer);
        }
      }
      // Older Android artworks move to tiles on their next save, all at once.
      if (!layer.tiles) engine._cap_mark_layer_dirty(layer.id);
      if (layer.mask && !layer.maskTiles) engine._cap_mark_layer_dirty(layer.mask);
      const group = groups.get(layer.group);
      engine._cap_set_layer_properties(layer.id, layer.opacity * (group ? group.opacity : 1),
        layer.visible && (!group || group.visible) ? 1 : 0, layer.blend || 0, layer.clip ? 1 : 0);
      pushLayerAdjustment(layer);
    }
  } catch (error) {
    console.error(error);
    say("Part of this artwork couldn't be read", true);
  } finally {
    engine._free(pointer);
  }
  engine._cap_set_active_layer(manifest.activeLayer || ids[0]);
  symmetry = manifest.symmetry || 0;
  perspectiveLog.reset();
  pushGuides();
  viewMode = 0;
  guide = 0;
  engine._cap_set_view_options(0, 0);
  unsaved = false;
  previewStale = !!next.fresh;
  queueCompose();
  showWarmupBar();
  stopPlaying();
  refreshAnimationBar();
  ready = true;
  referenceFilter = "";
  pickingReferences = false;
  restoreReferences();
}

// Drags back and forth through every stroke and layer change, live.
function historyPanel() {
  const body = h("div", { className: "column" }, h("div", { className: "title" }, "History"));
  const total = history.undoCount + history.redoCount;
  if (!total) {
    body.append(gap(h("div", { className: "small" }, "Nothing to step through yet. Draw something first.")));
    return body;
  }
  const step = h("div", { className: "small" }, `Step ${history.undoCount} of ${total}`);
  body.append(gap(step), gap(h("input", {
    className: "range", type: "range", min: "0", max: String(total), value: String(history.undoCount), ariaLabel: "History",
    onInput: (event) => {
      const target = Number(event.target.value);
      // Stops if a step can't move right now.
      while (history.undoCount > target) {
        const before = history.undoCount;
        undo();
        if (history.undoCount === before) break;
      }
      while (history.undoCount < target && history.redoCount > 0) {
        const before = history.undoCount;
        redo();
        if (history.undoCount === before) break;
      }
      step.textContent = `Step ${history.undoCount} of ${total}`;
    },
  })), gap(h("div", { className: "small" }, "Drawing anything new clears the steps ahead of you.")));
  return body;
}

// Earlier sittings of this artwork, kept when it was opened.
function versionsPanel() {
  const body = h("div", { className: "column" }, h("div", { className: "title" }, "Earlier versions"));
  const list = h("div", { className: "column" });
  body.append(list);
  store.versions(doc.id).then((versions) => {
    if (!versions.length) {
      list.append(gap(h("div", { className: "small" }, "A version is kept each time you come back to this artwork, so check again next time.")));
      return;
    }
    list.append(gap(h("div", { className: "small" }, "Tap one to open it as a new variation. This artwork stays as it is.")));
    for (const [time, picture] of versions) {
      const label = new Date(time).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });
      const image = h("img", { className: "layer-thumb", alt: "" });
      if (picture) image.src = URL.createObjectURL(picture);
      list.append(gap(h("button", {
        className: "action-row",
        onClick: async () => {
          closePanel();
          await save(true);
          const copy = await store.restoreVersion(doc.id, time, label).catch(() => null);
          if (copy) await openArtwork(copy); else say("Couldn't open this version");
        },
      }, image, h("div", { className: "text" }, label))));
    }
  });
  return body;
}

function gesturesPanel() {
  const rows = [
    ["Tap with two fingers", "Undo. Hold them down to keep undoing."],
    ["Tap with three fingers", "Redo. Hold them down to keep redoing."],
    ["Tap with four fingers", "Hide or show the tools."],
    ["Pinch and turn", "Zoom and rotate the canvas. A quick pinch inward fits it again, and nearly straight settles straight."],
    ["Hold or hover over a tool", "Plays a short demo of what it does."],
    ["Hold a finger or the pen still", "Pick a color from the canvas or a reference."],
    ["Hold the pen at the end of a stroke", "Turns it into a clean line, ellipse, or box."],
    ["Drag a color onto the canvas", "Fills the area where you let go."],
    ["Tap the name of your layer", "Rename it right there."],
    ["Slide a layer sideways", "Left to duplicate or delete it, right to choose several."],
    ["Hold a layer and drag", "Moves it up or down the list."],
    ["Double-tap a reference", "Fits the whole image again. Two fingers zoom and turn it."],
    ["Pen side button", "Picks a color, erases, or undoes. Choose in this menu."],
    ["Hold a bar button", "Lifts it like a drop of ink, to carry to another bar."],
    ["Keyboard", "B brush, E eraser, [ and ] size, Tab hides the tools, Ctrl+Z undo, Ctrl+Shift+Z or Ctrl+Y redo."],
  ];
  return h("div", { className: "column" }, h("div", { className: "title" }, "Gestures and shortcuts"),
    rows.map(([gesture, effect]) => gap(h("div", { className: "column" }, h("div", {}, gesture), h("div", { className: "small" }, effect)))));
}

// A new size for the canvas: crop or extend it around an anchor, or scale everything. The result
// opens as a new variation, so this artwork stays as it is.
function showCanvasSize() {
  closePanel();
  let scaleMode = false;
  let anchor = 4;
  let widthText = String(doc.width);
  let heightText = String(doc.height);
  let cropBox = null;
  let close;
  const body = h("div", { className: "sheet-body small-body" });
  const render = () => {
    const field = (value, hint, change) => h("input", {
      className: "field", inputMode: "numeric", placeholder: hint, value,
      onInput: (event) => change(event.target.value, event.target),
    });
    const widthField = field(widthText, "Width in pixels", (value) => {
      widthText = value;
      cropBox = null;
      // Scaling keeps the proportions, so the height follows the width.
      if (scaleMode && Number(value) > 0) {
        heightText = String(Math.max(1, Math.round(Number(value) * doc.height / doc.width)));
        heightField.value = heightText;
      }
    });
    const heightField = field(heightText, "Height in pixels", (value) => {
      heightText = value;
      cropBox = null;
      if (scaleMode && Number(value) > 0) {
        widthText = String(Math.max(1, Math.round(Number(value) * doc.width / doc.height)));
        widthField.value = widthText;
      }
    });
    const parts = [
      serifTitle("Canvas size"),
      h("div", { className: "gap14" }, segmentedLight(["Crop or extend", "Scale"], scaleMode ? 1 : 0, (index) => {
        scaleMode = index === 1;
        cropBox = null;
        render();
      })),
      h("div", { className: "row gap10 two" }, widthField, heightField),
    ];
    if (!scaleMode) {
      parts.push(h("div", { className: "label gap14" }, "Where the current picture sits"),
        h("div", { className: "anchor-grid gap6" }, Array.from({ length: 9 }, (_, index) => h("button", {
          className: index === anchor ? "anchor on" : "anchor", ariaLabel: `Anchor ${index + 1}`,
          onClick: () => { anchor = index; cropBox = null; render(); },
        }, index === anchor ? "●" : "○"))));
      if (hasSelection) {
        parts.push(h("div", { className: "row gap10" }, creamChip("Crop to selection", false, () => {
          if (engine._cap_selection_bounds() !== 1) return;
          const heap = engine.HEAPF32;
          cropBox = [heap[pointsOffset], heap[pointsOffset + 1], heap[pointsOffset + 2], heap[pointsOffset + 3]];
          widthText = String(cropBox[2] - cropBox[0]);
          heightText = String(cropBox[3] - cropBox[1]);
          const box = cropBox;
          render();
          cropBox = box;
        })));
      }
    }
    parts.push(h("div", { className: "summary gap14" }, "Opens as a new variation. This artwork stays as it is."),
      h("div", { className: "end gap16" },
        h("button", { className: "chip-cream", onClick: () => close() }, "Cancel"),
        h("button", {
          className: "sheet-button",
          onClick: () => {
            const width = Number.parseInt(widthText, 10);
            const height = Number.parseInt(heightText, 10);
            if (!(width >= 64 && width <= 8192 && height >= 64 && height <= 8192)) return say("Use sizes from 64 to 8192 pixels");
            close();
            const left = scaleMode ? 0 : cropBox ? -cropBox[0] : Math.round((width - doc.width) * (anchor % 3) / 2);
            const top = scaleMode ? 0 : cropBox ? -cropBox[1] : Math.round((height - doc.height) * Math.floor(anchor / 3) / 2);
            resizeCanvas(width, height, scaleMode, left, top);
          },
        }, "Make it")));
    body.replaceChildren(...parts);
  };
  render();
  close = sheet(body, { small: true });
}

// Writes every layer and mask at the new size, then opens the result.
async function resizeCanvas(width, height, scale, left, top) {
  say("Making the new canvas");
  await save(true);
  const oldWidth = doc.width;
  const oldHeight = doc.height;
  const reshape = (pixels, fromWidth, fromHeight, toWidth, toHeight) => {
    const before = new OffscreenCanvas(fromWidth, fromHeight);
    before.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(pixels.buffer, pixels.byteOffset, pixels.length), fromWidth, fromHeight), 0, 0);
    const after = new OffscreenCanvas(toWidth, toHeight);
    const c = after.getContext("2d");
    if (scale) {
      c.drawImage(before, 0, 0, toWidth, toHeight);
    } else {
      // Positions are in canvas pixels, so a smaller copy such as the thumbnail scales them down.
      c.drawImage(before, left * toWidth / width, top * toHeight / height, oldWidth * toWidth / width, oldHeight * toHeight / height);
    }
    return new Uint8Array(c.getImageData(0, 0, toWidth, toHeight).data.buffer);
  };
  try {
    const ids = layers().flatMap((layer) => (layer.mask ? [layer.id, layer.mask] : [layer.id]));
    const regions = new Map(ids.map((id) => [id, { left: 0, top: 0, width, height, pixels: reshape(readLayerPixels(id), oldWidth, oldHeight, width, height) }]));
    const thumbWidth = 480;
    const thumbOld = Math.max(1, Math.round(thumbWidth * oldHeight / oldWidth));
    const thumbNew = Math.max(1, Math.round(thumbWidth * height / width));
    const thumbPixels = reshape(readComposite(thumbWidth, thumbOld), thumbWidth, thumbOld, thumbWidth, thumbNew);
    const thumbnail = await pngBlob(thumbPixels, thumbWidth, thumbNew);
    const id = await store.saveResized(doc, `${doc.manifest.name} ${width}×${height}`, width, height, regions, thumbnail);
    await openArtwork(id);
  } catch (error) {
    console.error(error);
    say("Couldn't make a canvas that size. Try a smaller one.");
  }
}

async function openArtwork(id) {
  const loaded = await store.load(id).catch(() => null);
  if (!loaded) {
    sayNote("Couldn't open that artwork", { long: true });
    return;
  }
  // Keeps how the artwork looked before this sitting, so it can be brought back later.
  store.saveVersionIfDue(id).catch(() => {});
  await openDocument(loaded);
}

async function newArtwork(width, height, name, projectId, print = null) {
  await openDocument(await store.create(name, projectId, width, height, print));
  markUnsaved();
}

function showStudio() {
  homeView.hidden = true;
  studioView.hidden = false;
  closePanel();
  hideMoreBar();
  arrangeBars();
  placeRecentStrip();
  placeCompanion();
  companion.resize();
  peek.resize();
  showCompanionState();
  setCompanionMood("idle");
  scheduleNap();
  selectTool(brush);
}

async function leaveStudio() {
  if (!ready) return;
  finishTransform(false);
  finishLiquify(false);
  ready = false;
  endPoses(true);
  closePanel();
  clearTimeout(saveTimer);
  if (unsaved || previewStale || doc?.fresh) save(true);
  await saving;
  stopPlaying();
  closeReferences();
  hideShapeHandles();
  doc = null;
  warmupBar.hidden = true;
  animationBar.hidden = true;
  studioView.hidden = true;
  homeView.hidden = false;
  await home.render();
}

window.addEventListener("beforeunload", (event) => {
  if (!doc || !(unsaved || previewStale)) return;
  save(true);
  event.preventDefault();
});

function setStore(next, waiting) {
  store = next;
  waitingFolder = waiting;
  loadCustomBrushes();
}

// --- Start -------------------------------------------------------------------------------------

window.addEventListener("resize", () => {
  resize();
  placeRecentStrip();
  placeCompanion();
  for (const window of references.values()) window.refit();
});

// Images dropped on the studio join the sketchbook's references, as sharing them does on Android.
studioView.addEventListener("dragover", (event) => {
  if ([...event.dataTransfer.items].some((item) => item.type.startsWith("image/"))) event.preventDefault();
});
studioView.addEventListener("drop", async (event) => {
  const files = [...event.dataTransfer.files].filter((file) => file.type.startsWith("image/"));
  if (!files.length || !doc) return;
  event.preventDefault();
  for (const file of files) await store.addReference(projectOf(), file).catch(() => null);
  say(files.length === 1 ? "Added to references" : `Added ${files.length} references`);
  showReferences();
});
resize();
setColor(color);
selectTool(brush);
showRecentColors();
setStats(statsOn);

({ store, waiting: waitingFolder } = await ArtworkStore.open());
await loadCustomBrushes();
home = new Home(homeView, {
  get store() { return store; },
  get waiting() { return waitingFolder; },
  setStore,
  openArtwork,
  newArtwork,
  startWarmup,
  startPoseSession: async () => {
    await newArtwork(4096, 2732, tr("Pose session"), "");
    togglePanel("poses", posesPanel);
  },
});
await home.render();
installDemos();
window.addEventListener("resize", () => {
  if (!homeView.hidden) home.render();
});

// Exposed for checking the page from the console and from automated tests.
window.cappuccino = { engine, fitView, undo, redo, selectTool, setColor, leaveStudio, save: () => { markUnsaved(); return save(true); }, get store() { return store; } };
