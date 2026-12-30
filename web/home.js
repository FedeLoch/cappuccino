// The home screen, laid out like GalleryActivity on Android: the wordmark and buttons, a
// greeting from the companion, the artwork to continue, your sketchbooks, and recent artworks.
// The sheets follow ArtworkSheets.kt.

import { Companion, nextLook } from "./companion.js";
import {
  viewHeight, viewWidth, accentChip, askSheet, choiceSheet, confirmSheet, creamChip, h, relativeTime, say, serif, sheet,
  sheetButton, svg,
} from "./ui.js";
import { ArtworkStore, canChooseFolder } from "./storage.js";
import { WARMUPS, WARMUP_GROUPS, warmupFor } from "./warmups.js";
import { DemoPlayer, LEVEL_NAMES, PASSING_SCORE, demoLayout, levelsOf, paintSolved, practice } from "./lessons.js";
import { readPsd } from "./psd.js";
import { LANGUAGES, language, saveLanguage, tr } from "./i18n.js";
import { STARRED_FILTER, filterReferences, referenceBoards, referenceOptions, referencePreview } from "./references.js";
import { THUMBNAIL_WIDTH, thumbnailHeight } from "./storage.js";

const ALL = "all";
const NARROW = 600;
const SEARCH_FROM = 6;
const MAX_CANVAS_SIDE = 8192;
// Cover and spine colors, from SKETCHBOOK_COLORS in Ui.kt.
export const SKETCHBOOK_COLORS = [
  ["#D85A30", "#993C1D"], ["#1D9E75", "#0F6E56"], ["#534AB7", "#3C3489"],
  ["#BA7517", "#854F0B"], ["#D4537E", "#993556"], ["#378ADD", "#185FA5"],
];
const OAT = "#E3E0D6";
const COCOA = "#6B4226";
const ESPRESSO = "#2A1D16";
import { BOOK_PAPERS, BOOK_TRIMS, pixelHeight, pixelWidth, printSetup, spineWidth } from "./print.js";

// Stands for the book cover choice in the preset grid; its size comes from the book's options.
const BOOK_PRESET = ["Book cover", 2, 3, true];

const CANVAS_PRESETS = [
  ["Default", 4096, 2732, false], ["Square", 3000, 3000, false], ["A4", 3508, 2480, true],
  ["A3", 4961, 3508, true], ["Wide video", 3840, 2160, false], ["Phone story", 1920, 1080, true],
];

function oriented(width, height, portrait) {
  return portrait ? [Math.min(width, height), Math.max(width, height)] : [Math.max(width, height), Math.min(width, height)];
}

// Layers use a share of memory, as layerLimit() in Model.kt. Browsers report at most 8 GB.
function layerLimit(width, height) {
  const memory = (navigator.deviceMemory || 8) * 1024 ** 3;
  return Math.min(64, Math.max(8, Math.floor(memory / 5 / (width * height * 4))));
}

// The companion chosen in the studio, or the coffee drop the home screen starts with.
export function mascot() {
  try {
    return JSON.parse(localStorage.getItem("cappuccino.mascot")) || "COFFEE_DROP";
  } catch {
    return "COFFEE_DROP";
  }
}

export class Home {
  constructor(root, app) {
    this.root = root;
    this.app = app;  // {store, waiting, openArtwork(id), newArtwork(...), setStore(store, waiting)}
    this.selected = ALL;
    this.searchText = "";
    this.urls = [];
  }

  get store() {
    return this.app.store;
  }

  async render() {
    const projects = await this.store.projects();
    const artworks = await this.store.artworks();
    if (this.selected !== ALL && this.selected !== "" && !projects.some((p) => p.id === this.selected)) this.selected = ALL;
    for (const url of this.urls) URL.revokeObjectURL(url);
    this.urls = [];
    const page = h("div", { className: "home-page" });
    page.append(this.header());
    if (this.app.waiting) page.append(this.folderNote());
    if (this.selected === ALL) this.renderHome(page, projects, artworks);
    else await this.renderSketchbook(page, projects, artworks);
    this.root.replaceChildren(page);
  }

  header() {
    const narrow = viewWidth() < NARROW;
    const buttons = h("div", { className: "home-buttons" },
      creamChip("Backup", false, () => this.backupOptions()),
      creamChip("Import PSD", false, () => this.pickPsd()),
      accentChip("New artwork", () => this.showNewArtwork()));
    return h("div", { className: narrow ? "home-header narrow" : "home-header" },
      h("div", { className: "wordmark" }, "Cappuccino"), buttons);
  }

  // After a reload the browser asks again before letting the page into your folder.
  folderNote() {
    const name = this.app.waiting.name;
    return h("div", { className: "folder-note" },
      h("div", { className: "grow" },
        h("div", {}, `Your artworks are in “${name}”.`),
        h("div", { className: "folder-detail" }, "Let Cappuccino open that folder again to see them.")),
      accentChip("Open folder", async () => {
        const store = await ArtworkStore.reopen(this.app.waiting).catch(() => null);
        if (store) {
          this.app.setStore(store, null);
          await this.render();
        }
      }));
  }

