// The companion: what it notices, its notes, and its marks.

import ICONS from "../icons.js";
import { Companion, LOOKS, drawHands } from "../companion.js";
import { analyzeArtwork, progressNote, withoutMuted } from "../analysis.js";
import { WARMUP_TOPICS } from "../warmups.js";
import { h, pixelRatio, svg, uiScale, viewHeight, viewWidth } from "../ui.js";
import { decodeReference, aspectReferences, referencePreview } from "../references.js";
import { REFERENCE_PROFILE_SIZE, compareWithReferences, profileImage } from "../match.js";
import { coverRead, drawPrintGuides } from "../print.js";
import { companion, peek, peekCanvas, projectOf, references } from "../app.js";
import { allBrushes, rememberColor, selectTool, setColor, sizeRingShown } from "./bars.js";
import { settingsFor } from "./brush.js";
import { hsvToColor } from "./color.js";
import { drawCorrections } from "./corrections.js";
import { drawFigure, perspectiveLog } from "./guides.js";
import { drawModel, drawPoseDots } from "./model.js";
import { closePanel, gap, rerender, mainChip, smallChip } from "./panels.js";
import { drawLasso, isLassoKind, shapePreview } from "./selection.js";
import {
  TEXT_COLOR, app, loadPreference, overlay, overlayContext, panel, savePreference, studioView,
} from "./state.js";
import { chooseCompanion, compareVariations, noteChip, warmupFeedbackNote } from "./study.js";
import { drawCloneRing, drawWarp, liquifyRing } from "./transform.js";
import { dpr, viewLinear, zoom } from "./view.js";

const PEEK_SIZE = 60;
const PEEK_OVERLAP = 24;
const PEEK_TILT = 10;
const HANDS_OVERLAP = 19;
const HANDS_OVERHANG = 1;
const HIDE_MS = 480;
const HIDE_HOP = 26;
const NAP_DELAY_MS = 90_000;
const NEW_SITTING_MS = 6 * 60 * 60 * 1000;
const BUBBLE_TAIL = 10;

export const companionCanvas = document.getElementById("companion");
export const handsCanvas = document.getElementById("hands");
export let companionVisible = loadPreference("companion", true);
let matchedScope = "NEWEST";
let matchedBoards = {};
const referenceProfiles = new Map();  // Reference file name and time -> its profile.
let ideaIndex = 0;
export let napTimer = 0;

export function restingMood() {
  return app.unreadTips ? "tip" : "idle";
}

export function setCompanionMood(mood) {
  companion.setMood(mood);
  peek.setMood(mood === "thinking" ? restingMood() : mood);
}

export function scheduleNap() {
  clearTimeout(napTimer);
  napTimer = setTimeout(() => {
    if (!app.unreadTips) setCompanionMood("nap");
  }, NAP_DELAY_MS);
}

export function placeCompanion() {
  const size = 56;
  const x = app.companionX === null ? 12 : Math.min(Math.max(0, app.companionX), viewWidth() - size);
  const y = app.companionY === null ? viewHeight() - size - 12 : Math.min(Math.max(0, app.companionY), viewHeight() - size);
  companionCanvas.style.left = `${x}px`;
  companionCanvas.style.top = `${y}px`;
  companionCanvas.style.bottom = "auto";
  return [x, y];
}

// Where the resting companion peeks from behind the toolbar's right end, and where its hands hold on.
function peekSpot() {
  const left = document.getElementById("left");
  const x = 12 + left.offsetWidth - PEEK_OVERLAP;
  const y = 12 + left.offsetHeight / 2 - PEEK_SIZE / 2;
  handsCanvas.style.left = `${12 + left.offsetWidth - HANDS_OVERLAP}px`;
  handsCanvas.style.top = `${12 - HANDS_OVERHANG}px`;
  handsCanvas.style.height = `${left.offsetHeight + HANDS_OVERHANG * 2}px`;
  return [x, y];
}

function placePeek(x, y, share) {
  peekCanvas.style.left = `${x}px`;
  peekCanvas.style.top = `${y}px`;
  peekCanvas.style.transform = `rotate(${PEEK_TILT * share}deg)`;
  peek.setPeek(share);
}

