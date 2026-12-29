// The reference library and its windows.

import ICONS from "../icons.js";
import { confirmSheet, h, viewHeight, viewWidth } from "../ui.js";
import {
  BOARD_PURPOSES, PURPOSE_LABELS, ReferenceWindow, STARRED_FILTER, chooseBoard, chooseSketchbook,
  decodeReference, extractPalette, filterReferences, fitReferenceWidth, referenceBlocks,
  referenceOptions, referencePreview,
} from "../references.js";
import { projectOf, references } from "../app.js";
import { markUnsaved } from "./artworks.js";
import { endPick, savePalette, showPickRing } from "./color.js";
import { addImage } from "./layers.js";
import { gap, rerender, say, showPanel, smallChip } from "./panels.js";
import { app, studioView } from "./state.js";

const pickedReferences = new Set();

const referenceHost = {
  changed: () => rememberReferences(),
  closed: (window) => {
    references.delete(window.state.file);
    window.dismiss();
    rememberReferences();
    if (app.panelKey === "references") showReferences();
  },
  pick: (value, x, y) => {
    app.pickedColor = value;
    showPickRing(value, x, y);
  },
  pickEnd: () => endPick(),
  palette: (window) => referencePalette(window),
  toLayer: (window) => referenceToLayer(window),
};

function rememberReferences() {
  app.doc.manifest.references = [...references.values()].map((window) => ({ ...window.state }));
  markUnsaved();
}

export function closeReferences() {
  for (const window of references.values()) window.dismiss();
  references.clear();
}

export async function restoreReferences() {
  closeReferences();
  const opening = app.doc;
  for (const state of app.doc.manifest.references || []) {
    const file = await app.store.referenceFile(projectOf(), state.file).catch(() => null);
    if (!file || app.doc !== opening) continue;
    const bitmap = await decodeReference(file).catch(() => null);
    if (bitmap && app.doc === opening) openReference({ ...state }, bitmap);
  }
}

function openReference(state, bitmap) {
  const window = new ReferenceWindow(studioView, state, bitmap, referenceHost);
  references.set(state.file, window);
}

export async function toggleReference(reference) {
  const open = references.get(reference.name);
  if (open) return referenceHost.closed(open);
  const bitmap = await decodeReference(reference.file).catch(() => null);
  if (!bitmap) return say("Couldn't open this image");
  const width = fitReferenceWidth(bitmap.width, bitmap.height, viewWidth(), viewHeight());
  const offset = 32 * references.size;
  openReference({
    file: reference.name, x: 90 + offset, y: 90 + offset, width, zoom: 1, panX: 0, panY: 0,
    grayscale: false, flipped: false, opacity: 1, pinned: false, rotation: 0,
  }, bitmap);
  rememberReferences();
}

export function referencePalette(window) {
  const { bitmap } = window;
  const width = 240;
  const height = Math.max(1, Math.round(240 * bitmap.height / bitmap.width));
  const surface = new OffscreenCanvas(width, height);
  const c = surface.getContext("2d");
  c.drawImage(bitmap, 0, 0, width, height);
  savePalette("Reference colors", extractPalette(c.getImageData(0, 0, width, height).data));
}

function referenceToLayer(window) {
  const { bitmap } = window;
  const scale = Math.min(app.doc.width / bitmap.width, app.doc.height / bitmap.height);
  addImage(bitmap, bitmap.width * scale, bitmap.height * scale, `Reference ${app.doc.manifest.nextLayerId}`, false);
}

function pickReferenceFiles() {
  const input = h("input", { type: "file", accept: "image/*", multiple: true });
  const project = projectOf();
  const block = app.referenceFilter && app.referenceFilter !== STARRED_FILTER ? app.referenceFilter : null;
  input.addEventListener("change", async () => {
    for (const file of input.files) {
      try {
        const name = await app.store.addReference(project, file);
        if (block) await app.store.updateReferenceNote(project, name, (note) => ({ ...note, board: block }));
      } catch (error) {
        console.error(error);
      }
    }
    showReferences();
  });
  input.click();
}

