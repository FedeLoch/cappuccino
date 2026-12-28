// Lessons for the exercises: five drawing school drills, how each exercise looks when it's solved,
// and a score from 0 to 100. Mirrors WarmupStudies.kt, WarmupDemo.kt, WarmupScore.kt, and the
// Practice class in Lessons.kt; keep them in step.

import { JavaRandom } from "./brushes.js";
import { fromOklch, mostChroma, toOklch } from "./pigment.js";
import {
  GUIDE_LUMINANCE, WarmupLayout, average, blendStrips, box, boxMiss, boxValues, castArea, checkForm, cubeFaces, darkShapes, degrees,
  drawWarmupGuide, edgeErrors, ellipseUnevenness, feature, figureFill, hueLead, indices, letterErrors, lightForms, lineMark, longStrokes,
  loopsInBoxes, maxBy, meanIn, meanOver, measureHatching, measureHueShift, minBy, pointsOf, ring, smooth, span, sphereSide, spot, valueBands, warmth, wobble,
} from "./practice.js";

const PI = Math.PI;
const THIRD = 0.667;
// Where the brow and the base of the nose sit below the ball's middle, in radii.
const FACE_LINES = [0, THIRD];
const WRAPS_EACH = 4;

const distance = (a, b) => Math.hypot(a.x - b.x, a.y - b.y);
const clamp = (value, low, high) => Math.min(high, Math.max(low, value));

// --- Five studies, from WarmupStudies.kt ---------------------------------------------------------

// A tube you look into at its end, like a cup seen from above. The visible half of each cross
// section curves away from that end, and grows rounder the farther it is from it.
class Tube {
  constructor(start, end, radius, openStart, openEnd) {
    Object.assign(this, { start, end, radius, openStart, openEnd });
    this.length = distance(start, end);
    this.ux = (end.x - start.x) / this.length;
    this.uy = (end.y - start.y) / this.length;
  }

  open(at) {
    return this.openStart + (this.openEnd - this.openStart) * at;
  }

  band(at, from = 0, to = PI, samples = 24) {
    return indices(samples + 1).map((index) => {
      const angle = from + (to - from) * index / samples;
      const across = Math.cos(angle) * this.radius;
      const along = -Math.sin(angle) * this.radius * this.open(at);
      return spot(this.start.x + this.ux * (this.length * at + along) - this.uy * across, this.start.y + this.uy * (this.length * at + along) + this.ux * across);
    });
  }
}

// A head in front view: a ball for the skull, with the middle line tilted.
class Head {
  constructor(center, radius, tilt) {
    Object.assign(this, { center, radius, tilt });
  }

  at(down, side) {
    return spot(
      this.center.x + (-Math.sin(this.tilt) * down + Math.cos(this.tilt) * side) * this.radius,
      this.center.y + (Math.cos(this.tilt) * down + Math.sin(this.tilt) * side) * this.radius,
    );
  }
}

export class StudyLayout {
  constructor(seed, level) {
    const random = new JavaRandom(seed * 31 + 7);
    const between = (low, high) => low + random.nextFloat() * (high - low);
    const byLevel = (easy, medium, hard) => (level === 1 ? easy : level === 3 ? hard : medium);
    {
      const count = byLevel(4, 5, 7);
      const turn = between(0, 2 * PI);
      this.shape = indices(count).map((index) => {
        const angle = turn + (index + between(-0.22, 0.22)) * 2 * PI / count;
        const reach = between(0.1, 0.19);
        return spot(0.26 + Math.cos(angle) * reach, 0.5 + Math.sin(angle) * reach * 1.4);
      });
      this.shapeShift = 0.48;
    }
    {
      const count = byLevel(1, 2, 3);
      this.tubes = indices(count).map((index) => {
        const y = (index + 0.5) / count;
        const lean = between(-0.07, 0.07);
        const radius = byLevel(0.13, 0.1, 0.075);
        const flip = random.nextBoolean();
        const left = spot(0.18, y - lean);
        const right = spot(0.78, y + lean);
        const tight = between(0.12, 0.22);
        const wide = tight + byLevel(0.1, 0.25, 0.4);
        return flip ? new Tube(right, left, radius, wide, tight) : new Tube(left, right, radius, wide, tight);
      });
    }
    {
      const count = byLevel(1, 2, 3);
      const most = byLevel(0.15, 0.35, 0.55);
      const radius = byLevel(0.2, 0.15, 0.115);
      this.heads = indices(count).map((index) => {
        const tilt = between(most * 0.35, most) * (random.nextBoolean() ? 1 : -1);
        return new Head(spot((index + 0.5) / count, between(0.4, 0.46)), radius, tilt);
      });
    }
    this.ridgeCount = byLevel(3, 4, 5);
    this.ridgeWaves = indices(this.ridgeCount).map(() => [between(0, 6.28), between(5, 9), between(0, 6.28), between(13, 19)]);
    {
      const count = byLevel(3, 4, 5);
      const turn = between(0, 2 * PI);
      this.swatches = indices(count).map((index) => {
        const hue = turn + (index + between(-0.25, 0.25)) * 2 * PI / count;
        const light = between(byLevel(0.6, 0.45, 0.3), byLevel(0.78, 0.82, 0.85));
        const chroma = between(...byLevel([0.13, 0.17], [0.07, 0.14], [0.025, 0.08]));
        return fromOklch(light, Math.min(chroma, mostChroma(light, hue)), hue);
      });
    }
  }

  // The height of a ridge's top edge at x. Ridge 0 is the farthest.
  ridgeTop(index, x) {
    const gap = 0.66 / this.ridgeCount;
    const [a, b, c, d] = this.ridgeWaves[index];
    return 0.3 + index * gap + gap * (0.24 * Math.sin(x * b + a) + 0.1 * Math.sin(x * d + c));
  }

  swatchBox(index, left) {
    const slot = 0.86 / this.swatches.length;
    const tall = Math.min(slot * 0.78, 0.2);
    const top = 0.07 + slot * (index + 0.5) - tall / 2;
    return [left, top, left + 0.3, top + tall];
  }

  sampleBox(index) {
    return this.swatchBox(index, 0.18);
  }

  answerBox(index) {
    return this.swatchBox(index, 0.52);
  }
}

