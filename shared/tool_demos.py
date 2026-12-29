#!/usr/bin/env python3
"""Writes assets/tool_demos.json, the short animations that show what each tool does. Both apps play it.

A demo is a list of flat shapes on a 120 by 72 page, drawn in order, over four seconds that loop.
Each shape is a dict:
  p  points, x and y in turn          f  fill           l, w  line color and width
  g  [color, color, x0, y0, x1, y1]   in clip outline   o     center for scale and turns
  k  keyframes by property, [time, value, ...] with times from 0 to 1:
     a alpha, x y moves, z scale, r degrees, d how much of the line is drawn,
     m blend toward the outline in q, c blend toward the fill in f2
  s  1 when its moves ease in and out  t  1 for a dashed selection line that crawls

Usage: tool_demos.py   (then commit the JSON; the names and lines also need Spanish in Translations.kt)
"""
import json
import math
import os

INK, ACCENT, BLUE, GREEN, YELLOW = "#2A1D16", "#D85A30", "#378ADD", "#1D9E75", "#F2B84B"
PAPER, SHADE, PANEL, ROW, WHITE = "#FBF6EC", "#CDBFAE", "#2C2C2A", "#5A5A56", "#FFFFFF"
SKY, HILL, SUN = "#F3C9A5", "#7C5A7A", "#FFF1D0"
demos = {}


def flat(points):
    return [round(v, 1) for point in points for v in point]


def oval(cx, cy, rx, ry=None, n=28):
    ry = rx if ry is None else ry
    return [(cx + rx * math.cos(i * math.tau / n), cy + ry * math.sin(i * math.tau / n)) for i in range(n + 1)]


def box(x, y, w, h, r=0):
    if not r:
        return [(x, y), (x + w, y), (x + w, y + h), (x, y + h), (x, y)]
    out = []
    for cx, cy, a in ((x + w - r, y + r, -90), (x + w - r, y + h - r, 0), (x + r, y + h - r, 90), (x + r, y + r, 180)):
        out += [(cx + r * math.cos(math.radians(a + s)), cy + r * math.sin(math.radians(a + s))) for s in (0, 30, 60, 90)]
    return out + out[:1]


def curve(*points, n=8):
    """A smooth line through the points."""
    p = [points[0], *points, points[-1]]
    out = []
    for i in range(1, len(p) - 2):
        for s in range(n):
            t = s / n
            out.append(tuple(0.5 * (2 * p[i][j] + (p[i + 1][j] - p[i - 1][j]) * t
                                    + (2 * p[i - 1][j] - 5 * p[i][j] + 4 * p[i + 1][j] - p[i + 2][j]) * t * t
                                    + (3 * p[i][j] - p[i - 1][j] - 3 * p[i + 1][j] + p[i + 2][j]) * t ** 3) for j in (0, 1)))
    return out + [points[-1]]


def fill(points, color, **more):
    return {"p": flat(points), "f": color, **more}


def line(points, color=INK, width=2.4, **more):
    return {"p": flat(points), "l": color, "w": width, **more}


def show(start, end=None, fade=0.04):
    keys = [0, 0, start, 0, min(1, start + fade), 1] if start > 0 else [0, 1]
    return keys + ([end, 1, min(1, end + fade), 0] if end else [])


def along(points, t0, t1, n=14):
    """Where the pen is while it follows points from t0 to t1."""
    lengths = [0]
    for a, b in zip(points, points[1:]):
        lengths.append(lengths[-1] + math.dist(a, b))
    xs, ys = [], []
    for i in range(n + 1):
        want = lengths[-1] * i / n
        j = next((k for k in range(1, len(lengths)) if lengths[k] >= want - 1e-6), len(lengths) - 1)
        part = (want - lengths[j - 1]) / ((lengths[j] - lengths[j - 1]) or 1)
        t = round(t0 + (t1 - t0) * i / n, 3)
        xs += [t, round(points[j - 1][0] + (points[j][0] - points[j - 1][0]) * part, 1)]
        ys += [t, round(points[j - 1][1] + (points[j][1] - points[j - 1][1]) * part, 1)]
    return xs, ys