// Reads the library, then shows the panel; the panel itself is built from what was read.
export async function showReferences() {
  const project = projectOf();
  const [all, notes, purposes] = await Promise.all([
    app.store.references(project), app.store.referenceNotes(project), app.store.boardPurposes(project),
  ]);
  const build = () => referencesPanel(all, notes, purposes);
  if (app.panelKey === "references") {
    app.panelBuilder = build;
    rerender();
  } else {
    showPanel("references", build);
  }
}

function referencesPanel(all, notes, purposes) {
  const blocks = referenceBlocks(notes);
  if (app.referenceFilter && app.referenceFilter !== STARRED_FILTER && !blocks.includes(app.referenceFilter)) app.referenceFilter = "";
  const inside = app.referenceFilter !== "";
  const project = projectOf();
  const body = h("div", { className: "column" });
  const header = h("div", { className: "row header" });
  if (inside) {
    header.append(smallChip("‹", false, () => {
      app.referenceFilter = "";
      app.pickingReferences = false;
      pickedReferences.clear();
      showReferences();
    }));
    header.lastChild.style.marginRight = "8px";
  }
  header.append(h("div", { className: "title grow" },
    app.referenceFilter === STARRED_FILTER ? "★" : inside ? app.referenceFilter : "References"));
  if (all.length) {
    header.append(smallChip("Select", app.pickingReferences, () => {
      app.pickingReferences = !app.pickingReferences;
      pickedReferences.clear();
      showReferences();
    }));
  }
  header.append(h("button", { className: "icon", ariaLabel: "Add references", innerHTML: ICONS.add, onClick: pickReferenceFiles }));
  body.append(header);
  if (!all.length) {
    body.append(gap(h("div", { className: "small" }, "Add images, or drop them here from another app.")));
    return body;
  }
  const names = inside
    ? new Set(filterReferences(all.map((reference) => reference.name), notes, app.referenceFilter))
    : new Set(all.filter((reference) => !notes[reference.name]?.board).map((reference) => reference.name));
  const files = all.filter((reference) => names.has(reference.name));
  if (!inside) {
    const full = blocks.filter((block) => all.some((reference) => notes[reference.name]?.board === block));
    if (full.length) {
      body.append(gap(h("div", { className: "reference-blocks" }, full.map((block) => {
        const inBlock = all.filter((reference) => notes[reference.name]?.board === block);
        return h("button", {
          className: "reference-block", ariaLabel: block,
          onClick: () => {
            app.referenceFilter = block;
            showReferences();
          },
        },
        h("div", { className: "peeks" }, inBlock.slice(0, 3).map((reference) => h("img", { src: referencePreview(project, reference), alt: "" }))),
        h("div", { className: "name" }, `${block} · ${inBlock.length}`));
      }))));
    }
    const quiet = [];
    if (all.some((reference) => notes[reference.name]?.starred)) quiet.push(STARRED_FILTER);
    quiet.push(...blocks.filter((block) => !full.includes(block)));
    body.append(gap(h("div", { className: "wrap-row" }, quiet.map((block) => smallChip(block === STARRED_FILTER ? "★" : block, false, () => {
      app.referenceFilter = block;
      showReferences();
    })))));
    if (files.length) body.append(gap(h("div", { className: "small" }, "Not sorted")));
  }
  if (app.pickingReferences) body.append(gap(h("div", { className: "wrap-row" }, referencePickActions(files))));
  if (blocks.includes(app.referenceFilter)) boardControls(body, app.referenceFilter, purposes);
  if (files.length) {
    body.append(gap(h("div", { className: "reference-grid" }, files.map((reference) => {
      const open = references.has(reference.name);
      const marked = app.pickingReferences ? pickedReferences.has(reference.name) : open;
      const note = notes[reference.name];
      const image = h("img", { src: referencePreview(project, reference), alt: open ? "Close reference" : "Open reference" });
      const cell = h("button", { className: marked ? "reference-cell on" : "reference-cell", ariaLabel: image.alt }, image,
        note?.board && h("span", { className: "block" }, note.board),
        note?.starred && h("span", { className: "star" }, "★"));
      let held = false;
      let timer = 0;
      cell.addEventListener("pointerdown", () => {
        held = false;
        timer = setTimeout(() => {
          held = true;
          manageReference(reference);
        }, 500);
      });
      for (const type of ["pointerup", "pointerleave", "pointercancel"]) cell.addEventListener(type, () => clearTimeout(timer));
      cell.addEventListener("contextmenu", (event) => {
        event.preventDefault();
        clearTimeout(timer);
        if (!held) manageReference(reference);
        held = true;
      });
      cell.addEventListener("click", async () => {
        if (held) return;
        if (app.pickingReferences) {
          if (!pickedReferences.delete(reference.name)) pickedReferences.add(reference.name);
        } else {
          await toggleReference(reference);
        }
        showReferences();
      });
      return cell;
    }))));
  }
  return body;
}

