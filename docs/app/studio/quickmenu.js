// The quick menu and quick opacity.

import { tr } from "../i18n.js";
import ICONS from "../icons.js";
import { h, svg, toUi } from "../ui.js";
import { hideMoreBar, selectTool, toggleInterface } from "./bars.js";
import {
  BLEND_GROUPS, BLEND_MODES, activeLayer, addLayer, adjustmentThumbnail, deleteLayer, dropLayerRow,
  duplicateLayer, editLayers, finishRename, layerById, makeRoom, mergeDown, pickLayer, pickedLayers,
  redo, refreshLayers, renameField, renamingLayer, scrollWhileCarrying, selectLayer, soloThumbnail,
  startRename, toggleAlphaLock, undo,
} from "./layers.js";
import { closePanel } from "./panels.js";
import { selectWholeLayer } from "./selection.js";
import { app, loadPreference, savePreference, studioView } from "./state.js";
import { fitView, flipCanvas } from "./view.js";

const QUICK_ACTIONS = {
  undo: ["undo", "Undo", () => undo()],
  redo: ["redo", "Redo", () => redo()],
  brush: ["brush", "Brush", () => selectTool(app.lastBrush)],
  eraser: ["eraser", "Eraser", () => selectTool(app.lastEraser)],
  layer: ["add", "New layer", () => addLayer()],
  merge: ["merge", "Merge down", () => activeLayer() && mergeDown(activeLayer())],
  flip: ["flip", "Flip canvas", () => flipCanvas()],
  fit: ["fit", "Fit canvas", () => fitView()],
  hide: ["view", "Hide tools", () => { if (!app.interfaceHidden) toggleInterface(); }],
  select: ["select", "Select layer", () => activeLayer() && selectWholeLayer(activeLayer())],
  opacity: ["opacity", "Layer opacity", () => activeLayer() && quickOpacity(activeLayer())],
};
const DEFAULT_QUICK = ["undo", "redo", "eraser", "layer", "flip", "opacity"];
const quickSlots = () => {
  const saved = String(loadPreference("quickMenu", "")).split(",").filter((key) => QUICK_ACTIONS[key]);
  return saved.length === DEFAULT_QUICK.length ? saved : [...DEFAULT_QUICK];
};
let quickMenu = null;

function hideQuickMenu() {
  quickMenu?.remove();
  quickMenu = null;
}

// Six shortcuts in a ring around x, y on the screen. Tap one to use it; hold one to choose what it does.
export function showQuickMenu(x, y, choosing = -1) {
  hideQuickMenu();
  const slots = quickSlots();
  const menu = h("div", { className: choosing >= 0 ? "quick-menu choosing" : "quick-menu" });
  menu.style.left = `${toUi(x)}px`;
  menu.style.top = `${toUi(y)}px`;
  if (choosing >= 0) {
    menu.append(h("div", { className: "tile-grid" }, Object.entries(QUICK_ACTIONS).map(([key, [icon, title]]) =>
      h("button", {
        className: key === slots[choosing] ? "icon-tile on" : "icon-tile", ariaLabel: title,
        onClick: () => {
          slots[choosing] = key;
          savePreference("quickMenu", slots.join(","));
          showQuickMenu(x, y);
        },
      }, svg(icon), h("span", {}, title)))));
  } else {
    menu.append(h("span", { className: "quick-center" }));
    slots.forEach((key, index) => {
      const [icon, title, run] = QUICK_ACTIONS[key];
      const angle = -Math.PI / 2 + index * 2 * Math.PI / slots.length;
      let held = 0;
      const button = h("button", {
        className: "quick-slot", ariaLabel: title, innerHTML: ICONS[icon],
        onClick: () => {
          if (held === -1) return;
          hideQuickMenu();
          run();
        },
      });
      button.style.left = `${Math.cos(angle) * 68}px`;
      button.style.top = `${Math.sin(angle) * 68}px`;
      button.addEventListener("pointerdown", () => {
        held = setTimeout(() => {
          held = -1;
          showQuickMenu(x, y, index);
        }, 450);
      });
      button.addEventListener("pointerup", () => { if (held > 0) clearTimeout(held); });
      button.addEventListener("pointerleave", () => { if (held > 0) clearTimeout(held); });
      menu.append(button);
    });
  }
  document.body.append(menu);
  quickMenu = menu;
  // A tap anywhere else closes it.
  setTimeout(() => {
    const away = (event) => {
      if (quickMenu !== menu || menu.contains(event.target)) return;
      hideQuickMenu();
      document.removeEventListener("pointerdown", away, true);
    };
    document.addEventListener("pointerdown", away, true);
  }, 0);
}

