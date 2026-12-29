// Choosing, picking, and saving colors.

import { confirmSheet, h, pixelRatio, toUi, uiScale } from "../ui.js";
import { extractPalette } from "../references.js";
import {
  LIGHT_MOODS, LIGHT_STEPS, fromOklch, lightBall, lightSteps, mixGrid, mostChroma, toOklch,
} from "../pigment.js";
import { THUMBNAIL_WIDTH, thumbnailHeight } from "../storage.js";
import { engine, recentColors, references } from "../app.js";
import { rememberColor, setColor } from "./bars.js";
import { readComposite } from "./exports.js";
import { gap, rerender, say, segmented, smallChip, toolSlider } from "./panels.js";
import { referencePalette } from "./references.js";
import { STARTER_PALETTES, app, savePreference, studioView } from "./state.js";
import { hexToRgb } from "./strokes.js";
import { dpr, toCanvasX, toCanvasY } from "./view.js";

let pickerMode = 0;  // 0 RGB, 1 by eye, 2 CMYK.
let mixerColors = null;
let lightBase = null;
let lightMood = 0;
let inks = null;  // The last ink amounts set with the CMYK sliders.
const BLACK_INK = 0.13;
const DULLER_BY = 0.14;
const INKS = [
  [1, 1, 1], [0, 0.68, 0.94], [0.93, 0, 0.55], [0.18, 0.19, 0.57],
  [1, 0.95, 0], [0, 0.65, 0.32], [0.93, 0.11, 0.14], [0.23, 0.21, 0.21],
];
const mix = (a, b, t) => a + (b - a) * t;

function toCmyk(hex) {
  const [red, green, blue] = hexToRgb(hex);
  const black = 1 - Math.max(red, green, blue);
  if (black >= 1) return [0, 0, 0, 1];
  const left = 1 - black;
  return [(1 - red - black) / left, (1 - green - black) / left, (1 - blue - black) / left, black];
}

function inkColor([cyan, magenta, yellow, black]) {
  const channel = (index) => {
    const noYellow = mix(mix(INKS[0][index], INKS[1][index], cyan), mix(INKS[2][index], INKS[3][index], cyan), magenta);
    const withYellow = mix(mix(INKS[4][index], INKS[5][index], cyan), mix(INKS[6][index], INKS[7][index], cyan), magenta);
    return Math.min(255, Math.max(0, Math.round(mix(noYellow, withYellow, yellow) * mix(1, BLACK_INK, black) * 255)));
  };
  return `#${[0, 1, 2].map((index) => channel(index).toString(16).padStart(2, "0")).join("").toUpperCase()}`;
}

const printedColor = (hex) => inkColor(toCmyk(hex));

// True when a color will look clearly different once printed.
export function printsDuller(hex) {
  const before = hexToRgb(hex);
  const after = hexToRgb(printedColor(hex));
  return Math.max(...before.map((value, index) => Math.abs(value - after[index]))) > DULLER_BY;
}

export function colorToHsv(hex) {
  const [r, g, b] = hexToRgb(hex);
  const max = Math.max(r, g, b);
  const min = Math.min(r, g, b);
  const delta = max - min;
  let hue = 0;
  if (delta > 0) {
    if (max === r) hue = ((g - b) / delta) % 6;
    else if (max === g) hue = (b - r) / delta + 2;
    else hue = (r - g) / delta + 4;
    hue *= 60;
    if (hue < 0) hue += 360;
  }
  return [hue, max === 0 ? 0 : delta / max, max];
}

export function hsvToColor([hue, saturation, value]) {
  const chroma = value * saturation;
  const part = chroma * (1 - Math.abs(((hue / 60) % 2) - 1));
  const sector = Math.floor(hue / 60) % 6;
  const [r, g, b] = [
    [chroma, part, 0], [part, chroma, 0], [0, chroma, part],
    [0, part, chroma], [part, 0, chroma], [chroma, 0, part],
  ][sector].map((channel) => Math.round((channel + value - chroma) * 255));
  return `#${((1 << 24) | (r << 16) | (g << 8) | b).toString(16).slice(1).toUpperCase()}`;
}

export function luminance(hex) {
  const linear = (s) => (s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4));
  const [r, g, b] = hexToRgb(hex);
  return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
}