// What the companion uses this board for, and whether this artwork follows it.
function boardControls(body, board, purposes) {
  const project = projectOf();
  const uses = purposes[board] || [];
  body.append(gap(h("div", { className: "small" }, "Your companion reads this block for")));
  body.append(gap(h("div", { className: "wrap-row" }, BOARD_PURPOSES.map((purpose) =>
    smallChip(PURPOSE_LABELS[purpose], uses.includes(purpose), async () => {
      let next;
      if (uses.includes(purpose)) next = uses.filter((use) => use !== purpose);
      else if (purpose === "INSPIRATION") next = [purpose];
      else next = [...uses.filter((use) => use !== "INSPIRATION"), purpose];
      await app.store.setBoardPurposes(project, board, next);
      markUnsaved();
      showReferences();
    })))));
  const followed = app.doc.manifest.followedBoards || [];
  const following = followed.includes(board);
  body.append(gap(h("div", { className: "wrap-row" }, smallChip("Only for this artwork", following, () => {
    app.doc.manifest.followedBoards = following ? followed.filter((name) => name !== board) : [...followed, board];
    markUnsaved();
    showReferences();
  }))));
}

function referencePickActions(files) {
  const picked = files.filter((reference) => pickedReferences.has(reference.name)).map((reference) => reference.name);
  const project = projectOf();
  const finish = () => {
    app.pickingReferences = false;
    pickedReferences.clear();
    showReferences();
  };
  const actions = [smallChip("All", false, () => {
    for (const reference of files) pickedReferences.add(reference.name);
    showReferences();
  })];
  if (!picked.length) return actions;
  actions.push(smallChip("★", false, async () => {
    for (const name of picked) await app.store.updateReferenceNote(project, name, (note) => ({ ...note, starred: true }));
    finish();
  }));
  actions.push(smallChip("Block", false, () => chooseBoard(app.store, project, picked, finish)));
  actions.push(smallChip("Move", false, () => chooseSketchbook(app.store, project, picked, () => {
    for (const name of picked) references.get(name)?.dismiss();
    for (const name of picked) references.delete(name);
    rememberReferences();
    finish();
  })));
  actions.push(smallChip("Delete", false, () => confirmSheet(`Delete ${picked.length} references?`,
    "They're removed from this project and every artwork using them.", async () => {
      for (const name of picked) {
        references.get(name)?.dismiss();
        references.delete(name);
        await app.store.deleteReference(project, name);
      }
      rememberReferences();
      finish();
    })));
  return actions;
}

function manageReference(reference) {
  const project = projectOf();
  const forget = () => {
    references.get(reference.name)?.dismiss();
    references.delete(reference.name);
    rememberReferences();
  };
  referenceOptions(app.store, project, reference.name, {
    changed: showReferences,
    moved: () => {
      forget();
      showReferences();
    },
    remove: () => confirmSheet("Delete this reference?", "It's removed from this project and every artwork using it.", async () => {
      forget();
      await app.store.deleteReference(project, reference.name);
      showReferences();
    }),
  });
}
