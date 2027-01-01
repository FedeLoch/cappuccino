// Opening and closing panels, the artwork and settings panels, and messages.

import { tr } from "../i18n.js";
import { askSheet, h, say as sayNote, svg } from "../ui.js";
import { COMIC_PAGES, comicPanels, drawComicPage } from "../comics.js";
import { stopPlacingFilter } from "./adjust.js";
import { setAnimation } from "./animation.js";
import { engine, pointsOffset } from "../app.js";
import { historyPanel, markUnsaved, showCanvasSize, versionsPanel } from "./artworks.js";
import { markBars, panelOnLeft, rememberColor } from "./bars.js";
import { drawOverlay, placeBubble, showNoteMarks } from "./companion.js";
import { corrections, openCorrections } from "./corrections.js";
import {
  hideViewHandles, openFigureGuide, setPerspectiveCount, showViewHandles,
} from "./guides.js";
import {
  BLEND_MODES, activeLayer, editLayers, engineLayers, finishRename, groupsOf, layerListScroll,
  layerSlots, layers, newLayer, premultiplied, refreshLayers, revealActiveLayer, sayFull,
  setEditingMask, writeLayerPixels,
} from "./layers.js";
import { hideModel, openModel, openReference } from "./model.js";
import { app, message, panel, panelBody } from "./state.js";
import { openStickerPanel } from "./stickers.js";
import { posesPanel } from "./study.js";
import { askForText } from "./text.js";
import { makeVariation, openVariation, variantsPanel } from "./variants.js";
import { queueCompose } from "./view.js";

export function togglePanel(key, build) {
  const reopen = app.panelKey !== key;
  closePanel();
  if (!reopen) return;
  showPanel(key, build);
  // A panel grows softly out of the corner its button is in.
  if (key !== "companion") {
    panel.style.transformOrigin = panel.classList.contains("left") ? "top left" : "top right";
    panel.animate([{ opacity: 0, transform: "scale(0.96)" }, { opacity: 1, transform: "none" }],
      { duration: matchMedia("(prefers-reduced-motion: reduce)").matches ? 0 : 150, easing: "ease-out" });
  }
}

export function showPanel(key, build) {
  app.panelKey = key;
  app.panelBuilder = build;
  panel.className = key === "companion" ? "bubble" : panelOnLeft(key) ? "left" : "right";
  if (key === "layers") panel.classList.add("layers");
  panelBody.replaceChildren(build());
  panel.hidden = false;
  const list = panelBody.querySelector(".layer-list");
  if (list) {
    list.scrollTop = layerListScroll;
    revealActiveLayer(list);
  }
  markBars();
  if (key === "companion") placeBubble();
  if (key === "view") showViewHandles();
}

// Builds the open panel again in place, keeping its scroll.
export function rerender() {
  if (!app.panelBuilder) return;
  const scroll = panel.scrollTop;
  panelBody.replaceChildren(app.panelBuilder());
  panel.scrollTop = scroll;
  const list = panelBody.querySelector(".layer-list");
  if (list) {
    list.scrollTop = layerListScroll;
    revealActiveLayer(list);
  }
  if (app.panelKey === "companion") placeBubble();
}

export function closePanel() {
  if (!app.panelKey) return;
  if (app.panelKey === "layers") finishRename(false);
  // Opening the panel again brings the layer you're on into view.
  app.revealedLayer = 0;
  hideViewHandles();
  if (app.panelKey === "color") rememberColor();
  if (app.panelKey === "companion") showNoteMarks([]);
  if (app.panelKey === "adjust") {
    engine.HEAPF32.fill(0, pointsOffset, pointsOffset + 6);
    engine._cap_set_adjustment(0);
    queueCompose();
  }
  if (app.panelKey === "filter") {
    stopPlacingFilter();
    engine._cap_set_filter(0, 0, 0, 0, 0);
    queueCompose();
  }
  if (app.panelKey === "figure") {
    app.guideTouch = null;
    app.draggedPoint = -1;
  }
  if (app.panelKey === "corrections") {
    app.guideTouch = null;
    requestAnimationFrame(drawOverlay);
  }
  if (app.panelKey === "model") hideModel();
  panel.hidden = true;
  app.panelKey = "";
  app.panelBuilder = null;
  drawOverlay();
  markBars();
}

export const gap = (element) => {
  element.classList.add("gap");
  return element;
};

// demo names the demo that every option of the control shows.
export function segmented(options, selected, pick, demo) {
  return h("div", { className: options.length > 5 ? "segmented many" : "segmented", role: "tablist", ...(demo && { "data-demo": demo }) },
    options.map((option, index) => h("button", {
      className: index === selected ? "on" : "",
      role: "tab",
      ariaSelected: String(index === selected),
      onClick: () => pick(index),
    }, option)));
}