  greeting() {
    const face = h("canvas", { className: "greeting-face" });
    let companion = null;
    // A tap brings the next one.
    const change = h("button", {
      className: "greeting-companion", ariaLabel: "Change your companion", title: "Change your companion",
      onClick: () => {
        const look = nextLook(mascot());
        companion?.setLook(look);
        companion?.cheer();
        this.app.chooseCompanion(look);
      },
    }, face);
    const hour = new Date().getHours();
    const hello = hour < 12 ? "Good morning." : hour < 19 ? "Good afternoon." : "Good evening.";
    const row = h("div", { className: "greeting" }, change,
      h("div", {}, h("div", { className: "serif greeting-hello" }, hello), h("div", {}, "Ready for another layer?")));
    requestAnimationFrame(() => {
      companion = new Companion(face, { look: mascot(), outline: COCOA });
    });
    return row;
  }

  pickPsd() {
    const input = h("input", { type: "file", accept: ".psd,image/vnd.adobe.photoshop" });
    input.addEventListener("change", async () => {
      const file = input.files[0];
      if (!file) return;
      const project = this.selected === ALL ? "" : this.selected;
      say("Importing PSD");
      try {
        const image = readPsd(await file.arrayBuffer());
        if (image.width > MAX_CANVAS_SIDE || image.height > MAX_CANVAS_SIDE) throw new Error("too large");
        await this.store.importPsd(image, "Imported PSD", project, await psdThumbnail(image));
      } catch (error) {
        console.error(error);
        say("Couldn't import this PSD. Use an 8-bit RGB file.", { long: true });
      }
      this.render();
    });
    input.click();
  }

  offerWarmup() {
    let topic = null;
    try {
      topic = JSON.parse(localStorage.getItem("cappuccino.warmupTopic"));
    } catch {
      // No topic yet.
    }
    const day = Math.floor(Date.now() / (24 * 60 * 60 * 1000));
    warmupPicker(mascot(), warmupFor(topic, day, (kind) => practice.mastered(kind)), (warmup, level) => this.app.startWarmup(warmup, level));
  }

  renderHome(page, projects, artworks) {
    page.append(this.greeting());
    const shelf = h("div", { className: "shelf" },
      projects.map((project) => this.sketchbook(project.name, artworks.filter((a) => a.projectId === project.id).length,
        project.color, () => this.select(project.id), () => this.projectOptions(project))),
      this.sketchbook("Unsorted", artworks.filter((a) => !a.projectId).length, null, () => this.select("")),
      h("button", { className: "new-book", onClick: () => this.newSketchbook(projects.length) }, "New sketchbook"));
    const books = h("div", { className: "books" }, h("div", { className: "heading" }, "Your sketchbooks"), shelf,
      h("div", { className: "heading practice-heading" }, "Practice"),
      h("div", { className: "practice" },
        this.practiceCard("rename", "Warm up", "Five easy minutes", () => this.offerWarmup()),
        this.practiceCard("timer", "Pose session", "Figures, heads, and hands on a timer", () => this.app.startPoseSession())));
    const portrait = viewHeight() > viewWidth();
    const top = h("div", { className: portrait ? "home-top portrait" : "home-top" });
    top.append(artworks[0] ? this.continueCard(artworks[0]) : this.firstCard());
    top.append(books);
    page.append(top);
    if (artworks.length > 1) this.searchableGrid(page, artworks.slice(1), 220, "Recent");
  }

  thumbnail(art, preview) {
    const image = h("img", { className: "art-image", alt: art.name, draggable: false });
    this.store.imageUrl(art.id, preview).then((url) => {
      if (!url) return;
      this.urls.push(url);
      image.src = url;
    });
    return image;
  }

  moreButton(art) {
    return h("button", {
      className: "more", ariaLabel: `More for ${art.name}`,
      onClick: (event) => {
        event.stopPropagation();
        this.artworkOptions(art);
      },
    }, h("span", {}, "···"));
  }

  continueCard(art) {
    return h("div", {
      className: "continue", role: "button", tabIndex: 0,
      onClick: () => this.app.openArtwork(art.id),
      onContextmenu: (event) => {
        event.preventDefault();
        this.artworkOptions(art);
      },
    }, this.thumbnail(art, true),
    h("div", { className: "continue-label" }, h("div", {}, "Continue"), h("div", { className: "serif", translate: false }, art.name)),
    this.moreButton(art));
  }

  // Takes the latest artwork's place until there is one.
  firstCard() {
    const face = h("canvas", { className: "first-face", ariaLabel: "Your companion" });
    requestAnimationFrame(() => new Companion(face, { look: mascot(), outline: COCOA }));
    return h("button", { className: "continue first", onClick: () => this.showNewArtwork() }, face,
      h("div", { className: "serif first-title" }, "Start your first artwork"),
      h("div", {}, "A blank page, and good company."));
  }