def pen(*moves, end=0.9):
    """A pen that visits each (points, t0, t1), gliding between them."""
    xs, ys = [], []
    for points, t0, t1 in moves:
        x, y = along(points, t0, t1)
        xs += x
        ys += y
    keys = {"x": xs, "y": ys, "a": [0, 0, max(0, moves[0][1] - 0.06), 0, moves[0][1], 1, end, 1, min(1, end + 0.05), 0]}
    return [fill([(0, 0), (1.6, -4.6), (4.6, -1.6), (0, 0)], INK, k=keys),
            fill([(1.6, -4.6), (13, -16), (16, -13), (4.6, -1.6), (1.6, -4.6)], ACCENT, k=keys)]


def tap(x, y, t):
    """A ring where the pen taps."""
    return line(oval(x, y, 4), ACCENT, 1.2, o=[x, y], k={"a": [0, 0, t - 0.01, 0, t, 0.9, t + 0.1, 0], "z": [0, 0.4, t, 0.4, t + 0.1, 1.8]})


def draw(points, t0, t1, color=INK, width=2.4, **more):
    keys = {"d": [t0, 0, t1, 1], **more.pop("k", {})}
    return line(points, color, width, k=keys, **more)


def still(x, y, *times):
    return [([(x, y), (x, y)], t, t + 0.02) for t in times]


def demo(name, text, *parts):
    shapes = []
    for part in parts:
        shapes += part if isinstance(part, list) else [part]
    demos[name] = {"text": text, "shapes": shapes}


# --- Painting ------------------------------------------------------------------------------------

wave = curve((18, 48), (38, 22), (58, 46), (78, 24), (102, 40))
demo("Brushes", "Tap to paint with your last brush. Tap again to choose another.",
     draw(curve((16, 24), (44, 14), (72, 26), (104, 16)), 0.08, 0.3, INK, 2), draw(curve((16, 42), (44, 32), (72, 44), (104, 34)), 0.36, 0.58, BLUE, 6),
     draw(curve((16, 60), (44, 50), (72, 62), (104, 52)), 0.64, 0.86, ACCENT, 11, k={"a": [0, 0.75]}),
     pen((curve((16, 24), (44, 14), (72, 26), (104, 16)), 0.08, 0.3), (curve((16, 42), (44, 32), (72, 44), (104, 34)), 0.36, 0.58),
         (curve((16, 60), (44, 50), (72, 62), (104, 52)), 0.64, 0.86)))

rub = [(20, 36), (100, 36)]
demo("Eraser", "Takes paint off the layer you're on. The layers below stay.",
     fill(box(12, 16, 96, 40, 6), BLUE), draw(rub, 0.15, 0.75, PAPER, 13), pen((rub, 0.15, 0.75)))

mix = curve((40, 24), (80, 30), (42, 38), (80, 46), (48, 52))
demo("Smudge", "Drags wet paint around, so two colors melt into each other.",
     fill(box(14, 14, 46, 44, 4), YELLOW), fill(box(60, 14, 46, 44, 4), BLUE),
     {"p": flat(box(44, 14, 32, 44)), "g": [YELLOW, BLUE, 44, 0, 76, 0], "k": {"a": [0, 0, 0.15, 0, 0.8, 1]}},
     pen((mix, 0.12, 0.82)))


def flower(cx, cy, **more):
    return [fill(oval(cx + 6.5 * math.cos(a * math.tau / 5), cy + 6.5 * math.sin(a * math.tau / 5), 5), ACCENT, **more) for a in range(5)] + [
        fill(oval(cx, cy, 3.6), YELLOW, **more)]