let opacityPill = null;

// Changes a layer's opacity by sliding anywhere on the canvas, as a two-finger tap on its row starts it.
function quickOpacity(layer) {
  closePanel();
  hideMoreBar();
  opacityPill?.remove();
  const text = h("div", {});
  const show = () => { text.textContent = tr("%1 · %2%", layer.name, Math.round(layerById(layer.id).opacity * 100)); };
  show();
  opacityPill = h("div", { className: "opacity-pill" }, text, h("div", { className: "small" }, "Slide left or right. Tap to finish."));
  document.body.append(opacityPill);
  let startX = 0;
  let startOpacity = 1;
  let travelled = 0;
  app.guideTouch = (event, phase) => {
    if (phase === "down") {
      startX = event.clientX;
      startOpacity = layerById(layer.id).opacity;
      travelled = 0;
    } else if (phase === "move") {
      travelled = Math.max(travelled, Math.abs(event.clientX - startX));
      const opacity = Math.min(1, Math.max(0, startOpacity + (event.clientX - startX) / (innerWidth * 0.6)));
      editLayers(() => { layerById(layer.id).opacity = opacity; }, { mergeKey: `opacity-${layer.id}`, structural: false });
      show();
    } else if (travelled < 8) {
      app.guideTouch = null;
      opacityPill?.remove();
      opacityPill = null;
    }
    return true;
  };
}

export function layerRow(layer) {
  const selected = layer.id === app.doc.manifest.activeLayer;
  const highlighted = app.pickingLayers ? pickedLayers.has(layer.id) : selected;
  const handle = h("span", { className: "layer-handle", ariaLabel: `Reorder ${layer.name}`, innerHTML: ICONS.handle });
  const detail = [layer.blend ? tr(BLEND_MODES[layer.blend]) : null, layer.opacity < 0.995 ? `${Math.round(layer.opacity * 100)}%` : null,
    layer.reference ? tr("Reference") : null].filter(Boolean).join(" · ");
  const content = h("div", {
    className: highlighted ? "layer-row on" : "layer-row", role: "button", tabIndex: 0,
    onClick: () => {
      finishRename(true);
      if (app.pickingLayers) {
        if (!pickedLayers.delete(layer.id)) pickedLayers.add(layer.id);
      } else {
        selectLayer(layer);
      }
      refreshLayers();
    },
    onContextmenu: (event) => {
      event.preventDefault();
      startRename(layer);
    },
  }, handle, layer.adjust ? adjustmentThumbnail(layer) : soloThumbnail(layer),
  renamingLayer === layer.id ? renameField(layer) : h("span", {
    className: "layer-name", translate: false,
    // Tapping the name of the layer you're on renames it right there.
    onClick: (event) => {
      if (!selected || app.pickingLayers) return;
      event.stopPropagation();
      startRename(layer);
    },
  }, layer.mask ? `◐ ${layer.name}` : layer.name,
  // A quiet second line sums up the layer, so you don't have to open it to know.
  detail ? h("span", { className: "layer-blend" }, detail) : null),
  layer.sketch && h("span", { className: "layer-cube", ariaLabel: "3D layer", innerHTML: ICONS.cube }),
  // The lock sits with the layer's tools, and shows here only while it's on.
  layer.alphaLock && h("button", {
    className: "icon", ariaLabel: "Lock transparency", innerHTML: ICONS.lock,
    onClick: (event) => {
      event.stopPropagation();
      toggleAlphaLock(layer);
    },
  }),
  h("button", {
    className: "icon", ariaLabel: `Show or hide ${layer.name}`, innerHTML: ICONS[layer.visible ? "visible" : "hidden"],
    onClick: (event) => {
      event.stopPropagation();
      editLayers(() => { layerById(layer.id).visible = !layer.visible; }, { structural: false });
      refreshLayers();
    },
  }));
  const action = (icon, name, className, click) => h("button", { className: `layer-action ${className}`, ariaLabel: name, innerHTML: ICONS[icon], onClick: click });
  const actions = h("div", { className: "layer-actions" },
    action("duplicate", "Duplicate", "", () => duplicateLayer(layer)),
    action("trash", "Delete", "delete", () => deleteLayer(layer)));
  const mark = h("span", { className: "layer-pick", innerHTML: ICONS.check_layers });
  const row = h("div", { className: "layer-slot" }, actions, mark, content);
  rowGestures(layer, row, content, handle);
  return row;
}