  practiceCard(icon, title, detail, open) {
    return h("button", { className: "practice-card", ariaLabel: title, onClick: open },
      h("span", { className: "practice-icon" }, svg(icon, "#D85A30")),
      h("span", {}, h("span", { className: "practice-title" }, title), h("span", { className: "practice-detail" }, detail)));
  }

  sketchbook(name, count, color, open, options) {
    const [cover, spine] = color === null ? [OAT, COCOA] : SKETCHBOOK_COLORS[color % SKETCHBOOK_COLORS.length];
    const text = color === null ? ESPRESSO : "#FFFFFF";
    return h("button", {
      className: "book", ariaLabel: `Open ${name}`, style: { background: cover, color: text },
      onClick: open,
      onContextmenu: (event) => {
        event.preventDefault();
        options?.();
      },
    }, h("span", { className: "spine", style: { background: spine } }),
    h("span", { className: "book-text" }, h("span", { className: "book-name", translate: name === "Unsorted" }, name),
      h("span", { className: "book-count" }, count === 1 ? "1 artwork" : `${count} artworks`)));
  }

  select(id) {
    this.selected = id;
    this.showingReferences = false;
    this.render();
    window.scrollTo(0, 0);
  }

  async renderSketchbook(page, projects, artworks) {
    const project = projects.find((p) => p.id === this.selected);
    const [cover, spine] = project ? SKETCHBOOK_COLORS[project.color % SKETCHBOOK_COLORS.length] : [OAT, COCOA];
    const text = project ? "#FFFFFF" : ESPRESSO;
    const inside = artworks.filter((a) => a.projectId === this.selected);
    const references = await this.store.references(this.selected).catch(() => []);
    page.append(h("div", { className: "cover", style: { background: cover, color: text } },
      h("span", { className: "cover-spine", style: { background: spine } }),
      h("div", { className: "cover-text" },
        h("div", { className: "serif cover-name", translate: !project }, project ? project.name : "Unsorted"),
        h("div", {}, [
          inside.length === 1 ? "1 artwork" : `${inside.length} artworks`,
          references.length === 1 ? "1 reference" : `${references.length} references`,
        ].join(" · "))),
      project && creamChip("Edit", false, () => this.projectOptions(project)),
      creamChip("Back", false, () => this.select(ALL))));
    const show = (references) => {
      this.showingReferences = references;
      this.render();
    };
    page.append(h("div", { className: "tabs" },
      creamChip("Artworks", !this.showingReferences, () => show(false)),
      creamChip("References", !!this.showingReferences, () => show(true))));
    if (this.showingReferences) {
      await this.renderReferences(page, references);
      return;
    }
    if (inside.length === 0) {
      page.append(h("div", { className: "empty" }, "Start your first artwork here."));
      return;
    }
    this.searchableGrid(page, inside, 240, null);
  }

  async renderReferences(page, all) {
    const project = this.selected;
    page.append(h("div", { className: "tabs" }, creamChip("Add references", false, () => {
      const input = h("input", { type: "file", accept: "image/*", multiple: true });
      input.addEventListener("change", async () => {
        for (const file of input.files) await this.store.addReference(project, file).catch(() => null);
        this.render();
      });
      input.click();
    })));
    if (!all.length) {
      page.append(h("div", { className: "empty" }, "Collect the images that inspire this sketchbook."));
      return;
    }
    const notes = await this.store.referenceNotes(project);
    const boards = referenceBoards(notes);
    if (this.referenceFilter && this.referenceFilter !== STARRED_FILTER && !boards.includes(this.referenceFilter)) this.referenceFilter = "";
    const filters = [["All", ""], ["★", STARRED_FILTER], ...boards.map((board) => [board, board])];
    page.append(h("div", { className: "tabs scroll" }, filters.map(([name, value]) =>
      creamChip(name, (this.referenceFilter || "") === value, () => {
        this.referenceFilter = value;
        this.render();
      }))));
    const shown = new Set(filterReferences(all.map((reference) => reference.name), notes, this.referenceFilter || ""));
    page.append(h("div", { className: "home-references" }, all.filter((reference) => shown.has(reference.name)).map((reference) => {
      const note = notes[reference.name];
      const options = () => referenceOptions(this.store, project, reference.name, {
        changed: () => this.render(),
        moved: () => this.render(),
        remove: () => confirmSheet("Delete this reference?", "You can't undo this.", async () => {
          await this.store.deleteReference(project, reference.name);
          this.render();
        }),
      });
      let timer = 0;
      const cell = h("div", {
        className: "home-reference", role: "button", tabIndex: 0, ariaLabel: "Reference",
        onContextmenu: (event) => {
          event.preventDefault();
          clearTimeout(timer);
          options();
        },
        onPointerdown: () => {
          timer = setTimeout(options, 500);
        },
      }, h("img", { src: referencePreview(project, reference), alt: "" }),
      note?.board && h("span", { className: "block" }, note.board),
      note?.starred && h("span", { className: "star" }, "★"));
      for (const type of ["pointerup", "pointerleave", "pointercancel"]) cell.addEventListener(type, () => clearTimeout(timer));
      return cell;
    })));
    page.append(h("div", { className: "empty small-note" }, "Hold a reference to star, sort, move, or delete it."));
  }