scrub = curve((76, 28), (94, 30), (76, 36), (94, 40), (78, 46))
demo("Clone", "Paints with another part of your picture. The ring shows where it copies from.",
     flower(32, 37), flower(86, 37, k={"a": [0, 0, 0.3, 0, 0.75, 1]}),
     line(oval(0, 0, 6), INK, 1.2, t=1, k={"x": [round(v - 54, 1) if i % 2 else v for i, v in enumerate(along(scrub, 0.25, 0.8)[0])], "y": along(scrub, 0.25, 0.8)[1]}),
     pen((scrub, 0.25, 0.8)))

cup = curve((36, 24), (38, 50), (60, 58), (82, 50), (84, 24)) + [(36, 24)]
demo("Fill", "Tap inside a shape to flood it with your color.",
     fill(cup, ACCENT, o=[60, 40], k={"z": [0, 0, 0.35, 0, 0.55, 1]}), line(cup, INK, 2.6), tap(60, 40, 0.33), pen(*still(60, 40, 0.25, 0.4), end=0.6))

pull = [(24, 20), (96, 52)]
demo("Gradient", "Drag from one side to the other, and the color fades along the way.",
     {"p": flat(box(12, 10, 96, 52, 4)), "g": [ACCENT, SUN, 24, 20, 96, 52], "k": {"a": [0, 0, 0.3, 0, 0.7, 1]}},
     draw(pull, 0.2, 0.7, INK, 1.4), pen((pull, 0.2, 0.7)))

leaf = curve((30, 50), (34, 24), (62, 14), (92, 20), (88, 44), (60, 56), (30, 50))
demo("Lasso fill", "Draw an outline, and it fills as soon as you lift the pen.",
     fill(leaf, GREEN, k={"a": show(0.68)}), draw(leaf, 0.1, 0.65, INK, 1.6), pen((leaf, 0.1, 0.65), end=0.7))

around = curve((62, 34), (68, 18), (86, 16), (98, 32), (90, 50), (72, 50), (62, 34))
demo("Lasso", "Draw around a part to work only there: move it, fill it, or recolor it.",
     fill(oval(34, 36, 13), BLUE), fill(oval(80, 34, 11), ACCENT, s=1, k={"y": [0, 0, 0.66, 0, 0.82, 12]}),
     draw(around, 0.08, 0.5, INK, 1.4, k={"a": show(0, 0.52)}), line(around, INK, 1.4, t=1, s=1, k={"a": show(0.52), "y": [0, 0, 0.66, 0, 0.82, 12]}),
     pen((around, 0.08, 0.5), end=0.52))

demo("Magic wand", "Tap a color to select the whole area it covers.",
     fill(box(12, 10, 96, 52, 4), SKY), fill(leaf, GREEN), fill(oval(96, 20, 6), SUN),
     line(leaf, INK, 1.6, t=1, k={"a": show(0.4)}), tap(60, 36, 0.36), pen(*still(60, 36, 0.28, 0.42), end=0.55))

demo("Add to selection", "Keeps what's selected and adds the next area you draw.",
     line(oval(44, 36, 18), INK, 1.5, t=1), draw(oval(74, 36, 18), 0.15, 0.6, INK, 1.4, k={"a": show(0, 0.62)}),
     line(oval(74, 36, 18), INK, 1.5, t=1, k={"a": show(0.62)}), fill(oval(44, 36, 18), BLUE, k={"a": [0, 0.35]}),
     fill(oval(74, 36, 18), BLUE, k={"a": [0, 0, 0.62, 0, 0.7, 0.35]}), pen((oval(74, 36, 18), 0.15, 0.6), end=0.64))
demo("Remove from selection", "Takes the next area you draw out of the selection.",
     fill(oval(52, 36, 22), BLUE, k={"a": [0, 0.35]}), line(oval(52, 36, 22), INK, 1.5, t=1),
     draw(oval(78, 36, 14), 0.15, 0.6, INK, 1.4, k={"a": show(0, 0.62)}), fill(oval(78, 36, 14), PAPER, k={"a": show(0.62)}),
     line(curve((66.5, 28), (64, 36), (66.5, 44)), INK, 1.5, t=1, k={"a": show(0.64)}), pen((oval(78, 36, 14), 0.15, 0.6), end=0.64))