function rotateHue(hsv, degrees) {
  return hsvToColor([(hsv[0] + degrees + 360) % 360, hsv[1], hsv[2]]);
}

function harmoniesFor(base) {
  const hsv = colorToHsv(base);
  return [
    ["Complementary", [base, rotateHue(hsv, 180)]],
    ["Analogous", [rotateHue(hsv, -30), base, rotateHue(hsv, 30)]],
    ["Split complementary", [base, rotateHue(hsv, 150), rotateHue(hsv, 210)]],
    ["Triadic", [base, rotateHue(hsv, 120), rotateHue(hsv, 240)]],
  ];
}

function valueScale(base, steps = 7) {
  const hsv = colorToHsv(base);
  return Array.from({ length: steps }, (_, step) => {
    const t = (step + 1) / (steps + 1);
    return hsvToColor([hsv[0], hsv[1] * (1 - t * 0.6), t]);
  });
}

function swatchRow(colors, short = false) {
  return h("div", { className: short ? "swatches short" : "swatches" }, colors.map((value) =>
    h("button", {
      ariaLabel: "Color swatch",
      style: { background: value },
      onClick: () => {
        setColor(value);
        rerender();
      },
    })));
}

export function colorPanel() {
  const body = h("div", { className: "column" },
    segmented(["Picker", "Mixer", "Light", "Harmony", "Palettes"], app.colorTab, (index) => {
      lightBase = app.color;
      app.colorTab = index;
      rerender();
    }));
  if (app.colorTab === 0) {
    const current = h("span", { className: "swatch", style: { background: app.color } });
    const hex = h("span", { className: "hex" }, app.color);
    const printed = h("span", { className: "printed" });
    const printNote = h("div", { className: "print-note" }, printed,
      h("span", { className: "small grow" }, "Prints duller"),
      smallChip("Use this", false, () => {
        setColor(printedColor(app.color));
        rerender();
      }));
    const show = (value) => {
      current.style.background = value;
      hex.textContent = value;
      printed.style.background = printedColor(value);
      printNote.style.visibility = printsDuller(value) ? "visible" : "hidden";
    };
    body.append(gap(h("div", { className: "compare" },
      h("button", {
        className: "swatch", ariaLabel: "Previous color", style: { background: app.colorBeforePanel },
        onClick: () => {
          setColor(app.colorBeforePanel);
          rerender();
        },
      }),
      current, hex)));
    body.append(gap(segmented(["RGB", "By eye", "CMYK"], pickerMode, (index) => {
      pickerMode = index;
      rerender();
    })));
    if (pickerMode === 2) {
      const amounts = inks && inkColor(inks) === app.color ? inks : toCmyk(app.color);
      inks = amounts;
      ["Cyan", "Magenta", "Yellow", "Black"].forEach((name, index) => {
        body.append(toolSlider(name, Math.round(amounts[index] * 100), (value) => {
          amounts[index] = value / 100;
          const next = inkColor(amounts);
          setColor(next);
          show(next);
        }));
      });
    } else {
      const picker = pickerMode === 1 ? lightnessPicker : colorPicker;
      body.append(gap(picker((value) => {
        setColor(value);
        show(value);
      })));
      if (pickerMode === 1) body.append(gap(h("div", { className: "small" }, "Every color on a row looks equally light.")));
      body.append(gap(printNote));
      show(app.color);
    }
    body.append(gap(h("div", { className: "caption" }, "Values of this hue")), swatchRow(valueScale(app.color)));
    if (recentColors.length > 0) {
      body.append(gap(h("div", { className: "caption" }, "Recent")), swatchRow(recentColors, true));
    }
  } else if (app.colorTab === 1) {
    body.append(...colorMixer());
  } else if (app.colorTab === 2) {
    body.append(...colorInLight());
  } else if (app.colorTab === 3) {
    for (const [name, colors] of harmoniesFor(app.color)) {
      body.append(gap(h("div", { className: "caption" }, name)), swatchRow(colors));
    }
  } else {
    body.append(gap(h("div", { className: "wrap-row" },
      smallChip("From artwork", false, paletteFromArtwork),
      smallChip("From reference", false, () => {
        const reference = [...references.values()].pop();
        if (reference) referencePalette(reference);
        else say("Open a reference first");
      }),
      smallChip("Save recent", false, async () => {
        if (recentColors.length < 2) return say("Use at least two colors first");
        await app.store.addPalette("Recent colors", [...recentColors]);
        app.savedPalettes = await app.store.palettes();
        rerender();
      }))));
    for (const palette of app.savedPalettes) {
      const row = swatchRow(palette.colors);
      row.addEventListener("contextmenu", (event) => {
        event.preventDefault();
        confirmSheet(`Delete ${palette.name}?`, null, async () => {
          await app.store.deletePalette(palette.id);
          app.savedPalettes = await app.store.palettes();
          rerender();
        });
      });
      holdToRun(row, () => row.dispatchEvent(new MouseEvent("contextmenu", { cancelable: true })));
      body.append(gap(h("div", { className: "caption" }, palette.name)), row);
    }
    for (const [name, colors] of STARTER_PALETTES) {
      body.append(gap(h("div", { className: "caption" }, name)), swatchRow(colors));
    }
  }
  body.append(
    gap(h("div", { className: "small" }, "Eyedropper picks from")),
    segmented(["Everything", "This layer"], app.pickFromLayer ? 1 : 0, (index) => {
      app.pickFromLayer = index === 1;
      savePreference("pickFromLayer", app.pickFromLayer);
      rerender();
    }));
  return body;
}

