"""Cross-engine check of PdfLite (run from the repo root; needs PyMuPDF and poppler-utils).
Builds PDFs with every page rotation, crop boxes, an outline and compressed object streams; PdfLite reads them
and writes annotations; MuPDF and poppler must open the result without repairs and render each annotation where
Lean Reader placed it."""
import glob, os, re, subprocess, sys, tempfile
import pymupdf as fitz
os.chdir(tempfile.mkdtemp())
repo = sys.argv[1] if len(sys.argv) > 1 else os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
src_dir = os.path.join(repo, "app/src/main/java/io/github/tanay7/reader")
subprocess.run(["javac", "-nowarn", "-d", "cls", os.path.join(src_dir, "PdfLite.java"), os.path.join(repo, "scripts/pdf-e2e/E2E.java")], check=True)
specs = [(600, 800, 0, None), (600, 800, 90, (10, 20, 510, 720)), (300, 400, 180, None), (595, 842, 270, (50, 60, 545, 782))]
def make(path, objstm):
    d = fitz.open()
    for w, h, rot, crop in specs:
        p = d.new_page(width=w, height=h); p.insert_text((40, 60), "Lean Reader test page", fontsize=14)
        if crop: p.set_cropbox(fitz.Rect(*crop))
        p.set_rotation(rot)
    d[0].draw_rect(fitz.Rect(60, 240, 240, 320), color=(0, 0, 0), fill=(0, 0, 0))  # dark area for the cover-and-replace check (page 1, upright, no crop)
    x = d[2].get_contents()[0]  # page 3 leaves a tiny clip region set: drawings added as page content must not inherit it
    d.update_stream(x, b"0 0 1 1 re W n\n" + d.xref_stream(x))
    d.set_toc([[1, "One", 1], [2, "Two (child)", 2], [1, "Three", 3], [1, "Four", 4]])
    kw = dict(garbage=4, deflate=True)
    if objstm: kw["use_objstms"] = 1
    d.save(path, **kw)
def ppm(path):  # parse binary PPM (P6)
    b = open(path, 'rb').read(); parts = b.split(maxsplit=4); w, h = int(parts[1]), int(parts[2])
    return w, h, parts[4]
def color(px, kind):
    r, g, b = px
    return {'red': r > 180 and g < 110 and b < 110, 'yellow': abs(r - 255) <= 6 and abs(g - 239) <= 6 and abs(b - 153) <= 6, 'dark': r < 120 and g < 120 and b < 120, 'white': r > 240 and g > 240 and b > 240}[kind]
