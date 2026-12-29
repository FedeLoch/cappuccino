// Animation, GIFs, and videos.

import { tr } from "../i18n.js";
import { Companion } from "../companion.js";
import { choiceSheet, h } from "../ui.js";
import { THUMBNAIL_WIDTH, thumbnailHeight } from "../storage.js";
import { animationBar, engine } from "../app.js";
import { markUnsaved, save } from "./artworks.js";
import { safeName } from "./exports.js";
import {
  addLayer, applyLayerProperties, layers, refreshLayers, selectLayer, syncLayers,
} from "./layers.js";
import { say } from "./panels.js";
import { TEXT_COLOR, app, loadPreference, savePreference } from "./state.js";
import { unpremultipliedImage } from "./stickers.js";

const ONION_SHARE = 0.25;
const ANIMATION_SPEEDS = [4, 8, 12, 24];
const ANIMATION_SIDE = 1280;
const ANIMATION_SECONDS = 6;
let onionSkin = true;
let playingFrame = -1;
let playTimer = 0;

// How much of each frame shows: the current one fully, the depth frames on each side faintly with
// onion skin, fainter the farther they are. As Animation.kt.
function frameShares(count, current, onion, depth = 1, share = ONION_SHARE) {
  return Array.from({ length: count }, (_, index) => {
    const apart = Math.abs(index - current);
    if (index === current) return 1;
    if (onion && apart <= depth) return share * (depth - apart + 1) / depth;
    return 0;
  });
}

const ONION_DEPTHS = [1, 2, 3];
const ONION_STRENGTHS = [0.15, 0.25, 0.4];
const MOST_HOLD = 4;
const PLAY_MODES = [["LOOP", "Loop"], ["PING_PONG", "Ping-pong"], ["ONCE", "Once"]];
const playMode = () => app.doc?.manifest.playMode || "LOOP";

// The frames in the order one pass plays them, each repeated as long as it holds.
function playOrder(holds, mode) {
  const forward = holds.map((_, i) => i);
  const frames = mode === "PING_PONG" && holds.length > 2 ? [...forward, ...forward.slice(1, -1).reverse()] : forward;
  return frames.flatMap((frame) => Array(Math.min(MOST_HOLD, Math.max(1, holds[frame] || 1))).fill(frame));
}

function animationTimeline(holds, mode, loops) {
  const pass = playOrder(holds, mode);
  return Array.from({ length: mode === "ONCE" ? 1 : loops }, () => pass).flat();
}

export function animationShare(layer) {
  if (!app.doc?.manifest.animation) return 1;
  const list = layers();
  const current = playingFrame >= 0 ? playingFrame : list.findIndex((it) => it.id === app.doc.manifest.activeLayer);
  return frameShares(list.length, current, onionSkin && playingFrame < 0,
    loadPreference("onionDepth", 1), loadPreference("onionStrength", ONION_SHARE))[list.indexOf(layer)] ?? 1;
}

export function setAnimation(on) {
  stopPlaying();
  app.doc.manifest.animation = on;
  app.doc.manifest.fps ||= 8;
  markUnsaved();
  syncLayers(false);
  if (on) say("Each layer is a frame now. Add frames with +, and the frames beside this one show faintly.", true);
  refreshAnimationBar();
}

