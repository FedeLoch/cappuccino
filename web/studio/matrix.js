// 3x3 matrices.

import { app } from "./state.js";
import { viewLinear } from "./view.js";

export const IDENTITY = [1, 0, 0, 0, 1, 0, 0, 0, 1];

export function multiply3(a, b) {
  const out = new Array(9);
  for (let row = 0; row < 3; row++) {
    for (let column = 0; column < 3; column++) {
      out[row * 3 + column] = a[row * 3] * b[column] + a[row * 3 + 1] * b[3 + column] + a[row * 3 + 2] * b[6 + column];
    }
  }
  return out;
}

export function invert3(m) {
  const [a, b, c, d, e, f, g, h2, i] = m;
  const A = e * i - f * h2;
  const B = -(d * i - f * g);
  const C = d * h2 - e * g;
  const det = a * A + b * B + c * C;
  if (Math.abs(det) < 1e-12) return null;
  return [A / det, -(b * i - c * h2) / det, (b * f - c * e) / det,
    B / det, (a * i - c * g) / det, -(a * f - c * d) / det,
    C / det, -(a * h2 - b * g) / det, (a * e - b * d) / det];
}

export function mapPoint(m, x, y) {
  const w = m[6] * x + m[7] * y + m[8];
  return [(m[0] * x + m[1] * y + m[2]) / w, (m[3] * x + m[4] * y + m[5]) / w];
}

export function viewMatrix() {
  const [a, b, c, d] = viewLinear();
  return [a, b, app.panX, c, d, app.panY, 0, 0, 1];
}
export const translate3 = (x, y) => [1, 0, x, 0, 1, y, 0, 0, 1];
export const scaleAround = (s, x, y) => [s, 0, x - s * x, 0, s, y - s * y, 0, 0, 1];

export function rotateAround(angle, x, y) {
  const c = Math.cos(angle);
  const s = Math.sin(angle);
  return [c, -s, x - c * x + s * y, s, c, y - s * x - c * y, 0, 0, 1];
}

// The matrix that maps four points onto four others, as Matrix.setPolyToPoly() does.
export function polyToPoly(src, dst) {
  const rows = [];
  const values = [];
  for (let i = 0; i < 4; i++) {
    const [x, y] = [src[i * 2], src[i * 2 + 1]];
    const [u, v] = [dst[i * 2], dst[i * 2 + 1]];
    rows.push([x, y, 1, 0, 0, 0, -u * x, -u * y]);
    values.push(u);
    rows.push([0, 0, 0, x, y, 1, -v * x, -v * y]);
    values.push(v);
  }
  // Gaussian elimination with partial pivoting.
  for (let col = 0; col < 8; col++) {
    let pivot = col;
    for (let r = col + 1; r < 8; r++) if (Math.abs(rows[r][col]) > Math.abs(rows[pivot][col])) pivot = r;
    if (Math.abs(rows[pivot][col]) < 1e-12) return null;
    [rows[col], rows[pivot]] = [rows[pivot], rows[col]];
    [values[col], values[pivot]] = [values[pivot], values[col]];
    for (let r = 0; r < 8; r++) {
      if (r === col) continue;
      const factor = rows[r][col] / rows[col][col];
      for (let c = col; c < 8; c++) rows[r][c] -= factor * rows[col][c];
      values[r] -= factor * values[col];
    }
  }
  const h8 = values.map((value, i) => value / rows[i][i]);
  return [h8[0], h8[1], h8[2], h8[3], h8[4], h8[5], h8[6], h8[7], 1];
}