const LAYER_ACTIONS_WIDTH = 112;
const LAYER_PICK_WIDTH = 56;
const ROW_SLOP = 8;

// Slide a row left for its quick actions, right to pick it, or hold it and carry it, as LayerRowFrame.kt.
function rowGestures(layer, row, content, handle) {
  const fingers = new Set();
  let twoFingers = 0;
  let mode = "";
  let startX = 0;
  let startY = 0;
  let scrolled = 0;
  let shift = 0;
  let timer = 0;
  let swallow = false;
  const slide = (x) => {
    shift = x;
    content.style.transform = x ? `translateX(${x}px)` : "";
    if (x) row.dataset.slid = x < 0 ? "left" : "right";
    else delete row.dataset.slid;
  };
  const carryBy = (event) => {
    const list = row.parentElement;
    scrolled += scrollWhileCarrying(list, event.clientY);
    const by = toUi(event.clientY - startY) + scrolled;
    row.style.transform = `translateY(${by}px)`;
    makeRoom(list, [row], by);
  };
  const lift = (event) => {
    mode = "carry";
    startY = event.clientY;
    scrolled = 0;
    row.classList.add("dragging");
  };
  row.addEventListener("pointerdown", (event) => {
    swallow = false;
    if (event.button || event.target.closest(".layer-rename, .layer-actions")) return;
    for (const other of row.parentElement.querySelectorAll(".layer-slot")) {
      if (other !== row) other.dispatchEvent(new Event("closerow"));
    }
    if (event.pointerType === "touch") {
      fingers.add(event.pointerId);
      if (fingers.size === 2) {
        twoFingers = event.timeStamp;
        clearTimeout(timer);
        mode = "";
        return;
      }
    }
    startX = event.clientX;
    startY = event.clientY;
    if (handle.contains(event.target)) {
      row.setPointerCapture(event.pointerId);
      lift(event);
      return;
    }
    if (shift) {
      // A tap on the slid row only puts it back.
      slide(0);
      swallow = true;
      return;
    }
    mode = "down";
    timer = setTimeout(() => {
      if (mode !== "down") return;
      mode = "held";
      row.setPointerCapture(event.pointerId);
      content.classList.add("held");
    }, 500);
  });
  row.addEventListener("pointermove", (event) => {
    if (!mode) return;
    const dx = toUi(event.clientX - startX);
    const dy = toUi(event.clientY - startY);
    if (mode === "down") {
      if (Math.abs(dx) > ROW_SLOP && Math.abs(dx) > Math.abs(dy) * 1.5) {
        clearTimeout(timer);
        mode = "swipe";
        row.setPointerCapture(event.pointerId);
        content.classList.add("sliding");
      } else if (Math.hypot(dx, dy) > ROW_SLOP) {
        clearTimeout(timer);
        mode = "";
      }
    }
    if (mode === "held" && Math.abs(dy) > ROW_SLOP) {
      const from = startY;
      content.classList.remove("held");
      lift(event);
      startY = from;
    }
    if (mode === "carry") carryBy(event);
    if (mode === "swipe") slide(Math.min(LAYER_PICK_WIDTH, Math.max(app.pickingLayers ? 0 : -LAYER_ACTIONS_WIDTH, dx)));
  });
  const finish = (event, lifted) => {
    clearTimeout(timer);
    fingers.delete(event.pointerId);
    const done = mode;
    mode = "";
    content.classList.remove("held", "sliding");
    if (lifted && twoFingers && event.timeStamp - twoFingers < 350) {
      twoFingers = 0;
      fingers.clear();
      selectLayer(layer);
      quickOpacity(layer);
      return;
    }
    if (!lifted) twoFingers = 0;
    if (!done || done === "down") return;
    swallow = true;
    if (done === "carry") {
      const by = toUi(event.clientY - startY) + scrolled;
      if (lifted) dropLayerRow(row.parentElement, layer, row, by);
      else refreshLayers();
    } else if (done === "held") {
      if (lifted) startRename(layer);
    } else {
      const picked = lifted && shift > LAYER_PICK_WIDTH * 0.6;
      slide(lifted && shift < -LAYER_ACTIONS_WIDTH / 2 ? -LAYER_ACTIONS_WIDTH : 0);
      if (picked) pickLayer(layer);
    }
  };
  row.addEventListener("pointerup", (event) => finish(event, true));
  row.addEventListener("pointercancel", (event) => finish(event, false));
  row.addEventListener("closerow", () => { if (shift) slide(0); });
  // The click that ends a gesture isn't a tap on the row.
  row.addEventListener("click", (event) => {
    if (!swallow) return;
    swallow = false;
    event.stopPropagation();
    event.preventDefault();
  }, true);
}

