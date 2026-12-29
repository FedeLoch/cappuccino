// Short looping demos of the tools, shown when the mouse or pen rests on a button, or a finger
// holds it. shared/assets/tool_demos.json holds what they draw; ToolDemos.kt plays the same file.

import { h, toUi, viewHeight, viewWidth } from "./ui.js";
import { tr } from "./i18n.js";

const PAGE_WIDTH = 120;
const PAGE_HEIGHT = 72;
const LOOP_MS = 4200;
const REST_MS = 550;
const CARD_WIDTH = 232;

let demos = null;
fetch(new URL("./tool_demos.json", import.meta.url)).then((file) => file.json()).then((all) => { demos = all; }).catch(() => {});

// The value of a keyframe track at t; it holds before the first key and after the last.
export function track(keys, t, eased) {
  if (t <= keys[0]) return keys[1];
  for (let i = 2; i < keys.length; i += 2) {
    if (t > keys[i]) continue;
    const span = keys[i] - keys[i - 2];
    let part = span > 0 ? (t - keys[i - 2]) / span : 1;
    if (eased) part = part * part * (3 - 2 * part);
    return keys[i - 1] + (keys[i + 1] - keys[i - 1]) * part;
  }
  return keys[keys.length - 1];
}

function blend(from, to, t) {
  const part = (hex, at) => parseInt(hex.slice(at, at + 2), 16);
  return `rgb(${[1, 3, 5].map((at) => Math.round(part(from, at) + (part(to, at) - part(from, at)) * t)).join()})`;
}

function outline(points, drawn = 1) {
  const path = new Path2D();
  path.moveTo(points[0], points[1]);
  let left = Infinity;
  if (drawn < 1) {
    left = 0;
    for (let i = 2; i < points.length; i += 2) left += Math.hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1]);
    left *= drawn;
  }
  for (let i = 2; i < points.length; i += 2) {
    const length = Math.hypot(points[i] - points[i - 2], points[i + 1] - points[i - 1]);
    if (length >= left) {
      const part = length ? left / length : 0;
      path.lineTo(points[i - 2] + (points[i] - points[i - 2]) * part, points[i - 1] + (points[i + 1] - points[i - 1]) * part);
      break;
    }
    left -= length;
    path.lineTo(points[i], points[i + 1]);
  }
  return path;
}

export function drawDemo(c, demo, t, width) {
  c.save();
  c.scale(width / PAGE_WIDTH, width / PAGE_WIDTH);
  c.fillStyle = "#FBF6EC";
  c.fillRect(0, 0, PAGE_WIDTH, PAGE_HEIGHT);
  c.lineCap = "round";
  c.lineJoin = "round";
  for (const shape of demo.shapes) {
    const at = (key, rest) => (shape.k?.[key] ? track(shape.k[key], t, shape.s) : rest);
    const alpha = at("a", 1);
    const drawn = at("d", 1);
    if (alpha <= 0 || drawn <= 0) continue;
    c.save();
    c.globalAlpha = Math.min(1, alpha);
    if (shape.in) c.clip(outline(shape.in));
    const [ox, oy] = shape.o || [0, 0];
    c.translate(at("x", 0) + ox, at("y", 0) + oy);
    c.rotate(at("r", 0) * Math.PI / 180);
    const zoom = at("z", 1);
    c.scale(zoom, zoom);
    c.translate(-ox, -oy);
    const morph = shape.q ? at("m", 0) : 0;
    const path = outline(morph ? shape.p.map((value, i) => value + (shape.q[i] - value) * morph) : shape.p, drawn);
    if (shape.g) {
      const [from, to, ...line] = shape.g;
      c.fillStyle = c.createLinearGradient(...line);
      c.fillStyle.addColorStop(0, from);
      c.fillStyle.addColorStop(1, to);
      c.fill(path);
    } else if (shape.f) {
      c.fillStyle = shape.f2 ? blend(shape.f, shape.f2, at("c", 0)) : shape.f;
      c.fill(path);
    }
    if (shape.l) {
      c.strokeStyle = shape.l;
      c.lineWidth = shape.w;
      if (shape.t) {
        c.lineCap = "butt";
        c.setLineDash([3, 2.5]);
        c.lineDashOffset = -t * 22;
      }
      c.stroke(path);
    }
    c.restore();
  }
  c.restore();
}