# --- Layers --------------------------------------------------------------------------------------

def rows(count, on, y=14, gone=None, **more):
    """A little layers list at the right, top layer first."""
    out = [fill(box(82, 6, 34, 60, 5), PANEL)]
    for i in range(count):
        out.append(fill(box(85, y + i * 15 - 4, 28, 13, 3), ACCENT if i == on else ROW, **(more if i == gone else {})))
    return out


def thumb(row, points, color, y=14, **more):
    """A shape from the canvas, small in its row."""
    cx, cy = 92, y + row * 15 + 2.5
    return [fill(box(87, y + row * 15 - 2, 10, 9, 1), PAPER, **more),
            fill([(cx + (px - 42) * 0.13, cy + (py - 36) * 0.13) for px, py in points], color, **more)]


page = fill(box(6, 6, 70, 60, 3), WHITE)
body = oval(41, 36, 22)
sprout = curve((22, 52), (18, 30), (36, 34), (44, 14), (56, 26), (52, 40), (64, 50), (42, 58), (22, 52))
demo("Layers", "Each layer is a clear sheet. Paint on one without touching the others.",
     fill([(20, 58), (84, 58), (100, 44), (36, 44)], SKY, s=1, k={"y": [0, 0, 0.15, 0, 0.4, 4, 0.8, 4, 0.95, 0]}),
     fill(oval(60, 51, 14, 4.5), HILL, s=1, k={"y": [0, 0, 0.15, 0, 0.4, -10, 0.8, -10, 0.95, 0]}),
     line([(20, 58), (84, 58), (100, 44), (36, 44), (20, 58)], SHADE, 1, s=1, k={"y": [0, 0, 0.15, 0, 0.4, -10, 0.8, -10, 0.95, 0]}),
     line(curve((44, 50), (56, 47), (66, 54), (78, 49)), ACCENT, 2.4, s=1, k={"y": [0, 0, 0.15, 0, 0.4, -26, 0.8, -26, 0.95, 0]}),
     line([(20, 58), (84, 58), (100, 44), (36, 44), (20, 58)], SHADE, 1, s=1, k={"y": [0, 0, 0.15, 0, 0.4, -26, 0.8, -26, 0.95, 0]}))

frame = box(30, 22, 32, 28)
turn = {"z": [0, 1, 0.2, 1, 0.5, 1.4, 1, 1.4], "r": [0, 0, 0.55, 0, 0.8, 18]}
demo("Transform", "Move, resize, turn, or distort everything on the layer.",
     fill([(46, 24), (60, 48), (32, 48), (46, 24)], ACCENT, o=[46, 36], s=1, k={**turn, "x": [0, 14]}),
     line(frame, INK, 1.2, o=[46, 36], s=1, k={**turn, "x": [0, 14]}),
     [fill(box(x - 1.8, y - 1.8, 3.6, 3.6), BLUE, o=[46, 36], s=1, k={**turn, "x": [0, 14]}) for x, y in frame[:4]])

demo("Select", "Selects just what's drawn on this layer, whatever its shape.",
     page, fill(sprout, GREEN), rows(3, 1), thumb(1, sprout, GREEN),
     tap(99, 31, 0.3), line(sprout, INK, 1.6, t=1, k={"a": show(0.34)}))

demo("Liquify", "Push the paint like dough: move, swell, pinch, or twirl it.",
     fill(oval(60, 36, 20, n=40), BLUE, q=flat([(x + 20 * math.exp(-((y - 36) ** 2) / 60) * (1 if x > 60 else 0), y) for x, y in oval(60, 36, 20, n=40)]),
          s=1, k={"m": [0, 0, 0.25, 0, 0.7, 1]}),
     line(oval(0, 0, 9), INK, 1, k={"x": [0, 70, 0.25, 70, 0.7, 91], "y": [0, 36], "a": show(0.15, 0.85)}, s=1),
     fill(oval(54, 32, 2.4), INK), fill(oval(66, 32, 2.4), INK))