export function showCompanionState() {
  const [x, y] = peekSpot();
  companionCanvas.hidden = !companionVisible || app.interfaceHidden;
  peekCanvas.hidden = companionVisible || app.interfaceHidden;
  handsCanvas.hidden = companionVisible || app.interfaceHidden;
  if (!companionVisible) {
    placePeek(x, y, 1);
    drawHands(handsCanvas, app.companionLook, app.color);
  }
}

// Hops between the corner and the toolbar, as moveCompanion() does on Android.
export function setCompanionVisible(visible) {
  companionVisible = visible;
  savePreference("companion", visible);
  closePanel();
  const [restX, restY] = placeCompanion().map((v) => v - (PEEK_SIZE - 56) / 2);
  const [peekX, peekY] = peekSpot();
  companionCanvas.hidden = true;
  handsCanvas.hidden = true;
  peekCanvas.hidden = false;
  peek.setColor(app.color);
  peek.setMood(restingMood());
  const start = performance.now();
  const step = (now) => {
    const t = Math.min(1, (now - start) / HIDE_MS);
    const eased = t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
    const share = visible ? 1 - eased : eased;
    const hop = Math.sin(t * Math.PI) * HIDE_HOP;
    placePeek(restX + (peekX - restX) * share, restY + (peekY - restY) * share - hop, share);
    if (t < 1) {
      requestAnimationFrame(step);
    } else {
      showCompanionState();
    }
  };
  requestAnimationFrame(step);
}

// Runs after each save on the new thumbnail, as MainActivity.analyze() does.
export async function analyze(target, pixels, width, height) {
  const lightDegrees = { LEFT: 180, TOP: 270, RIGHT: 0 }[target.manifest.light] ?? null;
  const result = analyzeArtwork(pixels, width, height, lightDegrees);
  const now = { time: Date.now(), contrast: result.contrast, coverage: result.coverage, colored: result.colored };
  app.latestSnapshot = now;
  if (!app.earlierLoaded) {
    app.earlierLoaded = true;
    await app.store.saveFirstSnapshot(target, now).catch(() => {});
    const saved = await app.store.snapshot(target).catch(() => null);
    if (!saved || now.time - saved.time >= NEW_SITTING_MS) {
      await app.store.saveSnapshot(target, now).catch(() => {});
      app.earlier = saved;
    }
  }
  const matched = await matchReferences(target, pixels, width, height).catch((error) => {
    console.error(error);
    return null;
  });
  if (app.doc !== target) return;
  const note = app.earlier ? progressNote(app.earlier, now) : null;
  const cover = target.manifest.print ? coverRead(target.manifest.print, pixels, width, height) : null;
  const changed = JSON.stringify(result.tips.map((tip) => tip.text)) !== JSON.stringify((app.report?.tips || []).map((tip) => tip.text)) ||
    cover?.text !== coverNote?.text;
  coverNote = cover;
  const matchChanged = matched?.match?.summary !== app.referenceMatch?.summary;
  app.report = result;
  app.progress = note;
  app.referenceMatch = matched?.match || null;
  app.matchedFiles = matched?.files || [];
  matchedScope = matched?.scope || "NEWEST";
  matchedBoards = matched?.boards || {};
  if ((changed || matchChanged) && result.tips.length) app.unreadTips = true;
  const topic = result.tips.find((tip) => WARMUP_TOPICS.includes(tip.topic));
  if (topic) savePreference("warmupTopic", topic.topic);
  if (app.panelKey === "companion") {
    rerender();
  } else {
    setCompanionMood(restingMood());
  }
}