ok = True
for objstm, flat in ((False, False), (True, False), (False, True), (True, True)):
    src, out = f"in{int(objstm)}{int(flat)}.pdf", f"out{int(objstm)}{int(flat)}.pdf"
    make(src, objstm)
    raw = open(src, 'rb').read(); print(f"\n== input objstm={objstm} page-content={flat}: {len(raw)} bytes, ObjStm present: {b'/ObjStm' in raw}")
    r = subprocess.run(["java", "-cp", "cls", "io.github.tanay7.reader.E2E", src, out] + (["flat"] if flat else []), capture_output=True, text=True)
    if r.returncode: print("JAVA FAIL", r.stderr[-800:]); ok = False; continue
    lines = r.stdout.split("\n"); print(lines[0])
    afm = [int(v) for l in lines if l.startswith("afm") for v in re.findall(r"\d+", l)]
    off = [chr(32 + i) for i, w in enumerate(afm) if abs(fitz.get_text_length(chr(32 + i), fontname="helv", fontsize=1000) - w) > 1.5]
    if not objstm and not flat: print("Helvetica width table matches MuPDF:", len(afm) == 95 and not off, off)
    ok &= len(afm) == 95 and not off
    ours = [(int(l.split("|")[1]) + 1, int(l.split("|")[2]) + 1, l.split("|", 3)[3]) for l in lines if l.startswith("toc|")]
    theirs = [(t[0], t[2], t[1]) for t in fitz.open(src).get_toc()]
    print("outline matches MuPDF:", ours == theirs, ours)
    ok &= ours == theirs
    a, b = fitz.open(src), fitz.open(out)
    print("MuPDF repaired xref:", b.is_repaired, "| pages:", b.page_count)
    ok &= (not b.is_repaired) and b.page_count == 4
    info = subprocess.run(["pdfinfo", out], capture_output=True, text=True)
    print("poppler pdfinfo rc", info.returncode, "| stderr:", info.stderr.strip()[:200] or "none")
    ok &= info.returncode == 0 and not info.stderr.strip()
    for i in range(4):
        pg = b[i]; types = sorted(x.type[1] for x in pg.annots())
        pa, pb = a[i].get_pixmap(), pg.get_pixmap()
        def at(pm, fx, fy): return pm.pixel(int(fx * pm.width), int(fy * pm.height))
        subprocess.run(["pdftoppm", "-r", "72", "-cropbox", "-f", str(i + 1), "-l", str(i + 1), out, "pop"], check=True)
        pf = sorted(glob.glob("pop*.ppm"))[-1]; w, h, data = ppm(pf)
        def pat(fx, fy): x, y = int(fx * w), int(fy * h); o = (y * w + x) * 3; return tuple(data[o:o + 3])
        textbox = any(color(pb.pixel(x, y), 'dark') for x in range(int(.25 * pb.width), int(.25 * pb.width) + 40) for y in range(int(.7 * pb.height), int(.7 * pb.height) + 30))
        ptext = any(color(tuple(data[(y * w + x) * 3:(y * w + x) * 3 + 3]), 'dark') for x in range(int(.25 * w), int(.25 * w) + 40) for y in range(int(.7 * h), int(.7 * h) + 30))
        checks = {"types": types == (['Text'] if flat else ['FreeText', 'Highlight', 'Ink', 'Text']), "before_white": color(at(pa, .5, .25), 'white'),
                  "mupdf_ink": color(at(pb, .5, .25), 'red'), "mupdf_hl": color(at(pb, .5, .53), 'yellow'), "mupdf_text": textbox,
                  "poppler_ink": color(pat(.5, .25), 'red'), "poppler_hl": color(pat(.5, .53), 'yellow'), "poppler_text": ptext,
                  "size": (pb.width, pb.height) == (w, h)}
        if i == 0 and not flat:  # the text box must be at least as wide as its text, or viewers clip it
            checks["text_box_fits"] = [x for x in pg.annots() if x.type[1] == 'FreeText'][0].rect.width >= fitz.get_text_length("XX", fontname="helv", fontsize=24)
        bad = [k for k, v in checks.items() if not v]
        print(f"page {i} rot {specs[i][2]:3} display {pb.width}x{pb.height}: {'PASS' if not bad else 'FAIL ' + str(bad)}  annots={types}")
        ok &= not bad
        subprocess.run("rm -f pop*.ppm", shell=True)
def near(px, rgb, tol=40): return all(abs(int(px[k]) - rgb[k]) <= tol for k in range(3))
def band(pm, x0, x1, y0, y1, test):  # any pixel in the box (fractions of the page) passes test: every row, every 3rd column
    return any(test(pm.pixel(x, y)) for y in range(int(y0 * pm.height), min(pm.height, int(y1 * pm.height) + 1)) for x in range(int(x0 * pm.width), int(x1 * pm.width), 3))
def popper(path, i):
    subprocess.run(["pdftoppm", "-r", "72", "-cropbox", "-f", str(i + 1), "-l", str(i + 1), path, "pp"], check=True)
    f = sorted(glob.glob("pp*.ppm"))[-1]; w, h, data = ppm(f); subprocess.run("rm -f pp*.ppm", shell=True)
    class PM:  # poppler pixels with the same interface as a MuPDF pixmap
        width, height = w, h
        def pixel(self, x, y): o = (y * w + x) * 3; return tuple(data[o:o + 3])
    return PM()