const css = (color) => (typeof color === "string" ? color : `rgb(${(color >> 16) & 255},${(color >> 8) & 255},${color & 255})`);

export function drawStudyGuide(c, kind, study, width, height) {
  const side = Math.min(width, height);
  const trace = (points, wide = 0.004, close = false, dash = false) => {
    c.save();
    c.lineWidth = side * wide;
    if (dash) c.setLineDash([side * 0.014, side * 0.012]);
    c.beginPath();
    points.forEach((it, index) => (index === 0 ? c.moveTo(it.x * width, it.y * height) : c.lineTo(it.x * width, it.y * height)));
    if (close) c.closePath();
    c.stroke();
    c.restore();
  };
  switch (kind) {
    case "ANGLES":
      trace(study.shape, 0.006, true);
      trace(study.shape.slice(0, 2).map((it) => spot(it.x + study.shapeShift, it.y)), 0.006);
      break;
    case "WRAP":
      for (const tube of study.tubes) {
        trace([tube.band(0)[0], tube.band(1)[0]]);
        trace([tube.band(0).at(-1), tube.band(1).at(-1)]);
        trace(tube.band(0));
        trace(tube.band(1, 0, 2 * PI, 48));
        trace([tube.start, tube.end], 0.003, false, true);
      }
      break;
    case "FACE_THIRDS":
      for (const head of study.heads) {
        c.beginPath();
        c.arc(head.center.x * width, head.center.y * height, head.radius * width, 0, 2 * PI);
        c.stroke();
        trace([[-0.97, 0.25], [-0.86, 0.8], [-0.42, 1.24], [0, 2 * THIRD], [0.42, 1.24], [0.86, 0.8], [0.97, 0.25]].map(([across, down]) => head.at(down, across)));
        trace([head.at(-1, 0), head.at(2 * THIRD, 0)], 0.003, false, true);
        // The hairline and the chin are given.
        trace([head.at(-THIRD, -0.3), head.at(-THIRD, 0.3)], 0.006);
        trace([head.at(2 * THIRD, -0.16), head.at(2 * THIRD, 0.16)], 0.006);
      }
      break;
    case "AIR":
      for (let index = 0; index < study.ridgeCount; index++) trace(indices(61).map((i) => spot(i / 60, study.ridgeTop(index, i / 60))));
      break;
    case "COLOR_MATCH":
      study.swatches.forEach((color, index) => {
        const rounded = (area) => {
          c.beginPath();
          c.roundRect(area[0] * width, area[1] * height, (area[2] - area[0]) * width, (area[3] - area[1]) * height, side * 0.018);
        };
        rounded(study.sampleBox(index));
        c.fillStyle = css(color);
        c.fill();
        rounded(study.answerBox(index));
        c.stroke();
      });
      break;
    default: break;
  }
}

// Turns a measurement into points: full at best, none at worst.
const points = (value, best, worst) => clamp((worst - value) / (worst - best), 0, 1) * 100;

const near = (label, at, radius = 0.04) => ring(label, at.x, at.y, radius);

const BLANK_STUDY = {
  ANGLES: "Draw the missing edges on the right first, then ask me again.",
  WRAP: "Wrap a few lines around a tube first, then ask me again.",
  FACE_THIRDS: "Draw a brow or nose line across a head first, then ask me again.",
  AIR: "Paint the ridges first, then ask me again.",
  COLOR_MATCH: "Fill a box on the right first, then ask me again.",
};

export const isStudy = (kind) => kind in BLANK_STUDY;

export function studyReview(kind, work) {
  const result = studyResult(kind, work);
  return result ? { text: result.text, marks: result.marks ?? [] } : { text: BLANK_STUDY[kind], marks: [] };
}

function studyResult(kind, work) {
  switch (kind) {
    case "ANGLES": return anglesResult(work);
    case "WRAP": return wrapResult(work);
    case "FACE_THIRDS": return thirdsResult(work);
    case "AIR": return airResult(work);
    case "COLOR_MATCH": return colorResult(work);
    default: return null;
  }
}

function anglesResult(work) {
  const study = work.layout.study;
  const drawn = work.strokes.filter((it) => it.length >= 4 && span(it) > 0.02).flatMap(pointsOf).filter((it) => it.x > 0.5);
  if (!drawn.length) return null;
  const corners = study.shape.slice(2).map((it) => spot(it.x + study.shapeShift, it.y));
  const misses = corners.map((corner) => Math.min(...drawn.map((it) => distance(it, corner))));
  const mean = average(misses);
  const worst = maxBy(indices(misses.length), (i) => misses[i]);
  return {
    score: points(mean, 0.008, 0.12),
    text: mean < 0.015 ? "Every corner lands where it should. You're really seeing the angles."
      : mean < 0.04 ? "Close. Check each corner against a plumb line: is it left or right of the one above?"
        : "The shape drifted. Compare each edge with the clock: which hour does it point to?",
    marks: misses[worst] > 0.02 ? [near("This corner sits here", corners[worst])] : [],
  };
}

function wrapResult(work) {
  const study = work.layout.study;
  const bands = work.strokes.filter((it) => it.length >= 6).map((stroke) => {
    const spots = pointsOf(stroke);
    const first = spots[0];
    const last = spots.at(-1);
    const chord = spot((first.x + last.x) / 2, (first.y + last.y) / 2);
    const index = minBy(indices(study.tubes.length), (i) => {
      const it = study.tubes[i];
      return Math.abs(-(chord.x - it.start.x) * it.uy + (chord.y - it.start.y) * it.ux);
    });
    const tube = study.tubes[index];
    const along = (it) => (it.x - tube.start.x) * tube.ux + (it.y - tube.start.y) * tube.uy;
    const across = (it) => -(it.x - tube.start.x) * tube.uy + (it.y - tube.start.y) * tube.ux;
    const at = along(chord) / tube.length;
    const reach = Math.abs(across(first) - across(last)) / (2 * tube.radius);
    if (at < -0.05 || at > 1.05 || reach < 0.5 || Math.abs(across(chord)) > tube.radius) return null;
    const middle = minBy(spots, (it) => Math.abs(across(it) - across(chord)));
    const signed = (along(chord) - along(middle)) / tube.radius - tube.open(clamp(at, 0, 1));
    return { error: Math.abs(signed), signed, middle, tube: index, reach: Math.min(1, reach) };
  }).filter(Boolean);
  if (!bands.length) return null;
  const mean = average(bands.map((it) => it.error));
  const worst = maxBy(bands, (it) => it.error);
  const wrapped = new Set(bands.map((it) => it.tube)).size;
  const enough = Math.min(1, bands.length / (study.tubes.length * WRAPS_EACH));
  const text = mean < 0.09 ? "Your lines hug the form. That tube feels round."
    : worst.signed < -0.6 ? "Some lines curve the wrong way. They should bulge away from the open end."
      : mean < 0.2 ? "Nearly there. The curves get rounder little by little, away from the open end."
        : average(bands.map((it) => it.signed)) < 0 ? "The lines are too flat, so the tube reads flat too. Copy the curve of the closed end."
          : "The lines bulge too much. Copy the curve of the end you're closest to.";
  const rest = wrapped < study.tubes.length || enough < 1 ? " Add more, four or so on each tube." : "";
  return {
    score: points(mean, 0.05, 0.6) * average(bands.map((it) => it.reach)) * (0.5 + 0.5 * enough),
    text: text + rest,
    marks: worst.error > 0.12 ? [near(worst.signed < 0 ? "Curve this more" : "Flatten this one", worst.middle)] : [],
  };
}