// Compares the artwork with the references the companion reads, as MainActivity.referenceChoice()
// and analyze() do.
async function matchReferences(target, pixels, width, height) {
  const project = target.manifest.project || "";
  const all = await app.store.references(project);
  if (!all.length) return null;
  const open = app.doc === target ? new Set(references.keys()) : new Set();
  const choice = aspectReferences(all.map((reference) => reference.name), open, await app.store.referenceNotes(project),
    await app.store.boardPurposes(project), target.manifest.followedBoards || []);
  const byName = new Map(all.map((reference) => [reference.name, reference]));
  const files = choice.names.map((name) => byName.get(name));
  const profiles = [];
  for (const reference of files) {
    const key = `${reference.name}:${reference.time}`;
    if (!referenceProfiles.has(key)) {
      const bitmap = await decodeReference(reference.file, REFERENCE_PROFILE_SIZE).catch(() => null);
      if (!bitmap) continue;
      const smallHeight = Math.max(1, Math.round(REFERENCE_PROFILE_SIZE * bitmap.height / bitmap.width));
      const surface = new OffscreenCanvas(REFERENCE_PROFILE_SIZE, smallHeight);
      const c = surface.getContext("2d");
      c.fillStyle = "#FFFFFF";
      c.fillRect(0, 0, REFERENCE_PROFILE_SIZE, smallHeight);
      c.drawImage(bitmap, 0, 0, REFERENCE_PROFILE_SIZE, smallHeight);
      bitmap.close?.();
      referenceProfiles.set(key, profileImage(c.getImageData(0, 0, REFERENCE_PROFILE_SIZE, smallHeight).data, REFERENCE_PROFILE_SIZE, smallHeight));
    }
    profiles.push(referenceProfiles.get(key));
  }
  const art = profileImage(pixels, width, height);
  const match = profiles.length === files.length ? compareWithReferences(art, profiles, choice.aspects) : compareWithReferences(art, profiles);
  return { match, files, scope: choice.scope, boards: choice.boards };
}

function mutedNotes() {
  return new Set(loadPreference("mutedNotes", []));
}

function mutedTopics() {
  return loadPreference("mutedTopics", {});
}

function muteNote(tip) {
  const topics = mutedTopics();
  topics[tip.topic] = (topics[tip.topic] || 0) + 1;
  savePreference("mutedNotes", [...mutedNotes(), tip.text]);
  savePreference("mutedTopics", topics);
  app.companionSection = 0;
  rerender();
}

let coverNote = null;

function companionTips() {
  const all = [];
  if (app.progress) all.push({ topic: "Progress", text: app.progress, why: "", marks: [], action: null });
  if (coverNote) all.push(coverNote);
  if (app.referenceMatch) {
    const match = app.referenceMatch;
    const board = matchedBoards[match.weakest]?.[0];
    all.push({
      topic: "Your references",
      text: [match.summary, match.advice, board && `From your ${board} references.`].filter(Boolean).join(" "),
      why: match.why,
      marks: match.marksCanvas
        ? [{ label: "Furthest from your reference", shape: "RING", x1: match.farthest[0], y1: match.farthest[1], x2: 0.07, y2: 0 }]
        : [],
      action: "OPEN_REFERENCE",
    });
  }
  const perspectiveNote = perspectiveLog.summary();
  if (perspectiveNote) {
    const line = perspectiveLog.driftedLine;
    all.push({
      topic: "Perspective", text: perspectiveNote, why: "A straight line counts as drifted when it's over 4° from the guide.",
      marks: line ? [{ label: "This line drifts", shape: "LINE", x1: line[0] / app.doc.width, y1: line[1] / app.doc.height, x2: line[2] / app.doc.width, y2: line[3] / app.doc.height }] : [],
      action: "OPEN_GUIDES",
    });
  }
  return withoutMuted(all.concat(app.report?.tips || []), mutedNotes(), mutedTopics());
}

function currentTip() {
  const tips = companionTips();
  return tips.length ? tips[((app.tipIndex % tips.length) + tips.length) % tips.length] : null;
}

export function companionPanel() {
  return h("div", { className: "companion-note" },
    h("button", { className: "hide-companion", ariaLabel: "Hide companion", title: "Hide companion", onClick: () => setCompanionVisible(false) }, svg("hidden")),
    companionNote());
}

const TOPIC_ICONS = {
  Palette: "palette", Values: "adjust", Light: "fx_light", Silhouette: "figure", "Your references": "references",
  "Next step": "brush", Composition: "view", Perspective: "view",
};

// What the note is about, and a dot for each note there is, with this one lit.
function noteHeader(tip, tips) {
  const current = tips.indexOf(tip);
  return h("div", { className: "note-header" },
    h("span", { className: "note-icon", innerHTML: ICONS[TOPIC_ICONS[tip.topic] || "companion"] }),
    h("span", { className: "caption" }, tip.topic),
    tips.length > 1 && h("span", { className: "note-dots", role: "img", ariaLabel: `Note ${current + 1} of ${tips.length}` },
      tips.map((_, index) => h("span", { className: index === current ? "on" : "" }))));
}

