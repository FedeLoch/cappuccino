// A brush from a photo: its surface, tip, and colors. StudioPhotoBrush.kt is the same on Android.

import { tr } from "../i18n.js";
import { extractPalette } from "../references.js";
import { h, pixelRatio } from "../ui.js";
import { engine, tipPointer } from "../app.js";
import { selectTool, setColor } from "./bars.js";
import { addOwnBrush, customBrushes, loadOwnPaper } from "./brush.js";
import { luminance } from "./color.js";
import { closePanel, gap, mainChip, rerender, say, segmented, showPanel, smallChip, toolSlider } from "./panels.js";
import { OWN_PAPER, TEXT_COLOR, app } from "./state.js";
import { hexToRgb } from "./strokes.js";
import { TIP_SIZE } from "../tips.js";

const PAPER_BYTES = 512 * 512;
const MOST_PIXELS = 1600;  // Photos are kept this big while you pick a part.
const VIEW_WIDTH = 312;
const VIEW_HEIGHT = 176;
const SMALLEST_PART = 0.2;  // Of the photo's shorter side.
const PICTURE_HEIGHT = 76;
const SMALLEST_GRAIN = 0.25;
const BIGGEST_GRAIN = 2;

// What a texture turns into, as PHOTO_STYLES in StudioPhotoBrush.kt.
const PLAIN = {
  grain: 0, hardness: 1, scatter: 0, sizeJitter: 0, angleJitter: 0, shadeJitter: 0, hueJitter: 0, strokeJitter: 0,
  taper: 0, wet: 0, followStroke: false,
};
const STYLES = [
  ["Paint", { ...PLAIN, minScale: 0.45, spacing: 0.05, flow: 0.9, pressureFlow: 0.3, angleJitter: 0.25, paperDepth: 1, rough: 0.3, size: 80 }],
  ["Dry", { ...PLAIN, minScale: 0.7, spacing: 0.05, flow: 0.7, pressureFlow: 0.4, angleJitter: 0.1, paperDepth: 1, rough: 0.6, size: 110, followStroke: true }],
  ["Stamp", { ...PLAIN, minScale: 0.6, spacing: 0.45, flow: 0.95, pressureFlow: 0.2, angleJitter: 1, sizeJitter: 0.45, scatter: 0.35, shadeJitter: 0.05, paperDepth: 0, rough: 0, size: 150 }],
];
const STAMP = 2;

let draft = null;

export function pickPhotoBrush() {
  const input = h("input", { type: "file", accept: "image/*" });
  input.addEventListener("change", () => input.files[0] && openPhotoBrush(input.files[0]));
  input.click();
}

export async function openPhotoBrush(file) {
  let image;
  try {
    image = await createImageBitmap(file);
  } catch {
    say("Couldn't read this image");
    return;
  }
  const scale = Math.min(1, MOST_PIXELS / Math.max(image.width, image.height));
  const photo = new OffscreenCanvas(Math.max(1, Math.round(image.width * scale)), Math.max(1, Math.round(image.height * scale)));
  photo.getContext("2d").drawImage(image, 0, 0, photo.width, photo.height);
  image.close();
  draft = { photo, x: 0.5, y: 0.5, part: 0.7, style: 0, dark: false, scale: 0.6, name: "", keepColors: true, colors: [], tint: null };
  makeTexture();
  closePanel();
  showPanel("photoBrush", photoPanel);
}

// The square you picked, in the photo's pixels, kept inside it.
function pickedSquare() {
  const { photo } = draft;
  const side = Math.min(photo.width, photo.height) * draft.part;
  const place = (at, whole) => Math.min(whole - side, Math.max(0, at * whole - side / 2));
  return [place(draft.x, photo.width), place(draft.y, photo.height), side];
}

function squarePixels(size) {
  const c = new OffscreenCanvas(size, size).getContext("2d");
  const [x, y, side] = pickedSquare();
  c.imageSmoothingQuality = "high";
  c.drawImage(draft.photo, x, y, side, side, 0, 0, size, size);
  return c.getImageData(0, 0, size, size).data;
}

// Makes the surface and the tip, which stay in the engine until the brush is saved.
function makeTexture() {
  const pixels = squarePixels(engine._cap_photo_size());
  engine.HEAPU8.set(pixels, engine._cap_photo());
  engine._cap_photo_paper(draft.dark ? 1 : 0);
  const address = engine._cap_own_paper();
  draft.paper = engine.HEAPU8.slice(address, address + PAPER_BYTES);
  draft.colors = extractPalette(squarePixels(120));
  makeTip();
}

function makeTip() {
  loadOwnPaper(draft.paper);
  engine._cap_photo_tip(draft.style === STAMP ? 1 : 0);
  draft.tip = engine.HEAPU8.slice(tipPointer, tipPointer + TIP_SIZE * TIP_SIZE);
}

// The stroke this brush paints, in the color you tapped or your own.
function drawStroke(element) {
  const { width, height } = element;
  const brush = STYLES[draft.style][1];
  const size = height * (draft.style === STAMP ? 0.5 : 0.56);
  loadOwnPaper(draft.paper);
  engine.HEAPU8.set(draft.tip, tipPointer);
  engine._cap_stroke_picture(size, brush.minScale, brush.spacing, brush.flow, brush.scatter, brush.sizeJitter, brush.angleJitter,
    brush.paperDepth, draft.scale * size / brush.size, width, height);
  const from = engine._cap_photo();
  const color = draft.tint || (luminance(app.color) < 0.08 ? TEXT_COLOR : app.color);
  const rgb = hexToRgb(color).map((v) => Math.round(v * 255));
  const image = new ImageData(width, height);
  for (let i = 0; i < width * height; i++) {
    image.data.set(rgb, i * 4);
    image.data[i * 4 + 3] = engine.HEAPU8[from + i];
  }
  element.getContext("2d").putImageData(image, 0, 0);
}