// Two paints and everything between them, mixed as pigment, with tints above and shades below.
function colorMixer() {
  mixerColors ||= [app.color, recentColors.find((value) => value !== app.color) || "#F2C230"];
  const paint = (index) => h("button", {
    className: "paint", ariaLabel: "Put your color here", title: "Put your color here", style: { background: mixerColors[index] },
    onClick: () => {
      mixerColors[index] = app.color;
      rerender();
    },
  });
  return [
    gap(h("div", { className: "row" }, paint(0), h("span", { className: "grow" }), paint(1))),
    ...mixGrid(...mixerColors).map((row, index) => {
      const swatches = swatchRow(row, index !== 1);
      if (index === 1) swatches.classList.add("tall");
      return gap(swatches);
    }),
    gap(h("div", { className: "small" },
      "These mix like paint: blue and yellow make green. Tap a circle to put your color in it, and a square to use it.")),
  ];
}

const LIGHT_BALL_SIZE = 176;

// Your color lit: its highlight, light, halftone, and shadows under six kinds of light.
function colorInLight() {
  lightBase ||= app.color;
  const mood = LIGHT_MOODS[lightMood];
  const steps = lightSteps(lightBase, mood);
  const ball = h("canvas", { className: "light-ball", width: LIGHT_BALL_SIZE, height: LIGHT_BALL_SIZE, role: "img", ariaLabel: "A ball of your color in this light" });
  ball.getContext("2d").putImageData(lightBall(lightBase, mood, LIGHT_BALL_SIZE), 0, 0);
  return [
    gap(h("div", { className: "chip-grid" }, LIGHT_MOODS.map(({ name }, index) => smallChip(name, index === lightMood, () => {
      lightMood = index;
      rerender();
    })))),
    gap(h("div", { className: "row light-study" }, ball, h("div", { className: "column grow" }, steps.map((value, index) =>
      h("button", {
        className: value === app.color ? "light-step on" : "light-step", ariaLabel: LIGHT_STEPS[index],
        onClick: () => {
          setColor(value);
          rerender();
        },
      }, h("span", { className: "tone", style: { background: value } }), h("span", {}, LIGHT_STEPS[index])))))),
    gap(h("div", { className: "small" }, mood.about)),
    gap(h("div", { className: "wrap-row" },
      smallChip("Light my color", false, () => {
        lightBase = app.color;
        rerender();
      }),
      smallChip("Save as palette", false, async () => {
        await app.store.addPalette(mood.name, [lightBase, ...steps]);
        app.savedPalettes = await app.store.palettes();
        say("Saved in Palettes");
      }))),
  ];
}

// Calls run after a half-second hold, like a long press on Android.
function holdToRun(element, run) {
  let timer = 0;
  element.addEventListener("pointerdown", () => {
    timer = setTimeout(run, 500);
  });
  for (const type of ["pointerup", "pointerleave", "pointercancel"]) element.addEventListener(type, () => clearTimeout(timer));
}

