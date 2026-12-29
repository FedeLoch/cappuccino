// Exporting pictures, layers, and print files.

import { finishNote } from "../analysis.js";
import { psdFolder, withPsdGroups, writePsd } from "../psd.js";
import { h, sheet } from "../ui.js";
import { frontBox, makePdf, preflight, trimmedWidth } from "../print.js";
import { readAdjustedLayer } from "./adjust.js";
import { companion, engine } from "../app.js";
import { printsDuller } from "./color.js";
import { groupsOf, layers } from "./layers.js";
import { FINISH_NOTE_DELAY_MS, say } from "./panels.js";
import { app } from "./state.js";
import { serifTitle } from "./text.js";
import { TEXT_FIND_WIDTH } from "./transform.js";

export function safeName(name) {
  return (name || "Untitled").replace(/[\\/:*?"<>|]/g, "-").trim() || "Untitled";
}

export function readComposite(width, height) {
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(width, height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

export function readFullComposite() {
  const size = app.doc.width * app.doc.height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_composite(app.doc.width, app.doc.height, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

export async function pngBlob(pixels, width, height) {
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
  const height = Math.max(1, Math.floor(width * app.doc.height / app.doc.width));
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
  const scale = app.doc.width / width;
  return { left: left * scale, top: top * scale, right: right * scale, bottom: bottom * scale };
}

// Checks a book cover for print problems first, and asks before exporting one that has any.
export function exportPrintPdf() {
  const print = app.doc.manifest.print;
  if (!print) return writePrintPdf();
  const width = 800;
  const height = Math.max(1, Math.floor(width * app.doc.height / app.doc.width));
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
  const print = app.doc.manifest.print;
  const widthInches = print ? trimmedWidth(print) + print.bleed * 2 : app.doc.width / 300;
  const heightInches = print ? print.trimHeight + print.bleed * 2 : app.doc.height / 300;
  say("Making your PDF");
  try {
    const pdf = await makePdf(onWhite(readFullComposite()), app.doc.width, app.doc.height, widthInches, heightInches);
    const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)}.pdf`, pdf);
    say(`Saved to ${where}`, true);
    celebrateFinish();
  } catch (error) {
    console.error(error);
    say("Couldn't export this PDF", true);
  }
}

// The front panel alone, trimmed, as shops and ebooks show it.
export async function exportFrontCover() {
  const print = app.doc.manifest.print;
  if (!print) return;
  const [left, top, right, bottom] = frontBox(print);
  const pixels = readFullComposite();
  const surface = new OffscreenCanvas(app.doc.width, app.doc.height);
  surface.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(pixels.buffer, pixels.byteOffset, pixels.length), app.doc.width, app.doc.height), 0, 0);
  const crop = new OffscreenCanvas(right - left, bottom - top);
  const c = crop.getContext("2d");
  c.fillStyle = "#FFFFFF";
  c.fillRect(0, 0, crop.width, crop.height);
  c.drawImage(surface, -left, -top);
  try {
    const blob = await crop.convertToBlob({ type: "image/jpeg", quality: 0.95 });
    const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} front cover.jpg`, blob);
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this image", true);
  }
}

export async function exportPng() {
  const name = app.doc.manifest.name;
  try {
    const where = await app.store.saveExport(`${safeName(name)}.png`, await pngBlob(readFullComposite(), app.doc.width, app.doc.height));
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

export function readLayerPixels(id) {
  const size = app.doc.width * app.doc.height * 4;
  const pointer = engine._malloc(size);
  engine._cap_read_layer(id, pointer);
  const pixels = engine.HEAPU8.slice(pointer, pointer + size);
  engine._free(pointer);
  return pixels;
}

export async function exportPsd() {
  say("Exporting PSD");
  await new Promise((resolve) => setTimeout(resolve, 30));
  try {
    const parts = layers().map((layer) => {
      // Other apps don't have every adjustment, so each one goes out as the picture it makes.
      const pixels = layer.adjust ? readAdjustedLayer(layer.id, app.doc.width, app.doc.height, false) : readLayerPixels(layer.id);
      if (layer.mask && layer.maskEnabled !== false) applyMaskPixels(pixels, readLayerPixels(layer.mask));
      return { layer, pixels };
    });
    const flat = readFullComposite();
    const psdLayers = withPsdGroups(
      parts.map(({ layer, pixels }) => ({ name: layer.name, opacity: layer.opacity, visible: layer.visible, blend: layer.blend || 0, clipped: !!layer.clip, rgba: pixels, section: 0 })),
      (index) => groupsOf().find((group) => group.id === parts[index].layer.group) || null,
      (group) => psdFolder(group.name, group.opacity, group.visible),
    );
    const bytes = writePsd(app.doc.width, app.doc.height, psdLayers, flat);
    const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)}.psd`, new Blob([bytes], { type: "image/vnd.adobe.photoshop" }));
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this PSD", true);
  }
}

// After an export, the companion looks back at how far the piece came.
async function celebrateFinish() {
  const now = app.latestSnapshot;
  if (!now || !app.doc) return;
  const first = await app.store.firstSnapshot(app.doc).catch(() => null);
  if (!first) return;
  const note = finishNote(first, now);
  setTimeout(() => {
    if (!app.doc) return;
    companion.cheer();
    say(note, true);
  }, FINISH_NOTE_DELAY_MS);
}