def scene(sky, hill, sun, t0=0.2, t1=0.7, **clip):
    """A small landscape whose colors change to these."""
    keys = {"c": [0, 0, t0, 0, t1, 1]}
    return [fill(box(6, 6, 108, 46, 3), SKY, f2=sky, k=keys, **clip), fill(oval(82, 24, 8), SUN, f2=sun, k=keys, **clip),
            fill([(6, 52), (6, 42), (28, 24), (46, 40), (62, 30), (88, 46), (114, 34), (114, 52)], HILL, f2=hill, k=keys, **clip)]


def slider(y=62, start=0.35, end=0.8, color=ACCENT):
    x = lambda v: 14 + 92 * v
    return [line([(14, y), (106, y)], SHADE, 2), line([(14, y), (106, y)], color, 2, k={"d": [0, start, 0.2, start, 0.7, end]}),
            fill(oval(0, y, 3.6), color, k={"x": [0, x(start), 0.2, x(start), 0.7, x(end)]})]


demo("Filters", "Blur, light, texture, and effects for the layer, with a preview before you keep it.",
     scene("#E9A07A", "#4B3357", "#FFFFFF"), [fill(oval(82, 24, r), SUN, k={"a": [0, 0, 0.2, 0, 0.7, 0.22]}) for r in (12, 17, 23)], slider())
demo("Adjust", "Changes the layer's light and color for good. For a change you can edit later, add an adjustment layer.",
     scene("#FBE3CC", "#9C7AA0", "#FFFFFF"), slider())
demo("Hue", "Turns every color around the wheel together.", scene("#A5D8F3", "#5A7C5F", "#E4F4FF"), slider(end=0.9))
demo("Levels", "Sets where black, white, and the middle fall, to clear a gray picture.",
     scene("#FFD9B0", "#3E2546", "#FFFFFF"), [fill([(14, 64), (30, 60), (46, 55), (62, 57), (84, 54), (106, 64)], SHADE)],
     [fill([(0, 63), (3.4, 69), (-3.4, 69)], INK, k={"x": [0, 14, 0.2, 14, 0.7, 34]}), fill([(0, 63), (3.4, 69), (-3.4, 69)], ACCENT, k={"x": [0, 106, 0.2, 106, 0.7, 90]})])
bent = curve((0, 24), (7, 10), (24, 0))
demo("Curves", "Bend the line: up is lighter, down is darker, for each tone on its own.",
     scene("#FDE7D3", "#A583A3", "#FFFFFF"), fill(box(78, 32, 34, 34, 3), PANEL),
     line([(83 + i * 1.5, 61 - i * 1.5) for i in range(17)], WHITE, 1.8,
          q=flat([(83 + i * 1.5, 61 - 24 * (i / 16) ** 0.45) for i in range(17)]), k={"m": [0, 0, 0.2, 0, 0.7, 1]}))
demo("Color balance", "Leans the shadows, middle tones, and lights toward a color.",
     scene("#F6D3A0", "#4A5F8A", "#FFF6D8"), slider(58, 0.5, 0.2, BLUE), slider(66, 0.5, 0.8, YELLOW))
demo("Recolor", "Paints everything in shades of one color, keeping its light and dark.",
     scene("#E8B7A2", "#8A3B1E", "#FBE9DF"), slider(62, 0.1, 0.8))
demo("Gradient map", "Swaps dark, middle, and light for colors you choose.",
     scene("#F2B84B", "#3B2A7A", "#FFF3C4"), {"p": flat(box(14, 58, 92, 8, 4)), "g": ["#3B2A7A", "#F2B84B", 14, 0, 106, 0], "k": {"a": show(0.2, fade=0.4)}})
demo("Depth fade", "Washes things toward the air's color, so they sit farther away.",
     scene("#F3C9A5", "#D9B3A2", "#FFF1D0"), slider())