export function refreshAnimationBar() {
  const on = !!app.doc?.manifest.animation && !app.interfaceHidden;
  animationBar.hidden = !on;
  if (!on) return;
  const list = layers();
  const current = playingFrame >= 0 ? playingFrame : list.findIndex((it) => it.id === app.doc.manifest.activeLayer);
  animationBar.replaceChildren(h("div", { className: "pill-bar scroll-bar" },
    h("button", { className: playingFrame >= 0 ? "chip-dark on" : "chip-dark", onClick: () => togglePlaying() }, playingFrame >= 0 ? "Stop" : "Play"),
    ...list.map((layer, index) => h("button", {
      className: index === current ? "chip frame-chip on" : "chip frame-chip",
      style: (layer.hold || 1) > 1 ? "min-width: 44px" : "",
      onClick: () => {
        stopPlaying();
        selectLayer(layer);
        syncLayers(false);
        refreshLayers();
        refreshAnimationBar();
      },
    }, (layer.hold || 1) > 1 ? `${index + 1}·${layer.hold}` : String(index + 1))),
    h("button", { className: "chip frame-chip", onClick: () => { addLayer(); refreshAnimationBar(); } }, "+"),
    h("button", {
      className: onionSkin ? "chip-dark on" : "chip-dark",
      onClick: () => {
        onionSkin = !onionSkin;
        syncLayers(false);
        refreshAnimationBar();
      },
    }, "Onion skin"),
    onionSkin && h("button", {
      className: "chip-dark", ariaLabel: "Frames onion skin shows",
      onClick: () => {
        const depth = loadPreference("onionDepth", 1);
        savePreference("onionDepth", ONION_DEPTHS[(ONION_DEPTHS.indexOf(depth) + 1) % ONION_DEPTHS.length]);
        syncLayers(false);
        refreshAnimationBar();
      },
    }, `±${loadPreference("onionDepth", 1)}`),
    onionSkin && h("button", {
      className: "chip-dark", ariaLabel: "Onion skin strength",
      onClick: () => {
        const at = ONION_STRENGTHS.findIndex((it) => Math.abs(it - loadPreference("onionStrength", ONION_SHARE)) < 0.01);
        savePreference("onionStrength", ONION_STRENGTHS[(Math.max(0, at) + 1) % ONION_STRENGTHS.length]);
        syncLayers(false);
        refreshAnimationBar();
      },
    }, `${Math.round(loadPreference("onionStrength", ONION_SHARE) * 100)}%`),
    list[current] && h("button", {
      className: (list[current].hold || 1) > 1 ? "chip-dark on" : "chip-dark", ariaLabel: "How long this frame stays",
      onClick: () => {
        list[current].hold = (list[current].hold || 1) % MOST_HOLD + 1;
        markUnsaved();
        refreshAnimationBar();
      },
    }, tr("Hold ×%1", list[current].hold || 1)),
    h("button", {
      className: "chip-dark",
      onClick: () => {
        const at = PLAY_MODES.findIndex(([key]) => key === playMode());
        app.doc.manifest.playMode = PLAY_MODES[(at + 1) % PLAY_MODES.length][0];
        markUnsaved();
        refreshAnimationBar();
      },
    }, PLAY_MODES.find(([key]) => key === playMode())[1]),
    h("button", {
      className: "chip-dark",
      onClick: () => {
        const at = ANIMATION_SPEEDS.indexOf(app.doc.manifest.fps);
        app.doc.manifest.fps = ANIMATION_SPEEDS[(at + 1) % ANIMATION_SPEEDS.length];
        markUnsaved();
        if (playingFrame >= 0) {
          stopPlaying();
          togglePlaying();
        }
        refreshAnimationBar();
      },
    }, `${app.doc.manifest.fps} fps`),
    h("button", { className: "chip-dark", onClick: () => exportAnimation(false) }, "Video"),
    h("button", { className: "chip-dark", onClick: () => exportAnimation(true) }, "GIF")));
}

function togglePlaying() {
  if (playingFrame >= 0) {
    stopPlaying();
    syncLayers(false);
    refreshAnimationBar();
    return;
  }
  if (layers().length < 2) {
    say("Add a second frame to make an animation");
    return;
  }
  playingFrame = Math.max(0, layers().findIndex((it) => it.id === app.doc.manifest.activeLayer));
  let step = Math.max(0, playOrder(layers().map((it) => it.hold || 1), playMode()).indexOf(playingFrame));
  playTimer = setInterval(() => {
    const order = playOrder(layers().map((it) => it.hold || 1), playMode());
    step += 1;
    if (step >= order.length) {
      if (playMode() === "ONCE") {
        stopPlaying();
        syncLayers(false);
        refreshAnimationBar();
        return;
      }
      step = 0;
    }
    playingFrame = order[step] ?? 0;
    syncLayers(false);
  }, 1000 / app.doc.manifest.fps);
  refreshAnimationBar();
}

