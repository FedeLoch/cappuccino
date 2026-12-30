// Opening, saving, and leaving artworks.

import { language, tr } from "../i18n.js";
import { showComparison } from "../compare.js";
import { SmallView } from "../smallview.js";
import { askSheet, confirmSheet, creamChip, h, say as sayNote, sheet } from "../ui.js";
import {
  PREVIEW_WIDTH, THUMBNAIL_WIDTH, TILE_SIZE, previewHeight, thumbnailHeight,
} from "../storage.js";
import { pushLayerAdjustment } from "./adjust.js";
import { refreshAnimationBar, stopPlaying } from "./animation.js";
import { animationBar, companion, engine, peek, pointsOffset, rectPointer } from "../app.js";
import { arrangeBars, hideMoreBar, placeRecentStrip, selectTool } from "./bars.js";
import { loadCustomBrushes } from "./brush.js";
import {
  analyze, placeCompanion, restingMood, scheduleNap, setCompanionMood, showCompanionState,
} from "./companion.js";
import { pngBlob, readComposite, readLayerPixels } from "./exports.js";
import { perspectiveLog, pushGuides } from "./guides.js";
import { engineLayers, history, layers, markMaskEditing, redo, undo } from "./layers.js";
import { actionRow, closePanel, gap, say, mainChip, smallChip } from "./panels.js";
import { closeReferences, restoreReferences } from "./references.js";
import {
  AUTOSAVE_DELAY_MS, app, homeView, loadPreference, savePreference, studioView,
} from "./state.js";
import { hideShapeHandles } from "./strokes.js";
import { endPoses, showWarmupBar, warmupBar } from "./study.js";
import { segmentedLight, serifTitle } from "./text.js";
import { finishLiquify, finishTransform } from "./transform.js";
import { followLayer, readSketches, writeSketches } from "./sketch.js";
import { fitView, queueCompose } from "./view.js";

// Puts the small view up again if it was left on. Warm-ups keep the page clear.
function showSmallView() {
  app.smallView?.close();
  app.smallView = null;
  if (!app.doc || app.doc.warmup || !loadPreference("smallView", false)) return;
  app.smallView = new SmallView(studioView, readComposite, loadPreference("smallViewPlace", {}), (place) => savePreference("smallViewPlace", place));
  app.smallView.open(app.canvasWidth, app.canvasHeight);
}

export function toggleSmallView() {
  savePreference("smallView", !app.smallView);
  showSmallView();
}

export function markUnsaved() {
  // A warm-up is only practice, so it never reaches the library.
  if (!app.doc || app.doc.warmup) return;
  app.unsaved = true;
  app.previewStale = true;
  app.smallView?.changed(() => app.strokePointer !== -1);
  clearTimeout(app.saveTimer);
  app.saveTimer = setTimeout(autosave, AUTOSAVE_DELAY_MS);
}