export function explained(element, demo) {
  element.dataset.demo = demo;
  return element;
}

/** What a panel is for, such as Done or Apply. */
export function mainChip(text, click) {
  return h("button", { className: "chip main", onClick: click }, text);
}

export function smallChip(text, selected, click) {
  return h("button", { className: selected ? "chip on" : "chip", onClick: click }, text);
}

export function toolSlider(name, value, change) {
  return h("div", { className: "column" },
    gap(h("div", { className: "small" }, name)),
    h("input", {
      className: "range", type: "range", min: "0", max: "100", value: String(value), ariaLabel: name,
      onInput: (event) => change(Number(event.target.value)),
    }));
}

export function comingPanel(title) {
  return h("div", { className: "column" },
    h("div", { className: "title" }, title),
    gap(h("div", { className: "caption" }, "Coming to the web version soon.")));
}

export const FINISH_NOTE_DELAY_MS = 3500;
let variationFamily = [];

export const actionRow = (icon, title, detail, click) => h("button", { className: "action-row", onClick: click },
  svg(icon), h("div", { className: "text" }, h("div", {}, title), detail && h("div", { className: "detail" }, detail)));

// The artwork itself: its name, variations, size, and history.
export function artworkPanel() {
  const row = actionRow;
  const left = corrections().filter((item) => !item.done).length;
  const body = h("div", { className: "column" },
    h("div", { className: "title" }, app.doc.manifest.name),
    h("div", { className: "small" }, `${app.doc.width} x ${app.doc.height} pixels · ${layerSlots()} of ${app.maxLayers} layers`),
    gap(row("rename", "Rename artwork", null, () => {
      closePanel();
      askSheet("Rename artwork", app.doc.manifest.name, (name) => {
        app.doc.manifest.name = name;
        markUnsaved();
      });
    })),
    gap(h("div", { className: "caption" }, "Variations")),
    gap(row("duplicate", "Make a variation", "Try another version, keeping this one", () => makeVariation())));
  if (variationFamily.length > 1) {
    body.append(gap(h("div", { className: "variation-grid" }, variationFamily.map((art) => {
      const image = h("img", { className: art.id === app.doc.id ? "variation-thumb on" : "variation-thumb", alt: `${art.name} preview` });
      app.store.imageUrl(art.id, false).then((url) => { if (url) image.src = url; });
      return h("button", { className: "variation-cell", onClick: () => { if (art.id !== app.doc.id) openVariation(art.id); } },
        image, h("span", { className: "small", translate: false }, art.name));
    }))));
  }
  body.append(
    gap(row("transform", "Canvas size", "Crop, extend, or scale, as a new variation", () => showCanvasSize())),
    gap(row("actions", "History", "Step back through your strokes and changes", () => { closePanel(); showPanel("history", historyPanel); })),
    gap(row("duplicate", "Milestones", "Save this moment, compare, or go back", () => { closePanel(); showPanel("versions", versionsPanel); })),
    gap(row("check_layers", "Corrections", left ? tr("%1 left to fix", left) : "Mark what to fix, then tick it off", () => openCorrections())));
  if (app.doc && !app.doc.warmup) {
    app.store.variations(app.doc.id).then((family) => {
      const changed = family.map((art) => art.id).join() !== variationFamily.map((art) => art.id).join();
      variationFamily = family;
      if (changed && app.panelKey === "artwork") rerender();
    }).catch(() => {});
  }
  return body;
}

export function createPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Create"),
    gap(row("text", "Add text", "Titles, labels, and speech balloons", () => {
      closePanel();
      askForText();
    })),
    gap(row("storyboard", "Comic page", "Panels that keep your drawing inside them", () => {
      closePanel();
      showPanel("comic", comicPanel);
    })),
    gap(row("copy", "Make a sticker", "Add a die-cut border around your drawing", () => openStickerPanel())),
    gap(row("palette", "Color variants", "Try this design in new colors", () => {
      closePanel();
      showPanel("variants", variantsPanel);
    })),
    gap(row("video", app.doc.manifest.animation ? "Stop animating" : "Animate", "Each layer becomes a frame", () => {
      closePanel();
      setAnimation(!app.doc.manifest.animation);
    })));
}