  // A grid with a quiet magnifier. The field only appears when asked for.
  searchableGrid(page, artworks, cell, title) {
    const grid = h("div", { className: "grid-cards", style: { gridTemplateColumns: `repeat(auto-fill, minmax(${cell}px, 1fr))` } });
    const fill = () => {
      const query = this.searchText.trim().toLowerCase();
      grid.replaceChildren(...artworks.filter((a) => a.name.toLowerCase().includes(query)).map((art) => this.card(art)));
    };
    const field = h("input", {
      className: "field search", placeholder: "Search", value: this.searchText, hidden: !this.searchText,
      onInput: () => {
        this.searchText = field.value;
        fill();
      },
    });
    if (title || artworks.length >= SEARCH_FROM) {
      page.append(h("div", { className: "row heading-row" },
        h("div", { className: "heading grow" }, title || ""),
        artworks.length >= SEARCH_FROM && h("button", {
          className: "search-button", ariaLabel: "Search",
          onClick: () => {
            field.hidden = !field.hidden;
            if (!field.hidden) field.focus();
            else {
              field.value = "";
              this.searchText = "";
              fill();
            }
          },
        }, svg("search", COCOA))));
    }
    page.append(field, grid);
    fill();
  }

  card(art) {
    return h("div", {
      className: "card-art", role: "button", tabIndex: 0,
      onClick: () => this.app.openArtwork(art.id),
      onContextmenu: (event) => {
        event.preventDefault();
        this.artworkOptions(art);
      },
    }, h("div", { className: "card-image" }, this.thumbnail(art, false), this.moreButton(art)),
    h("div", { className: "card-name", translate: false }, art.name),
    h("div", { className: "card-time" }, relativeTime(art.updated)));
  }

  // --- Where artworks are saved --------------------------------------------------------------

  backupOptions() {
    const store = this.store;
    const note = store.folderName ? `Your artworks are saved in “${store.folderName}”.` : "Your artworks are saved in this browser.";
    const choices = [];
    if (canChooseFolder) {
      choices.push({
        label: store.folderName ? "Save artworks in another folder" : "Save artworks in a folder",
        icon: "gallery",
        run: () => this.chooseFolder(),
      });
    }
    if (store.folderName || this.app.waiting) {
      choices.push({
        label: "Keep artworks in this browser instead",
        icon: "copy",
        run: async () => {
          await ArtworkStore.forget();
          this.app.setStore(await ArtworkStore.browser(), null);
          say("Artworks now stay in this browser");
          this.render();
        },
      });
    }
    if (!canChooseFolder) {
      choices.push({ label: "Folders need Chrome or Edge", icon: "gallery", run: () => {} });
    }
    choices.push(
      { label: "Save a backup file", icon: "export", run: () => this.saveBackup() },
      { label: "Restore from a backup file", icon: "copy", run: () => this.restoreBackup() },
      { label: "Language", icon: "rename", run: () => this.chooseLanguage() },
    );
    choiceSheet("Backup", choices, note);
  }

  chooseLanguage() {
    choiceSheet("Language", LANGUAGES.map(([code, label]) => ({
      label,
      run: () => {
        if (code === language) return;
        saveLanguage(code);
        location.reload();
      },
    })));
  }

  // Saves everything as one zip, the same file the Android app makes and restores.
  async saveBackup() {
    let target = null;
    if (typeof window.showSaveFilePicker === "function") {
      try {
        target = await window.showSaveFilePicker({
          suggestedName: "Cappuccino backup.zip",
          types: [{ description: "Backup", accept: { "application/zip": [".zip"] } }],
        });
      } catch (error) {
        if (error.name === "AbortError") return;
      }
    }
    say("Saving your backup");
    try {
      const zip = await this.store.backup();
      if (target) {
        const writable = await target.createWritable();
        await writable.write(zip);
        await writable.close();
      } else {
        const link = h("a", { href: URL.createObjectURL(zip), download: "Cappuccino backup.zip" });
        document.body.append(link);
        link.click();
        link.remove();
        setTimeout(() => URL.revokeObjectURL(link.href), 10000);
      }
      say("Backup saved", { long: true });
    } catch (error) {
      console.error(error);
      say("Couldn't save your backup", { long: true });
    }
  }

  restoreBackup() {
    const input = h("input", { type: "file", accept: ".zip,application/zip" });
    input.addEventListener("change", async () => {
      const file = input.files[0];
      if (!file) return;
      say("Restoring your work");
      try {
        await this.store.restore(file);
        say("Backup restored", { long: true });
      } catch (error) {
        console.error(error);
        say("Couldn't restore this backup", { long: true });
      }
      this.render();
    });
    input.click();
  }

  async chooseFolder() {
    try {
      const store = await ArtworkStore.choose(this.store);
      if (!store) return false;
      this.app.setStore(store, null);
      say(`Saving to “${store.folderName}”`);
      await this.render();
      return true;
    } catch (error) {
      if (error.name !== "AbortError") say("Couldn't open that folder", { long: true });
      return false;
    }
  }