// The blend modes in a small list under their chip.
export function chooseBlend(anchor, layer) {
  document.querySelector(".blend-list")?.remove();
  const box = anchor.getBoundingClientRect();
  const list = h("div", { className: "blend-list" }, BLEND_GROUPS.map((indices, group) => [
    group > 0 ? h("div", { className: "blend-divider" }) : null,
    indices.map((index) => h("button", {
      className: index === (layer.blend || 0) ? "on" : "",
      onClick: () => {
        list.remove();
        editLayers(() => { layerById(layer.id).blend = index; }, { structural: false });
        refreshLayers();
      },
    }, BLEND_MODES[index])),
  ]).flat(2));
  // The chip sits low in the layers panel, so the list opens above it when that has more room.
  const below = toUi(window.innerHeight - box.bottom);
  const above = toUi(box.top);
  if (above > below) {
    list.style.bottom = `${below + toUi(box.height) + 4}px`;
    list.style.maxHeight = `${above - 16}px`;
    list.style.right = `${toUi(window.innerWidth - box.right)}px`;
    studioView.append(list);
    const awayAbove = (event) => {
      if (!list.contains(event.target)) {
        list.remove();
        document.removeEventListener("pointerdown", awayAbove, true);
      }
    };
    document.addEventListener("pointerdown", awayAbove, true);
    return;
  }
  list.style.maxHeight = `${below - 16}px`;
  list.style.top = `${toUi(box.bottom) + 4}px`;
  list.style.right = `${toUi(window.innerWidth - box.right)}px`;
  studioView.append(list);
  const away = (event) => {
    if (!list.contains(event.target)) {
      list.remove();
      document.removeEventListener("pointerdown", away, true);
    }
  };
  document.addEventListener("pointerdown", away, true);
}