function thirdsResult(work) {
  const heads = work.layout.study.heads;
  const found = work.strokes.filter((it) => it.length >= 4).map((stroke) => {
    const a = spot(stroke[0], stroke[1]);
    const b = spot(stroke[stroke.length - 2], stroke[stroke.length - 1]);
    const middle = spot((a.x + b.x) / 2, (a.y + b.y) / 2);
    const head = minBy(heads, (it) => distance(it.center, middle));
    const dx = (middle.x - head.center.x) / head.radius;
    const dy = (middle.y - head.center.y) / head.radius;
    const down = -Math.sin(head.tilt) * dx + Math.cos(head.tilt) * dy;
    if (span(stroke) < head.radius * 0.5 || Math.hypot(dx, dy) > 1.4) return null;
    const angle = Math.atan2(b.y - a.y, b.x - a.x) - head.tilt;
    const off = degrees(Math.abs(((angle % PI) + 1.5 * PI) % PI - PI / 2));
    return { down, off, head, line: minBy(indices(FACE_LINES.length), (i) => Math.abs(FACE_LINES[i] - down)) };
  }).filter(Boolean);
  if (!found.length) return null;
  const miss = (it) => Math.abs(it.down - FACE_LINES[it.line]);
  const wanted = heads.flatMap((head) => FACE_LINES.map((_, line) => minBy(found.filter((it) => it.head === head && it.line === line), miss)));
  const done = wanted.filter(Boolean);
  const place = average(done.map(miss));
  const turn = average(done.map((it) => it.off));
  const worst = maxBy(done, (it) => miss(it) + it.off / 60);
  const marks = [];
  if (miss(worst) > 0.12 || worst.off > 8) {
    const left = worst.head.at(FACE_LINES[worst.line], -0.8);
    const right = worst.head.at(FACE_LINES[worst.line], 0.8);
    marks.push(lineMark(worst.line === 0 ? "The brow sits here" : "The nose ends here", [left.x, left.y, right.x, right.y]));
  }
  const text = turn > 10 ? "Tilt the lines with the head. They cross the middle line squarely, whatever its angle."
    : place > 0.15 ? "The thirds aren't even yet. Measure hairline to brow, then step that distance down twice."
      : "Even thirds, square to the tilt. Features will sit well on that.";
  const left = wanted.length - done.length;
  return {
    score: (points(place, 0.04, 0.4) * 0.6 + points(turn, 2, 25) * 0.4) * done.length / wanted.length,
    text: text + (left ? ` ${left} lines to go.` : ""),
    marks,
  };
}

function airResult(work) {
  const study = work.layout.study;
  const values = indices(study.ridgeCount).map((index) => meanIn(work, (x, y) =>
    y > study.ridgeTop(index, x) + 0.02 && y < (index + 1 < study.ridgeCount ? study.ridgeTop(index + 1, x) - 0.02 : 0.98), (x, y) => work.luminance(x, y)) ?? 1);
  if (values.every((it) => it > 0.95)) return null;
  const steps = values.slice(1).map((value, i) => values[i] - value);
  const range = values[0] - values.at(-1);
  const back = steps.findIndex((it) => it < 0.03);
  if (back >= 0) {
    const top = study.ridgeTop(back + 1, 0.5);
    return {
      score: 35 * steps.filter((it) => it >= 0.03).length / steps.length + 5,
      text: "One ridge is as dark as the one in front of it. Each step toward you should be clearly darker.",
      marks: [box("Darker here", [0.3, top + 0.02, 0.7, top + 0.5 / study.ridgeCount])],
    };
  }
  const mean = average(steps);
  const uneven = Math.max(...steps.map((it) => Math.abs(it - mean))) / mean;
  return {
    score: points(uneven, 0.15, 1.6) * 0.6 + points(-range, -0.55, -0.1) * 0.4,
    text: range < 0.35 ? "The order is right. Stretch the range: paler in the distance, deeper up close."
      : uneven > 0.6 ? "The order is right, but one step is much bigger than the rest. Even them out."
        : "That's air. Each ridge steps back evenly, so the distance feels real.",
  };
}

// How far apart two colors look: under 0.02 most eyes see them as the same.
function colorDistance(a, b) {
  const first = toOklch(a);
  const second = toOklch(b);
  return Math.hypot(first[0] - second[0], first[1] * Math.cos(first[2]) - second[1] * Math.cos(second[2]), first[1] * Math.sin(first[2]) - second[1] * Math.sin(second[2]));
}

function meanColor(work, area) {
  const total = [0, 0, 0];
  let count = 0;
  for (let y = Math.trunc(area[1] * work.height); y <= Math.min(work.height - 1, Math.trunc(area[3] * work.height)); y++) {
    for (let x = Math.trunc(area[0] * work.width); x <= Math.min(work.width - 1, Math.trunc(area[2] * work.width)); x++) {
      work.color(x, y).forEach((value, i) => { total[i] += value; });
      count++;
    }
  }
  return `#${total.map((it) => Math.trunc(it / Math.max(1, count)).toString(16).padStart(2, "0")).join("")}`;
}

