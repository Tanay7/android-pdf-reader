#!/usr/bin/env python3
"""How many pixels of a screenshot are close to each of some colours (the device test's check that pictures, charts
and tables were drawn, since its screenshots can't be kept). Reads 8-bit RGB or RGBA PNG files, not interlaced, with no
library but zlib.

    colours.py shot.png 4F81BD C0504D ...   prints "4F81BD=1234 C0504D=0 ..."
    --tolerance N: how far each of red, green and blue may be (default 12)
"""
import struct
import sys
import zlib


def pixels(path):
    data = open(path, 'rb').read()
    if data[:8] != b'\x89PNG\r\n\x1a\n':
        raise ValueError('not a PNG file')
    p, idat, w = 8, b'', 0
    while p + 8 <= len(data):
        n, kind = struct.unpack('>I4s', data[p:p + 8])
        body = data[p + 8:p + 8 + n]
        if kind == b'IHDR':
            w, h, depth, ctype, _, _, inter = struct.unpack('>IIBBBBB', body)
            if depth != 8 or ctype not in (2, 6) or inter:
                raise ValueError('only 8-bit RGB or RGBA, not interlaced')
            bpp = 3 if ctype == 2 else 4
        elif kind == b'IDAT':
            idat += body
        p += 12 + n
    raw, stride = zlib.decompress(idat), w * bpp
    prev, out, q = bytearray(stride), [], 0
    for _ in range(h):
        f, line = raw[q], bytearray(raw[q + 1:q + 1 + stride])
        q += 1 + stride
        for i in range(stride):
            a = line[i - bpp] if i >= bpp else 0
            b = prev[i]
            c = prev[i - bpp] if i >= bpp else 0
            if f == 1: line[i] = (line[i] + a) & 255
            elif f == 2: line[i] = (line[i] + b) & 255
            elif f == 3: line[i] = (line[i] + (a + b) // 2) & 255
            elif f == 4:
                pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
                line[i] = (line[i] + (a if pa <= pb and pa <= pc else b if pb <= pc else c)) & 255
        out.append(bytes(line))
        prev = line
    return out, bpp


def main(argv):
    tol = 12
    if '--tolerance' in argv:
        k = argv.index('--tolerance'); tol = int(argv[k + 1]); del argv[k:k + 2]
    path, want = argv[0], [(int(c[0:2], 16), int(c[2:4], 16), int(c[4:6], 16)) for c in argv[1:]]
    rows, bpp = pixels(path)
    count = [0] * len(want)
    for line in rows:
        for i in range(0, len(line), bpp * 2):  # every other pixel: enough to count, twice as fast
            r, g, b = line[i], line[i + 1], line[i + 2]
            for k, (wr, wg, wb) in enumerate(want):
                if abs(r - wr) <= tol and abs(g - wg) <= tol and abs(b - wb) <= tol:
                    count[k] += 1
    print(' '.join('%s=%d' % (c, n) for c, n in zip(argv[1:], count)))


if __name__ == '__main__':
    main(sys.argv[1:])