function comicPanel() {
  const scale = 160 / Math.max(app.doc.width, app.doc.height);
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Comic page"),
    gap(h("div", { className: "small" }, "Pick a page, then draw on any layer below it.")),
    gap(h("div", { className: "variation-grid comic-grid" }, COMIC_PAGES.map((page, index) => {
      const picture = h("canvas", { width: Math.max(8, Math.round(app.doc.width * scale)), height: Math.max(8, Math.round(app.doc.height * scale)) });
      const c = picture.getContext("2d");
      c.fillStyle = "#F1EFE8";
      for (const [left, top, right, bottom] of comicPanels(page, picture.width, picture.height)) c.fillRect(left + 1, top + 1, right - left - 2, bottom - top - 2);
      return h("button", { className: "comic-page", ariaLabel: tr("Page %1", index + 1), onClick: () => addComicPage(index) }, picture);
    }))));
}

// Lays the panels over everything, and leaves you on the layer you were drawing on.
function addComicPage(index) {
  if (layerSlots() >= app.maxLayers) return sayFull();
  closePanel();
  const c = new OffscreenCanvas(app.doc.width, app.doc.height).getContext("2d");
  drawComicPage(c, COMIC_PAGES[index], app.doc.width, app.doc.height);
  const id = app.doc.manifest.nextLayerId++;
  engineLayers.add(id);
  engine._cap_create_layer(id);
  writeLayerPixels(id, premultiplied(c.getImageData(0, 0, app.doc.width, app.doc.height).data));
  engine._cap_mark_layer_dirty(id);
  editLayers(() => layers().push(newLayer(id, tr("Panels"))));
  refreshLayers();
}

export function studyPanel() {
  const row = actionRow;
  return h("div", { className: "column" },
    h("div", { className: "title" }, "Study"),
    gap(row("figure", "Figure guide", "Place a body or face and check its proportions", () => {
      closePanel();
      openFigureGuide();
    })),
    gap(row("cube", "3D model", "Turn a figure, head, or shape to draw from", () => {
      closePanel();
      openModel();
    })),
    gap(row("town", "Build a reference", "Roll places, nature, people, and things to draw from", () => {
      closePanel();
      openReference();
    })),
    gap(row("timer", "Pose session", "Draw a new pose each time the clock runs out", () => {
      closePanel();
      showPanel("poses", posesPanel);
    })),
    gap(h("div", { className: "small" }, "Start with layers")),
    gap(row("head", "Character", "Sketch, line art, flat colors, shadows, and lights", () => addSetup("Character", CHARACTER_LAYERS))),
    gap(row("landscape", "Environment", "Near, middle, far, and sky, with a perspective guide", () => {
      if (addSetup("Environment", ENVIRONMENT_LAYERS) && !(app.doc.manifest.perspective || []).length) setPerspectiveCount(2);
    })));
}

// Layers for a character and for a place, from the bottom up: name, blend, opacity, and whether each
// clips to the one below.
const CHARACTER_LAYERS = [
  ["Flat colors"], ["Shadows", "Multiply", 0.7, true], ["Lights", "Soft light", 0.9, true], ["Line art"], ["Sketch", "Normal", 0.4],
];
const ENVIRONMENT_LAYERS = [["Sky"], ["Far"], ["Middle"], ["Near"], ["Glow", "Screen", 0.8], ["Sketch", "Normal", 0.4]];

// Adds a group of named layers above the active one, ready to sketch on. One undo takes them all back.
function addSetup(name, setup) {
  if (layerSlots() + setup.length > app.maxLayers) {
    sayFull();
    return false;
  }
  closePanel();
  setEditingMask(false);
  const ids = setup.map(() => app.doc.manifest.nextLayerId++);
  for (const id of ids) {
    engineLayers.add(id);
    engine._cap_create_layer(id);
  }
  editLayers(() => {
    // Above the active layer's whole group, so the new group doesn't split it.
    const active = activeLayer();
    const index = layers().findLastIndex((it) => it.id === active?.id || (active?.group && it.group === active.group)) + 1;
    const group = app.doc.manifest.nextGroupId++;
    groupsOf().push({ id: group, name: tr(name), visible: true, opacity: 1, collapsed: false });
    layers().splice(index, 0, ...setup.map(([title, blend = "Normal", opacity = 1, clip = false], i) => (
      { ...newLayer(ids[i], tr(title)), blend: BLEND_MODES.indexOf(blend), opacity, clip, group })));
    app.doc.manifest.activeLayer = ids.at(-1);
  });
  refreshLayers();
  say("Layers ready. You're on Sketch.");
  return true;
}

// Notes come from the studio's companion, in the brush color, as on Android.
export function say(text, long = false) {
  sayNote(text, { long, look: app.companionLook, color: app.color });
}

export function fail(text) {
  message.textContent = text;
  message.hidden = false;
  throw new Error(text);
}