const WHITE = "#FFFFFF";

function colorResult(work) {
  const study = work.layout.study;
  const answers = study.swatches.map((swatch, index) => {
    const area = study.answerBox(index);
    const wide = (area[2] - area[0]) * 0.25;
    const tall = (area[3] - area[1]) * 0.25;
    const color = meanColor(work, [area[0] + wide, area[1] + tall, area[2] - wide, area[3] - tall]);
    return colorDistance(color, WHITE) < 0.02 ? null : { index, color, distance: colorDistance(color, swatch) };
  }).filter(Boolean);
  if (!answers.length) return null;
  const worst = maxBy(answers, (it) => it.distance);
  const score = answers.reduce((sum, it) => sum + points(it.distance, 0.02, 0.22), 0) / study.swatches.length;
  if (worst.distance < 0.035) {
    return { score, text: answers.length === study.swatches.length ? "Wonderful eye. Those are nearly the same colors." : "Very close. Now match the others." };
  }
  const target = toOklch(study.swatches[worst.index]);
  const yours = toOklch(worst.color);
  const light = target[0] - yours[0];
  const strong = target[1] - yours[1];
  const hue = Math.abs(((target[2] - yours[2]) % (2 * PI) + 3 * PI) % (2 * PI) - PI) * Math.min(target[1], yours[1]);
  let label;
  let text;
  if (Math.abs(light) >= Math.abs(strong) && Math.abs(light) >= hue) {
    label = light > 0 ? "Lighter" : "Darker";
    text = light > 0 ? "The marked one is too dark. Squint: value is the first thing to match." : "The marked one is too light. Squint: value is the first thing to match.";
  } else if (Math.abs(strong) >= hue) {
    label = strong > 0 ? "Stronger" : "Quieter";
    text = strong > 0 ? "The marked one is too gray. The value is close, so push its saturation." : "The marked one is too vivid. Most colors in life are grayer than we think.";
  } else {
    label = "Shift the hue here";
    text = "Value and strength are close on the marked one. Turn its hue a little.";
  }
  return { score, text, marks: [box(label, study.answerBox(worst.index))] };
}

// --- Scores, from WarmupScore.kt -----------------------------------------------------------------

export const PASSING_SCORE = 80;

// Blends how well the drawn part went with how much of the page is done.
const graded = (quality, done) => ({ score: Math.trunc(clamp(quality, 0, 100) * (0.3 + 0.7 * clamp(done, 0, 1))), done });
const whole = (score) => (score === null || score === undefined ? null : { score: Math.trunc(score), done: 1 });
const gapTo = (from, to) => Math.min(...to.map((it) => distance(it, from)));

export function warmupGrade(kind, work) {
  const layout = work.layout;
  switch (kind) {
    case "STRAIGHT_LINES": return lineScore(work);
    case "HATCHING": {
      const it = measureHatching(work.strokes, layout.hatchBoxes);
      return it && graded(points(it.spread, 2, 18) * 0.5 + points(it.gapSpread, 0.2, 1.1) * 0.5, it.filled / layout.hatchBoxes.length);
    }
    case "ELLIPSES": return ellipseScore(work);
    case "TRACING": return followScore(layout.tracePaths.flat(), longStrokes(work.strokes, 0.02).flatMap(pointsOf), 0.008);
    case "MIRROR": return followScore(layout.mirrorHalf.map((it) => spot(1 - it.x, it.y)), work.strokes.flatMap(pointsOf).filter((it) => it.x > 0.5), 0.018);
    case "SILHOUETTES": return silhouetteScore(work);
    case "SPHERE_LIGHT": case "CUBE_SHADOW": return formScore(kind, work);
    case "FACE_EYE": case "FACE_NOSE": case "FACE_LIPS": return whole(featureScore(kind, work));
    case "THREE_VALUES": {
      const bands = valueBands(work);
      return bands < 2 ? null : whole({ 2: 55, 3: 100, 4: 70, 5: 50 }[bands] ?? 30);
    }
    case "VALUE_SCALE": return whole(scaleScore(work));
    case "ONE_HUE": {
      const lead = hueLead(work);
      return lead === null ? null : whole(points(-lead, -0.6, -0.15));
    }
    case "WARM_COOL": return whole(warmCoolScore(work));
    case "HUE_SHIFT": {
      const { shift, grayShare, painted } = measureHueShift(work);
      if (!painted) return null;
      if (shift === null) return whole(15);
      return whole((shift < 15 ? points(-shift, -15, 0) : points(shift, 60, 150)) * points(grayShare, 0.25, 1) / 100);
    }
    case "PERSPECTIVE": {
      const errors = edgeErrors(work);
      return errors && graded(points(average(errors), 1, 11), errors.length / (layout.corners.length * 6));
    }
    case "GRADIENT": return whole(blendScore(work));
    case "LETTERING": {
      const placed = letterErrors(work);
      return placed && graded(points(average(placed.map((it) => it.error)), 0.05, 0.4), new Set(placed.map((it) => it.row)).size / layout.letterRows.length);
    }
    default: return whole(studyResult(kind, work)?.score);
  }
}

function lineScore(work) {
  const lines = longStrokes(work.strokes);
  if (!lines.length) return null;
  const dots = work.layout.dots.flat();
  const ends = lines.map((it) => [spot(it[0], it[1]), spot(it[it.length - 2], it[it.length - 1])]);
  const landing = average(ends.map(([from, to]) => (gapTo(from, dots) + gapTo(to, dots)) / 2));
  const close = (p, q) => distance(p, q) < 0.05;
  const joined = work.layout.dots.filter(([a, b]) => ends.some(([from, to]) => (close(from, a) && close(to, b)) || (close(from, b) && close(to, a)))).length;
  return graded(points(average(lines.map(wobble)), 0.008, 0.06) * 0.5 + points(landing, 0.008, 0.05) * 0.5, joined / work.layout.dots.length);
}

function ellipseScore(work) {
  const boxes = work.layout.ellipseBoxes;
  const placed = loopsInBoxes(work.strokes, boxes);
  const found = indices(placed.length).filter((i) => placed[i]);
  if (!found.length) return null;
  const uneven = average(found.map((i) => ellipseUnevenness(placed[i])));
  const miss = average(found.map((i) => boxMiss(placed[i], boxes[i])));
  return graded(points(uneven, 0.05, 0.25) * 0.5 + points(miss, 0.05, 0.3) * 0.5, found.length / boxes.length);
}

