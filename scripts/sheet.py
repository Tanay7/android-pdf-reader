"""Tiles the device-test screenshots into labelled contact sheets of six: sheet.py SHOTS_DIR OUT_DIR (needs Pillow)."""
import glob, os, sys
from PIL import Image, ImageDraw
src, out = sys.argv[1], sys.argv[2]
shots = [(os.path.basename(p)[:-4], Image.open(p).convert("RGB")) for p in sorted(glob.glob(os.path.join(src, "*.png")))]
if not shots: sys.exit("no screenshots")
os.makedirs(out, exist_ok=True)
W = min(400, max(i.width for _, i in shots))
thumbs = [(n, i.resize((W, round(i.height * W / i.width)))) for n, i in shots]
H = max(t.height for _, t in thumbs) + 16
for s in range(0, len(thumbs), 6):
    group = thumbs[s:s + 6]
    sheet = Image.new("RGB", (3 * (W + 8) + 8, -(-len(group) // 3) * (H + 8) + 8), "white")
    d = ImageDraw.Draw(sheet)
    for k, (n, t) in enumerate(group):
        x, y = 8 + (k % 3) * (W + 8), 8 + (k // 3) * (H + 8)
        d.text((x, y), n, fill="black"); sheet.paste(t, (x, y + 14))
    sheet.save(os.path.join(out, f"sheet-{s // 6 + 1}.png"), optimize=True)
