// Layers, groups, masks, and undo.

import { tr } from "../i18n.js";
import ICONS from "../icons.js";
import { askSheet, h, svg, toUi, uiScale } from "../ui.js";
import {
  addAdjustment, adjustPanel, onAdjustment, openAdjustment, openFilters, pushLayerAdjustment,
} from "./adjust.js";
import { animationShare, refreshAnimationBar } from "./animation.js";
import { ADJUSTMENT_KINDS, engine } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { closePanel, explained, gap, rerender, say, showPanel, mainChip, smallChip } from "./panels.js";
import { chooseBlend, layerRow } from "./quickmenu.js";
import { markSelection, selectWholeLayer } from "./selection.js";
import { app } from "./state.js";
import { poseSession, undoneWarmupStrokes, warmupStrokes } from "./study.js";
import { askForText } from "./text.js";
import { addSketchLayer, convertToPaint, followLayer } from "./sketch.js";
import { liquifying, startLiquify, startTransform } from "./transform.js";
import { queueCompose } from "./view.js";

// Steps back through strokes and layer changes in the order they happened, as undoEdit() does.
export function undo() {
  if (app.strokePointer !== -1 || !app.ready || liquifying) return;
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

export function redo() {
  if (app.strokePointer !== -1 || !app.ready || liquifying) return;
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

const MAX_EDITS = 300;
const RETIRED_LAYERS = 6;
const LAYER_ROW = 56;
const LAYER_GAP = 4;
const THUMBNAIL_WIDTH_DP = 72;
const THUMBNAIL_HEIGHT_DP = 48;
// In the engine's order. The last nine read the colors underneath.
export const BLEND_MODES = [
  "Normal", "Multiply", "Screen", "Additive", "Darken", "Lighten", "Soft light", "Subtract", "Exclusion",
  "Overlay", "Hard light", "Color dodge", "Color burn", "Difference", "Hue", "Saturation", "Color", "Luminosity",
  "Linear burn", "Darker color", "Lighter color", "Vivid light", "Linear light", "Pin light", "Hard mix", "Divide",
];
// How the blend list groups them: darkening, lightening, contrast, difference, and color parts.
export const BLEND_GROUPS = [[0], [1, 4, 12, 18, 19, 7], [2, 5, 11, 3, 20], [9, 6, 10, 21, 22, 23, 24], [13, 8, 25], [14, 15, 16, 17]];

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

export const history = new EditHistory();
export const engineLayers = new Set();
export const pickedLayers = new Set();
const layersButton = document.querySelector('[data-action="layers"]');

export const layers = () => app.doc.manifest.layers;
export const layerById = (id) => layers().find((layer) => layer.id === id);
export const activeLayer = () => layerById(app.doc.manifest.activeLayer);
export const groupsOf = () => (app.doc.manifest.groups ||= []);
export const layerSlots = () => layers().length + layers().filter((layer) => layer.mask).length;

export function newLayer(id, name) {
  return {
    id, name, opacity: 1, visible: true, blend: 0, alphaLock: false, clip: false, group: 0,
    file: "", tiles: null, mask: 0, maskEnabled: true, maskFile: "", text: "", textSize: 0, textColor: 0,
    sticker: false, maskTiles: null, sketch: false,
  };
}

function captureLayers() {
  return {
    layers: structuredClone(layers()),
    activeLayer: app.doc.manifest.activeLayer,
    groups: structuredClone(groupsOf()),
  };
}

// The engine layer that strokes land on: the layer itself, or its mask.
export function paintTarget() {
  const layer = activeLayer();
  return layer?.mask && app.editingMask ? layer.mask : app.doc.manifest.activeLayer;
}

export function alphaLocked() {
  return activeLayer()?.alphaLock === true && !app.editingMask;
}

export function markMaskEditing() {
  layersButton.classList.toggle("mask-on", app.editingMask);
}

export function setEditingMask(editing) {
  if (app.editingMask === editing) return;
  app.editingMask = editing;
  engine._cap_set_active_layer(paintTarget());
  markMaskEditing();
  followLayer();
}

export function applyLayerProperties(layer, share = animationShare(layer)) {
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
export function syncLayers(structural) {
  if (app.doc?.manifest.animation && typeof refreshAnimationBar === "function") queueMicrotask(refreshAnimationBar);
  if (structural) applyLayerOrder();
  layers().forEach((layer) => applyLayerProperties(layer));
  if (structural) engine._cap_set_active_layer(paintTarget());
  followLayer();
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

export function editLayers(change, { mergeKey = null, structural = true, pixels = false } = {}) {
  const before = captureLayers();
  change();
  history.record({ kind: "layers", before, after: captureLayers(), pixels, mergeKey });
  syncLayers(structural);
  markUnsaved();
  releaseRetiredLayers();
}

// Layers removed from the document stay in the engine for undo, within a memory limit.
function releaseRetiredLayers() {
  if (engineLayers.size <= app.maxLayers + RETIRED_LAYERS) return;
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
  app.doc.manifest.layers = structuredClone(state.layers);
  app.doc.manifest.activeLayer = state.activeLayer;
  app.doc.manifest.groups = structuredClone(state.groups);
  // Only layers coming back need saving again. Their old tiles may already be gone.
  for (const layer of layers()) {
    for (const id of [layer.id, layer.mask]) if (id && !previous.has(id)) engine._cap_mark_layer_dirty(id);
  }
  if (!activeLayer()?.mask) setEditingMask(false);
  syncLayers(true);
  refreshLayers();
  if (app.panelKey === "adjustment") {
    if (activeLayer()?.adjust) rerender(); else closePanel();
  }
}

export function recordStroke() {
  history.record({ kind: "stroke" });
  poseSession?.mark();
}

export function refreshLayers() {
  if (app.panelKey === "layers") rerender();
}

export function selectLayer(layer) {
  app.editingMask = false;
  markMaskEditing();
  app.doc.manifest.activeLayer = layer.id;
  engine._cap_set_active_layer(layer.id);
  followLayer();
  if (app.doc.manifest.animation) {
    syncLayers(false);
    refreshAnimationBar();
  }
  markUnsaved();
}

export function sayFull() {
  say(`This canvas can hold ${app.maxLayers} layers`, true);
}

// Adds a layer above the active one, as MainActivity.addLayer() does.
export function addLayer({ blend = 0, name = null, sketch = false } = {}) {
  if (!app.doc) return;
  if (layerSlots() >= app.maxLayers) return sayFull();
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  if (sketch) engine._cap_make_sketch(id);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === app.doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, { ...newLayer(id, name || `Layer ${id}`), blend, sketch });
    app.doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

// change adjusts the copy before it goes in, as one step.
export function duplicateLayer(layer, change = null) {
  if (layerSlots() >= app.maxLayers) return sayFull();
  setEditingMask(false);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  const mask = layer.mask ? app.doc.manifest.nextLayerId++ : 0;
  if (mask) engineLayers.add(mask);
  engine._cap_duplicate_layer(layer.id, id);
  if (mask) engine._cap_duplicate_layer(layer.mask, mask);
  editLayers(() => {
    const copy = { ...structuredClone(layer), id, name: `${layer.name} copy`, file: "", tiles: null, mask, maskFile: "", maskTiles: null };
    change?.(copy);
    layers().splice(layers().indexOf(layerById(layer.id)) + 1, 0, copy);
    app.doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

export function mergeDown(layer) {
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
    below.sketch = false;  // What's merged is paint.
    app.doc.manifest.activeLayer = below.id;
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

export function deleteLayer(layer) {
  if (layers().length === 1) {
    say("An artwork needs at least one layer");
    return;
  }
  app.editingMask = false;
  markMaskEditing();
  editLayers(() => {
    const index = layers().findIndex((it) => it.id === layer.id);
    layers().splice(index, 1);
    app.doc.manifest.activeLayer = layers()[Math.max(0, index - 1)].id;
  });
  refreshLayers();
}

export let renamingLayer = 0;
let renameInput = null;
export let layerListScroll = 0;

export function renameField(layer) {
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

export function startRename(layer) {
  if (app.pickingLayers) return;
  finishRename(true);
  renamingLayer = layer.id;
  refreshLayers();
}

// Keeps the typed name on Enter or tapping away; Escape or closing the panel without typing drops it.
export function finishRename(keep) {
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
  if (onAdjustment(true)) return;
  const layer = activeLayer();
  if (!layer) return;
  if (layerSlots() >= app.maxLayers) return sayFull();
  const id = app.doc.manifest.nextLayerId++;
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
      app.doc.manifest.groups = groupsOf().filter((group) => group.id !== id);
    });
  } else {
    const index = layers().findIndex((it) => it.id === layer.id);
    const below = layers()[index - 1];
    const id = below?.group || app.doc.manifest.nextGroupId++;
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
      const shrink = Math.min(1, app.doc.width / image.width, app.doc.height / image.height);
      const width = Math.max(1, Math.floor(image.width * shrink));
      const height = Math.max(1, Math.floor(image.height * shrink));
      addImage(image, width, height, file.name.replace(/\.[^.]*$/, "").slice(0, 24) || "Image");
    } catch {
      say("Couldn't read this image");
    }
  });
  input.click();
}

export function addImage(image, width, height, name, transform = true) {
  if (layerSlots() >= app.maxLayers) return sayFull();
  setEditingMask(false);
  const surface = new OffscreenCanvas(app.doc.width, app.doc.height);
  const c = surface.getContext("2d");
  c.drawImage(image, (app.doc.width - width) / 2, (app.doc.height - height) / 2, width, height);
  const pixels = premultiplied(c.getImageData(0, 0, app.doc.width, app.doc.height).data);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    const index = layers().findIndex((layer) => layer.id === app.doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, newLayer(id, name));
    app.doc.manifest.activeLayer = id;
  });
  if (transform) startTransform();
}

// The engine keeps layers with premultiplied alpha, as Android's bitmaps do.
export function premultiplied(pixels) {
  for (let i = 0; i < pixels.length; i += 4) {
    const alpha = pixels[i + 3] / 255;
    pixels[i] = Math.round(pixels[i] * alpha);
    pixels[i + 1] = Math.round(pixels[i + 1] * alpha);
    pixels[i + 2] = Math.round(pixels[i + 2] * alpha);
  }
  return pixels;
}

export function writeLayerPixels(id, pixels) {
  const pointer = engine._malloc(pixels.length);
  engine.HEAPU8.set(pixels, pointer);
  engine._cap_write_layer(id, pointer);
  engine._free(pointer);
}

// A layer's preview on white, read straight from the engine.
export function soloThumbnail(layer) {
  const thumbnail = layerThumbnail(layer.id);
  thumbnail.addEventListener("click", (event) => {
    event.stopPropagation();
    finishRename(true);
    toggleSolo(layer);
  });
  return thumbnail;
}

// An adjustment has no picture of its own: it shows what it does, and a tap opens it.
export function adjustmentThumbnail(layer) {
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
export function revealActiveLayer(list) {
  if (app.revealedLayer === app.doc.manifest.activeLayer) return;
  app.revealedLayer = app.doc.manifest.activeLayer;
  const row = list.querySelector(`[data-layer="${app.revealedLayer}"]`);
  if (!row) return;
  const edge = 28;
  const top = row.offsetTop - list.offsetTop;
  if (top - edge < list.scrollTop) list.scrollTop = Math.max(0, top - edge);
  else if (top + row.offsetHeight + edge > list.scrollTop + list.clientHeight) list.scrollTop = top + row.offsetHeight + edge - list.clientHeight;
}

// Starts choosing several layers, with this one already chosen, or chooses or drops one more.
export function pickLayer(layer) {
  finishRename(true);
  app.pickingLayers = true;
  if (layer && !pickedLayers.delete(layer.id)) pickedLayers.add(layer.id);
  refreshLayers();
}

function stopPickingLayers() {
  app.pickingLayers = false;
  pickedLayers.clear();
  refreshLayers();
}

// With transparency locked, paint only lands where the layer already has some.
export function toggleAlphaLock(layer) {
  editLayers(() => { layerById(layer.id).alphaLock = !layer.alphaLock; }, { structural: false });
  refreshLayers();
}

export function layersPanel() {
  const active = activeLayer();
  const body = h("div", { className: "column" },
    app.pickingLayers ? h("div", { className: "row header picking" },
      h("div", { className: "title grow" }, tr("Chosen layers: %1", pickedLayers.size)),
      mainChip("Done", stopPickingLayers)) : h("div", { className: "row header" },
      h("div", { className: "title grow" }, "Layers"),
      h("button", { className: "icon", ariaLabel: "Select layers", innerHTML: ICONS.check_layers, onClick: () => pickLayer(null) }),
      // In an animation every layer is a frame, so there's nothing below for it to change.
      !app.doc.manifest.animation && h("button", { className: "icon", ariaLabel: "Add adjustment layer", innerHTML: ICONS.adjust, onClick: () => addAdjustment() }),
      !app.doc.manifest.animation && h("button", { className: "icon", ariaLabel: "Add 3D layer", title: "Add 3D layer", innerHTML: ICONS.cube_add, onClick: () => addSketchLayer() }),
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
  if (app.pickingLayers) {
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
    ...(active.sketch ? [tile("select", "Select", () => selectWholeLayer(active))] : [
      tile("transform", "Transform", () => startTransform()),
      tile("select", "Select", () => selectWholeLayer(active)),
      tile("liquify", "Liquify", () => startLiquify()),
      tile("filter", "Filters", () => openFilters()),
      tile("adjust", "Adjust", () => {
        setEditingMask(false);
        closePanel();
        showPanel("adjust", adjustPanel);
      }),
    ]),
    tile("mask", "Mask", () => {
      if (!active.mask) addMask(); else setEditingMask(!app.editingMask);
      refreshLayers();
    }, app.editingMask),
    tile("clip", "Clip", () => {
      setClip(active, !active.clip);
      refreshLayers();
    }, active.clip),
    !active.sketch && tile("lock", "Lock", () => toggleAlphaLock(active), active.alphaLock),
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
      !active.sketch && smallChip("Apply mask", false, () => {
        applyMask(active);
        refreshLayers();
      }),
      smallChip("Delete mask", false, () => {
        deleteMask(active);
        refreshLayers();
      }))));
  }
  if (active.sketch) body.append(gap(h("div", { className: "chips" }, smallChip("Convert to 2D", false, () => {
    convertToPaint(active);
    refreshLayers();
  }))));
  if (active.text) body.append(gap(h("div", { className: "chips" }, smallChip("Edit text", false, () => askForText(active)))));
  body.append(gap(h("div", { className: "chips" },
    layers().filter((layer) => layer.visible).length >= 2 && smallChip("Merge visible", false, () => mergeVisible()),
    explained(smallChip("Reference", Boolean(active.reference), () => toggleReferenceLayer(layerById(active.id))), "Reference"),
    smallChip("Import", false, () => importLayerImage()))));
  if (app.editingMask) body.append(gap(h("div", { className: "small accent" }, "Painting on the mask. Tap Mask to return to the layer.")));
  return body;
}

function layerPickActions() {
  const picked = layers().filter((layer) => pickedLayers.has(layer.id));
  if (!picked.length) return h("div", { className: "small" }, "Tap the layers you want.");
  const hide = picked.some((layer) => layer.visible);
  const tile = (icon, title, click) => h("button", { className: "icon-tile", ariaLabel: title, onClick: click }, svg(icon), h("span", {}, title));
  return h("div", { className: "tile-grid" },
    tile("group", "Group", () => {
      const id = app.doc.manifest.nextGroupId++;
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
        app.doc.manifest.layers = layers().filter((layer) => !pickedLayers.has(layer.id));
        app.doc.manifest.activeLayer = layers()[Math.max(0, first - 1)].id;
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
export function makeRoom(list, carried, shift) {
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
export function scrollWhileCarrying(list, clientY) {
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

export function dropLayerRow(list, layer, row, shift) {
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