// How closely a drawing follows a guide, and how much of the guide it covers.
function followScore(guide, drawn, reach) {
  if (!drawn.length) return null;
  const close = drawn.filter((it) => gapTo(it, guide) < reach).length / drawn.length;
  const covered = guide.filter((it) => gapTo(it, drawn) < reach * 1.6).length / guide.length;
  return graded(points(-close, -0.92, -0.2), covered / 0.95);
}

function silhouetteScore(work) {
  const fill = figureFill(work);
  if (fill.every((it) => it < 0.06)) return null;
  // Figures that run into each other read as one shape, and so do figures filled as plain blocks.
  const apart = Math.min(1, darkShapes(work).length / fill.length);
  const clear = average(fill.filter((it) => it > 0.06).map((it) => points(it, 0.7, 1)));
  return graded(apart * 60 + clear * 0.4, fill.filter((it) => it > 0.22).length / fill.length);
}

function formScore(kind, work) {
  const checks = lightForms(kind, work.layout).map((it) => checkForm(work, it));
  const painted = checks.filter((it) => it.painted);
  if (!painted.length) return null;
  const form = average(painted.map((it) => (it.brighter ? 20 : points(-it.spread, -0.28, 0))));
  const cast = kind !== "SPHERE_LIGHT" ? form
    : 100 * painted.filter((it) => (meanOver(work, castArea(it.form), () => true, (x, y) => work.luminance(x, y)) ?? 1) <= 0.8).length / painted.length;
  return graded(form * 0.8 + cast * 0.2, painted.length / checks.length);
}

function featureScore(kind, work) {
  const shape = feature(kind, work.layout);
  const value = (plane) => meanOver(work, plane.bounds, plane.contains, (x, y) => work.luminance(x, y)) ?? 1;
  const lit = value(shape.lit);
  const shade = value(shape.shade);
  const drawn = work.strokes.flatMap(pointsOf);
  if (!drawn.length && Math.min(lit, shade) >= 0.9) return null;
  const guide = shape.contours.flat();
  const covered = drawn.length ? guide.filter((it) => gapTo(it, drawn) < 0.02).length / guide.length : 0;
  // Shading strokes cross the inside of the form, so only the coverage counts, not every stroke.
  return Math.min(0.95, covered) / 0.95 * 60 + points(-(lit - shade), -0.14, 0) * 0.4;
}

function scaleScore(work) {
  const values = boxValues(work);
  if (values.every((it) => it > 0.95)) return null;
  const steps = values.slice(1).map((value, i) => values[i] - value);
  const rising = steps.filter((it) => it >= 0.02).length;
  if (rising < steps.length) return 40 * rising / steps.length;
  const mean = average(steps);
  return points(Math.max(...steps.map((it) => Math.abs(it - mean))) / mean, 0.2, 1.8) * 0.6 + points(-(values[0] - values.at(-1)), -0.6, -0.1) * 0.4;
}

function warmCoolScore(work) {
  const lit = meanIn(work, sphereSide(work, true), warmth(work));
  const shadow = meanIn(work, sphereSide(work, false), warmth(work));
  if (lit === null || shadow === null) return null;
  const value = meanIn(work, sphereSide(work, true), (x, y) => work.luminance(x, y)) ?? 1;
  if (Math.abs(lit - shadow) < 0.01 && Math.abs(value - GUIDE_LUMINANCE) < 0.02) return null;
  return points(-(lit - shadow), -0.25, 0) * 0.6 + points(-lit, -0.12, 0) * 0.4;
}

function blendScore(work) {
  const levels = blendStrips(work).map((it) => it[1]);
  if (levels.every((it) => it > 0.95)) return null;
  const range = levels.at(-1) - levels[0];
  if (range <= 0.05) return 10;
  const steps = levels.slice(1).map((value, i) => (value - levels[i]) / range);
  const even = 1 / steps.length;
  return points(Math.max(...steps.map((it) => Math.abs(it - even))), 0.05, 0.5) * 0.6 + points(-range, -0.65, -0.1) * 0.4;
}

// --- Demos, from WarmupDemo.kt -------------------------------------------------------------------

// A mark is a stroke with a width as a share of the page, or a filled shape when the width is 0.
const INK = "#2A1D16";
const SHADE = "#8A7668";
const ink = (list, width = 0.009, color = INK) => ({ points: list, color, width });
const fill = (list, color) => ({ points: list, color, width: 0 });
const straight = (from, to, samples = 16) => indices(samples + 1).map((i) => spot(from.x + (to.x - from.x) * i / samples, from.y + (to.y - from.y) * i / samples));
const oval = (cx, cy, rx, ry = rx, samples = 40) => indices(samples + 1).map((i) => spot(cx + rx * Math.cos(i * 2 * PI / samples), cy + ry * Math.sin(i * 2 * PI / samples)));
const rectangle = (it) => [spot(it[0], it[1]), spot(it[2], it[1]), spot(it[2], it[3]), spot(it[0], it[3])];
const gray = (value) => css(Math.trunc(clamp(value, 0, 1) * 255) * 0x10101);
const blend = (from, to, t) => css([16, 8, 0].reduce((sum, shift) => sum | (Math.trunc(((from >> shift) & 255) * (1 - t) + ((to >> shift) & 255) * t) << shift), 0));

// Parallel lines at 45 degrees across bounds, kept where inside is true.
function hatch(bounds, gap, inside) {
  const lines = [];
  const step = 0.004;
  for (let offset = bounds[0] + bounds[1] + gap / 2; offset < bounds[2] + bounds[3]; offset += gap * 1.414) {
    let from = null;
    let last = null;
    for (let x = Math.max(bounds[0], offset - bounds[3]); x <= Math.min(bounds[2], offset - bounds[1]); x += step) {
      if (inside(x, offset - x)) {
        from ??= spot(x, offset - x);
        last = spot(x, offset - x);
      } else if (from) break;
    }
    if (from && last.x - from.x > step * 3) lines.push(straight(from, last, 8));
  }
  return lines;
}

