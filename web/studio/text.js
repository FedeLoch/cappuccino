// Text layers.

import { tr } from "../i18n.js";
import { creamChip, h, sheet } from "../ui.js";
import {
  DEFAULT_STYLE, SYSTEM_FONTS, cssFont, drawLettering, fontKey, importedFontNames, letteringShift,
  loadFont,
} from "../lettering.js";
import { BALLOONS, BALLOON_TAILS, CAPTION_BALLOON } from "../comics.js";
import { folds, frontBox } from "../print.js";
import { engine } from "../app.js";
import {
  editLayers, engineLayers, layerSlots, layers, newLayer, premultiplied, refreshLayers, sayFull,
  setEditingMask, writeLayerPixels,
} from "./layers.js";
import { say } from "./panels.js";
import { app } from "./state.js";
import { TEXT_FIND_WIDTH, startTransform } from "./transform.js";

let lastTextStyle = { ...DEFAULT_STYLE };
let fontsLoaded = null;

// Loads the fonts you imported once, so text sheets and layers can use them.
function loadSavedFonts() {
  fontsLoaded ||= app.store.fonts().then((fonts) => Promise.all(fonts.map(([name, data]) => loadFont(name, data).catch(() => {}))));
  return fontsLoaded;
}

// Sets text with a live preview: font, weight, size, spacing, alignment, direction, outline, and shadow.
export async function askForText(editing = null) {
  await loadSavedFonts();
  const draft = {
    text: editing?.text || "",
    style: { ...DEFAULT_STYLE, ...(editing ? editing.textStyle || {} : lastTextStyle) },
    size: editing?.textSize > 0 ? editing.textSize : 0.05,
    color: editing ? colorHex(editing.textColor) : app.color,
  };
  const preview = h("canvas", { className: "text-preview" });
  const refreshPreview = () => {
    const width = preview.clientWidth || 440;
    const height = 110;
    const ratio = window.devicePixelRatio || 1;
    preview.width = Math.round(width * ratio);
    preview.height = Math.round(height * ratio);
    const c = preview.getContext("2d");
    const text = draft.text.trim() ? draft.text : tr("Your title");
    const lines = text.split("\n").length;
    const balloon = draft.style.balloon > 0;
    const size = preview.height * (balloon ? 0.8 : 0.5) / Math.max(1, lines * draft.style.leading + (balloon ? 2.8 : 0));
    const [shiftX, shiftY] = letteringShift(text, draft.style, size);
    drawLettering(c, text, draft.style, size, draft.color, preview.width / 2 - shiftX, preview.height / 2 - shiftY);
  };
  const input = h("textarea", {
    className: "field text-field", placeholder: tr("Your text"), value: draft.text, rows: 2,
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
        await app.store.saveFont(file.name, data);
        restyle({ font: fontKey(file.name) });
      } catch {
        say("Couldn't read this font. Pick a .ttf or .otf file.");
      }
    },
  });
  const showOptions = () => {
    const fonts = [...SYSTEM_FONTS.map(([key, name]) => [key, name]), ...importedFontNames().map((name) => [fontKey(name), name.replace(/\.(ttf|otf)$/i, "")])];
    const turns = [0, 90, -90];
    options.replaceChildren(...[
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
      h("div", { className: "label gap14" }, "Balloon"),
      // Balloons bring their own line and paper.
      h("div", { className: "gap6" }, segmentedLight(BALLOONS, draft.style.balloon, (index) =>
        restyle(index ? { balloon: index, turn: 0, outline: 0, shadow: false } : { balloon: 0 }))),
      draft.style.balloon > 0 && draft.style.balloon !== CAPTION_BALLOON && h("div", { className: "label gap14" }, "Tail"),
      draft.style.balloon > 0 && draft.style.balloon !== CAPTION_BALLOON &&
        h("div", { className: "gap6" }, segmentedLight(BALLOON_TAILS, draft.style.tail, (index) => restyle({ tail: index }))),
      !draft.style.balloon && h("div", { className: "label gap14" }, "Direction"),
      !draft.style.balloon && h("div", { className: "gap6" }, segmentedLight(["Across", "Down the spine", "Up the spine"], Math.max(0, turns.indexOf(draft.style.turn)), (index) => restyle({ turn: turns[index] }))),
      slider("Size", 10, 300, Math.round(draft.size * 1000), (value) => `${(value / 10).toFixed(1)}%`, (value) => { draft.size = value / 1000; }),
      slider("Letter spacing", -10, 60, Math.round(draft.style.tracking * 100), (value) => (value >= 0 ? `+${value}` : `${value}`), (value) => { draft.style = { ...draft.style, tracking: value / 100 }; }),
      slider("Line spacing", 70, 200, Math.round(draft.style.leading * 100), (value) => `${(value / 100).toFixed(2)}×`, (value) => { draft.style = { ...draft.style, leading: value / 100 }; }),
      !draft.style.balloon && slider("Outline", 0, 10, Math.round(draft.style.outline * 100), (value) => (value ? String(value) : "Off"), (value) => { draft.style = { ...draft.style, outline: value / 100 }; }),
      !draft.style.balloon && h("div", { className: "row gap10 chips-row" },
        [[-16777216, "Dark outline"], [-1, "Light outline"]].map(([tone, name]) =>
          creamChip(name, draft.style.outline > 0 && draft.style.outlineColor === tone, () => restyle({ outlineColor: tone, outline: draft.style.outline || 0.03 }))),
        creamChip("Shadow", draft.style.shadow, () => restyle({ shadow: !draft.style.shadow }))),
    ].filter(Boolean));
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

export function serifTitle(text) {
  return h("div", { className: "serif", style: { fontSize: "22px" } }, text);
}

// The cream sheets' segmented choice.
export function segmentedLight(options, selected, pick) {
  return h("div", { className: "segmented light" }, options.map((option, index) =>
    h("button", { className: index === selected ? "on" : "", onClick: () => pick(index) }, option)));
}

function drawTextPage(text, style, size, textColor, centerX, centerY) {
  const surface = new OffscreenCanvas(app.doc.width, app.doc.height);
  const c = surface.getContext("2d");
  drawLettering(c, text, style, size, textColor, centerX, centerY);
  return premultiplied(c.getImageData(0, 0, app.doc.width, app.doc.height).data);
}

function addText(text, heightShare, style = { ...DEFAULT_STYLE }) {
  if (layerSlots() >= app.maxLayers) return sayFull();
  setEditingMask(false);
  // On a book cover, new text starts where it belongs: the spine for turned text, otherwise the front.
  const print = app.doc.manifest.print;
  const spine = print && style.turn !== 0 ? folds(print) : null;
  const front = !print ? [0, 0, app.doc.width, app.doc.height]
    : spine ? [spine[0], frontBox(print)[1], spine[1], frontBox(print)[3]] : frontBox(print);
  const pixels = drawTextPage(text, style, app.doc.height * heightShare, app.color, (front[0] + front[2]) / 2, (front[1] + front[3]) / 2);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    // Balloons go over everything, comic panels included.
    const index = style.balloon ? layers().length : layers().findIndex((layer) => layer.id === app.doc.manifest.activeLayer) + 1;
    layers().splice(index, 0, { ...newLayer(id, text.split("\n")[0].slice(0, 24)), text, textSize: heightShare, textColor: colorInt(app.color), textStyle: style });
    app.doc.manifest.activeLayer = id;
  });
  startTransform();
}