demo("Time of day", "Relights the picture from dawn to night.",
     scene("#2B3566", "#141B3C", "#DCE6FF"), slider(end=0.95))

demo("Mask", "Paint to hide parts of a layer and erase to bring them back. Nothing is lost.",
     page, fill(body, BLUE), rows(3, 1), thumb(1, body, BLUE), fill(box(99, 27, 10, 9, 1), WHITE),
     line([(100, 31.5), (108, 31.5)], INK, 3, k={"d": [0.15, 0, 0.4, 1, 0.6, 1, 0.85, 0]}),
     line([(14, 36), (70, 36)], WHITE, 11, k={"d": [0.15, 0, 0.4, 1, 0.6, 1, 0.85, 0]}),
     pen(([(14, 36), (70, 36)], 0.15, 0.4), ([(70, 36), (14, 36)], 0.6, 0.85)))

stripes = [curve((12, 22 + i * 12), (30, 16 + i * 12), (50, 26 + i * 12), (72, 18 + i * 12)) for i in range(3)]
demo("Clip", "The layer shows only where the one below it has paint. Shade without leaving the shape.",
     page, fill(body, YELLOW), rows(3, 1), thumb(1, box(28, 24, 28, 24), ACCENT), thumb(2, body, YELLOW),
     [line(s, ACCENT, 6, k={"a": show(0, 0.42)}) for s in stripes], [line(s, ACCENT, 6, **{"in": flat(body)}, k={"a": show(0.42)}) for s in stripes],
     tap(99, 31, 0.4))

demo("Lock", "Locks the clear parts, so your brush only paints over what's already there.",
     page, fill(body, YELLOW), rows(3, 1), thumb(1, body, YELLOW),
     line(curve((101, 31), (101, 27), (106, 27), (106, 31)), WHITE, 1.2), fill(box(99.5, 30.5, 8, 5.5, 1), WHITE),
     [draw(s, 0.12 + i * 0.25, 0.32 + i * 0.25, BLUE, 7, **{"in": flat(body)}) for i, s in enumerate(stripes)],
     pen(*[(s, 0.12 + i * 0.25, 0.32 + i * 0.25) for i, s in enumerate(stripes)]))

small = oval(32, 40, 13)
demo("Duplicate", "Makes a copy of the layer right above it, to try things without risk.",
     page, fill(small, GREEN), fill(small, GREEN, s=1, k={"a": show(0.3), "x": [0, 0, 0.45, 0, 0.75, 20], "y": [0, 0, 0.45, 0, 0.75, -8]}),
     fill(box(82, 6, 34, 60, 5), PANEL), fill(box(85, 40, 28, 13, 3), ROW), thumb(2, small, GREEN, y=14),
     fill(box(85, 25, 28, 13, 3), ACCENT, s=1, k={"a": show(0.3), "y": [0, 15, 0.3, 15, 0.45, 0]}), thumb(1, small, GREEN, k={"a": show(0.42)}))

demo("Merge", "Joins the layer with the one below into a single layer.",
     page, fill(body, YELLOW), fill(oval(41, 36, 9), ACCENT), fill(box(82, 6, 34, 60, 5), PANEL), fill(box(85, 40, 28, 13, 3), ROW, k={"c": [0, 0, 0.55, 0, 0.62, 1]}, f2=ACCENT),
     thumb(2, body, YELLOW), fill(box(85, 25, 28, 13, 3), ACCENT, s=1, k={"y": [0, 0, 0.25, 0, 0.55, 15], "a": show(0, 0.55)}),
     thumb(1, oval(41, 36, 9), ACCENT, s=1, k={"y": [0, 0, 0.25, 0, 0.55, 15], "a": show(0, 0.55)}),
     fill(oval(92 - 0.1, 46.5, 1.4), ACCENT, k={"a": show(0.55)}))