blue = lambda p: p[2] > 150 and p[0] < 110
# ---- markup, stamp, cover and picture on every rotation, as annotations and as page content ----
for flat in (False, True):
    out = f"more{int(flat)}.pdf"
    r = subprocess.run(["java", "-cp", "cls", "io.github.tanay7.reader.E2E", "more", "in00.pdf", out] + (["flat"] if flat else []), capture_output=True, text=True)
    if r.returncode: print("JAVA FAIL", r.stderr[-800:]); ok = False; continue
    a, b = fitz.open("in00.pdf"), fitz.open(out)
    info = subprocess.run(["pdfinfo", out], capture_output=True, text=True)
    good = (not b.is_repaired) and b.page_count == 4 and info.returncode == 0 and not info.stderr.strip()
    print(f"\n== more annotations, page-content={flat}: MuPDF repaired {b.is_repaired}, poppler rc {info.returncode}")
    for i in range(4):
        types = sorted(x.type[1] for x in b[i].annots())
        want = [] if flat else sorted(['FreeText', 'FreeText', 'Stamp', ['Underline', 'StrikeOut', 'Squiggly'][i % 3]])
        checks = {"types": types == want}
        for eng, pm in (("mupdf", b[i].get_pixmap()), ("poppler", popper(out, i))):
            # the 2x2 picture keeps its corners: red top-left, blue top-right, green bottom-left, yellow bottom-right
            checks[eng + "_pic"] = near(pm.pixel(int(.65 * pm.width), int(.125 * pm.height)), (255, 0, 0)) and near(pm.pixel(int(.75 * pm.width), int(.125 * pm.height)), (0, 0, 255)) \
                and near(pm.pixel(int(.65 * pm.width), int(.175 * pm.height)), (0, 160, 0)) and near(pm.pixel(int(.75 * pm.width), int(.175 * pm.height)), (255, 255, 0))
            checks[eng + "_line"] = band(pm, .4, .6, .80, .87, blue)
            if i == 0: checks[eng + "_cover"] = not band(pm, .12, .38, .31, .39, lambda p: p[0] < 120)  # the dark area is hidden
        if i == 0: checks["dark_before"] = band(a[0].get_pixmap(), .12, .38, .31, .39, lambda p: p[0] < 120)
        bad = [k for k, v in checks.items() if not v]
        print(f"page {i} rot {specs[i][2]:3}: {'PASS' if not bad else 'FAIL ' + str(bad)}  annots={types}")
        good &= not bad
    ok &= good
# ---- chosen pages of two files: rotated, blank, reordered, merged ----
r = subprocess.run(["java", "-cp", "cls", "io.github.tanay7.reader.E2E", "asm", "asm.pdf", "in00.pdf:3:90", "blank:200:300", "in10.pdf:0:0", "in10.pdf:2:180"], capture_output=True, text=True)
if r.returncode: print("JAVA FAIL", r.stderr[-800:]); ok = False
else:
    b = fitz.open("asm.pdf"); info = subprocess.run(["pdfinfo", "asm.pdf"], capture_output=True, text=True)
    rots = [p.rotation for p in b]; sizes = [(round(p.rect.width), round(p.rect.height)) for p in b]
    words = lambda p: sorted(w[4] for w in p.get_text("words"))
    texts = [words(b[i]) == (words(fitz.open(f)[k]) if f else []) for i, (f, k) in enumerate([("in00.pdf", 3), (None, 0), ("in10.pdf", 0), ("in10.pdf", 2)])]
    toc = b.get_toc()
    checks = {"not_repaired": not b.is_repaired, "pages": b.page_count == 4, "poppler": info.returncode == 0 and not info.stderr.strip(),
              "rotations": rots == [0, 0, 0, 0], "sizes": sizes == [(495, 722), (200, 300), (600, 800), (300, 400)],
              "text": all(texts), "outline_follows_page": [t for t in toc if t[1] == "Four"][0][2] == 1,
              "renders": all(popper("asm.pdf", i).width > 0 for i in range(4))}
    bad = [k for k, v in checks.items() if not v]
    print(f"\n== assembled pages: {'PASS' if not bad else 'FAIL ' + str(bad)} rotations={rots} sizes={sizes} text={texts}")
    ok &= not bad
# ---- pictures to PDF ----
pm = fitz.Pixmap(fitz.csRGB, fitz.IRect(0, 0, 40, 30), False); pm.set_rect(pm.irect, (0, 160, 0))
open("g.jpg", "wb").write(pm.tobytes("jpeg"))
r = subprocess.run(["java", "-cp", "cls", "io.github.tanay7.reader.E2E", "img", "img.pdf", "g.jpg", "40", "30"], capture_output=True, text=True)
if r.returncode: print("JAVA FAIL", r.stderr[-800:]); ok = False
else:
    b = fitz.open("img.pdf"); info = subprocess.run(["pdfinfo", "img.pdf"], capture_output=True, text=True)
    checks = {"not_repaired": not b.is_repaired, "pages": b.page_count == 1, "size": (round(b[0].rect.width), round(b[0].rect.height)) == (842, 632),
              "poppler": info.returncode == 0 and not info.stderr.strip(), "mupdf_green": near(b[0].get_pixmap().pixel(400, 300), (0, 160, 0)),
              "poppler_green": near(popper("img.pdf", 0).pixel(400, 300), (0, 160, 0))}
    bad = [k for k, v in checks.items() if not v]
    print(f"\n== pictures to PDF: {'PASS' if not bad else 'FAIL ' + str(bad)}")
    ok &= not bad
print("\nE2E RESULT:", "PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
