// Brushes: their settings, shapes, panels, editor, and files.

import { tr } from "../i18n.js";
import ICONS from "../icons.js";
import {
  BRUSH_FAMILIES, DEFAULT_BRUSH, ERASERS, JavaRandom, erasing, javaHash,
} from "../brushes.js";
import { BRUSH_SHAPES, TIP_SIZE, shapeTip } from "../tips.js";
import { h, pixelRatio } from "../ui.js";
import { curveTable, curvesEditor } from "./adjust.js";
import { brushFilePicker, engine, tipPointer } from "../app.js";
import { recentBrushes, selectTool } from "./bars.js";
import { luminance } from "./color.js";
import {
  closePanel, gap, rerender, say, segmented, showPanel, mainChip, smallChip, toolSlider,
} from "./panels.js";
import { pickPhotoBrush } from "./photobrush.js";
import { OWN_PAPER, PAPERS, TEXT_COLOR, app, loadPreference, savePreference } from "./state.js";
import { SKETCH_PENCILS, onSketch } from "./sketch.js";
import { brushTaper, hexToRgb, varietyRow } from "./strokes.js";

const toolSettings = new Map();  // Brush id -> size, opacity, and stabilizer.
let brushTab = "";
let brushPage = 0;  // 0 library, 1 shape, 2 texture, 3 feel.
let favorites = new Set(loadPreference("favorites", []));

export function settingsFor(kind) {
  let settings = toolSettings.get(kind.id);
  if (!settings) {
    settings = { diameter: kind.size, opacity: 1, stabilizer: 0 };
    toolSettings.set(kind.id, settings);
  }
  return settings;
}