demo("Group", "Puts the layer in a folder with the one below. Move or hide them together.",
     page, fill(body, YELLOW, k={"a": [0, 1, 0.68, 1, 0.74, 0]}), fill(oval(41, 36, 9), ACCENT, k={"a": [0, 1, 0.68, 1, 0.74, 0]}),
     fill(box(82, 6, 34, 60, 5), PANEL),
     fill(box(85, 11, 28, 10, 3), "#6B4226", k={"a": show(0.3)}), line([(88, 14.5), (90, 17.5), (92, 14.5)], WHITE, 1.2, k={"a": show(0.3)}),
     fill(oval(107, 16, 2), WHITE, k={"a": [0, 0, 0.3, 0, 0.34, 1, 0.66, 1, 0.7, 0.3]}), tap(107, 16, 0.66),
     [fill(box(85, 25 + i * 15, 28, 13, 3), ACCENT if i == 0 else ROW, s=1, k={"x": [0, 0, 0.3, 0, 0.45, 3]}) for i in (0, 1)],
     thumb(1, oval(41, 36, 9), ACCENT, s=1, k={"x": [0, 0, 0.3, 0, 0.45, 3]}), thumb(2, body, YELLOW, s=1, k={"x": [0, 0, 0.3, 0, 0.45, 3]}))

demo("Reference", "Fill and the magic wand follow this layer's lines, even when you paint on another.",
     page, fill(cup and [(x - 19, y - 4) for x, y in cup], ACCENT, o=[41, 36], k={"z": [0, 0, 0.45, 0, 0.62, 1]}), line([(x - 19, y - 4) for x, y in cup], INK, 2.4),
     rows(3, 2), thumb(1, box(24, 20, 34, 34), INK), thumb(2, body, ACCENT, k={"a": show(0.62)}), line(oval(105, 31.5, 3), YELLOW, 1.6),
     tap(41, 36, 0.43), pen(*still(41, 36, 0.35, 0.5), end=0.62))

demo("Add adjustment layer", "Recolors everything below it. Change it whenever you like, or paint on it to hide it.",
     scene("#2B3566", "#141B3C", "#DCE6FF", 0.15, 0.4), slider(end=0.9),
     line([(8, 44), (64, 44)], HILL, 12, k={"d": [0.55, 0, 0.8, 1]}, **{"in": [6, 52, 6, 42, 28, 24, 46, 40, 62, 30, 88, 46, 114, 34, 114, 52]}),
     pen(([(8, 44), (64, 44)], 0.55, 0.8)))

demo("Select layers", "Choose several layers to group, hide, merge, or delete them at once.",
     fill(box(32, 4, 56, 64, 6), PANEL), [fill(box(37, 9 + i * 19, 46, 16, 4), ROW, f2=ACCENT, k={"c": [0, 0, t, 0, t + 0.03, 1]}) for i, t in enumerate((0.2, 0.42, 2))],
     [fill(box(41, 12 + i * 19, 14, 10, 1.5), PAPER) for i in range(3)], tap(68, 17, 0.2), tap(68, 36, 0.42))


# --- The rest of the bars ------------------------------------------------------------------------

demo("Symmetry", "What you draw on one side appears on the other.",
     line([(60, 6), (60, 66)], ACCENT, 1, t=1),
     draw(curve((60, 16), (40, 10), (24, 26), (38, 44), (60, 56)), 0.12, 0.75, INK, 2.6),
     draw(curve((60, 16), (80, 10), (96, 26), (82, 44), (60, 56)), 0.12, 0.75, INK, 2.6),
     pen((curve((60, 16), (80, 10), (96, 26), (82, 44), (60, 56)), 0.12, 0.75)))

far = [(8, 36), (112, 36)]
demo("Perspective", "Lines to draw by that meet at the horizon.",
     line(far, SHADE, 1.2), [line([(60, 36), p], BLUE, 0.9, k={"d": [0, 0, 0.35, 1], "a": [0, 0.7]}) for p in ((8, 10), (8, 62), (112, 10), (112, 62), (34, 66), (86, 66))],
     draw([(78, 27), (100, 16), (100, 56), (78, 45), (78, 27)], 0.4, 0.8, INK, 2.2), pen(([(78, 27), (100, 16), (100, 56), (78, 45), (78, 27)], 0.4, 0.8)))

