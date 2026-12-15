#!/usr/bin/env python3
"""Generates the TV banner (320x180) and launcher icons without external libs.

Clean TV look: solid dark background, a rounded-square play-button motif in
Pley green with a light triangle, plus the PLEY wordmark on the banner.
Everything is rendered at 4x and box-downsampled, so edges stay smooth
and crisp at 1x. Safe margins: banner content stays >= 24 px from the
edges, icon motif fills the central ~80% of the canvas.

Run:  python3 make-art.py
"""
import os
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))

BG = (13, 27, 42)         # solid dark navy background
GREEN = (34, 197, 94)     # Pley green, rounded play-button square
LIGHT = (240, 246, 252)   # play triangle + wordmark
CLEAR = (0, 0, 0, 0)      # transparent (icons)
SS = 4                    # supersampling factor

FONT = {
    'P': ["11110", "10001", "10001", "11110", "10000", "10000", "10000"],
    'L': ["10000", "10000", "10000", "10000", "10000", "10000", "11111"],
    'E': ["11111", "10000", "10000", "11110", "10000", "10000", "11111"],
    'Y': ["10001", "10001", "01010", "00100", "00100", "00100", "00100"],
}


def write_png(path, w, h, px):
    raw = bytearray()
    for row in px:
        raw.append(0)
        for c in row:
            raw.extend(c)

    def chunk(tag, data):
        body = tag + data
        return struct.pack('>I', len(data)) + body + \
            struct.pack('>I', zlib.crc32(body) & 0xffffffff)

    header = struct.pack('>IIBBBBB', w, h, 8, 6, 0, 0, 0)
    with open(path, 'wb') as f:
        f.write(b'\x89PNG\r\n\x1a\n')
        f.write(chunk(b'IHDR', header))
        f.write(chunk(b'IDAT', zlib.compress(bytes(raw), 9)))
        f.write(chunk(b'IEND', b''))


def rounded_square_inside(x, y, cx, cy, half, radius):
    """Signed-distance test for a rounded square centered at (cx, cy)."""
    qx = abs(x - cx) - (half - radius)
    qy = abs(y - cy) - (half - radius)
    ax = qx if qx > 0 else 0.0
    ay = qy if qy > 0 else 0.0
    d = (ax * ax + ay * ay) ** 0.5
    m = qx if qx > qy else qy
    if m < 0:
        d += m
    return d <= radius


def triangle_inside(x, y, cx, cy, half):
    """Right-pointing play triangle inside a square of half-size `half`,
    nudged right for optical centering."""
    ax, ay = cx - 0.38 * half, cy - 0.62 * half
    bx, by = cx - 0.38 * half, cy + 0.62 * half
    tx, ty = cx + 0.55 * half, cy

    def cross(ox, oy, px, py):
        return (px - ox) * (y - oy) - (py - oy) * (x - ox)

    d1 = cross(ax, ay, bx, by)
    d2 = cross(bx, by, tx, ty)
    d3 = cross(tx, ty, ax, ay)
    has_neg = d1 < 0 or d2 < 0 or d3 < 0
    has_pos = d1 > 0 or d2 > 0 or d3 > 0
    return not (has_neg and has_pos)


def render(w, h, paint):
    """Render `paint(x, y)` (float coords in output pixels) at SSx, then
    box-downsample to w x h RGBA rows."""
    W, H = w * SS, h * SS
    grid = [[paint(x / SS, y / SS) for x in range(W)] for y in range(H)]
    out = []
    n = SS * SS
    for y in range(h):
        row = []
        for x in range(w):
            r = g = b = a = 0
            for sy in range(SS):
                grow = grid[y * SS + sy]
                for sx in range(SS):
                    c = grow[x * SS + sx]
                    r += c[0]; g += c[1]; b += c[2]; a += c[3]
            row.append((r // n, g // n, b // n, a // n))
        out.append(row)
    return out


# --- banner layout (320x180, >=24 px safe margins) -----------------------
BANNER_W, BANNER_H = 320, 180
SQ_CX, SQ_CY, SQ_HALF, SQ_RAD = 80.0, 90.0, 52.0, 22.0
TXT_SCALE, TXT_GAP, TXT_X0, TXT_Y0 = 6, 6, 156, 69   # 7*6=42 px tall wordmark


def banner_paint(x, y):
    if rounded_square_inside(x, y, SQ_CX, SQ_CY, SQ_HALF, SQ_RAD):
        if triangle_inside(x, y, SQ_CX, SQ_CY, SQ_HALF):
            return LIGHT + (255,)
        return GREEN + (255,)
    col = int(x - TXT_X0)          # pixel column within the wordmark
    row = int((y - TXT_Y0) // TXT_SCALE)
    if col >= 0 and 0 <= row < 7:
        word = "PLEY"
        cw = 5 * TXT_SCALE + TXT_GAP
        idx, ox = divmod(col, cw)
        if 0 <= idx < len(word) and ox < 5 * TXT_SCALE \
                and FONT[word[idx]][row][ox // TXT_SCALE] == '1':
            return LIGHT + (255,)
    return BG + (255,)


# --- icon layout (square, motif in central ~80%) --------------------------
def icon_paint(n):
    c = n / 2.0
    half = 0.40 * n
    rad = 0.17 * n

    def paint(x, y):
        if rounded_square_inside(x, y, c, c, half, rad):
            if triangle_inside(x, y, c, c, half):
                return LIGHT + (255,)
            return GREEN + (255,)
        return CLEAR
    return paint


def main():
    banner = render(BANNER_W, BANNER_H, banner_paint)
    write_png(os.path.join(HERE, 'res', 'drawable', 'banner.png'),
              BANNER_W, BANNER_H, banner)
    densities = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for d, size in densities.items():
        folder = os.path.join(HERE, 'res', 'mipmap-' + d)
        os.makedirs(folder, exist_ok=True)
        write_png(os.path.join(folder, 'ic_launcher.png'), size, size,
                  render(size, size, icon_paint(size)))
    print('ok')


if __name__ == '__main__':
    main()