export function stopPlaying() {
  playingFrame = -1;
  clearInterval(playTimer);
}

// Renders each frame alone, then plays them a few times in a video.
async function exportAnimation(gif) {
  stopPlaying();
  const list = layers();
  if (list.length < 2) {
    say("Add a second frame to make an animation");
    return;
  }
  const scale = Math.min(1, ANIMATION_SIDE / Math.max(app.doc.width, app.doc.height));
  const width = Math.floor(app.doc.width * scale) & ~1;
  const height = Math.floor(app.doc.height * scale) & ~1;
  const fps = app.doc.manifest.fps || 8;
  say("Exporting animation");
  const frames = [];
  const size = width * height * 4;
  const pointer = engine._malloc(size);
  for (let frame = 0; frame < list.length; frame++) {
    const shares = frameShares(list.length, frame, false);
    list.forEach((layer, index) => applyLayerProperties(layer, shares[index]));
    engine._cap_read_composite(width, height, pointer);
    frames.push(unpremultipliedImage(engine.HEAPU8.slice(pointer, pointer + size), width, height));
  }
  engine._free(pointer);
  syncLayers(false);
  const holds = list.map((it) => it.hold || 1);
  if (gif) {
    // Frames that hold become one longer frame, so the file stays small.
    const runs = [];
    for (const frame of animationTimeline(holds, playMode(), 1)) {
      if (runs.length && runs[runs.length - 1][0] === frame) runs[runs.length - 1][1] += 1;
      else runs.push([frame, 1]);
    }
    try {
      const bytes = encodeGif(runs.map(([frame]) => frames[frame].getContext("2d").getImageData(0, 0, width, height).data), width, height,
        runs.map(([, count]) => Math.round(count * 100 / fps)), playMode() !== "ONCE");
      const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} animation.gif`, new Blob([bytes], { type: "image/gif" }));
      say(`Saved to ${where}`, true);
    } catch (error) {
      console.error(error);
      say("Couldn't export this animation", true);
    }
    return;
  }
  const pass = playOrder(holds, playMode()).length;
  const loops = Math.max(1, Math.ceil(ANIMATION_SECONDS * fps / pass));
  const timeline = animationTimeline(holds, playMode(), loops);
  try {
    const video = await encodeVideo(frames, width, height, timeline, fps);
    const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} animation.${video.extension}`, video.blob);
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this animation", true);
  }
}

function encodeGif(frames, width, height, delays, loop) {
  const count = new Uint32Array(1 << 15);
  const sums = new Float64Array((1 << 15) * 3);
  const key = (data, i) => ((data[i] >> 3) << 10) | ((data[i + 1] >> 3) << 5) | (data[i + 2] >> 3);
  for (const data of frames) {
    const step = Math.max(1, Math.floor(data.length / 4 / 200000));
    for (let p = 0; p < data.length / 4; p += step) {
      const i = p * 4;
      const k = key(data, i);
      count[k]++;
      sums[k * 3] += data[i];
      sums[k * 3 + 1] += data[i + 1];
      sums[k * 3 + 2] += data[i + 2];
    }
  }
  const used = [];
  for (let k = 0; k < count.length; k++) if (count[k]) used.push(k);
  used.sort((a, b) => count[b] - count[a]);
  const palette = used.slice(0, 256).map((k) => [0, 1, 2].map((c) => Math.floor(sums[k * 3 + c] / count[k])));
  const lookup = new Int16Array(1 << 15).fill(-1);
  const nearest = (r, g, b) => {
    let best = 0;
    let bestDistance = Infinity;
    palette.forEach(([pr, pg, pb], i) => {
      const distance = 2 * (r - pr) ** 2 + 4 * (g - pg) ** 2 + 3 * (b - pb) ** 2;
      if (distance < bestDistance) {
        bestDistance = distance;
        best = i;
      }
    });
    return best;
  };
  const out = [];
  const short = (v) => out.push(v & 255, (v >> 8) & 255);
  out.push(...new TextEncoder().encode("GIF89a"));
  short(width);
  short(height);
  out.push(0xF7, 0, 0);
  for (let i = 0; i < 256; i++) out.push(...(palette[i] || [0, 0, 0]));
  if (loop) out.push(0x21, 0xFF, 11, ...new TextEncoder().encode("NETSCAPE2.0"), 3, 1, 0, 0, 0);
  frames.forEach((data, frame) => {
    out.push(0x21, 0xF9, 4, 0);
    short(Math.max(2, delays[frame]));
    out.push(0, 0, 0x2C);
    short(0);
    short(0);
    short(width);
    short(height);
    out.push(0, 8);
    const indices = new Uint8Array(width * height);
    for (let p = 0; p < indices.length; p++) {
      const k = key(data, p * 4);
      if (lookup[k] < 0) lookup[k] = nearest(data[p * 4], data[p * 4 + 1], data[p * 4 + 2]);
      indices[p] = lookup[k];
    }
    const packed = gifLzw(indices);
    for (let at = 0; at < packed.length; at += 255) {
      const size = Math.min(255, packed.length - at);
      out.push(size);
      for (let i = 0; i < size; i++) out.push(packed[at + i]);
    }
    out.push(0);
  });
  out.push(0x3B);
  return new Uint8Array(out);
}