function companionNote() {
  const feedback = warmupFeedbackNote();
  if (feedback) return feedback;
  const body = h("div", { className: "column" });
  const beside = (element) => {
    element.classList.add("beside");
    return element;
  };
  const tips = companionTips();
  const tip = currentTip();
  if (!tip) {
    body.append(beside(h("div", { className: "note-text" }, "Draw a little more, then pause. I'll have a note for you.")));
  } else {
    body.append(beside(noteHeader(tip, tips)), gap(h("div", { className: "note-text" }, tip.text)));
    // What to do about the note comes first; everything else about it sits quietly below.
    const next = tips.length > 1 && smallChip("Next", false, () => {
      app.tipIndex++;
      rerender();
    });
    const chip = noteChip(tip);
    if (chip || next) body.append(gap(h("div", { className: "chips" }, chip, next)));
    body.append(gap(h("div", { className: "note-line" })));
  }
  const actions = [];
  const toggleSection = (section) => () => {
    app.companionSection = app.companionSection === section ? 0 : section;
    rerender();
  };
  if (tip?.why) actions.push(smallChip("Why", app.companionSection === 1, toggleSection(1)));
  if (app.referenceMatch) actions.push(smallChip("Match", app.companionSection === 3, toggleSection(3)));
  if (app.report?.ideas?.length) {
    actions.push(smallChip("Idea", app.companionSection === 5, () => {
      if (app.companionSection === 5) ideaIndex++;
      app.companionSection = 5;
      rerender();
    }));
  }
  actions.push(smallChip("Companion", app.companionSection === 2, toggleSection(2)));
  body.append(gap(h("div", { className: "chips wrap" }, actions)));

  if (app.companionSection === 5 && app.report?.ideas?.length) {
    const idea = app.report.ideas[ideaIndex % app.report.ideas.length];
    body.append(gap(h("div", { className: "small" }, "Idea")), h("div", { className: "note-text" }, idea.text));
    const brushKind = allBrushes().find((kind) => kind.id === idea.brushId);
    if (brushKind || idea.accentHue !== undefined) {
      body.append(gap(h("div", { className: "chips" }, mainChip("Try it", () => {
        if (brushKind) selectTool(brushKind);
        if (idea.accentHue !== undefined) {
          const [x, y] = placeCompanion();
          flashPickRing(hsvToColor([idea.accentHue, 0.7, 0.85]), x + 28, y);
        }
        closePanel();
      }))));
    }
  }
  const match = app.referenceMatch;
  if (app.companionSection === 3 && match) {
    const scope = {
      OPEN: "Compared with your open references",
      BOARDS: `Compared with: ${[...new Set(Object.values(matchedBoards).flat())].join(", ")}`,
      STARRED: "Compared with your starred references",
      NEWEST: `Compared with your ${app.matchedFiles.length} newest references`,
    }[matchedScope];
    body.append(gap(h("div", { className: "small" }, scope)));
    for (const area of match.areas) {
      body.append(gap(h("div", { className: "match-row" },
        h("div", { className: "caption match-name" }, area.name),
        h("div", { className: "match-bar", role: "progressbar", ariaLabel: `${area.name} match`, ariaValueNow: String(Math.round(area.score * 100)) },
          h("span", { style: { width: `${Math.round(area.score * 100)}%` } })))));
    }
    if (match.colors.length) {
      body.append(gap(h("div", { className: "caption" }, "Colors to try")),
        h("div", { className: "match-colors" }, match.colors.map((value) => h("button", {
          ariaLabel: "Use this color", style: { background: value },
          onClick: (event) => {
            const box = event.currentTarget.getBoundingClientRect();
            flashPickRing(value, box.left + box.width / 2, box.top);
          },
        }))));
    }
  }
  if (app.companionSection === 1 && tip) {
    body.append(gap(h("div", { className: "caption" }, tip.why)));
    if (tip.topic === "Your references" && match) {
      const closest = app.matchedFiles[match.closest];
      const pair = h("div", { className: "why-pair" });
      app.store.imageUrl(app.doc.id).then((url) => {
        if (url) pair.prepend(h("div", { className: "column" }, h("div", { className: "small" }, "Yours"), h("img", { src: url, alt: "Yours" })));
      }).catch(() => {});
      if (closest) {
        pair.append(h("div", { className: "column" }, h("div", { className: "small" }, "Closest reference"),
          h("img", { src: referencePreview(projectOf(), closest), alt: "Closest reference" })));
      }
      body.append(gap(pair));
    }
    if (app.report && (tip.topic === "Values" || tip.topic === "Silhouette")) {
      const preview = h("canvas", { className: "why-preview", width: app.report.width, height: app.report.height, ariaLabel: "Preview" });
      preview.getContext("2d").putImageData(new ImageData(tip.topic === "Values" ? app.report.values : app.report.silhouette, app.report.width, app.report.height), 0, 0);
      body.append(gap(h("div", { className: "column" }, h("div", { className: "small" }, "Preview"), preview)));
    }
  }
  if (app.companionSection === 6 && app.comparison) body.append(gap(h("div", { className: "note-text" }, app.comparison)));
  if (app.companionSection === 2) {
    const extras = [];
    if (tip) extras.push(smallChip("Not useful", false, () => muteNote(tip)));
    if (app.doc) {
      const compare = smallChip("Compare", false, () => compareVariations());
      compare.hidden = true;
      app.store.variations(app.doc.id).then((family) => { compare.hidden = family.length < 2; }).catch(() => {});
      extras.push(compare);
    }
    if (mutedNotes().size) {
      extras.push(smallChip("Bring notes back", false, () => {
        savePreference("mutedNotes", []);
        savePreference("mutedTopics", {});
        rerender();
      }));
    }
    if (extras.length) body.append(gap(h("div", { className: "chips wrap" }, extras)));
    body.append(gap(h("div", { className: "looks" }, LOOKS.map(([look, label]) => {
      const face = h("canvas", { className: "look-face" });
      const button = h("button", {
        className: look === app.companionLook ? "look on" : "look", ariaLabel: label, title: label,
        onClick: () => chooseCompanion(look),
      }, face);
      requestAnimationFrame(() => {
        const preview = new Companion(face, { look, blink: false, still: true });
        preview.setColor(app.color);
      });
      return button;
    }))));
  }
  showNoteMarks(tip?.marks || []);
  return body;
}