// A ball lit from its sun: rings from the shadow edge in to the highlight, colored by tone.
const ball = (cx, cy, r, sun, tone) => indices(22).map((index) => {
  const t = index / 21;
  const shift = r * 0.52 * t;
  return fill(oval(cx + sun.x * shift, cy + sun.y * shift, r * (1 - t * 0.94)), tone(t));
});

function litForm(form) {
  const floor = Math.max(...form.planes.map((it) => it.bounds[3]));
  const shadow = fill(oval(form.center.x - form.sun.x * form.radius * 0.9, floor + 0.012, form.radius * 1.25, form.radius * 0.2 + 0.02), gray(0.42));
  const value = (plane) => gray(0.52 + 0.36 * (plane.normalX * form.sun.x + plane.normalY * form.sun.y));
  if (form.name === "cube") {
    return [shadow, ...cubeFaces(form.center.x, form.center.y, form.radius).map((face, i) => fill(pointsOf(face), value(form.planes[i])))];
  }
  if (form.name === "cylinder") {
    const cx = form.center.x;
    const r = form.radius;
    const top = form.planes[0].bounds;
    const lid = (top[1] + top[3]) / 2;
    const tilt = (top[3] - top[1]) / 2;
    const base = form.planes[1].bounds[3] - tilt;
    const strips = 18;
    return [shadow, ...indices(strips).map((index) => {
      const a = PI * index / strips;
      const b = PI * (index + 1) / strips;
      return fill([
        spot(cx - r * Math.cos(a), lid), spot(cx - r * Math.cos(b), lid),
        spot(cx - r * Math.cos(b), base + tilt * Math.sin(b)), spot(cx - r * Math.cos(a), base + tilt * Math.sin(a)),
      ], gray(0.5 - 0.32 * Math.cos((a + b) / 2) * form.sun.x));
    }), fill(oval(cx, lid, r, tilt), value(form.planes[0]))];
  }
  return [shadow, ...ball(form.center.x, form.center.y, form.radius, form.sun, (t) => gray(0.2 + 0.75 * t))];
}

// The little landscape, painted from back to front.
function landscape(layout, sky, moon, far, nearby, dark, light) {
  const ridge = (list) => {
    const knots = pointsOf(list);
    const last = knots.at(-1);
    return [spot(0, knots[0].y), ...knots.slice(1).map((b, i) => spot((knots[i].x + b.x) / 2, (knots[i].y + b.y) / 2)), last, spot(1, last.y), spot(1, 1), spot(0, 1)];
  };
  const left = layout.houseX;
  const right = left + layout.houseWide;
  const top = layout.houseTop;
  const bottom = top + layout.houseWide * 0.75;
  const middle = (left + right) / 2;
  return [
    fill(rectangle([0, 0, 1, 1]), sky),
    fill(oval(layout.moon.x, layout.moon.y, 0.045), moon),
    fill(ridge(layout.farHills), far),
    fill(ridge(layout.nearHills), nearby),
    fill([spot(middle - 0.07, 1), spot(middle, 1), spot(middle + 0.015, bottom), spot(middle - 0.015, bottom)], light),
    fill(rectangle([left, top, right, bottom]), light),
    fill([spot(left - 0.02, top), spot(middle, top - layout.houseWide * 0.5), spot(right + 0.02, top)], dark),
    fill(rectangle([middle - 0.015, bottom - 0.08, middle + 0.015, bottom]), dark),
    fill(rectangle([right - 0.05, top + 0.03, right - 0.015, top + 0.065]), dark),
    ...layout.trees.flatMap((tree) => [
      ink(straight(spot(tree.x, tree.y - 0.03), tree), 0.012, dark),
      fill([spot(tree.x, tree.y - 0.2), spot(tree.x + 0.05, tree.y - 0.03), spot(tree.x - 0.05, tree.y - 0.03)], dark),
    ]),
  ];
}

function mannequin(figure) {
  const s = figure.scale;
  const black = "#000000";
  const limb = (from, to, wide) => ink(straight(from, to, 6), wide * s, black);
  const starts = [...figure.shoulders, ...figure.hipJoints];
  return [
    fill(oval(figure.head.x, figure.head.y, 0.024 * s, 0.032 * s), black),
    limb(figure.neck, figure.chest, 0.026),
    fill([figure.shoulders[0], figure.shoulders[1], figure.hipJoints[1], figure.hipJoints[0]], black),
    fill(oval(figure.chest.x, figure.chest.y, 0.036 * s, 0.05 * s), black),
    limb(figure.chest, figure.hips, 0.05),
    fill(oval(figure.hips.x, figure.hips.y, 0.034 * s, 0.028 * s), black),
    ...figure.limbs.flatMap(([middle, end], index) => {
      const thick = index < figure.shoulders.length ? 0.02 : 0.03;
      return [limb(starts[index], middle, thick), limb(middle, end, thick * 0.8)];
    }),
  ];
}

// Where two lines cross, each given by two points.
function crossing(a, b, c, d) {
  const bottom = (a.x - b.x) * (c.y - d.y) - (a.y - b.y) * (c.x - d.x);
  if (Math.abs(bottom) < 1e-6) return b;
  const t = ((a.x - c.x) * (c.y - d.y) - (a.y - c.y) * (c.x - d.x)) / bottom;
  return spot(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t);
}

function boxFrom(corner, layout) {
  const top = spot(corner[0], corner[1]);
  const bottom = spot(corner[2], corner[3]);
  const toward = (from, to, x) => spot(x, from.y + (to.y - from.y) * (x - from.x) / (to.x - from.x));
  const wide = Math.min(0.13, 0.4 * Math.min(top.x - layout.vanishLeft.x, layout.vanishRight.x - top.x));
  const lt = toward(top, layout.vanishLeft, top.x - wide);
  const lb = toward(bottom, layout.vanishLeft, top.x - wide);
  const rt = toward(top, layout.vanishRight, top.x + wide);
  const rb = toward(bottom, layout.vanishRight, top.x + wide);
  // Below the horizon you see the top, above it the underside.
  const [l, r] = corner[1] > layout.horizon ? [lt, rt] : [lb, rb];
  const back = crossing(l, layout.vanishRight, r, layout.vanishLeft);
  return [[top, bottom], [top, lt], [bottom, lb], [top, rt], [bottom, rb], [lt, lb], [rt, rb], [l, back], [r, back]].map(([a, b]) => ink(straight(a, b)));
}