  // The first new artwork asks where artworks should live, once.
  askWhereFirst(then) {
    let asked = false;
    try {
      asked = localStorage.getItem("cappuccino.askedFolder") === "1";
      localStorage.setItem("cappuccino.askedFolder", "1");
    } catch {
      // No storage: ask each visit.
    }
    if (asked || !canChooseFolder || this.store.folderName || this.app.waiting) {
      then();
      return;
    }
    let close;
    const body = h("div", { className: "sheet-body confirm-body" },
      serif("Where should your artworks live?", 22),
      h("div", { className: "sheet-message" },
        "Choose a folder on this computer, like Documents or a synced folder, and every artwork is saved there as you draw. Or keep them in this browser."),
      h("div", { className: "end gap18" },
        creamChip("Keep in this browser", false, () => {
          close();
          then();
        }),
        sheetButton("Choose a folder", async () => {
          close();
          await this.chooseFolder();
          then();
        })));
    close = sheet(body, { small: true });
  }

  // --- New artwork ---------------------------------------------------------------------------

  showNewArtwork() {
    this.askWhereFirst(() => this.newArtworkSheet());
  }

  async newArtworkSheet() {
    const projects = await this.store.projects();
    let preset = CANVAS_PRESETS[0];
    let portrait = false;
    let name = "";
    let customWidth = "";
    let customHeight = "";
    let book = false;
    let trim = BOOK_TRIMS[2];
    let wrap = false;
    let pages = "";
    let paperKind = BOOK_PAPERS[0];
    let project = this.selected === ALL ? "" : this.selected;
    const setup = () => {
      if (!book) return null;
      const count = Number.parseInt(pages, 10);
      if (wrap && !(count > 0)) return null;
      return printSetup(trim[1], trim[2], wrap ? spineWidth(count, paperKind) : 0, wrap);
    };
    const body = h("div", { className: "sheet-body new-body" });
    let close;
    const size = () => {
      if (book) {
        const chosen = setup();
        if (!chosen) return null;
        const [w, hgt] = [pixelWidth(chosen), pixelHeight(chosen)];
        return w <= MAX_CANVAS_SIDE && hgt <= MAX_CANVAS_SIDE ? [w, hgt] : null;
      }
      if (preset) return oriented(preset[1], preset[2], portrait);
      const width = Number.parseInt(customWidth, 10);
      const height = Number.parseInt(customHeight, 10);
      return width >= 64 && width <= MAX_CANVAS_SIDE && height >= 64 && height <= MAX_CANVAS_SIDE ? [width, height] : null;
    };
    const render = () => {
      const chosen = size();
      const describeSize = (picked) => {
        if (!picked && book) return wrap && !(Number.parseInt(pages, 10) > 0) ? "Enter the page count to size the spine" : "This book is too large for one canvas";
        if (!picked) return `Use sizes from 64 to ${MAX_CANVAS_SIDE} pixels`;
        return book
          ? `${picked[0]} x ${picked[1]} pixels with bleed, at 300 dpi · up to ${layerLimit(picked[0], picked[1])} layers`
          : `${picked[0]} x ${picked[1]} pixels · up to ${layerLimit(picked[0], picked[1])} layers`;
      };
      const summary = h("div", { className: "summary grow" }, describeSize(chosen));
      const create = accentChip("Create", () => {
        const picked = size();
        if (!picked) return;
        close();
        this.app.newArtwork(picked[0], picked[1], name.trim(), project, setup());
      });
      create.style.opacity = chosen ? "1" : "0.4";
      const refresh = () => {
        const picked = size();
        summary.textContent = describeSize(picked);
        create.style.opacity = picked ? "1" : "0.4";
      };
      const presets = h("div", { className: "presets" }, [...CANVAS_PRESETS, BOOK_PRESET, null].map((option) => {
        const on = option === BOOK_PRESET ? book : !book && option === preset;
        const tall = on ? portrait : option?.[3] === true;
        const [w, hgt] = option ? oriented(option[1], option[2], tall) : [0, 0];
        return h("button", {
          className: on ? "preset on" : "preset",
          onClick: () => {
            book = option === BOOK_PRESET;
            preset = option;
            portrait = option?.[3] === true;
            render();
          },
        }, option ? paper(w / hgt, on) : h("span", { className: "plus" }, "+"),
        h("span", { className: "preset-name" }, option ? option[0] : "Custom size"),
        h("span", { className: "preset-size" }, option === BOOK_PRESET ? "For print" : option ? `${w} x ${hgt}` : "Your own"));
      }));
      const parts = [
        h("div", { className: "row" }, h("div", { className: "grow" }, serif("New artwork", 26)), creamChip("Cancel", false, () => close())),
        h("div", { className: "gap14" }, presets),
      ];
      if (book) {
        parts.push(h("div", { className: "label gap14" }, "Trim size"),
          h("div", { className: "row gap6 chips-row scroll" }, BOOK_TRIMS.map((option) =>
            creamChip(option[0], option === trim, () => { trim = option; render(); }))),
          h("div", { className: "label gap14" }, "Cover"),
          h("div", { className: "row gap6 chips-row" },
            creamChip("Front cover", !wrap, () => { wrap = false; render(); }),
            creamChip("Back, spine, and front", wrap, () => { wrap = true; render(); })));
        if (wrap) {
          parts.push(h("div", { className: "row gap10 chips-row" },
            h("input", {
              className: "field pages-field", inputMode: "numeric", placeholder: "Pages", value: pages,
              onInput: (event) => {
                pages = event.target.value;
                refresh();
              },
            }),
            BOOK_PAPERS.map((option) => creamChip(option[0], option === paperKind, () => { paperKind = option; render(); }))));
        }
        parts.push(h("div", { className: "summary gap8" }, "Adds 0.125 in of bleed on every side. Guides show the trim, the safe area, and the spine."));
      } else if (!preset) {
        const field = (value, hint, change) => h("input", {
          className: "field", inputMode: "numeric", placeholder: hint, value,
          onInput: (event) => {
            change(event.target.value);
            refresh();
          },
        });
        parts.push(h("div", { className: "row gap10 two" },
          field(customWidth, "Width in pixels", (v) => { customWidth = v; }),
          field(customHeight, "Height in pixels", (v) => { customHeight = v; })));
      } else if (preset[1] !== preset[2]) {
        parts.push(h("div", { className: "row gap10 chips-row" },
          creamChip("Landscape", !portrait, () => { portrait = false; render(); }),
          creamChip("Portrait", portrait, () => { portrait = true; render(); })));
      }
      parts.push(h("div", { className: "label gap14" }, "Name"),
        h("input", { className: "field gap6", placeholder: "Untitled", value: name, onInput: (event) => { name = event.target.value; } }),
        h("div", { className: "label gap14" }, "Sketchbook"),
        h("div", { className: "row gap6 chips-row scroll" }, [...projects.map((p) => [p.id, p.name]), ["", "Unsorted"]].map(([id, title]) =>
          creamChip(title, project === id, () => { project = id; render(); }))),
        h("div", { className: "row gap18" }, summary, create));
      body.replaceChildren(...parts);
    };
    render();
    close = sheet(body);
  }