function photoPanel() {
  const { photo } = draft;
  const fit = Math.min(VIEW_WIDTH / photo.width, VIEW_HEIGHT / photo.height);
  const [width, height] = [Math.round(photo.width * fit), Math.round(photo.height * fit)];
  const ratio = pixelRatio();
  const view = h("canvas", { className: "photo-pick", width: width * ratio, height: height * ratio, style: { width: `${width}px`, height: `${height}px` }, ariaLabel: "Part of the photo to use" });
  const stroke = h("canvas", { className: "photo-stroke", width: Math.round(VIEW_WIDTH * ratio), height: Math.round(PICTURE_HEIGHT * ratio), ariaLabel: "Brush preview" });
  const swatches = h("div", { className: "swatches short photo-colors" });

  const drawView = () => {
    const c = view.getContext("2d");
    c.setTransform(ratio * fit, 0, 0, ratio * fit, 0, 0);
    c.drawImage(photo, 0, 0);
    const [x, y, side] = pickedSquare();
    c.fillStyle = "rgba(20, 20, 18, 0.55)";
    c.beginPath();
    c.rect(0, 0, photo.width, photo.height);
    c.rect(x, y, side, side);
    c.fill("evenodd");
    c.lineWidth = 2 / fit;
    c.strokeStyle = "#F1EFE8";
    c.strokeRect(x, y, side, side);
  };
  const showColors = () => swatches.replaceChildren(...draft.colors.map((color) => h("button", {
    className: color === draft.tint ? "on" : "", ariaLabel: "Color swatch", style: { background: color },
    onClick: () => {
      draft.tint = color === draft.tint ? null : color;
      showColors();
      drawStroke(stroke);
    },
  })));
  let queued = false;
  const remake = () => {
    drawView();
    if (queued) return;
    queued = true;
    requestAnimationFrame(() => {
      queued = false;
      if (!draft) return;
      makeTexture();
      draft.tint = null;
      showColors();
      drawStroke(stroke);
    });
  };
  const drag = (event) => {
    const box = view.getBoundingClientRect();
    draft.x = (event.clientX - box.left) / box.width;
    draft.y = (event.clientY - box.top) / box.height;
    // The square stops at the edges, so what's kept is where it really is.
    const [x, y, side] = pickedSquare();
    draft.x = (x + side / 2) / photo.width;
    draft.y = (y + side / 2) / photo.height;
    remake();
  };
  view.addEventListener("pointerdown", (event) => {
    event.preventDefault();
    view.setPointerCapture(event.pointerId);
    drag(event);
  });
  view.addEventListener("pointermove", (event) => { if (view.hasPointerCapture(event.pointerId)) drag(event); });

  drawView();
  showColors();
  drawStroke(stroke);
  const part = Math.round((draft.part - SMALLEST_PART) / (1 - SMALLEST_PART) * 100);
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Brush from a photo"),
    gap(h("div", { className: "center" }, view)),
    gap(h("div", { className: "small" }, "Drag the square over the texture you like.")),
    stroke,
    gap(segmented(STYLES.map(([name]) => name), draft.style, (index) => {
      draft.style = index;
      makeTip();
      rerender();
    })),
    h("div", { className: "slider-pair" },
      toolSlider("Area", part, (value) => {
        draft.part = SMALLEST_PART + (1 - SMALLEST_PART) * value / 100;
        remake();
      }),
      toolSlider("Grain size", Math.round((draft.scale - SMALLEST_GRAIN) / (BIGGEST_GRAIN - SMALLEST_GRAIN) * 100), (value) => {
        draft.scale = SMALLEST_GRAIN + (BIGGEST_GRAIN - SMALLEST_GRAIN) * value / 100;
        drawStroke(stroke);
      })),
    gap(segmented(["Light parts paint", "Dark parts paint"], draft.dark ? 1 : 0, (index) => {
      draft.dark = index === 1;
      makeTexture();
      rerender();
    })),
    gap(swatches),
    gap(h("input", {
      className: "field dark", value: draft.name, placeholder: "Brush name", ariaLabel: "Brush name",
      onInput: (event) => { draft.name = event.target.value; },
    })),
    gap(h("div", { className: "row" },
      smallChip("Keep its colors", draft.keepColors, () => {
        draft.keepColors = !draft.keepColors;
        rerender();
      }),
      h("span", { className: "grow" }),
      mainChip("Save", savePhotoBrush))));
}

// The name, or the name with the first number that's free.
function freeName(name) {
  const taken = new Set(customBrushes.map((kind) => kind.label));
  let label = name;
  for (let number = 2; taken.has(label); number++) label = `${name} ${number}`;
  return label;
}

async function savePhotoBrush() {
  const made = draft;
  if (!made) return;
  draft = null;
  const label = made.name.trim() || freeName(tr("Photo brush"));
  const kind = {
    ...STYLES[made.style][1], id: crypto.randomUUID(), label, eraser: false, mode: "paint", custom: true,
    tip: made.tip, ownPaper: made.paper, paper: OWN_PAPER, paperScale: made.scale,
  };
  await addOwnBrush(kind);
  if (made.keepColors && made.colors.length) {
    await app.store.addPalette(label, made.colors);
    app.savedPalettes = await app.store.palettes();
  }
  closePanel();
  if (made.tint) setColor(made.tint);
  selectTool(kind);
  say(tr("Added %1 to Mine", label));
}
