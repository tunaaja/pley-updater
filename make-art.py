#!/usr/bin/env python3
"""Generates the TV banner (320x180) and launcher icons without external libs.

Run:  python3 make-art.py
"""
import os
import struct
import zlib

HERE = os.path.dirname(os.path.abspath(__file__))

BG = (13, 27, 42, 255)        # tumman navy
GREEN = (34, 197, 94, 255)    # vihirehen kehä
LIGHT = (240, 246, 252, 255)  # nuoli
TEXT = (226, 232, 240, 255)    # kirjaimet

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


def arrow_pixel(x, y, cx, cy, s):
    """Up-arrow centered at (cx, cy), scale s (head half-width)."""
    if cy - 2.0 * s <= y <= cy - 0.3 * s:
        t = (y - (cy - 2.0 * s)) / (1.7 * s)
        if abs(x - cx) <= s * t:
            return True
    if cy - 0.3 * s <= y <= cy + 1.7 * s:
        if abs(x - cx) <= 0.30 * s:
            return True
    return False


def banner():
    w, h = 320, 180
    cx, cy, r = 88, 90, 48
    txt_x, ty, scale, gap = 180, 62, 8, 7
    word = "PLEY"
    width = len(word) * 5 * scale + (len(word) - 1) * gap
    x0 = txt_x + (320 - 40 - txt_x - width) // 2
    px = [[BG for _ in range(w)] for _ in range(h)]
    for y in range(h):
        for x in range(w):
            if (x - cx) ** 2 + (y - cy) ** 2 <= r * r:
                px[y][x] = GREEN if not arrow_pixel(x, y, cx, cy, 13) else LIGHT
    for ch in word:
        g = FONT[ch]
        for gy in range(7):
            for gxx in range(5):
                if g[gy][gxx] == '1':
                    for sy in range(scale):
                        for sx in range(scale):
                            X, Y = x0 + gxx * scale + sx, ty + gy * scale + sy
                            if 0 <= X < w and 0 <= Y < h:
                                px[Y][X] = TEXT
        x0 += 5 * scale + gap
    write_png(os.path.join(HERE, 'res', 'drawable', 'banner.png'), w, h, px)


def icon(size):
    n = size
    c = (n - 1) / 2.0
    r = 0.47 * n
    s = r * 0.48
    px = [[(0, 0, 0, 0) for _ in range(n)] for _ in range(n)]
    for y in range(n):
        for x in range(n):
            if (x - c) ** 2 + (y - c) ** 2 <= r * r:
                px[y][x] = GREEN if not arrow_pixel(x, y, c, c + 0.05 * n, s) else LIGHT
    return px


def main():
    banner()
    densities = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
    for d, size in densities.items():
        folder = os.path.join(HERE, 'res', 'mipmap-' + d)
        os.makedirs(folder, exist_ok=True)
        write_png(os.path.join(folder, 'ic_launcher.png'), size, size, icon(size))
    print('ok')


if __name__ == '__main__':
    main()