shaky = curve((14, 52), (28, 44), (40, 45), (54, 33), (68, 33), (82, 22), (104, 14))
demo("Drawing assist", "Your strokes straighten to follow the guide you turned on.",
     [line([(14, 52 + o), (104, 14 + o)], BLUE, 0.8, k={"a": [0, 0.5]}) for o in (-18, 0, 18)],
     draw(shaky, 0.15, 0.6, INK, 2.6, q=flat([(14 + 90 * i / (len(shaky) - 1), 52 - 38 * i / (len(shaky) - 1)) for i in range(len(shaky))]),
          k={"m": [0, 0, 0.62, 0, 0.72, 1]}), pen((shaky, 0.15, 0.6), end=0.64))

demo("Tools", "Blend, clone, fill, and select. Hold any of them to see how it works.",
     [fill(box(20 + i % 3 * 28, 10 + i // 3 * 28, 24, 24, 5), PANEL, f2=ACCENT, k={"c": [0, 0, 0.12 + i * 0.12, 0, 0.16 + i * 0.12, 1, 0.24 + i * 0.12, 1, 0.28 + i * 0.12, 0]}) for i in range(6)],
     fill(oval(32, 22, 5), WHITE), line(oval(60, 22, 5), WHITE, 1.6), fill(box(83, 17, 10, 10), WHITE),
     line(curve((27, 53), (32, 46), (37, 53)), WHITE, 1.8), line(oval(60, 50, 5), WHITE, 1.4, t=1), line([(83, 55), (93, 45)], WHITE, 2))

demo("References", "Keep photos beside your canvas while you draw.",
     fill(box(8, 8, 104, 56, 4), WHITE), draw(curve((22, 52), (34, 30), (46, 44), (60, 34)), 0.4, 0.85, INK, 2.2),
     [fill(box(66, 14, 38, 28, 3), SKY, s=1, k={"x": [0, 50, 0.1, 50, 0.3, 0]}), fill([(66, 42), (76, 24), (86, 36), (94, 30), (104, 42)], HILL, s=1, k={"x": [0, 50, 0.1, 50, 0.3, 0]})],
     pen((curve((22, 52), (34, 30), (46, 44), (60, 34)), 0.4, 0.85)), fill(box(112, 0, 8, 72), PAPER, k={"a": [0, 1, 0.3, 1, 0.31, 0]}))

demo("Art direction", "See your picture in grays, mirrored, or under a guide, without changing it.",
     scene("#D2D2D2", "#6A6A6A", "#F4F4F4", 0.25, 0.35), [line(p, WHITE, 1, k={"a": show(0.6)}) for p in ([(42, 6), (42, 52)], [(78, 6), (78, 52)], [(6, 21), (114, 21)], [(6, 37), (114, 37)])])

ring = [(60 + 21 * math.sin(i * math.tau / 6), 36 - 21 * math.cos(i * math.tau / 6)) for i in range(6)]
demo("QuickMenu", "Six shortcuts in a ring. Hold one to choose what it does.",
     [fill(oval(x, y, 7.5), PANEL, f2=ACCENT, o=[60, 36], s=1, k={"z": [0, 0, 0.1, 0, 0.3, 1], "c": [0, 0, 0.55, 0, 0.6, 1] if i == 1 else [0, 0]}) for i, (x, y) in enumerate(ring)],
     fill(oval(60, 36, 3), ACCENT), tap(*ring[1], 0.55))

out = os.path.join(os.path.dirname(os.path.abspath(__file__)), "assets", "tool_demos.json")
with open(out, "w", encoding="utf-8") as file:
    file.write("{\n" + ",\n".join(f"{json.dumps(name)}: {json.dumps(value, separators=(',', ':'))}" for name, value in demos.items()) + "\n}\n")
print(len(demos), "demos", os.path.getsize(out), "bytes")