// One-line letters for the lettering demo: points as x and height, where 0 is the baseline, 10 the
// x-height, and 18 the cap line.
const LETTERS = {
  a: "7,8 4,10 0.5,5 3.5,0 7,4|7,10 7,2 8.5,0",
  b: "0,18 0,9 0,0|0,4 3.5,10 7,5 3.5,0 0,2",
  c: "7,8 4,10 0.5,5 4,0 7,2",
  d: "7,8 4,10 0.5,5 3.5,0 7,4|7,18 7,9 7,0",
  e: "0.8,5 7,6 4,10 0.5,5 4,0 7,2",
  f: "6,17 3,18 2,13 2,0",
  g: "7,8 4,10 0.5,5 3.5,0 7,4|7,10 7,0 6,-6 1,-5",
  h: "0,18 0,9 0,0|0,5 3.5,10 6.5,6 6.5,0",
  i: "1,10 1,5 1,0",
  k: "0,18 0,9 0,0|6,10 3,7 0,4|2,5.5 4,3 6.5,0",
  l: "1,18 1,9 1,0",
  m: "0,10 0,5 0,0|0,5 2.8,10 5,6 5,0|5,5 7.8,10 10,6 10,0",
  n: "0,10 0,5 0,0|0,5 3.5,10 6.5,6 6.5,0",
  o: "4,10 0.5,5 4,0 7.5,5 4,10",
  p: "0,10 0,2 0,-7|0,4 3.5,10 7,5 3.5,0 0,2",
  q: "7,8 4,10 0.5,5 3.5,0 7,4|7,10 7,2 7,-7",
  r: "0,10 0,5 0,0|0,5 2,9 5,10",
  s: "6,8.5 3.5,10 1,7.5 5.5,3 3,0 0.5,1.5",
  t: "2,18 2,8 3,1 5,0",
  u: "0,10 0,4 3,0 6.5,5|6.5,10 6.5,5 6.5,0",
  v: "0,10 1.7,5 3.5,0|3.5,0 5.2,5 7,10",
  w: "0,10 1.4,5 2.8,0|2.8,0 4.2,5 5.5,10|5.5,10 6.8,5 8.2,0|8.2,0 9.6,5 11,10",
  x: "0,10 3.5,5 7,0|7,10 3.5,5 0,0",
  y: "0,10 1.7,5 3.5,0|7,10 3.5,0 1.5,-6",
  z: "0,10 7,10|7,10 0,0|0,0 7,0",
};

function lettered(word, row) {
  const unit = (row[3] - row[2]) / 10;
  const high = (row[3] - row[1]) / 18;
  let pen = row[0] + 0.01;
  return [...word].flatMap((letter) => {
    const strokes = (LETTERS[letter] ?? "").split("|").filter(Boolean).map((stroke) => stroke.split(" ").map((it) => it.split(",").map(Number)));
    // Points above the x-height stretch to the cap line instead.
    const marks = strokes.map((stroke) => ink(smooth(stroke.map(([x, y]) => spot(pen + x * unit, row[3] - (y > 10 ? y * high : y * unit))), 10), 0.008));
    pen += (Math.max(4, ...strokes.flat().map((it) => it[0])) + 3.2) * unit;
    return marks;
  });
}

const twoTone = (dark, middle, light) => (t) => (t < 0.5 ? blend(dark, middle, t * 2) : blend(middle, light, t * 2 - 1));

// How a careful hand would solve the exercise, mark by mark.
export function warmupDemo(kind, layout) {
  const study = layout.study;
  switch (kind) {
    case "STRAIGHT_LINES": return layout.dots.map(([from, to]) => ink(straight(from, to)));
    case "HATCHING": return layout.hatchBoxes.flatMap((it) => hatch(it, 0.02, () => true).map((line) => ink(line, 0.006)));
    case "ELLIPSES": return layout.ellipseBoxes.map((it) => ink(oval((it[0] + it[2]) / 2, (it[1] + it[3]) / 2, (it[2] - it[0]) / 2, (it[3] - it[1]) / 2)));
    case "TRACING": return layout.tracePaths.map((it) => ink(it));
    case "SILHOUETTES": return layout.figures.flatMap(mannequin);
    case "SPHERE_LIGHT": case "CUBE_SHADOW": return lightForms(kind, layout).flatMap(litForm);
    case "THREE_VALUES": return landscape(layout, gray(0.92), gray(0.92), gray(0.55), gray(0.16), gray(0.55), gray(0.92));
    case "VALUE_SCALE": return layout.valueBoxes.map((it, index) => fill(rectangle(it), gray(0.92 - 0.8 * index / (layout.valueBoxes.length - 1))));
    case "ONE_HUE": return landscape(layout, "#F3D9BE", "#FFF4E2", "#E0A278", "#C4683F", "#6B3226", "#B9C4B4");
    case "WARM_COOL": return ball(...layout.colorSphere, layout.suns[0], twoTone(0x3F4A7A, 0xB07A86, 0xFFDC96));
    case "HUE_SHIFT": return ball(...layout.colorSphere, layout.suns[0], twoTone(0x8E2A4F, 0xDC5A3C, 0xF9C25A));
    case "FACE_EYE": case "FACE_NOSE": case "FACE_LIPS": {
      const shape = feature(kind, layout);
      return [...hatch(shape.shade.bounds, 0.015, shape.shade.contains).map((it) => ink(it, 0.006, SHADE)), ...shape.contours.map((it) => ink(it))];
    }
    case "PERSPECTIVE": return layout.corners.flatMap((it) => boxFrom(it, layout));
    case "GRADIENT": {
      const it = layout.blendBox;
      const horizontal = it[2] - it[0] > it[3] - it[1];
      const strips = 40;
      const marks = indices(strips).map((index) => {
        const from = index / strips;
        const to = (index + 1) / strips;
        const area = horizontal ? [it[0] + (it[2] - it[0]) * from, it[1], it[0] + (it[2] - it[0]) * to, it[3]] : [it[0], it[1] + (it[3] - it[1]) * from, it[2], it[1] + (it[3] - it[1]) * to];
        return fill(rectangle(area), gray(0.1 + 0.85 * (layout.blendDarkFirst ? from : 1 - from)));
      });
      return layout.blendDarkFirst ? marks : marks.reverse();
    }
    case "MIRROR": return [ink(layout.mirrorHalf.map((it) => spot(1 - it.x, it.y)))];
    case "LETTERING": return layout.letterRows.flatMap((row, index) => lettered(layout.letterWords[index], row));
    case "ANGLES": {
      const copy = study.shape.map((it) => spot(it.x + study.shapeShift, it.y));
      return copy.slice(1).map((it, index) => ink(straight(it, copy[(index + 2) % copy.length])));
    }
    case "WRAP": return study.tubes.flatMap((tube) => [1, 2, 3, 4, 5].map((it) => ink(tube.band(it / 6))));
    case "FACE_THIRDS": return study.heads.flatMap((head) => FACE_LINES.map((down) => ink(straight(head.at(down, -0.82), head.at(down, 0.82)))));
    case "AIR": return indices(study.ridgeCount).map((index) => fill([...indices(41).map((i) => spot(i / 40, study.ridgeTop(index, i / 40))), spot(1, 1), spot(0, 1)], gray(0.84 - 0.68 * index / (study.ridgeCount - 1))));
    case "COLOR_MATCH": return study.swatches.map((color, index) => fill(rectangle(study.answerBox(index)), css(color)));
    default: return [];
  }
}

