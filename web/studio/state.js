// What every part of the studio shares: the page, preferences, and the state that changes as you work.

import { DEFAULT_BRUSH, DEFAULT_ERASER } from "../brushes.js";

// The defaults and limits from Model.kt and MainActivity.kt.
export const AUTOSAVE_DELAY_MS = 2500;
export const MIN_BRUSH = 4;
export const MAX_BRUSH = 300;
export const KEY_SIZE_STEP = 1.2;
const QUICK_COLORS = 4;
export const MAX_SMOOTHING = 0.92;
export const TAP_TIMEOUT_MS = 300;
export const TAP_TRAVEL = 16;
export const HOLD_REPEAT_MS = 500;
export const REPEAT_MS = 150;
export const MIN_ZOOM = 0.02;
export const MAX_ZOOM = 32;
export const TEXT_COLOR = "#F1EFE8";
// The papers a brush can catch on, in the engine's order.
export const PAPERS = ["None", "Sketch", "Cold press", "Canvas", "Rough", "Laid", "Streaks", "Plaster", "Grunge"];
export const OWN_PAPER = PAPERS.length;  // The surface a brush brings along, such as one from a photo.
// Ways to look at the artwork, by the engine's number, and what each one is for.
export const VIEW_CHECKS = [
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
export const GUIDES = ["None", "Thirds", "Golden", "Grid", "Isometric", "Views", "Frames"];
export const STARTER_PALETTES = [
  ["Warm dusk", ["#2B1B2E", "#6D2E46", "#C8553D", "#F28F3B", "#FFD5C2"]],
  ["Cool night", ["#0B132B", "#1C2541", "#3A506B", "#5BC0BE", "#D8E2DC"]],
  ["Earth tones", ["#3A2E27", "#6B4F3A", "#A47148", "#C9A66B", "#EFE3C8"]],
  ["Skin range", ["#4A2C22", "#8D5A3B", "#C68863", "#E8B896", "#F9DCC4"]],
];
export const LEFT_PANELS = new Set(["references", "view", "tools", "sticker", "variants", "gestures", "history", "versions", "poses", "frames", "corrections"]);
// The bar button each panel opens from, so a panel opens on the side its button now sits.
export const PANEL_BUTTONS = {
  brushes: "brushes", erasers: "eraser", layers: "layers", references: "references", view: "view", tools: "tools",
  create: "create", sticker: "create", variants: "create", comic: "create", study: "study", artwork: "artwork", history: "artwork",
  versions: "artwork", frames: "view", corrections: "artwork", export: "export", settings: "settings", gestures: "settings",
};

export const canvas = document.getElementById("canvas");
export const overlay = document.getElementById("overlay");
export const overlayContext = overlay.getContext("2d");
export const panel = document.getElementById("panel");
export const panelBody = document.getElementById("panel-body");
export const studioView = document.getElementById("studio");
export const homeView = document.getElementById("home");
export const statsBox = document.getElementById("stats");
export const message = document.getElementById("message");

// Created before the engine asks for it, so it gets the attributes Emscripten can't request.
export const gl = canvas.getContext("webgl2", {
  alpha: false,
  depth: false,
  stencil: false,
  antialias: false,
  desynchronized: true,
  preserveDrawingBuffer: true,
  powerPreference: "high-performance",
});

export function loadPreference(key, fallback) {
  try {
    const value = localStorage.getItem(`cappuccino.${key}`);
    return value === null ? fallback : JSON.parse(value);
  } catch {
    return fallback;
  }
}

export function savePreference(key, value) {
  try {
    localStorage.setItem(`cappuccino.${key}`, JSON.stringify(value));
  } catch {
    // Private windows can refuse storage; the setting then lasts for this visit.
  }
}

// The parts of the studio that change as you work. Everything that more than one file changes lives
// here; the rest stays in the file that changes it.
export const app = {
  brush: DEFAULT_BRUSH,
  lastBrush: DEFAULT_BRUSH,
  lastEraser: DEFAULT_ERASER,
  color: "#2C2C2A",
  colorBeforePanel: null,
  pickFromLayer: loadPreference("pickFromLayer", false),
  colorTab: 0,
  viewMode: 0,
  guide: 0,
  symmetry: 0,
  interfaceHidden: false,
  speedLevel: 0,
  speedLast: null,
  canvasWidth: 4096,
  canvasHeight: 2732,
  opened: false, // Whether the engine holds an artwork yet.
  rotation: 0, // Radians the view is turned, by two fingers.
  panX: 0,
  panY: 0,
  drawIndex: 0,
  inputIndex: 0,
  frameLatencyIndex: 0,
  frameIndex: 0,
  composeIndex: 0,
  pendingEventTime: -1,
  sampleCount: 0,
  sampleWindowStart: 0,
  sampleRate: 0,
  lastPointerType: "-",
  lastPressure: 0,
  lastTilt: 0,
  lastCoalesced: 0,
  lastPredicted: 0,
  strokePointer: -1, // The pen or mouse drawing right now.
  strokeKind: null,
  stabilizedX: 0,
  stabilizedY: 0,
  stabilizerStarted: false,
  toolGesture: null, // A gradient or lasso fill being drawn.
  strokeHadSamples: false,
  assistOrigin: null,
  assistLine: NaN,
  gesture: null,
  tapStart: 0,
  tapTravel: 0,
  tapFingers: 0,
  tapSpent: false, // The current fingers already tapped or moved; the next to land start a new tap.
  holdTimer: 0,
  panPointer: -1, // Middle button or space + drag.
  panLastX: 0,
  panLastY: 0,
  spaceHeld: false,
  pickPointer: -1,
  threeStart: null,
  viewGestureStart: 0,
  viewGestureSpan: 0,
  bars: null,
  liftTimer: 0,
  pressStart: [0, 0],
  swallowClick: false,
  panelKey: "",
  panelBuilder: null,
  selectionTool: "none",
  hasSelection: false,
  selectionMode: 0, // 0 new, 1 add, 2 remove.
  selectionFeather: 0,
  cloneOffset: null, // How far, once the first stroke after placing the source sets it.
  snapShapes: loadPreference("snapShapes", true),
  snapAnchor: null,
  pressureTotal: 0,
  pressureSamples: 0,
  savedPalettes: [],
  layerMatrix: null,
  filter: null,
  filterValues: null,
  guideTouch: null, // While a guide is edited, it's offered each touch on the canvas first.
  guidePointer: -1,
  draggedPoint: -1,
  dragSpot: [0, 0],
  penButtonAction: loadPreference("penButton", 0), // 0 picks a color, 1 erases, 2 undoes.
  pickedColor: null,
  pickTimer: 0,
  editingMask: false,
  maxLayers: 12,
  pickingLayers: false,
  revealedLayer: 0,
  companionLook: loadPreference("mascot", "PAINT_DROP"),
  companionX: loadPreference("companionX", null),
  companionY: loadPreference("companionY", null),
  unreadTips: false,
  report: null, // The latest analysis of the open artwork.
  progress: null, // A note on how far the artwork came since the last sitting.
  referenceMatch: null, // How close the artwork is to its references, from match.js.
  matchedFiles: [], // The references it was compared with, as {name, file, time}.
  tipIndex: 0,
  companionSection: 0, // 1 why, 2 companion settings, 5 idea, 6 comparison.
  comparison: null,
  earlier: null,
  earlierLoaded: false,
  latestSnapshot: null,
  strokePath: null, // The stroke being drawn, as canvas x and y pairs.
  store: null,
  waitingFolder: null,
  referenceFilter: "",
  pickingReferences: false,
  home: null,
  doc: null, // The open artwork: {id, dir, manifest, width, height, fresh}.
  ready: false,
  unsaved: false,
  previewStale: false,
  saveTimer: 0,
  saving: Promise.resolve(),
  smallView: null,
};