// A saturation and value square above a hue bar.
function colorPicker(pick) {
  const hsv = colorToHsv(app.color);
  const element = h("canvas", { ariaLabel: "Color picker" });
  const holder = h("div", { className: "picker" }, element);
  const barHeight = 28;
  const gapHeight = 12;
  let draggingHue = false;
  const draw = () => {
    const width = holder.clientWidth;
    const height = holder.clientHeight;
    if (!width) return;
    element.width = width * pixelRatio();
    element.height = height * pixelRatio();
    const c = element.getContext("2d");
    c.scale(pixelRatio(), pixelRatio());
    const square = height - barHeight - gapHeight;
    let gradient = c.createLinearGradient(0, 0, width, 0);
    gradient.addColorStop(0, "#FFFFFF");
    gradient.addColorStop(1, hsvToColor([hsv[0], 1, 1]));
    c.fillStyle = gradient;
    c.fillRect(0, 0, width, square);
    gradient = c.createLinearGradient(0, 0, 0, square);
    gradient.addColorStop(0, "rgba(0,0,0,0)");
    gradient.addColorStop(1, "#000000");
    c.fillStyle = gradient;
    c.fillRect(0, 0, width, square);
    gradient = c.createLinearGradient(0, 0, width, 0);
    for (let n = 0; n <= 6; n++) gradient.addColorStop(n / 6, hsvToColor([(n * 60) % 360, 1, 1]));
    c.fillStyle = gradient;
    c.fillRect(0, height - barHeight, width, barHeight);
    c.strokeStyle = "#FFFFFF";
    c.lineWidth = 2;
    c.beginPath();
    c.arc(hsv[1] * width, (1 - hsv[2]) * square, gapHeight * 0.7, 0, Math.PI * 2);
    c.stroke();
    c.beginPath();
    c.arc(hsv[0] / 360 * width, height - barHeight / 2, gapHeight * 0.7, 0, Math.PI * 2);
    c.stroke();
  };
  const move = (event) => {
    const box = holder.getBoundingClientRect();
    const square = box.height - (barHeight + gapHeight) * uiScale();
    const x = Math.min(1, Math.max(0, (event.clientX - box.left) / box.width));
    if (draggingHue) {
      hsv[0] = x * 359.9;
    } else {
      hsv[1] = x;
      hsv[2] = 1 - Math.min(1, Math.max(0, (event.clientY - box.top) / square));
    }
    draw();
    pick(hsvToColor(hsv));
  };
  holder.addEventListener("pointerdown", (event) => {
    holder.setPointerCapture(event.pointerId);
    const box = holder.getBoundingClientRect();
    draggingHue = event.clientY - box.top > box.height - (barHeight + gapHeight) * uiScale();
    move(event);
  });
  holder.addEventListener("pointermove", (event) => {
    if (holder.hasPointerCapture(event.pointerId)) move(event);
  });
  requestAnimationFrame(draw);
  return holder;
}

