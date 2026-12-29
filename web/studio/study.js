// Warm-ups and pose sessions.

import { LANGUAGES, language, saveLanguage, tr } from "../i18n.js";
import { analyzeArtwork, clearestAtASmallSize } from "../analysis.js";
import { WARMUPS } from "../warmups.js";
import { WarmupLayout, WarmupWork, drawWarmupGuide, singleSun, warmupReview } from "../practice.js";
import { h, toUi, viewHeight, viewWidth } from "../ui.js";
import { lessonSheet, warmupPicker } from "../home.js";
import { LEVEL_NAMES, PASSING_SCORE, levelsOf, practice } from "../lessons.js";
import { PoseSession, poseView } from "../figure.js";
import { askTimelapseLength } from "./animation.js";
import { companion, engine, peek, references } from "../app.js";
import { gesturesPanel, leaveStudio, openDocument } from "./artworks.js";
import { allBrushes, arrangeBars, readBars, selectTool, toggleInterface } from "./bars.js";
import { colorPanel } from "./color.js";
import {
  companionPanel, companionVisible, setCompanionMood, setCompanionVisible, showNoteMarks,
} from "./companion.js";
import { exportFrontCover, exportPng, exportPrintPdf, exportPsd } from "./exports.js";
import { viewPanel } from "./guides.js";
import {
  activeLayer, addLayer, editLayers, layerById, layerSlots, refreshLayers,
} from "./layers.js";
import { applyPose, modelImage } from "./model.js";
import {
  actionRow, closePanel, gap, rerender, say, segmented, showPanel, smallChip,
} from "./panels.js";
import { toggleReference } from "./references.js";
import { app, savePreference, studioView } from "./state.js";
import { exportFrames, exportSheet } from "./variants.js";
import { queueCompose } from "./view.js";

const POSE_SIZE = 440;
const POSE_TICK_MS = 200;
const POSE_TIMES = [30, 60, 120, 300];
let poseSubject = 0;
let poseSeconds = 60;
let poseLayers = true;
export let poseSession = null;
let poseWindow = null;  // Its card, picture, clock, and bar.
let poseTimer = 0;

export function posesPanel() {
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
    if (poseSession.finished && app.strokePointer === -1) nextPose();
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
      smallChip("Next", false, () => { if (app.strokePointer === -1) nextPose(); }),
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
    if (layerSlots() < app.maxLayers) {
      const before = session.layer && activeLayer()?.id === session.layer ? session.layer : 0;
      addLayer({ name: tr("Pose %1", session.drawn + 1) });
      session.layer = app.doc.manifest.activeLayer;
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

export function endPoses(quiet = false) {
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

export function exportPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Export"),
    gap(row("layers", "Design sheet", "All variations on one page", () => { closePanel(); exportSheet(); })),
    gap(row("export", "Frames as PNGs", "One image per thumbnail frame", () => { closePanel(); exportFrames(); })),
    gap(row("export", "Print-ready PDF", app.doc.manifest.print ? "With bleed at 300 dpi" : "At 300 dpi", () => { closePanel(); exportPrintPdf(); })),
    app.doc.manifest.print && gap(row("export", "Front cover JPEG", "Trimmed, for online stores and ebooks", () => { closePanel(); exportFrontCover(); })),
    gap(row("export", "PNG image", app.store.folderName ? `Flattened, saved to ${app.store.folderName}/Exports` : "Flattened, saved to your downloads", () => { closePanel(); exportPng(); })),
    gap(row("layersfile", "PSD file", "Keeps your layers", () => { closePanel(); exportPsd(); })),
    gap(row("video", "Time-lapse", "A video of your progress", () => { closePanel(); askTimelapseLength(); })));
}

export function settingsPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Settings"),
    gap(row("view", "Focus mode", "Only the canvas, with a tab to bring the tools back", () => { if (!app.interfaceHidden) toggleInterface(); })),
    gap(row("companion", "Gestures and shortcuts", "Every tap, hold, and key the app knows", () => { closePanel(); showPanel("gestures", gesturesPanel); })),
    gap(h("div", { className: "caption" }, "Toolbars")),
    gap(h("div", { className: "small" }, "Hold a button to lift it, then drop it on another bar.")),
    gap(row("settings", "Reset bars", null, () => {
      try {
        localStorage.removeItem("bars");
      } catch {
        // Nothing saved to clear.
      }
      app.bars = readBars(null);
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
    gap(segmented(["Pick color", "Eraser", "Undo", "QuickMenu"], app.penButtonAction, (action) => {
      app.penButtonAction = action;
      savePreference("penButton", action);
      rerender();
    })),
    gap(h("div", { className: "caption" }, "Companion")),
    gap(row("companion", companionVisible ? "Hide companion" : "Wake companion", null, () => setCompanionVisible(!companionVisible))));
}

const WARMUP_SIZE = 2048;
const WARMUP_READ_WIDTH = 512;
const WARMUP_NOTE_DELAY_MS = 900;
export const warmupBar = document.getElementById("warmup-bar");
export const warmupStrokes = [];
export const undoneWarmupStrokes = [];
let warmupScore = null;
let scoreBefore = 0;
let lastWarmupNote = null;
let lastWarmupMarks = [];

function sunLine(warmup, layout) {
  const sun = singleSun(warmup.kind, layout);
  return sun ? `The sun is at the ${sun.name}.` : null;
}

// Opens a fresh square canvas for one exercise: the guide underneath, a practice layer on top.
export async function startWarmup(warmup, level = 2, seed = Math.floor(Math.random() * 2 ** 31)) {
  const layout = new WarmupLayout(seed, level);
  const next = await app.store.create("Warm-up", "", WARMUP_SIZE, WARMUP_SIZE);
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
  // Exercises are drawn with a brush, even if the eraser was the last thing in your hand.
  if (app.brush.eraser) selectTool(app.lastBrush);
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
    if (app.doc === next) say(steps, true);
  }, WARMUP_NOTE_DELAY_MS);
}