export const demoNames = () => Object.keys(demos || {});
export const demoFor = (name) => demos?.[name];

let card = null;
let anchor = null;
let timer = 0;

export function hideDemo() {
  clearTimeout(timer);
  card?.remove();
  card = null;
  anchor = null;
}

function showDemo(button, name) {
  hideDemo();
  const demo = demos[name];
  const height = CARD_WIDTH * PAGE_HEIGHT / PAGE_WIDTH;
  const sharp = Math.min(3, (window.devicePixelRatio || 1) * 1.5);
  const picture = h("canvas", { width: Math.round(CARD_WIDTH * sharp), height: Math.round(height * sharp), ariaHidden: "true" });
  anchor = button;
  card = h("div", { className: "tool-demo", role: "tooltip" }, picture, h("b", {}, tr(name)), h("span", {}, tr(demo.text)));
  document.body.append(card);
  // Beside the panel the button is in, or under its bar, so it never covers the other tools.
  const spot = button.getBoundingClientRect();
  const host = (button.closest("#panel") || button).getBoundingClientRect();
  const inPanel = Boolean(button.closest("#panel"));
  const roomLeft = toUi(host.left) > viewWidth() - toUi(host.right);
  const left = inPanel ? (roomLeft ? toUi(host.left) - CARD_WIDTH - 10 : toUi(host.right) + 10) : toUi(spot.left + spot.width / 2) - CARD_WIDTH / 2;
  const top = inPanel ? toUi(spot.top) - 40 : toUi(spot.bottom) + 14;
  card.style.left = `${Math.max(8, Math.min(viewWidth() - CARD_WIDTH - 8, left))}px`;
  card.style.top = `${Math.max(8, Math.min(viewHeight() - card.offsetHeight - 8, top))}px`;
  const c = picture.getContext("2d");
  const calm = matchMedia("(prefers-reduced-motion: reduce)").matches;
  const start = performance.now();
  const mine = card;
  const frame = (now) => {
    if (card !== mine) return;
    // The button may leave with its panel, and its demo goes with it.
    if (!button.isConnected || !button.getClientRects().length) return hideDemo();
    drawDemo(c, demo, calm ? 0.5 : ((now - start) % LOOP_MS) / LOOP_MS, picture.width);
    requestAnimationFrame(frame);
  };
  frame(start);
}

// Finds a button's demo by its name, in either language.
function demoName(button) {
  const label = button.dataset.demo || button.getAttribute("aria-label");
  if (!label || !demos) return null;
  return demos[label] ? label : Object.keys(demos).find((name) => tr(name) === label) || null;
}

export function installDemos() {
  let held = false;
  const target = (event) => (event.target instanceof Element ? event.target.closest("[data-demo], button") : null);
  document.addEventListener("pointerover", (event) => {
    if (event.pointerType === "touch" || event.buttons) return;
    const button = target(event);
    if (button === anchor && card) return;
    hideDemo();
    const name = button && demoName(button);
    if (name) timer = setTimeout(() => showDemo(button, name), REST_MS);
  });
  document.addEventListener("pointerdown", (event) => {
    held = false;
    hideDemo();
    const button = target(event);
    // Holding a bar button already lifts it to another bar.
    const name = button && !button.dataset.key && demoName(button);
    if (!name) return;
    const [x, y] = [event.clientX, event.clientY];
    timer = setTimeout(() => {
      held = true;
      showDemo(button, name);
    }, REST_MS);
    const move = (next) => { if (!held && Math.hypot(next.clientX - x, next.clientY - y) > 10) clearTimeout(timer); };
    const up = () => {
      if (!held) clearTimeout(timer);
      document.removeEventListener("pointermove", move);
      document.removeEventListener("pointerup", up);
      document.removeEventListener("pointercancel", up);
    };
    document.addEventListener("pointermove", move);
    document.addEventListener("pointerup", up);
    document.addEventListener("pointercancel", up);
  }, true);
  // Letting go after watching a demo doesn't also use the tool.
  document.addEventListener("click", (event) => {
    if (!held) return;
    held = false;
    event.stopPropagation();
    event.preventDefault();
  }, true);
  window.addEventListener("blur", hideDemo);
  document.addEventListener("keydown", hideDemo);
}