  // --- Sketchbooks ---------------------------------------------------------------------------

  newSketchbook(count) {
    let color = count % SKETCHBOOK_COLORS.length;
    let close;
    const title = serif("Untitled", 20);
    title.classList.add("book-title");
    const spine = h("span", { className: "big-spine" });
    const book = h("div", { className: "big-book" }, spine, title);
    const swatches = SKETCHBOOK_COLORS.map((_, index) => h("button", {
      className: "cover-swatch", ariaLabel: `Cover color ${index + 1}`,
      onClick: () => {
        color = index;
        paint();
      },
    }));
    const paint = () => {
      book.style.background = SKETCHBOOK_COLORS[color][0];
      spine.style.background = SKETCHBOOK_COLORS[color][1];
      swatches.forEach((swatch, index) => {
        swatch.style.background = SKETCHBOOK_COLORS[index][0];
        swatch.style.border = index === color ? `3px solid ${ESPRESSO}` : `1px solid ${OAT}`;
      });
    };
    const create = sheetButton("Create", async () => {
      const name = field.value.trim();
      if (!name) return;
      close();
      const project = await this.store.createProject(name, color);
      this.select(project.id);
    });
    create.style.opacity = "0.45";
    const field = h("input", {
      className: "field gap6", placeholder: "Untitled",
      onInput: () => {
        const name = field.value.trim();
        title.textContent = name || "Untitled";
        create.style.opacity = name ? "1" : "0.45";
      },
    });
    paint();
    const wide = viewWidth() >= 620;
    const body = h("div", { className: "sheet-body book-body" },
      h("div", { className: "row" }, h("div", { className: "grow" }, serif("New sketchbook", 26)), creamChip("Cancel", false, () => close())),
      h("div", { className: wide ? "row top gap18" : "column gap18" }, book,
        h("div", { className: wide ? "grow book-choices" : "book-choices" },
          h("div", { className: "label" }, "Name"), field,
          h("div", { className: "label gap18" }, "Cover"),
          h("div", { className: "swatch-grid gap8" }, swatches))),
      h("div", { className: "end gap8" }, create));
    close = sheet(body);
    field.focus();
  }

  projectOptions(project) {
    choiceSheet(project.name, [
      { label: "Rename", icon: "rename", run: () => askSheet("Rename sketchbook", project.name, async (name) => {
        await this.store.renameProject(project.id, name);
        this.render();
      }) },
      { label: "Change cover color", icon: "palette", run: () => this.chooseCover(project) },
      { label: "Delete", icon: "trash", danger: true, run: () => confirmSheet(`Delete ${project.name}?`,
        "Its artworks move to Unsorted. Its references are deleted.", async () => {
          await this.store.deleteProject(project.id);
          this.selected = ALL;
          this.render();
        }) },
    ]);
  }