// A slim bar at the bottom right with the exercise, its feedback, and where to go next.
export function showWarmupBar() {
  const warmup = app.doc?.warmup;
  warmupBar.hidden = !warmup || app.interfaceHidden;
  if (!warmup) return;
  const sun = sunLine(warmup, app.doc.layout);
  warmupBar.replaceChildren(
    h("div", { className: "column" }, h("div", { className: "warmup-name" }, warmup.title), sun && h("div", { className: "warmup-sun" }, sun)),
    h("div", { className: "chips" },
      smallChip(lastWarmupNote === null ? "How did I do?" : "Look again", true, () => warmupFeedbackNow()),
      smallChip("Show me how", false, () => lessonSheet(warmup, { level: app.doc.layout.level })),
      smallChip("Again", false, () => startWarmup(warmup, app.doc.layout.level)),
      smallChip("Another", false, () => warmupPicker(app.companionLook, WARMUPS[(WARMUPS.indexOf(warmup) + 1) % WARMUPS.length], startWarmup)),
      smallChip("Finish", false, () => leaveStudio())));
}

// Reads what you drew and lets the companion comment on just what the exercise practices.
async function warmupFeedbackNow() {
  const target = app.doc;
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
  if (app.doc !== target) return;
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
export function warmupFeedbackNote() {
  const warmup = app.doc?.warmup;
  if (!warmup || !lastWarmupNote) return null;
  showNoteMarks(lastWarmupMarks);
  const score = warmupScore;
  const harder = app.doc.layout.level + 1;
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
export function noteChip(tip) {
  const toggle = (active, on, off, change) => smallChip(active ? off : on, true, () => {
    change();
    engine._cap_set_view_options(app.viewMode, app.guide);
    queueCompose();
    rerender();
  });
  const open = (name, run) => smallChip(name, true, () => {
    closePanel();
    run();
  });
  switch (tip.action) {
    case "SEE_VALUES": return toggle(app.viewMode === 1, "See in gray", "Back to color", () => { app.viewMode = app.viewMode === 1 ? 0 : 1; });
    case "CHECK_SHAPES": return toggle(app.viewMode === 2, "See big shapes", "Back to color", () => { app.viewMode = app.viewMode === 2 ? 0 : 2; });
    case "SHOW_THIRDS": return toggle(app.guide === 1, "Show thirds", "Hide thirds", () => { app.guide = app.guide === 1 ? 0 : 1; });
    case "OPEN_COLORS": return open("Open colors", () => {
      app.colorBeforePanel = app.color;
      showPanel("color", colorPanel);
    });
    case "OPEN_GUIDES": return open("Open guides", () => showPanel("view", viewPanel));
    case "BLOCK_IN": return open("Use Chalk", () => {
      const chalk = allBrushes().find((kind) => kind.id === "chalk");
      if (chalk) selectTool(chalk);
    });
    case "SHADOW_LAYER": return open("Add a shadow layer", () => addLayer({ blend: 1 }));
    case "OPEN_REFERENCE": {
      const file = app.referenceMatch && app.matchedFiles[app.referenceMatch.closest];
      if (!file || references.has(file.name)) return null;
      return open("Open this reference", () => toggleReference(file));
    }
    default: return null;
  }
}

export function chooseCompanion(look) {
  app.companionLook = look;
  savePreference("mascot", look);
  companion.setLook(look);
  peek.setLook(look);
  rerender();
}

// Finds which variation of this artwork reads clearest at a small size.
export async function compareVariations() {
  const family = await app.store.variations(app.doc.id);
  const reports = [];
  for (const art of family) {
    const url = await app.store.imageUrl(art.id, false);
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
  app.comparison = best ? `${best.name} reads clearest at a small size. Its lights and darks separate the most.` : null;
  app.companionSection = 6;
  rerender();
}