function gifLzw(indices) {
  const data = [];
  let bits = 0, bitCount = 0, codeSize = 9, next = 258;
  const put = (code) => {
    bits |= code << bitCount;
    bitCount += codeSize;
    while (bitCount >= 8) {
      data.push(bits & 255);
      bits >>>= 8;
      bitCount -= 8;
    }
  };
  const table = new Map();
  put(256);
  let prefix = indices[0];
  for (let i = 1; i < indices.length; i++) {
    const symbol = indices[i];
    const k = prefix * 256 + symbol;
    const found = table.get(k);
    if (found !== undefined) {
      prefix = found;
      continue;
    }
    put(prefix);
    if (next < 4096) {
      table.set(k, next++);
      if (next > (1 << codeSize) && codeSize < 12) codeSize++;
    } else {
      put(256);
      table.clear();
      next = 258;
      codeSize = 9;
    }
    prefix = symbol;
  }
  put(prefix);
  put(257);
  if (bitCount > 0) data.push(bits & 255);
  return data;
}

const TIMELAPSE_RATE = 15;
const HOLD_LAST_FRAMES = 45;
const OUTRO_DELAY_FRAMES = 5;
const OUTRO_POP_FRAMES = 8;
const OUTRO_HEIGHT = 0.11;
const OUTRO_MARGIN = 0.035;

// Picks evenly spread frames for a video of seconds, or keeps them all, then holds the last one.
function timelapseTimeline(count, seconds) {
  if (!count) return [];
  const wanted = seconds ? Math.min(seconds * TIMELAPSE_RATE, count) : count;
  const picked = Array.from({ length: wanted }, (_, i) => (wanted === 1 ? count - 1 : Math.floor(i * (count - 1) / (wanted - 1))));
  return [...picked, ...Array(HOLD_LAST_FRAMES).fill(count - 1)];
}