export let noteMarks = [];

export function showNoteMarks(marks) {
  noteMarks = marks;
  drawOverlay();
}

export function canvasToScreen(x, y) {
  const [a, b, c, d] = viewLinear();
  return [a * x + b * y + app.panX, c * x + d * y + app.panY];
}

// Book cover guides show unless turned off under Art direction.
export const printGuidesShown = () => Boolean(app.doc?.manifest?.print) && localStorage.getItem("printGuides") !== "off";

export function drawOverlay() {
  const c = overlayContext;
  c.clearRect(0, 0, overlay.width, overlay.height);
  if (printGuidesShown()) drawPrintGuides(c, app.doc.manifest.print, app.canvasWidth, app.canvasHeight, canvasToScreen, dpr * uiScale());
  if (app.opened) {
    drawCorrections(c);
    drawModel(c);
    drawPoseDots(c);
    drawFigure(c);
    drawWarp(c);
    drawCloneRing(c);
  }
  if (sizeRingShown && app.opened) {
    c.beginPath();
    c.arc(overlay.width / 2, overlay.height / 2, settingsFor(app.brush).diameter / 2 * zoom, 0, Math.PI * 2);
    c.lineWidth = 3 * dpr * uiScale();
    c.strokeStyle = "rgba(0, 0, 0, 0.43)";
    c.stroke();
    c.lineWidth = dpr * uiScale();
    c.strokeStyle = "#FFFFFF";
    c.stroke();
  }
  if (shapePreview || (app.toolGesture && isLassoKind(app.toolGesture.kind))) drawLasso();
  if (liquifyRing) {
    const [x, y, radius] = liquifyRing;
    c.beginPath();
    c.arc(x, y, radius, 0, Math.PI * 2);
    c.lineWidth = 3 * dpr * uiScale();
    c.strokeStyle = "rgba(0, 0, 0, 0.43)";
    c.stroke();
    c.lineWidth = 1 * dpr * uiScale();
    c.strokeStyle = "#FFFFFF";
    c.stroke();
  }
  if (!noteMarks.length) return;
  const place = (x, y) => canvasToScreen(x * app.canvasWidth, y * app.canvasHeight);
  c.lineCap = "round";
  for (const mark of noteMarks) {
    const shape = new Path2D();
    let anchor;
    if (mark.shape === "RING") {
      const center = place(mark.x1, mark.y1);
      const edge = place(mark.x1 + mark.x2, mark.y1);
      const radius = Math.hypot(edge[0] - center[0], edge[1] - center[1]);
      shape.arc(center[0], center[1], radius, 0, Math.PI * 2);
      anchor = [center[0], center[1] + radius];
    } else if (mark.shape === "BOX") {
      const corners = [[mark.x1, mark.y1], [mark.x2, mark.y1], [mark.x2, mark.y2], [mark.x1, mark.y2]].map(([x, y]) => place(x, y));
      shape.moveTo(...corners[0]);
      corners.slice(1).forEach((corner) => shape.lineTo(...corner));
      shape.closePath();
      anchor = [(corners[2][0] + corners[3][0]) / 2, (corners[2][1] + corners[3][1]) / 2];
    } else {
      const start = place(mark.x1, mark.y1);
      const end = place(mark.x2, mark.y2);
      shape.moveTo(...start);
      shape.lineTo(...end);
      anchor = [(start[0] + end[0]) / 2, (start[1] + end[1]) / 2];
    }
    c.lineWidth = 4 * dpr * uiScale();
    c.strokeStyle = "rgba(0, 0, 0, 0.35)";
    c.stroke(shape);
    c.lineWidth = 2 * dpr * uiScale();
    c.strokeStyle = "#FFFFFF";
    c.stroke(shape);
    drawMarkLabel(c, mark.label, anchor[0], anchor[1] + 8 * dpr * uiScale());
  }
}