  chooseCover(project) {
    let close;
    const body = h("div", { className: "sheet-body cover-body" }, serif("Change cover color", 24),
      h("div", { className: "cover-grid gap14" }, SKETCHBOOK_COLORS.map(([cover, spine], index) => h("button", {
        className: "cover-choice", ariaLabel: `Cover color ${index + 1}`,
        style: { background: cover, outline: index === project.color % SKETCHBOOK_COLORS.length ? `3px solid ${ESPRESSO}` : "none" },
        onClick: async () => {
          close();
          await this.store.recolorProject(project.id, index);
          this.render();
        },
      }, h("span", { className: "cover-choice-spine", style: { background: spine } })))));
    close = sheet(body);
  }

  // --- One artwork ---------------------------------------------------------------------------

  async artworkOptions(art) {
    const projects = await this.store.projects();
    const family = await this.store.variations(art.id);
    const sketchbook = projects.find((p) => p.id === art.projectId)?.name || "Unsorted";
    let close;
    const action = (icon, label, run, danger = false) => h("button", {
      className: danger ? "sheet-row danger" : "sheet-row",
      onClick: () => {
        close();
        run();
      },
    }, svg(icon, danger ? "#D85A30" : COCOA), h("span", {}, label));
    const size = art.layers === 1 ? `${art.width} x ${art.height} pixels · 1 layer` : `${art.width} x ${art.height} pixels · ${art.layers} layers`;
    const wide = viewWidth() >= 620;
    const preview = h("div", { className: "sheet-preview" }, this.thumbnail(art, true));
    const facts = h("div", { className: "facts" },
      serif(art.name, 26),
      h("div", { className: "fact gap4" }, `Edited ${relativeTime(art.updated).toLowerCase()}`),
      h("div", { className: "fact" }, size),
      h("div", { className: "fact" }, sketchbook),
      h("button", { className: "continue-button gap16", onClick: () => { close(); this.app.openArtwork(art.id); } }, "Continue drawing"),
      h("div", { style: { height: "6px" } }),
      action("rename", "Rename", () => askSheet("Rename artwork", art.name, async (name) => {
        await this.store.renameArtwork(art.id, name);
        this.render();
      })),
      action("gallery", "Move to sketchbook", () => choiceSheet("Move to",
        [["", "Unsorted"], ...projects.map((p) => [p.id, p.name])].map(([id, name]) => ({
          label: name,
          run: async () => {
            await this.store.moveArtwork(art.id, id);
            this.render();
          },
        })))),
      action("duplicate", "Duplicate", async () => {
        await this.store.duplicateArtwork(art.id);
        this.render();
      }),
      action("palette", "Make a variation", async () => {
        await this.store.makeVariation(art.id);
        this.render();
      }),
      action("trash", "Delete", () => confirmSheet(`Delete ${art.name}?`, "You can't undo this.", async () => {
        await this.store.deleteArtwork(art.id);
        this.render();
      }), true));
    const body = h("div", { className: "sheet-body art-body" },
      h("div", { className: wide ? "row top" : "column" }, preview, facts));
    if (family.length > 1) {
      body.append(h("div", { className: "label gap14" }, "Variations"),
        h("div", { className: "row gap6 scroll" }, family.map((member) => h("button", {
          className: member.id === art.id ? "variation on" : "variation",
          onClick: () => {
            close();
            this.app.openArtwork(member.id);
          },
        }, this.thumbnail(member, false)))));
    }
    close = sheet(body);
  }
}

// A small sheet of paper in a canvas's proportions, as PaperShape in ArtworkSheets.kt.
function paper(ratio, chosen) {
  const box = h("span", { className: "paper-box" });
  const sheetOf = h("span", { className: "paper", style: { borderColor: chosen ? ESPRESSO : COCOA } });
  const longest = 52 * 0.86;
  sheetOf.style.width = `${ratio >= 1 ? longest : longest * ratio}px`;
  sheetOf.style.height = `${ratio >= 1 ? longest / ratio : longest}px`;
  box.append(sheetOf);
  return box;
}

// --- Warm-ups, from Lessons.kt ---------------------------------------------------------------------

const PREVIEW_PIXELS = 256;
const DEMO_PIXELS = 640;

// A small picture of the exercise solved, on white paper like the canvas.
function warmupPreview(warmup) {
  const preview = h("canvas", { className: "warmup-preview", width: PREVIEW_PIXELS, height: PREVIEW_PIXELS });
  paintSolved(preview, warmup.kind);
  return preview;
}

// One dot for each level, filled once you pass it.
function levelDots(kind) {
  const levels = levelsOf(kind);
  const done = levels.filter((level) => practice.passed(kind, level)).length;
  return h("span", { className: "dots", role: "img", ariaLabel: `${done} of ${levels.length} levels passed` },
    levels.map((level) => h("i", { className: practice.passed(kind, level) ? "on" : "" })));
}