// Picks by lightness as the eye sees it, as LightnessPicker on Android: every color on a row looks
// equally light. Strength runs across, from gray to the strongest a screen shows.
function lightnessPicker(pick) {
  const TURN = 2 * Math.PI;
  const PLANE = 40;
  const HUES = 64;
  let [light, chroma, hue] = toOklch(app.color);
  hue = (hue + TURN) % TURN;
  let strength = Math.min(1, chroma / Math.max(mostChroma(light, hue), 0.001));
  const picture = (width, height, at) => {
    const surface = h("canvas", { width, height });
    const image = new ImageData(width, height);
    for (let i = 0; i < width * height; i++) image.data.set([...hexToRgb(at(i % width, Math.floor(i / width))).map((v) => v * 255), 255], i * 4);
    surface.getContext("2d").putImageData(image, 0, 0);
    return surface;
  };
  const fillPlane = () => {
    const most = Array.from({ length: PLANE }, (_, y) => mostChroma(1 - (y + 0.5) / PLANE, hue));
    return picture(PLANE, PLANE, (x, y) => fromOklch(1 - (y + 0.5) / PLANE, most[y] * x / (PLANE - 1), hue));
  };
  let plane = fillPlane();
  const hues = picture(HUES, 1, (x) => fromOklch(0.74, 0.13, x * TURN / (HUES - 1)));
  const element = h("canvas", { ariaLabel: "Color picker" });
  const holder = h("div", { className: "picker" }, element);
  const barHeight = 28;
  const gapHeight = 12;
  let draggingHue = false;
  const draw = () => {
    const width = holder.clientWidth;
    const height = holder.clientHeight;
    if (!width) return;
    element.width = width * pixelRatio();
    element.height = height * pixelRatio();
    const c = element.getContext("2d");
    c.scale(pixelRatio(), pixelRatio());
    c.imageSmoothingQuality = "high";
    const square = height - barHeight - gapHeight;
    c.drawImage(plane, 0, 0, width, square);
    c.drawImage(hues, 0, height - barHeight, width, barHeight);
    c.lineWidth = 2;
    const ring = (x, y, tint) => {
      c.strokeStyle = tint;
      c.beginPath();
      c.arc(x, y, gapHeight * 0.7, 0, TURN);
      c.stroke();
    };
    ring(strength * width, (1 - light) * square, light > 0.7 ? "#000000" : "#FFFFFF");
    ring(hue / TURN * width, height - barHeight / 2, "#FFFFFF");
  };
  const move = (event) => {
    const box = holder.getBoundingClientRect();
    const square = box.height - (barHeight + gapHeight) * uiScale();
    const x = Math.min(1, Math.max(0, (event.clientX - box.left) / box.width));
    if (draggingHue) {
      hue = x * TURN * 0.999;
      plane = fillPlane();
    } else {
      strength = x;
      light = 1 - Math.min(1, Math.max(0, (event.clientY - box.top) / square));
    }
    draw();
    pick(fromOklch(light, strength * mostChroma(light, hue), hue));
  };
  holder.addEventListener("pointerdown", (event) => {
    holder.setPointerCapture(event.pointerId);
    const box = holder.getBoundingClientRect();
    draggingHue = event.clientY - box.top > box.height - (barHeight + gapHeight) * uiScale();
    move(event);
  });
  holder.addEventListener("pointermove", (event) => {
    if (holder.hasPointerCapture(event.pointerId)) move(event);
  });
  requestAnimationFrame(draw);
  return holder;
}

let pickRing = null;

export function pickAt(clientX, clientY) {
  const x = Math.floor(toCanvasX(clientX * dpr, clientY * dpr));
  const y = Math.floor(toCanvasY(clientX * dpr, clientY * dpr));
  if (x < 0 || y < 0 || x >= app.canvasWidth || y >= app.canvasHeight) return;
  // A clear spot on the layer keeps the color you had.
  const value = app.pickFromLayer ? engine._cap_pick_layer_color(x, y) >>> 0 : engine._cap_pick_color(x, y) >>> 0;
  if (app.pickFromLayer && value === 0) return;
  app.pickedColor = `#${(value & 0xFFFFFF).toString(16).padStart(6, "0").toUpperCase()}`;
  showPickRing(app.pickedColor, clientX, clientY);
}

export function showPickRing(next, x, y) {
  if (!pickRing) {
    pickRing = h("canvas", { className: "pick-ring", width: 96 * pixelRatio(), height: 96 * pixelRatio() });
    studioView.append(pickRing);
  }
  pickRing.style.left = `${toUi(x) - 48}px`;
  pickRing.style.top = `${toUi(y) - 120}px`;
  const c = pickRing.getContext("2d");
  const size = pickRing.width;
  const thickness = size * 0.16;
  const radius = size / 2 - thickness / 2 - 2;
  c.clearRect(0, 0, size, size);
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
  c.strokeStyle = app.color;
  c.beginPath();
  c.arc(size / 2, size / 2, radius, 0, Math.PI);
  c.stroke();
}

export function endPick() {
  clearTimeout(app.pickTimer);
  if (!pickRing) return;
  pickRing.remove();
  pickRing = null;
  if (app.pickedColor) {
    setColor(app.pickedColor);
    rememberColor();
  }
  app.pickedColor = null;
}

export async function savePalette(name, colors) {
  if (!colors.length) return say("There aren't any colors to collect yet");
  await app.store.addPalette(name, colors);
  app.savedPalettes = await app.store.palettes();
  say("Palette saved");
  if (app.panelKey === "color") rerender();
}

function paletteFromArtwork() {
  const width = THUMBNAIL_WIDTH;
  const height = thumbnailHeight(app.doc.width, app.doc.height);
  savePalette(`${app.doc.manifest.name} colors`, extractPalette(readComposite(width, height)));
}
