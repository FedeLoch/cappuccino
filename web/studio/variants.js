// Color variants, variations, and thumbnail frames.

import { onAdjustment } from "./adjust.js";
import { tr } from "../i18n.js";
import { h } from "../ui.js";
import { THUMBNAIL_WIDTH, thumbnailHeight } from "../storage.js";
import { engine, pointsOffset } from "../app.js";
import { markUnsaved, openArtwork, save } from "./artworks.js";
import { pngBlob, readFullComposite, safeName } from "./exports.js";
import { layers, paintTarget, recordStroke } from "./layers.js";
import { closePanel, gap, say, showPanel } from "./panels.js";
import { app } from "./state.js";
import { unpremultipliedImage } from "./stickers.js";
import { queueCompose } from "./view.js";

export async function makeVariation() {
  closePanel();
  await save(true);
  const id = await app.store.makeVariation(app.doc.id);
  say("Saved a variation. This one stays as it was.");
  await openArtwork(id);
}

export async function openVariation(id) {
  closePanel();
  if (app.unsaved || app.previewStale) await save(true);
  await openArtwork(id);
}

const COLOR_VARIANTS = [1 / 12, 1 / 6, 1 / 3, 1 / 2, 2 / 3, 5 / 6];
const FRAME_COLUMNS = 3;
const FRAME_ROWS = 2;
const FRAME_GAP_SHARE = 0.04;

// Evenly spaced frames for thumbnail sketches, as left, top, right, bottom in canvas pixels.
export function thumbnailFrames(width, height, columns = FRAME_COLUMNS, rows = FRAME_ROWS) {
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

export function variantsPanel() {
  const body = h("div", { className: "column" }, h("div", { className: "title" }, "Color variants"));
  const width = THUMBNAIL_WIDTH / 2;
  const height = Math.max(1, Math.floor(width * app.doc.height / app.doc.width));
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
  const painted = layers().filter((layer) => !layer.adjust && !layer.sketch);
  if (!painted.length) {
    onAdjustment();
    return;
  }
  painted.forEach((layer, index) => {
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

export async function exportSheet() {
  say("Making your design sheet");
  try {
    await save(true);
    const family = await app.store.variations(app.doc.id);
    const images = [];
    for (const art of family) {
      const url = await app.store.imageUrl(art.id, true);
      if (!url) continue;
      const image = await createImageBitmap(await (await fetch(url)).blob());
      URL.revokeObjectURL(url);
      images.push([art.name, image]);
    }
    const page = contactSheet(app.doc.manifest.name, images);
    const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} design sheet.png`, await page.convertToBlob({ type: "image/png" }));
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this PNG", true);
  }
}

// A frame's proportions, as large as the sheet it's on.
function enlargedFrame(frame, width, height) {
  const wide = frame[2] - frame[0], tall = frame[3] - frame[1];
  const scale = Math.max(width, height) / Math.max(wide, tall);
  return [Math.round(wide * scale), Math.round(tall * scale)];
}

function frameCrop(whole, frame, width, height) {
  const surface = new OffscreenCanvas(width, height);
  const c = surface.getContext("2d");
  c.imageSmoothingQuality = "high";
  c.drawImage(whole, frame[0], frame[1], frame[2] - frame[0], frame[3] - frame[1], 0, 0, width, height);
  return surface;
}

// Shows each thumbnail frame as it's drawn, to pick the one worth a canvas of its own.
export function chooseFrame() {
  const whole = unpremultipliedImage(readFullComposite(), app.doc.width, app.doc.height);
  const frames = thumbnailFrames(app.doc.width, app.doc.height);
  showPanel("frames", () => h("div", { className: "column" },
    h("div", { className: "title" }, "Enlarge a frame"),
    gap(h("div", { className: "small" }, "Opens on its own canvas, faint, with a clean layer over it. This sheet stays as it is.")),
    gap(h("div", { className: "variation-grid frame-grid" }, frames.map((frame, index) => {
      const picture = h("canvas", { className: "frame-choice", width: 300, height: Math.round(300 * (frame[3] - frame[1]) / (frame[2] - frame[0])) });
      picture.getContext("2d").drawImage(frameCrop(whole, frame, picture.width, picture.height), 0, 0);
      return h("button", { className: "variation-cell", ariaLabel: tr("Frame %1", index + 1), onClick: () => enlargeFrame(whole, frame, index) }, picture);
    })))));
}

async function enlargeFrame(whole, frame, index) {
  closePanel();
  say("Making the new canvas");
  try {
    await save(true);
    const [width, height] = enlargedFrame(frame, app.doc.width, app.doc.height);
    const read = (wide, tall) => new Uint8Array(frameCrop(whole, frame, wide, tall).getContext("2d").getImageData(0, 0, wide, tall).data.buffer);
    const thumbTall = thumbnailHeight(width, height);
    const id = await app.store.startOverSketch(app.doc, `${app.doc.manifest.name} · ${index + 1}`, width, height, read(width, height),
      await pngBlob(read(THUMBNAIL_WIDTH, thumbTall), THUMBNAIL_WIDTH, thumbTall));
    await openArtwork(id);
  } catch (error) {
    console.error(error);
    say("Couldn't make a canvas that size. Try a smaller one.");
  }
}

export async function exportFrames() {
  try {
    const whole = unpremultipliedImage(readFullComposite(), app.doc.width, app.doc.height);
    let where = "";
    for (const [index, frame] of thumbnailFrames(app.doc.width, app.doc.height).entries()) {
      const left = Math.trunc(frame[0]);
      const top = Math.trunc(frame[1]);
      const width = Math.trunc(frame[2]) - left;
      const height = Math.trunc(frame[3]) - top;
      const crop = new OffscreenCanvas(width, height);
      crop.getContext("2d").drawImage(whole, left, top, width, height, 0, 0, width, height);
      where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} ${index + 1}.png`, await crop.convertToBlob({ type: "image/png" }));
    }
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this PNG", true);
  }
}