// Lets you pick an exercise, one group at a time so it all fits, with the one your notes point to
// suggested first. Each opens its lesson before it starts.
export function warmupPicker(look, suggested, pick) {
  let close;
  const open = (warmup) => {
    close();
    lessonSheet(warmup, { back: () => warmupPicker(look, suggested, pick), start: (level) => pick(warmup, level) });
  };
  const tabs = h("div", { className: "warmup-tabs" });
  const cards = h("div", { className: "warmup-grid" });
  const show = (group) => {
    tabs.replaceChildren(...WARMUP_GROUPS.map((name) => creamChip(name, name === group, () => show(name))));
    cards.replaceChildren(...WARMUPS.filter((warmup) => warmup.group === group).map((warmup) =>
      h("button", { className: "warmup-card", ariaLabel: warmup.title, onClick: () => open(warmup) },
        warmupPreview(warmup), h("span", { className: "warmup-title" }, warmup.title), levelDots(warmup.kind))));
  };
  show(suggested.group);
  const face = h("canvas", { className: "warmup-face", ariaLabel: "Your companion" });
  close = sheet(h("div", { className: "sheet-body warmup-body" },
    h("div", { className: "row" }, face, h("div", { className: "grow warmup-intro" }, serif("Warm up", 24)), creamChip("Not now", false, () => close())),
    h("button", { className: "suggested", onClick: () => open(suggested) },
      warmupPreview(suggested),
      h("span", { className: "grow suggested-text" },
        h("span", { className: "suggested-label" }, "Suggested for you"),
        serif(suggested.title, 20),
        h("span", { className: "suggested-steps" }, suggested.steps))),
    tabs, cards));
  requestAnimationFrame(() => new Companion(face, { look, outline: COCOA }));
}

// A short lesson: the exercise being solved, how to do it, and the mistake to watch for. Without
// a start it's only a reminder while you practice.
export function lessonSheet(warmup, { back, start, level = practice.next(warmup.kind) } = {}) {
  let close;
  let chosen = level;
  const demo = h("canvas", {
    className: "lesson-demo", width: DEMO_PIXELS, height: DEMO_PIXELS, role: "img", ariaLabel: "How it's done. Tap to play it again.", onClick: () => player.replay(),
  });
  const player = new DemoPlayer(demo);
  const levels = h("div", { className: "grow chips wrap" });
  const best = h("div", { className: "lesson-best" });
  const render = () => {
    player.show(warmup.kind, demoLayout(chosen));
    if (!start) return;
    const options = levelsOf(warmup.kind);
    if (options.length > 1) {
      levels.replaceChildren(...options.map((option) => {
        const chip = creamChip(LEVEL_NAMES[option - 1], option === chosen, () => {
          chosen = option;
          render();
        });
        if (practice.passed(warmup.kind, option)) chip.append(h("span", {}, " ✓"));
        return chip;
      }));
    }
    const score = practice.best(warmup.kind, chosen);
    best.textContent = score > 0 ? `Your best: ${score}` : `${PASSING_SCORE} or more passes it.`;
  };
  const part = (title, text) => [h("div", { className: "lesson-label" }, title), h("div", { className: "lesson-text" }, text)];
  close = sheet(h("div", { className: "sheet-body lesson" },
    h("div", { className: "lesson-top" }, demo,
      h("div", { className: "grow" }, serif(warmup.title, 26), h("div", { className: "lesson-steps" }, warmup.steps),
        ...part("Watch out for", warmup.watch), ...part("Why it helps", warmup.purpose))),
    h("div", { className: "lesson-end" }, levels,
      back && creamChip("Back", false, () => {
        close();
        back();
      }),
      sheetButton(start ? "Start" : "Got it", () => {
        close();
        start?.(chosen);
      })),
    start && best));
  render();
}

// A small flattened picture of a PSD's visible layers on white, for its card.
async function psdThumbnail(image) {
  const width = THUMBNAIL_WIDTH;
  const height = thumbnailHeight(image.width, image.height);
  const surface = new OffscreenCanvas(width, height);
  const c = surface.getContext("2d");
  c.fillStyle = "#FFFFFF";
  c.fillRect(0, 0, width, height);
  const page = new OffscreenCanvas(image.width, image.height);
  const pageContext = page.getContext("2d");
  for (const layer of image.layers.filter((it) => it.visible)) {
    const pixels = new Uint8ClampedArray(layer.rgba.length);
    for (let i = 0; i < pixels.length; i += 4) {
      const alpha = layer.rgba[i + 3];
      const scale = alpha ? 255 / alpha : 0;
      pixels[i] = layer.rgba[i] * scale;
      pixels[i + 1] = layer.rgba[i + 1] * scale;
      pixels[i + 2] = layer.rgba[i + 2] * scale;
      pixels[i + 3] = alpha;
    }
    pageContext.putImageData(new ImageData(pixels, image.width, image.height), 0, 0);
    c.globalAlpha = layer.opacity;
    c.drawImage(page, 0, 0, width, height);
  }
  return surface.convertToBlob({ type: "image/png" });
}