// The pressure curve does what the engine's soft-to-firm setting did, so that stays straight.
export function pressureGamma() {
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

export function pressureTable(kind) {
  if (!pressureTables.has(kind.id)) pressureTables.set(kind.id, curveTable(pressurePoints(kind)));
  return pressureTables.get(kind.id);
}

// Speed dynamics, as in CanvasView: dp per millisecond at full effect, and how much it can thin.
export const SPEED_FULL = 3;
export const SPEED_SMOOTHING = 0.25;
const SPEED_MOST = 0.85;

// What a brush feels from the pen, as feltPressure() in Model.kt.
export function feltPressure(raw, table, dynamics, speed) {
  const clamped = Math.min(1, Math.max(0, raw));
  const curved = table ? table[Math.round(clamped * 255)] / 255 : clamped;
  return curved * (1 - dynamics * speed * SPEED_MOST);
}

const shapeTips = new Map();

// The shape you picked for a brush, or null to paint with its own tip.
export function shapeTipFor(kind) {
  const shape = loadPreference(`shape-${kind.id}`, "Own");
  if (shape === "Own") return null;
  const key = `${shape}:${kind.hardness}`;
  if (!shapeTips.has(key)) shapeTips.set(key, shapeTip(shape, 1 - kind.hardness));
  return shapeTips.get(key);
}

// The tip a brush paints with, and whether it's drawn here, which leaves a margin around it.
export function tipFor(kind) {
  const own = shapeTipFor(kind) || kind.tip;
  return own ? { tip: own, drawn: false } : { tip: shapeTip("Round", 1 - kind.hardness), drawn: true };
}

// How a brush meets what's under it, as BrushSurface in Model.kt, as you set it or as the brush comes.
export const surfaceFor = (kind) => ({
  wet: kind.wet ?? 0, paper: kind.paper ?? 0, depth: kind.paperDepth ?? 0.8, scale: kind.paperScale ?? 1, rough: kind.rough ?? 0,
  ...loadPreference(`surface-${kind.id}`, null),
});

export const followsStroke = (kind) => loadPreference(`follow-${kind.id}`, !!kind.followStroke);

// The shapes a brush can paint with, each as a small picture of its tip.
function shapeRow(kind) {
  const current = loadPreference(`shape-${kind.id}`, "Own");
  return pictureGrid(BRUSH_SHAPES, BRUSH_SHAPES.indexOf(current), "", (index) => (index === 0
    ? kind.tip || shapeTip("Round", 1 - kind.hardness)
    : shapeTip(BRUSH_SHAPES[index], 1 - kind.hardness)), (index) => {
    savePreference(`shape-${kind.id}`, BRUSH_SHAPES[index]);
    rerender();
  });
}

const SWATCH_SIZE = 128;
const SMALLEST_GRAIN = 0.5;
const BIGGEST_GRAIN = 3;

// Puts a brush's own surface where the engine reads it.
export const loadOwnPaper = (heights) => engine.HEAPU8.set(heights, engine._cap_own_paper());

// Paint on one of PAPERS, or on the brush's own, pressed harder toward the right, from the engine.
function paperSwatch(paper, own) {
  if (paper === OWN_PAPER && own) {
    loadOwnPaper(own);
    engine._cap_own_paper_swatch(SWATCH_SIZE);
  } else {
    engine._cap_paper_swatch(paper, SWATCH_SIZE);
  }
  return engine.HEAPU8.slice(tipPointer, tipPointer + SWATCH_SIZE * SWATCH_SIZE);
}

// Small pictures to pick from, each with its name. alphas(index) draws one, square.
function pictureGrid(names, current, extra, alphas, pick) {
  return h("div", { className: `shape-grid ${extra}` }, names.map((name, index) => {
    const alpha = alphas(index);
    const size = Math.sqrt(alpha.length);
    const picture = h("canvas", { width: size, height: size });
    const image = new ImageData(size, size);
    for (let i = 0; i < alpha.length; i++) image.data.set([241, 239, 232, alpha[i]], i * 4);
    picture.getContext("2d").putImageData(image, 0, 0);
    return h("button", {
      className: index === current ? "shape-tile on" : "shape-tile", ariaLabel: name, onClick: () => pick(index),
    }, picture, h("span", {}, name));
  }));
}

function brushFamilies() {
  const all = [...BRUSH_FAMILIES.flatMap(([, kinds]) => kinds), ...customBrushes];
  const families = [];
  if (favorites.size > 0) families.push(["★", all.filter((kind) => favorites.has(kind.id))]);
  families.push(...BRUSH_FAMILIES);
  if (customBrushes.length) families.push(["Mine", customBrushes.slice()]);
  return families;
}

export function brushPanel() {
  if (onSketch() && brushPage !== 2) brushPage = 0;
  const families = brushFamilies();
  const family = families.find(([name]) => name === brushTab)
    || families.find(([, kinds]) => kinds.includes(app.brush))
    || families[0];
  const previewColor = luminance(app.color) < 0.08 ? TEXT_COLOR : app.color;
  // Picking a brush and tuning it are side by side, so neither waits at the bottom of a scroll.
  const inSpace = onSketch();
  const body = h("div", { className: "column" },
    h("div", { className: "row header" },
      h("div", { className: "title grow" }, inSpace ? "3D pencils" : "Brushes"),
      !inSpace && h("button", {
        className: "icon", ariaLabel: "Brush from a photo", title: tr("Brush from a photo"), innerHTML: ICONS.camera, onClick: pickPhotoBrush,
      }),
      !inSpace && h("button", {
        className: "icon", ariaLabel: "New brush", innerHTML: ICONS.add,
        onClick: () => openBrushEditor(null),
      })),
    segmented(inSpace ? ["Library", "Texture"] : ["Library", "Shape", "Texture", "Feel"], inSpace ? (brushPage === 2 ? 1 : 0) : brushPage, (index) => {
      brushPage = inSpace ? index * 2 : index;
      rerender();
    }));
  if (brushPage > 0) {
    body.append(...[brushShape, brushTexture, brushFeel][brushPage - 1](app.brush));
    return body;
  }
  if (inSpace) {
    body.append(gap(toolGrid(SKETCH_PENCILS, previewColor, false)));
    return body;
  }
  body.append(
    recentBrushes().length > 1 ? gap(h("div", { className: "chips scroll" }, recentBrushes().map((kind) =>
      smallChip(kind.label, kind === app.brush, () => {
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

function changeSurface(kind, change) {
  savePreference(`surface-${kind.id}`, { ...surfaceFor(kind), ...change });
}

// The outline of the brush you're on: its tip, how that turns, its edge, and its ends.
function brushShape(kind) {
  return [
    gap(h("div", { className: "subtitle" }, kind.label)),
    gap(shapeRow(kind)),
    gap(segmented(["Turn with the pen", "Turn with the stroke"], followsStroke(kind) ? 1 : 0, (index) => {
      savePreference(`follow-${kind.id}`, index === 1);
      rerender();
    })),
    toolSlider("Edge: from clean to rough", Math.round(surfaceFor(kind).rough * 100), (value) => changeSurface(kind, { rough: value / 100 })),
    kind.mode === "paint" ? toolSlider("Point: thins the ends of the stroke", Math.round(brushTaper(kind) * 100), (value) => {
      savePreference(`taper-${kind.id}`, value / 100);
    }) : "",
  ];
}

// What fills the brush's strokes: the surface they catch on, wetness, and color variety.
function brushTexture(kind) {
  const surface = surfaceFor(kind);
  return [
    gap(h("div", { className: "subtitle" }, kind.label)),
    gap(pictureGrid(kind.ownPaper ? [...PAPERS, "Photo"] : PAPERS, surface.paper, "papers", (paper) => paperSwatch(paper, kind.ownPaper), (paper) => {
      changeSurface(kind, { paper });
      rerender();
    })),
    surface.paper > 0 ? toolSlider("Grain: press harder to fill it in", Math.round(surface.depth * 100), (value) => {
      changeSurface(kind, { depth: value / 100 });
    }) : "",
    surface.paper > 0 ? toolSlider("Grain size", Math.round((surface.scale - SMALLEST_GRAIN) / (BIGGEST_GRAIN - SMALLEST_GRAIN) * 100), (value) => {
      changeSurface(kind, { scale: SMALLEST_GRAIN + (BIGGEST_GRAIN - SMALLEST_GRAIN) * value / 100 });
    }) : "",
    kind.sketch !== undefined ? toolSlider("Edge: from clean to rough", Math.round(surface.rough * 100), (value) => changeSurface(kind, { rough: value / 100 })) : "",
    kind.mode === "paint" && !kind.eraser && kind.sketch === undefined ? toolSlider("Wet: mixes with the paint under it", Math.round(surface.wet * 100), (value) => {
      changeSurface(kind, { wet: value / 100 });
    }) : "",
    kind.sketch === undefined ? gap(varietyRow(kind)) : "",
  ];
}

// How the brush you're on answers your hand: steadiness, speed, tilt, and pressure.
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
    segmented(["Off", "On"], app.snapShapes ? 1 : 0, (index) => {
      app.snapShapes = index === 1;
      savePreference("snapShapes", app.snapShapes);
      rerender();
    }),
    gap(h("div", { className: "small" }, "Hold at the end of a stroke for a clean line, ellipse, or box.")),
    gap(h("div", { className: "wrap-row" }, ...chips)),
  ];
}

export function eraserPanel() {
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
export function brushPicker(title, derive) {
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
      className: app.brush === kind ? "card on" : "card",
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

// The 3D pencils that aren't a trail of stamps: ink, ribbon, tube, and hatching, as in Ui.kt.
function drawSketchPreview(c, sketch, width, height, tint) {
  if (sketch < 1 || sketch > 4) return false;
  const at = (t) => [width * (0.1 + 0.8 * t), height * (0.5 + 0.26 * Math.sin(t * 2 * Math.PI))];
  const wave = (half, dy, color, cap) => {
    c.beginPath();
    for (let step = 0; step <= 48; step++) {
      const [x, y] = at(step / 48);
      if (step) c.lineTo(x, y + dy); else c.moveTo(x, y + dy);
    }
    c.lineWidth = half * 2;
    c.lineCap = cap;
    c.lineJoin = "round";
    c.strokeStyle = color;
    c.stroke();
  };
  if (sketch === 1) wave(height * 0.05, 0, tint, "round");
  if (sketch === 2) wave(height * 0.16, 0, tint, "butt");
  if (sketch === 3) {
    wave(height * 0.18, 0, tint, "round");
    wave(height * 0.05, height * 0.11, "rgba(0,0,0,0.28)", "round");
    wave(height * 0.035, -height * 0.08, "rgba(255,255,255,0.55)", "round");
  }
  if (sketch === 4) {
    c.lineWidth = height * 0.035;
    c.lineCap = "round";
    c.strokeStyle = tint;
    for (let step = 0; step <= 26; step++) {
      const [x, y] = at(step / 26);
      const reach = height * (0.13 + 0.07 * Math.sin(step * 2.4));
      c.beginPath();
      c.moveTo(x + reach * 0.35, y - reach);
      c.lineTo(x - reach * 0.35, y + reach);
      c.stroke();
    }
  }
  return true;
}

// Paints a sample stroke with a rough match of the brush, as BrushPreview in Ui.kt does.
function drawBrushPreview(element, kind, tint) {
  const c = element.getContext("2d");
  const width = element.width;
  const height = element.height;
  if (kind.sketch !== undefined && drawSketchPreview(c, kind.sketch, width, height, tint)) return;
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
  if (!kind.paper) return;
  // The brush's paper, laid over the stroke; it shows less where the brush lets less grain through.
  const grain = h("canvas", { width: SWATCH_SIZE, height: SWATCH_SIZE });
  const image = new ImageData(SWATCH_SIZE, SWATCH_SIZE);
  paperSwatch(kind.paper, kind.ownPaper).forEach((alpha, i) => {
    image.data[i * 4 + 3] = 255 - (255 - alpha) * kind.paperDepth * 0.85;
  });
  grain.getContext("2d").putImageData(image, 0, 0);
  c.filter = "none";
  c.globalAlpha = 1;
  c.globalCompositeOperation = "destination-in";
  c.drawImage(grain, 0, 0, width, width);
  c.globalCompositeOperation = "source-over";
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

export let customBrushes = [];
let editingBrush = null;
let draftTip = null;

export async function loadCustomBrushes() {
  customBrushes = await app.store.customBrushes().catch(() => []);
}

export async function addOwnBrush(kind) {
  await app.store.saveBrush(kind);
  customBrushes = [...customBrushes.filter((other) => other.id !== kind.id), kind];
  brushTab = "Mine";
  brushPage = 0;
}

function deleteBrush(kind) {
  app.store.deleteBrush(kind.id);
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
    ...source, ...shape, wet: surface.wet, paper: surface.paper, paperDepth: surface.depth, paperScale: surface.scale, rough: surface.rough,
    followStroke: followsStroke(source), taper: brushTaper(source),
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
    mainChip("Save", async () => {
      const kind = draftBrush(source, name.value, shape);
      await app.store.saveBrush(kind);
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

const BRUSH_FORMAT = "cappuccino-brush";
const BRUSH_FIELDS = ["minScale", "spacing", "flow", "pressureFlow", "hardness", "grain", "scatter", "sizeJitter",
  "angleJitter", "shadeJitter", "hueJitter", "strokeJitter", "taper", "wet", "paper", "paperDepth", "paperScale", "rough"];

function base64(bytes) {
  let text = "";
  for (let i = 0; i < bytes.length; i += 8192) text += String.fromCharCode(...bytes.subarray(i, i + 8192));
  return btoa(text);
}

const fromBase64 = (text, length) => {
  const bytes = text ? Uint8Array.from(atob(text), (ch) => ch.charCodeAt(0)) : null;
  return bytes?.length === length ? bytes : null;
};

function exportBrush(kind) {
  const json = { format: BRUSH_FORMAT, version: 1, label: kind.label, size: kind.size, followStroke: !!kind.followStroke };
  for (const field of BRUSH_FIELDS) json[field] = kind[field] ?? 0;
  if (kind.tip) json.tip = base64(kind.tip);
  if (kind.ownPaper) json.ownPaper = base64(kind.ownPaper);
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
  const kind = {
    id: crypto.randomUUID(), label: item.label || "Brush", size: item.size ?? 40, eraser: false, mode: "paint", custom: true,
    tip: fromBase64(item.tip, TIP_SIZE * TIP_SIZE), ownPaper: fromBase64(item.ownPaper, 512 * 512), followStroke: !!item.followStroke,
  };
  for (const field of BRUSH_FIELDS) kind[field] = Number(item[field] ?? 0);
  kind.paper = Math.min(kind.ownPaper ? OWN_PAPER : PAPERS.length - 1, Math.max(0, Math.round(kind.paper)));
  kind.paperDepth = Number(item.paperDepth ?? 0.8);
  kind.paperScale = Number(item.paperScale ?? 1);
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

export async function importBrushFile(file) {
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
    await app.store.saveBrush(kind);
    customBrushes.push(kind);
  }
  selectTool(found[0]);
  brushTab = "Mine";
  brushPage = 0;
  say(found.length === 1 ? tr("Added %1 to Mine", found[0].label) : tr("Added %1 brushes to Mine", found.length));
  rerender();
}
