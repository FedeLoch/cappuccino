// Picks any color, for the studio and for sketchbook covers.

import { h, pixelRatio, uiScale } from "./ui.js";

export function colorToHsv(hex) {
  const [r, g, b] = [1, 3, 5].map((at) => parseInt(hex.slice(at, at + 2), 16) / 255);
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

// A saturation and value square above a hue bar. With round, both have rounded corners, and the
// rings show over white too. Call show(color) on it to follow a color chosen elsewhere.
export function colorPicker(pick, color, { round = 0 } = {}) {
  let hsv = colorToHsv(color);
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
    const box = (top, tall) => {
      c.beginPath();
      c.roundRect(0, top, width, tall, round);
      c.fill();
    };
    const ring = (x, y) => {
      c.beginPath();
      c.arc(x, y, gapHeight * 0.7, 0, Math.PI * 2);
      if (round) {
        c.strokeStyle = "rgba(42,29,22,0.45)";
        c.lineWidth = 4;
        c.stroke();
      }
      c.strokeStyle = "#FFFFFF";
      c.lineWidth = 2;
      c.stroke();
    };
    let gradient = c.createLinearGradient(0, 0, width, 0);
    gradient.addColorStop(0, "#FFFFFF");
    gradient.addColorStop(1, hsvToColor([hsv[0], 1, 1]));
    c.fillStyle = gradient;
    box(0, square);
    gradient = c.createLinearGradient(0, 0, 0, square);
    gradient.addColorStop(0, "rgba(0,0,0,0)");
    gradient.addColorStop(1, "#000000");
    c.fillStyle = gradient;
    box(0, square);
    gradient = c.createLinearGradient(0, 0, width, 0);
    for (let n = 0; n <= 6; n++) gradient.addColorStop(n / 6, hsvToColor([(n * 60) % 360, 1, 1]));
    c.fillStyle = gradient;
    box(height - barHeight, barHeight);
    // Kept whole at the ends when the corners are round.
    const inside = (at, end) => (round ? Math.min(end - gapHeight, Math.max(gapHeight, at)) : at);
    ring(inside(hsv[1] * width, width), inside((1 - hsv[2]) * square, square));
    ring(inside(hsv[0] / 360 * width, width), height - barHeight / 2);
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
  holder.show = (next) => {
    hsv = colorToHsv(next);
    draw();
  };
  requestAnimationFrame(draw);
  return holder;
}
