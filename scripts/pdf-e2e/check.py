"""Cross-engine check of PdfLite (run from the repo root; needs PyMuPDF and poppler-utils).
Builds PDFs with every page rotation, crop boxes, an outline and compressed object streams; PdfLite reads them
and writes annotations; MuPDF and poppler must open the result without repairs and render each annotation where
Lean Reader placed it."""
import glob, os, subprocess, sys, tempfile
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
for objstm in (False, True):
    src, out = f"in{int(objstm)}.pdf", f"out{int(objstm)}.pdf"
    make(src, objstm)
    raw = open(src, 'rb').read(); print(f"\n== input objstm={objstm}: {len(raw)} bytes, ObjStm present: {b'/ObjStm' in raw}")
    r = subprocess.run(["java", "-cp", "cls", "io.github.tanay7.reader.E2E", src, out], capture_output=True, text=True)
    if r.returncode: print("JAVA FAIL", r.stderr[-800:]); ok = False; continue
    lines = r.stdout.split("\n"); print(lines[0])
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
        checks = {"types": types == ['FreeText', 'Highlight', 'Ink', 'Text'], "before_white": color(at(pa, .5, .25), 'white'),
                  "mupdf_ink": color(at(pb, .5, .25), 'red'), "mupdf_hl": color(at(pb, .5, .53), 'yellow'), "mupdf_text": textbox,
                  "poppler_ink": color(pat(.5, .25), 'red'), "poppler_hl": color(pat(.5, .53), 'yellow'), "poppler_text": ptext,
                  "size": (pb.width, pb.height) == (w, h)}
        bad = [k for k, v in checks.items() if not v]
        print(f"page {i} rot {specs[i][2]:3} display {pb.width}x{pb.height}: {'PASS' if not bad else 'FAIL ' + str(bad)}  annots={types}")
        ok &= not bad
        subprocess.run("rm -f pop*.ppm", shell=True)
print("\nE2E RESULT:", "PASS" if ok else "FAIL")
sys.exit(0 if ok else 1)