// Plays frames in the order of the timeline into a video. Browsers record in real time, so a
// video takes as long to export as it runs.
async function encodeVideo(frames, width, height, timeline, frameRate, outro = null) {
  const surface = h("canvas", { width, height });
  const c = surface.getContext("2d");
  const types = ["video/mp4;codecs=avc1", "video/mp4", "video/webm;codecs=vp9", "video/webm"];
  const type = types.find((it) => window.MediaRecorder?.isTypeSupported(it));
  if (!type) throw new Error("This browser can't record video");
  const stream = surface.captureStream(0);
  const track = stream.getVideoTracks()[0];
  const recorder = new MediaRecorder(stream, { mimeType: type, videoBitsPerSecond: 3_000_000 });
  const chunks = [];
  recorder.ondataavailable = (event) => { if (event.data.size) chunks.push(event.data); };
  const stopped = new Promise((resolve) => { recorder.onstop = resolve; });
  recorder.start();
  const step = 1000 / frameRate;
  const start = performance.now();
  for (const [position, index] of timeline.entries()) {
    c.fillStyle = "#FFFFFF";
    c.fillRect(0, 0, width, height);
    c.drawImage(frames[index], 0, 0, width, height);
    if (outro && position >= outro.start) outro.draw(c, width, height, position - outro.start);
    track.requestFrame();
    const wait = start + (position + 1) * step - performance.now();
    if (wait > 0) await new Promise((resolve) => setTimeout(resolve, wait));
  }
  recorder.stop();
  await stopped;
  return { blob: new Blob(chunks, { type: type.split(";")[0] }), extension: type.startsWith("video/mp4") ? "mp4" : "webm" };
}

// A small dark note in the corner, like the app's own, that grows in with a little bounce.
function timelapseOutro(start) {
  const face = new OffscreenCanvas(128, 128);
  const signature = "Made with Cappuccino";
  return {
    start,
    draw(c, width, height, frame) {
      const t = (frame + 1) / OUTRO_POP_FRAMES;
      const pop = t >= 1 ? 1 : 1 + 2.7 * (t - 1) ** 3 + 1.7 * (t - 1) ** 2;
      const tall = Math.min(width, height) * OUTRO_HEIGHT;
      c.save();
      c.font = `${tall * 0.32}px Roboto, "Segoe UI", system-ui, sans-serif`;
      const wide = tall * 1.05 + c.measureText(signature).width + tall * 0.4;
      const margin = Math.min(width, height) * OUTRO_MARGIN;
      const right = width - margin;
      const bottom = height - margin;
      const left = right - wide;
      const top = bottom - tall;
      c.translate(right, bottom);
      c.scale(pop, pop);
      c.translate(-right, -bottom);
      c.fillStyle = "#3A291F";
      c.beginPath();
      c.roundRect(left, top, wide, tall, tall / 2);
      c.fill();
      const size = Math.floor(tall * 0.9);
      const pal = new Companion(face, { look: app.companionLook, blink: false, still: true });
      pal.motionTime = frame / TIMELAPSE_RATE;
      pal.setColor(app.color);
      c.drawImage(face, left + tall * 0.12, top + (tall - size) / 2, size, size);
      c.fillStyle = TEXT_COLOR;
      c.textBaseline = "middle";
      c.fillText(signature, left + tall * 1.05, top + tall / 2);
      c.restore();
    },
  };
}

export function askTimelapseLength() {
  choiceSheet("Time-lapse length", [
    ...[15, 30, 60].map((seconds) => ({ label: `${seconds} seconds`, run: () => exportTimelapse(seconds) })),
    { label: "Every saved moment", run: () => exportTimelapse(null) },
  ]);
}

async function exportTimelapse(seconds) {
  await save(false);
  const files = await app.store.timelapseFrames(app.doc).catch(() => []);
  if (files.length < 2) {
    say("Draw a little more to build a time-lapse");
    return;
  }
  say("Exporting time-lapse");
  try {
    const frames = [];
    for (const file of files) frames.push(await createImageBitmap(file));
    const width = THUMBNAIL_WIDTH * 2;
    const height = thumbnailHeight(app.doc.width, app.doc.height) * 2 & ~1;
    const timeline = timelapseTimeline(frames.length, seconds);
    const outro = timelapseOutro(timeline.length - HOLD_LAST_FRAMES + OUTRO_DELAY_FRAMES);
    const video = await encodeVideo(frames, width, height, timeline, TIMELAPSE_RATE, outro);
    const where = await app.store.saveExport(`${safeName(app.doc.manifest.name)} time-lapse.${video.extension}`, video.blob);
    say(`Saved to ${where}`, true);
  } catch (error) {
    console.error(error);
    say("Couldn't export this time-lapse", true);
  }
}
