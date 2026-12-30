#!/usr/bin/env python3
"""Draws the 3D panel's pictures of poses and hands. Run it again after changing either.

Writes app/src/main/res/drawable-nodpi/model_poses.png, a column for each pose, and
model_hands.png, a column for each hand; a woman's in the first row and a man's in the second.
"""
import os
import struct
import subprocess
import tempfile
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
WIDTH, HEIGHT = 96, 120
HANDS = 5


def png(path, width, height, rgba):
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body))

    rows = b"".join(b"\0" + rgba[y * width * 4:(y + 1) * width * 4] for y in range(height))
    with open(path, "wb") as out:
        out.write(b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
                  + chunk(b"IDAT", zlib.compress(rows, 9)) + chunk(b"IEND", b""))


def sheet(tool, path, lines, columns):
    drawn = subprocess.run([tool, str(WIDTH), str(HEIGHT)], input=("\n".join(lines) + "\n").encode(), capture_output=True, check=True)
    cell = WIDTH * HEIGHT * 4
    rows = len(lines) // columns
    out = bytearray(len(drawn.stdout))
    for index in range(len(lines)):
        row, column = divmod(index, columns)
        for y in range(HEIGHT):
            start = ((row * HEIGHT + y) * columns + column) * WIDTH * 4
            source = index * cell + y * WIDTH * 4
            line = bytearray(drawn.stdout[source:source + WIDTH * 4])
            for x in range(0, len(line), 4):  # PNG keeps color apart from alpha.
                alpha = line[x + 3]
                if 0 < alpha < 255:
                    for k in range(3):
                        line[x + k] = min(255, line[x + k] * 255 // alpha)
            out[start:start + WIDTH * 4] = line
    png(path, columns * WIDTH, rows * HEIGHT, bytes(out))


def main():
    poses = subprocess.run(
        ["node", "--input-type=module", "-e",
         "const m = await import(process.argv[1]); for (const [, p] of m.MANNEQUIN_POSES) console.log([...p].join(' '));",
         os.path.join(ROOT, "web/figure.js")], capture_output=True, check=True, text=True).stdout.splitlines()
    with tempfile.TemporaryDirectory() as folder:
        tool = os.path.join(folder, "thumbs")
        engine = os.path.join(ROOT, "engine")
        subprocess.run(["c++", "-std=c++20", "-O2", "-I" + engine + "/src", engine + "/tools/model_thumbs.cpp"]
                       + [f"{engine}/src/{name}.cpp" for name in ("model3d", "town", "people", "face", "human", "human_data")] + ["-o", tool], check=True)
        res = os.path.join(ROOT, "app/src/main/res/drawable-nodpi")
        os.makedirs(res, exist_ok=True)
        sheet(tool, os.path.join(res, "model_poses.png"),
              [f"0 {body} 0 0.5 0.1 {pose}" for body in (0, 1) for pose in poses], len(poses))
        sheet(tool, os.path.join(res, "model_hands.png"),
              [f"6 {body} {hand} -0.5 0.05" for body in (0, 1) for hand in range(HANDS)], HANDS)


if __name__ == "__main__":
    main()
