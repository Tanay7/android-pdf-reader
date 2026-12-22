#!/usr/bin/env python3
"""Where a label of the floating text toolbar (Copy, Highlight, Edit text...) is on the screen, from two screenshots:
one before the toolbar came up and one with it. Android 17 leaves the toolbar out of what uiautomator lists, so the
device test can't find it by its text there.

    toolbar.py before.png after.png 2   prints the centre "x y" of the second label; nothing if there is no toolbar
"""
import sys
from collections import Counter

from colours import pixels


def main(before, after, which):
    (a, bpa), (b, bpb) = pixels(before), pixels(after)
    w = len(b[0]) // bpb
    at = lambda rows, bpp, x, y: rows[y][x * bpp:x * bpp + 3]
    changed = [[x for x in range(w) if at(a, bpa, x, y) != at(b, bpb, x, y)] for y in range(min(len(a), len(b)))]
    # the toolbar: the tallest band of rows that changed over a third of the screen's width or more (a selected word is narrower)
    best, start = (0, 0), None
    for y, c in enumerate(changed + [[]]):
        wide = len(c) * 3 >= w
        if wide and start is None: start = y
        if not wide and start is not None:
            if y - start > best[1] - best[0]: best = (start, y)
            start = None
    top, end = best
    if end - top < 16: return
    x0, x1 = min(min(changed[y]) for y in range(top, end)), max(max(changed[y]) for y in range(top, end))
    back = Counter(at(b, bpb, x, y) for y in range(top, end) for x in range(x0, x1 + 1)).most_common(1)[0][0]
    mid = range(top + (end - top) // 4, end - (end - top) // 4)
    ink = [x for x in range(x0 + (end - top) // 4, x1 + 1) if any(sum(back) - sum(at(b, bpb, x, y)) > 150 for y in mid)]
    labels, gap = [], (end - top) // 4  # labels are further apart than the words in one
    for x in ink:
        if labels and x - labels[-1][1] <= gap: labels[-1][1] = x
        else: labels.append([x, x])
    if which <= len(labels): print((labels[which - 1][0] + labels[which - 1][1]) // 2, (top + end) // 2)


if __name__ == '__main__':
    main(sys.argv[1], sys.argv[2], int(sys.argv[3]))
