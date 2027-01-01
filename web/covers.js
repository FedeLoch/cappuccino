// The colors of a sketchbook's cover, as Covers.kt: one of a few that go together, or any other.

// Cover and spine colors.
export const SKETCHBOOK_COLORS = [
  ["#D85A30", "#993C1D"], ["#1D9E75", "#0F6E56"], ["#534AB7", "#3C3489"],
  ["#BA7517", "#854F0B"], ["#D4537E", "#993556"], ["#378ADD", "#185FA5"],
];

// A color of your own is saved as this plus its red, green, and blue. Versions from before they
// existed take any number as one of the colors above, so they still open these sketchbooks.
const OWN_COLOR = 0x1000000;
const DARK = 56;
const LIGHT = 215;

export const ownCover = (hex) => OWN_COLOR + parseInt(hex.slice(1), 16);

const channels = (rgb) => [(rgb >> 16) & 255, (rgb >> 8) & 255, rgb & 255];
const toHex = (parts) => `#${parts.map((part) => Math.round(part).toString(16).padStart(2, "0")).join("").toUpperCase()}`;

// The cover and the spine: a shade of the cover, darker unless it's nearly black already.
export function coverColors(color) {
  if (color < OWN_COLOR) return SKETCHBOOK_COLORS[Math.max(0, color) % SKETCHBOOK_COLORS.length];
  const cover = channels(color);
  const dark = Math.max(...cover) < DARK;
  return [toHex(cover), toHex(cover.map((part) => (dark ? part + (255 - part) * 0.25 : part * 0.7)))];
}

// Whether a cover needs an edge to stand out from the page.
export const isPaleCover = (color) => color >= OWN_COLOR && Math.min(...channels(color)) > LIGHT;