// Swaps in freshly set text where the old text now sits, so editing it keeps your placement.
function replaceText(layer, text, heightShare, style = layer.textStyle || { ...DEFAULT_STYLE }) {
  const width = TEXT_FIND_WIDTH;
  const height = Math.max(1, Math.floor(width * app.doc.height / app.doc.width));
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
  const centerX = found ? (left + right + 1) / 2 / width * app.doc.width : app.doc.width / 2;
  const centerY = found ? (top + bottom + 1) / 2 / height * app.doc.height : app.doc.height / 2;
  // Balloons are found by their middle, tail included, so the words stay where they were.
  const [shiftX, shiftY] = letteringShift(layer.text || "", { ...DEFAULT_STYLE, ...layer.textStyle }, app.doc.height * layer.textSize);
  const pixels = drawTextPage(text, style, app.doc.height * heightShare, colorHex(layer.textColor), centerX - shiftX, centerY - shiftY);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, pixels);
  engine._cap_mark_layer_dirty(id);
  editLayers(() => {
    const index = layers().findIndex((it) => it.id === layer.id);
    layers()[index] = { ...structuredClone(layer), id, name: text.split("\n")[0].slice(0, 24), text, textSize: heightShare, textStyle: style, file: "", tiles: null, mask: 0, maskFile: "", maskTiles: null };
    app.doc.manifest.activeLayer = id;
  });
  refreshLayers();
}

// Android keeps colors as signed ARGB ints in the manifest.
export function colorInt(hex) {
  return (0xFF000000 | parseInt(hex.slice(1), 16)) | 0;
}

export function colorHex(value) {
  return `#${((value >>> 0) & 0xFFFFFF).toString(16).padStart(6, "0").toUpperCase()}`;
}