function autosave() {
  // Waits for the pen to lift, so saving never lands in the middle of a stroke.
  if (app.strokePointer !== -1) {
    app.saveTimer = setTimeout(autosave, AUTOSAVE_DELAY_MS);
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
export function save(withPreview) {
  if (!app.doc || app.doc.warmup) return app.saving;
  const target = app.doc;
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
  target.manifest.sketches = readSketches();
  const thumbnail = encodeComposite(THUMBNAIL_WIDTH, thumbnailHeight(target.width, target.height), "image/png");
  const preview = withPreview ? encodeComposite(PREVIEW_WIDTH, previewHeight(target.width, target.height), "image/jpeg") : null;
  app.unsaved = false;
  if (withPreview) app.previewStale = false;
  target.fresh = false;
  setCompanionMood("thinking");
  const saveStore = app.store;
  app.saving = app.saving.then(async () => {
    const small = await thumbnail;
    await saveStore.save(target, regions, small.blob, preview && (await preview).blob);
    await saveStore.addTimelapseFrame(target, small.pixels, THUMBNAIL_WIDTH, thumbnailHeight(target.width, target.height)).catch(() => {});
    await analyze(target, small.pixels, THUMBNAIL_WIDTH, thumbnailHeight(target.width, target.height));
  }).catch((error) => {
    console.error(error);
    // Those changes never reached disk, so the next save has to include them.
    if (app.doc === target) {
      for (const id of regions.keys()) engine._cap_mark_layer_dirty(id);
      app.unsaved = true;
    }
    say("Couldn't save your artwork", true);
  }).finally(() => {
    if (companion.mood === "thinking") setCompanionMood(restingMood());
  });
  return app.saving;
}

// Puts an artwork in the engine: its layers bottom first, their masks, and their settings.
export async function openDocument(next) {
  app.ready = false;
  app.doc = next;
  app.report = null;
  app.progress = null;
  app.earlier = null;
  app.earlierLoaded = false;
  app.latestSnapshot = null;
  app.unreadTips = false;
  app.tipIndex = 0;
  app.comparison = null;
  app.referenceMatch = null;
  app.matchedFiles = [];
  app.canvasWidth = next.width;
  app.canvasHeight = next.height;
  showStudio();
  engine._cap_open(app.canvasWidth, app.canvasHeight);
  app.opened = true;
  fitView();
  const manifest = next.manifest;
  const groups = new Map((manifest.groups || []).map((group) => [group.id, group]));
  const size = app.canvasWidth * app.canvasHeight * 4;
  const pixels = new Uint8Array(size);
  const pointer = engine._malloc(size);
  const ids = [];
  history.clear();
  engineLayers.clear();
  app.selectionTool = "none";
  app.hasSelection = false;
  app.selectionMode = 0;
  app.selectionFeather = 0;
  app.editingMask = false;
  markMaskEditing();
  app.pickingLayers = false;
  app.maxLayers = Math.min(64, Math.max(8, Math.floor((navigator.deviceMemory || 8) * 1024 ** 3 / 5 / (app.canvasWidth * app.canvasHeight * 4))));
  try {
    for (const layer of manifest.layers) {
      engine._cap_create_layer(layer.id);
      engineLayers.add(layer.id);
      ids.push(layer.id);
      if (!next.fresh && await app.store.readLayer(next, layer.tiles, layer.file, pixels)) {
        engine.HEAPU8.set(pixels, pointer);
        engine._cap_write_layer(layer.id, pointer);
      }
      if (layer.mask) {
        engine._cap_create_layer(layer.mask);
        engineLayers.add(layer.mask);
        engine._cap_set_layer_mask(layer.id, layer.mask, layer.maskEnabled === false ? 0 : 1);
        if (await app.store.readLayer(next, layer.maskTiles, layer.maskFile, pixels)) {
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
  writeSketches(manifest);
  engine._cap_set_active_layer(manifest.activeLayer || ids[0]);
  app.symmetry = manifest.symmetry || 0;
  perspectiveLog.reset();
  pushGuides();
  app.viewMode = 0;
  app.guide = 0;
  engine._cap_set_view_options(0, 0);
  app.unsaved = false;
  app.previewStale = !!next.fresh;
  queueCompose();
  showWarmupBar();
  stopPlaying();
  refreshAnimationBar();
  app.ready = true;
  followLayer();
  showSmallView();
  app.referenceFilter = "";
  app.pickingReferences = false;
  restoreReferences();
}

// Drags back and forth through every stroke and layer change, live.
export function historyPanel() {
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

const versionDate = (version) => new Date(version.time).toLocaleString(language, { dateStyle: "medium", timeStyle: "short" });

// Milestones you named, then the earlier sittings kept when the artwork was opened.
export function versionsPanel() {
  const list = h("div", { className: "column" });
  let count = 0;
  const row = (version) => {
    const image = h("img", { className: "layer-thumb", alt: "" });
    if (version.picture) {
      image.src = URL.createObjectURL(version.picture);
      image.onload = () => URL.revokeObjectURL(image.src);
    }
    return gap(h("button", { className: "action-row", onClick: () => compareWithNow(version) }, image,
      h("div", { className: "text", translate: false }, h("div", {}, version.name || versionDate(version)),
        version.name && h("div", { className: "detail" }, versionDate(version)))));
  };
  app.store.versions(app.doc.id).then((versions) => {
    const named = versions.filter((version) => version.name);
    const automatic = versions.filter((version) => !version.name);
    count = named.length;
    list.append(...named.map(row), gap(h("div", { className: "caption" }, "Kept automatically")), ...automatic.map(row));
    if (!automatic.length) {
      list.append(gap(h("div", { className: "small" }, "A version is kept each time you come back to this artwork, so check again next time.")));
    }
  });
  return h("div", { className: "column" }, h("div", { className: "title" }, "Milestones"),
    gap(actionRow("pin", "Save a milestone", "Keep this moment to compare or go back to", () => {
      closePanel();
      askSheet("Save a milestone", tr("Milestone %1", count + 1), saveMilestone);
    })), list);
}

async function saveMilestone(name) {
  const id = app.doc.id;
  try {
    await save(true);
    await app.store.keepMilestone(id, name);
    say("Milestone saved");
  } catch {
    say("Couldn't save this milestone");
  }
}

// Lays an earlier version over the artwork as it is now, to see what changed or bring it back.
async function compareWithNow(version) {
  closePanel();
  const id = app.doc.id;
  await save(true);
  const now = await app.store.imageUrl(id, true);
  if (!version.picture || !now || app.doc?.id !== id) return say("Couldn't open this version");
  const name = version.name || versionDate(version);
  showComparison(name, URL.createObjectURL(version.picture), now, (close) => [
    smallChip(version.name ? "Rename" : "Keep as a milestone", false, () => askSheet("Save a milestone", name, async (chosen) => {
      await app.store.nameVersion(id, version.time, chosen);
      close();
      say("Milestone saved");
    })),
    smallChip("Delete", false, () => confirmSheet(tr("Delete %1?", name), null, async () => {
      await app.store.deleteVersion(id, version.time);
      close();
    })),
    mainChip("Open as a variation", async () => {
      close();
      const copy = await app.store.restoreVersion(id, version.time, name).catch(() => null);
      if (copy) await openArtwork(copy); else say("Couldn't open this version");
    }),
  ]);
}

export const PIN_RADIUS = 13;
export const PIN_REACH = 24;

export function gesturesPanel() {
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
export function showCanvasSize() {
  closePanel();
  let scaleMode = false;
  let anchor = 4;
  let widthText = String(app.doc.width);
  let heightText = String(app.doc.height);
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
        heightText = String(Math.max(1, Math.round(Number(value) * app.doc.height / app.doc.width)));
        heightField.value = heightText;
      }
    });
    const heightField = field(heightText, "Height in pixels", (value) => {
      heightText = value;
      cropBox = null;
      if (scaleMode && Number(value) > 0) {
        widthText = String(Math.max(1, Math.round(Number(value) * app.doc.width / app.doc.height)));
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
      if (app.hasSelection) {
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
            const left = scaleMode ? 0 : cropBox ? -cropBox[0] : Math.round((width - app.doc.width) * (anchor % 3) / 2);
            const top = scaleMode ? 0 : cropBox ? -cropBox[1] : Math.round((height - app.doc.height) * Math.floor(anchor / 3) / 2);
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
  const oldWidth = app.doc.width;
  const oldHeight = app.doc.height;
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
    const id = await app.store.saveResized(app.doc, `${app.doc.manifest.name} ${width}×${height}`, width, height, regions, thumbnail);
    await openArtwork(id);
  } catch (error) {
    console.error(error);
    say("Couldn't make a canvas that size. Try a smaller one.");
  }
}

export async function openArtwork(id) {
  const loaded = await app.store.load(id).catch(() => null);
  if (!loaded) {
    sayNote("Couldn't open that artwork", { long: true });
    return;
  }
  // Keeps how the artwork looked before this sitting, so it can be brought back later.
  app.store.saveVersionIfDue(id).catch(() => {});
  await openDocument(loaded);
}

export async function newArtwork(width, height, name, projectId, print = null) {
  await openDocument(await app.store.create(name, projectId, width, height, print));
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
  selectTool(app.brush);
}

export async function leaveStudio() {
  if (!app.ready) return;
  finishTransform(false);
  finishLiquify(false);
  app.ready = false;
  endPoses(true);
  closePanel();
  clearTimeout(app.saveTimer);
  if (app.unsaved || app.previewStale || app.doc?.fresh) save(true);
  await app.saving;
  stopPlaying();
  closeReferences();
  hideShapeHandles();
  app.smallView?.close();
  app.smallView = null;
  app.doc = null;
  warmupBar.hidden = true;
  animationBar.hidden = true;
  studioView.hidden = true;
  homeView.hidden = false;
  await app.home.render();
}

export function setStore(next, waiting) {
  app.store = next;
  app.waitingFolder = waiting;
  loadCustomBrushes();
}
