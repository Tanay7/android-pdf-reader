#!/usr/bin/env python3
"""Whether a presentation holds some text: slidetext.py FILE TEXT exits 0 if it does. A .pptx is searched in its
slides' XML; an old .ppt in its text records, read as PowerPoint reads them: Current User, then the newest edit's persist
directory, then the document (the device test's check that slide text edited in the app was saved)."""
import struct
import sys
import zipfile


def pptx(path, text):
    with zipfile.ZipFile(path) as z:
        return any(text in z.read(n).decode('utf-8', 'replace') for n in z.namelist() if n.startswith('ppt/slides/slide'))


def streams(path):
    """The streams of a compound file, by name (no library)."""
    d = open(path, 'rb').read()
    shift = struct.unpack_from('<H', d, 0x1E)[0]; ss = 1 << shift
    sec = lambda s: d[(s + 1) << shift:(s + 2) << shift]
    nfat, dirs, mf, nmf, dif, ndif = struct.unpack_from('<6I', d, 0x2C)[0], *struct.unpack_from('<I', d, 0x30), *struct.unpack_from('<I', d, 0x3C), *struct.unpack_from('<I', d, 0x40), *struct.unpack_from('<I', d, 0x44), *struct.unpack_from('<I', d, 0x48)
    fats = list(struct.unpack_from('<109I', d, 0x4C))[:nfat]
    s = dif
    for _ in range(ndif):
        x = sec(s); fats += list(struct.unpack_from('<%dI' % (ss // 4 - 1), x))[:nfat - len(fats)]; s = struct.unpack_from('<I', x, ss - 4)[0]
    fat = []
    for f in fats: fat += struct.unpack_from('<%dI' % (ss // 4), sec(f))
    def chain(t, s):
        out = []
        while s < 0xFFFFFFFA and len(out) <= len(t): out.append(s); s = t[s]
        return out
    dirdata = b''.join(sec(s) for s in chain(fat, dirs))
    entries = [dirdata[i:i + 128] for i in range(0, len(dirdata), 128)]
    root = entries[0]; rstart, rsize = struct.unpack_from('<II', root, 0x74)
    ministream = b''.join(sec(s) for s in chain(fat, rstart))
    mfat = []
    for s in chain(fat, mf): mfat += struct.unpack_from('<%dI' % (ss // 4), sec(s))
    out = {}
    for e in entries:
        nl = struct.unpack_from('<H', e, 0x40)[0]
        if e[0x42] != 2 or nl < 2: continue
        name = e[:nl - 2].decode('utf-16-le'); start, size = struct.unpack_from('<II', e, 0x74)
        if size < 4096: data = b''.join(ministream[m * 64:(m + 1) * 64] for m in chain(mfat, start))
        else: data = b''.join(sec(s) for s in chain(fat, start))
        out[name] = data[:size]
    return out


def ppt(path, text):
    st = streams(path); doc, cu = st['PowerPoint Document'], st['Current User']
    persist, e = {}, struct.unpack_from('<I', cu, 16)[0]
    docref = struct.unpack_from('<I', doc, e + 24)[0]
    while e:
        q = struct.unpack_from('<I', doc, e + 20)[0]; n = struct.unpack_from('<I', doc, q + 4)[0]; r = q + 8
        while r < q + 8 + n:
            h = struct.unpack_from('<I', doc, r)[0]; i, k = h & 0xFFFFF, h >> 20
            for j in range(k): persist.setdefault(i + j, struct.unpack_from('<I', doc, r + 4 + 4 * j)[0])
            r += 4 + 4 * k
        prev = struct.unpack_from('<I', doc, e + 16)[0]; e = prev if prev != e else 0
    found = []
    def walk(at, end):  # every text record inside the records persisted now
        while at + 8 <= end:
            vi, ty, ln = struct.unpack_from('<HHI', doc, at)
            if vi & 0xF == 0xF: walk(at + 8, at + 8 + ln)
            elif ty == 0x0FA0: found.append(doc[at + 8:at + 8 + ln].decode('utf-16-le', 'replace'))
            elif ty == 0x0FA8: found.append(doc[at + 8:at + 8 + ln].decode('latin-1'))
            at += 8 + ln
    for off in persist.values():
        if off + 8 <= len(doc): walk(off, off + 8 + struct.unpack_from('<I', doc, off + 4)[0])
    return any(text in t for t in found)


if __name__ == '__main__':
    f, t = sys.argv[1], sys.argv[2]
    ok = pptx(f, t) if zipfile.is_zipfile(f) else ppt(f, t)
    sys.exit(0 if ok else 1)
