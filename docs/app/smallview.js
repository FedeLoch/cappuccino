// The whole drawing at a small size, floating, however close the canvas is. A tap turns it gray, as
// SmallView.kt on Android.

import { h, toUi, viewHeight, viewWidth } from "./ui.js";

const LONG_SIDE = 168;
const TAP_TRAVEL = 6;
const EDGE = 12;
const OVERSAMPLE = 3;

export class SmallView {
  // read(width, height) gives the drawing's pixels. Place is { x, y, gray }, and keep saves it.
  constructor(parent, read, place, keep) {
    this.read = read;
    this.place = { x: Infinity, y: Infinity, gray: false, ...place };
    this.keep = keep;
    this.canvas = h("canvas", {});
    this.card = h("div", { className: "small-view", role: "button", tabIndex: 0 }, this.canvas);
    this.timer = 0;
    let grab = null;
    this.card.addEventListener("pointerdown", (event) => {
      this.card.setPointerCapture(event.pointerId);
      grab = { x: toUi(event.clientX), y: toUi(event.clientY), left: this.place.x, top: this.place.y, moved: false };
    });
    this.card.addEventListener("pointermove", (event) => {
      if (!grab) return;
      const x = toUi(event.clientX) - grab.x, y = toUi(event.clientY) - grab.y;
      if (Math.hypot(x, y) > TAP_TRAVEL) grab.moved = true;
      if (!grab.moved) return;
      this.place.x = grab.left + x;
      this.place.y = grab.top + y;
      this.refit();
    });
    this.card.addEventListener("pointerup", () => {
      if (grab && !grab.moved) this.toggleGray();
      else this.keep(this.place);
      grab = null;
    });
    this.card.addEventListener("pointercancel", () => { grab = null; });
    this.card.addEventListener("keydown", (event) => {
      if (event.key !== "Enter" && event.key !== " ") return;
      event.preventDefault();
      this.toggleGray();
    });
    parent.append(this.card);
    this.showGray();
  }

  toggleGray() {
    this.place.gray = !this.place.gray;
    this.showGray();
    this.keep(this.place);
  }

  showGray() {
    this.canvas.style.filter = this.place.gray ? "grayscale(1)" : "";
    this.card.ariaLabel = this.place.gray ? "Small view in gray. Tap for color." : "Small view. Tap for gray.";
  }

  open(canvasWidth, canvasHeight) {
    const ratio = Math.min(3, window.devicePixelRatio || 1);
    const share = LONG_SIDE / Math.max(canvasWidth, canvasHeight);
    const width = Math.max(1, Math.round(canvasWidth * share)), height = Math.max(1, Math.round(canvasHeight * share));
    this.canvas.width = Math.round(width * ratio);
    this.canvas.height = Math.round(height * ratio);
    this.canvas.style.width = `${width}px`;
    this.canvas.style.height = `${height}px`;
    this.card.hidden = false;
    this.refit();
    this.refresh();
  }

  // Waits for the changes to settle, so it never reads the drawing back in the middle of a stroke.
  changed(busy) {
    clearTimeout(this.timer);
    this.timer = setTimeout(() => (busy() ? this.changed(busy) : this.refresh()), 160);
  }

  refresh() {
    if (this.card.hidden) return;
    const { width, height } = this.canvas;
    // Read larger and shrunk smoothly, so thin lines stay whole.
    const wide = width * OVERSAMPLE, tall = height * OVERSAMPLE;
    const large = new OffscreenCanvas(wide, tall);
    large.getContext("2d").putImageData(new ImageData(new Uint8ClampedArray(this.read(wide, tall)), wide, tall), 0, 0);
    const c = this.canvas.getContext("2d");
    c.imageSmoothingQuality = "high";
    c.drawImage(large, 0, 0, width, height);
  }

  refit() {
    this.place.x = Math.min(Math.max(EDGE, this.place.x), Math.max(0, viewWidth() - this.card.offsetWidth - EDGE));
    this.place.y = Math.min(Math.max(EDGE, this.place.y), Math.max(0, viewHeight() - this.card.offsetHeight - EDGE));
    this.card.style.left = `${this.place.x}px`;
    this.card.style.top = `${this.place.y}px`;
  }

  setDrawing(drawing) {
    this.card.style.opacity = drawing ? "0.35" : "";
  }

  close() {
    clearTimeout(this.timer);
    this.card.remove();
  }
}
