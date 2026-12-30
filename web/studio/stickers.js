// Stickers.

import { h } from "../ui.js";
import { readAdjustedLayer } from "./adjust.js";
import { engine } from "../app.js";
import { safeName } from "./exports.js";
import {
  editLayers, engineLayers, groupsOf, layerSlots, layers, newLayer, premultiplied, sayFull,
  setEditingMask, writeLayerPixels,
} from "./layers.js";
import { closePanel, gap, rerender, say, showPanel, mainChip, smallChip, toolSlider } from "./panels.js";
import { app } from "./state.js";
import { hexToRgb } from "./strokes.js";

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
export function unpremultipliedImage(pixels, width, height) {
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
export function openStickerPanel() {
  const longest = Math.max(app.doc.width, app.doc.height);
  const width = Math.max(1, Math.floor(app.doc.width * STICKER_SIDE / longest));
  const height = Math.max(1, Math.floor(app.doc.height * STICKER_SIDE / longest));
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
    [["White", "#FFFFFF"], ["Black", "#000000"], ["Your color", app.color]].map(([name, value]) => smallChip(name, stickerColor === value, () => {
      stickerColor = value;
      rerender();
    })),
    smallChip("Shadow", stickerShadow, () => {
      stickerShadow = !stickerShadow;
      rerender();
    }))));
  body.append(gap(h("div", { className: "chips wrap" },
    mainChip("Add sticker layer", () => makeSticker(false)),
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
  if (!old.length && layerSlots() >= app.maxLayers) return sayFull();
  closePanel();
  say("Making your sticker");
  await new Promise((resolve) => setTimeout(resolve, 30));
  const shape = stickerShape(sticker.alpha, sticker.width, sticker.height, stickerRadius());
  if (!shape) return;
  const page = new OffscreenCanvas(app.doc.width, app.doc.height);
  const painter = page.getContext("2d");
  paintSticker(painter, shape, sticker.width, sticker.height, app.doc.width, app.doc.height);
  // The art gathers on its own page, so an adjustment never recolors the border.
  const art = new OffscreenCanvas(app.doc.width, app.doc.height);
  const artist = art.getContext("2d");
  for (const layer of stickerLayers()) {
    if (layer.adjust) {
      recolorSticker(artist, layer, app.doc.width, app.doc.height);
      continue;
    }
    artist.globalAlpha = layer.opacity;
    artist.drawImage(unpremultipliedImage(readThumbnail(layer.id, app.doc.width, app.doc.height), app.doc.width, app.doc.height), 0, 0);
  }
  painter.globalAlpha = 1;
  painter.drawImage(art, 0, 0);
  const image = painter.getImageData(0, 0, app.doc.width, app.doc.height);
  const pixels = premultiplied(new Uint8Array(image.data.buffer.slice(0)));
  setEditingMask(false);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    app.doc.manifest.layers = layers().filter((layer) => !layer.sticker);
    layers().push({ ...newLayer(id, "Sticker"), sticker: true });
    app.doc.manifest.activeLayer = id;
  });
  if (exportIt) {
    try {
      const blob = await page.convertToBlob({ type: "image/png" });
      const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} sticker.png`, blob);
      say(`Saved to ${where}`, true);
    } catch {
      say("Couldn't export this PNG", true);
    }
  }
}