function drawMarkLabel(c, label, x, y) {
  const unit = dpr * uiScale();
  c.font = `${12 * unit}px Roboto, "Segoe UI", system-ui, sans-serif`;
  const padding = 8 * unit;
  const width = c.measureText(label).width + padding * 2;
  const height = 24 * unit;
  const edge = 72 * unit;
  const left = Math.min(Math.max(edge, x - width / 2), Math.max(edge, overlay.width - width - edge));
  const top = Math.min(Math.max(edge, y), Math.max(edge, overlay.height - height));
  c.fillStyle = "#2C2C2A";
  c.beginPath();
  c.roundRect(left, top, width, height, height / 2);
  c.fill();
  c.fillStyle = TEXT_COLOR;
  c.textBaseline = "middle";
  c.fillText(label, left + padding, top + height / 2);
}

// A loupe ring at a spot: the new color on top and the previous one below, for a moment.
function flashPickRing(next, x, y) {
  const previous = app.color;
  const ring = h("canvas", { className: "pick-ring", width: 96 * pixelRatio(), height: 96 * pixelRatio() });
  ring.style.left = `${x - 48}px`;
  ring.style.top = `${y - 96}px`;
  const c = ring.getContext("2d");
  const size = ring.width;
  const thickness = size * 0.16;
  const radius = size / 2 - thickness / 2 - 2;
  c.lineWidth = thickness + 4;
  c.strokeStyle = "#FFFFFF";
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI * 2);
  c.stroke();
  c.lineWidth = thickness;
  c.strokeStyle = next;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, Math.PI, Math.PI * 2);
  c.stroke();
  c.strokeStyle = previous;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI);
  c.stroke();
  studioView.append(ring);
  setColor(next);
  rememberColor();
  setTimeout(() => ring.remove(), 700);
}

// Places the bubble beside the companion, with a tail pointing at it.
export function placeBubble() {
  const [x, y] = placeCompanion();
  const size = 56;
  const width = panel.offsetWidth;
  const height = panel.offsetHeight;
  const right = x + size + 2;
  const tailLeft = right + width <= viewWidth();
  const left = tailLeft ? right : Math.max(0, x - 2 - width);
  const top = Math.min(Math.max(0, y + size / 2 - height / 2), Math.max(0, viewHeight() - height));
  panel.style.left = `${left}px`;
  panel.style.top = `${top}px`;
  panel.classList.toggle("tail-left", tailLeft);
  panel.classList.toggle("tail-right", !tailLeft);
  const tailY = Math.min(Math.max(16 + BUBBLE_TAIL, y + 28 - top), height - 16 - BUBBLE_TAIL);
  panel.style.setProperty("--tail-y", `${tailY}px`);
}