// Draws the first part of a demo, growing the stroke it's on and fading in the shape it's on.
export function drawDemo(c, marks, progress, size) {
  c.save();
  c.lineCap = "round";
  c.lineJoin = "round";
  // Longer strokes take longer, but never so long that the short ones flash by.
  const weights = marks.map((mark) => (mark.width === 0 ? 0.35 : 0.12 + mark.points.slice(1).reduce((sum, b, i) => sum + distance(mark.points[i], b), 0)));
  let left = weights.reduce((sum, it) => sum + it, 0) * clamp(progress, 0, 1);
  let tip = null;
  marks.forEach((mark, index) => {
    if (left <= 0) return;
    const share = Math.min(1, left / weights[index]);
    left -= weights[index];
    const count = mark.width === 0 || progress >= 1 ? mark.points.length : Math.max(2, Math.trunc(mark.points.length * share));
    c.beginPath();
    mark.points.slice(0, count).forEach((it, at) => (at === 0 ? c.moveTo(it.x * size, it.y * size) : c.lineTo(it.x * size, it.y * size)));
    if (mark.width === 0) {
      c.globalAlpha = share;
      c.fillStyle = mark.color;
      c.closePath();
      c.fill();
      c.globalAlpha = 1;
    } else {
      c.lineWidth = mark.width * size;
      c.strokeStyle = mark.color;
      c.stroke();
      if (share < 1 && progress < 1) tip = mark.points[count - 1];
    }
  });
  if (tip) {
    c.fillStyle = "#D85A30";
    c.beginPath();
    c.arc(tip.x * size, tip.y * size, size * 0.016, 0, 2 * PI);
    c.fill();
  }
  c.restore();
}

// Lessons show the same example every time, while each session lays its exercise out fresh.
export const demoLayout = (level) => new WarmupLayout(7, level);

// Paints the solved exercise once, for a card.
export function paintSolved(canvas, kind) {
  const layout = demoLayout(1);
  const c = canvas.getContext("2d");
  drawWarmupGuide(c, kind, canvas.width, canvas.height, layout);
  drawDemo(c, warmupDemo(kind, layout), 1, canvas.width);
}

// Plays an exercise being solved over its guide, again and again, while the canvas is on the page.
export class DemoPlayer {
  constructor(canvas) {
    this.canvas = canvas;
    this.still = matchMedia("(prefers-reduced-motion: reduce)").matches;
  }

  show(kind, layout) {
    const size = this.canvas.width;
    this.guide = new OffscreenCanvas(size, size);
    drawWarmupGuide(this.guide.getContext("2d"), kind, size, size, layout);
    this.marks = warmupDemo(kind, layout);
    this.lasting = Math.min(6000, 1800 + this.marks.length * 160);
    this.replay();
  }

  replay() {
    this.startedAt = performance.now();
    cancelAnimationFrame(this.frame);
    this.draw();
  }

  draw() {
    const time = performance.now() - this.startedAt;
    const c = this.canvas.getContext("2d");
    const size = this.canvas.width;
    c.clearRect(0, 0, size, size);
    c.drawImage(this.guide, 0, 0);
    drawDemo(c, this.marks, this.still ? 1 : (time - 400) / this.lasting, size);
    if (this.still) return;
    if (time > this.lasting + 2200) this.startedAt = performance.now();
    this.frame = requestAnimationFrame(() => {
      if (this.canvas.isConnected) this.draw();
    });
  }
}

// --- Progress, from Practice in Lessons.kt -------------------------------------------------------

export const LEVEL_NAMES = ["Easy", "Medium", "Hard"];
const FLAT_KINDS = ["FACE_EYE", "FACE_NOSE", "FACE_LIPS", "THREE_VALUES", "ONE_HUE", "WARM_COOL", "HUE_SHIFT", "CUBE_SHADOW", "GRADIENT"];

export const levelsOf = (kind) => (FLAT_KINDS.includes(kind) ? [1] : [1, 2, 3]);

// Your best score at each level of each exercise, kept in this browser.
export const practice = {
  best(kind, level) {
    try {
      return Number(localStorage.getItem(`cappuccino.practice.${kind}.${level}`) ?? 0);
    } catch {
      return 0;
    }
  },
  passed(kind, level) {
    return this.best(kind, level) >= PASSING_SCORE;
  },
  mastered(kind) {
    return levelsOf(kind).every((level) => this.passed(kind, level));
  },
  // The level to practice next: the first one you haven't passed, or the hardest.
  next(kind) {
    return levelsOf(kind).find((level) => !this.passed(kind, level)) ?? levelsOf(kind).at(-1);
  },
  // Keeps a score when it beats the best so far, and returns what the best was before.
  record(kind, level, score) {
    const before = this.best(kind, level);
    try {
      if (score > before) localStorage.setItem(`cappuccino.practice.${kind}.${level}`, score);
    } catch {
      // Private windows may refuse; the score then lasts for this visit.
    }
    return before;
  },
};
