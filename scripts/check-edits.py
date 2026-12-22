#!/usr/bin/env python3
"""Checks a file the device test edited in the app and saved, against the original it was copied from: the edit must be
there, and nothing else may have changed. Prints what it found; exits 1 with the reason when the file isn't right.

  check-edits.py txt  SAVED ORIGINAL PREFIX   the saved bytes are PREFIX, in the original's encoding, then the original's bytes
  check-edits.py csv  SAVED ORIGINAL CELL     the first cell is CELL; every other byte as it was
  check-edits.py xlsx SAVED ORIGINAL CELL     (openpyxl) the first sheet's A1 is CELL; every other cell of every sheet as it was;
                                              every XML part well-formed
  check-edits.py pdf  SAVED TEXT KINDS        (PyMuPDF) opens without repair; page 1 has an annotation of each of KINDS
                                              (Highlight,Ink,FreeText=APPROVED...: those the test saw made; Kind=words:
                                              one whose text holds the words), and TEXT (a regular expression) on it
                                              (in its text or an annotation's)
  check-edits.py docx SAVED TEXT ITALIC       the first paragraph holds TEXT and is a Heading 1, and with ITALIC 1 the run
                                              with TEXT's first word is italic; every XML part well-formed
  check-edits.py word SAVED ORIGINAL PREFIX   the document's text is PREFIX, then the original's; every other part byte for byte
                                              as it was; every XML part well-formed
"""
import re
import sys
import zipfile
import xml.dom.minidom


def fail(why):
    print("NOT RIGHT: " + why)
    sys.exit(1)


def well_formed(path):
    with zipfile.ZipFile(path) as z:
        for n in z.namelist():
            if n.endswith(".xml") or n.endswith(".rels"):
                try:
                    xml.dom.minidom.parseString(z.read(n))
                except Exception as e:
                    fail(f"{n} is not well-formed XML: {e}")
        bad = z.testzip()
        if bad: fail(f"{bad} is damaged in the zip")


def txt(saved, orig, prefix):
    a, b = open(saved, "rb").read(), open(orig, "rb").read()
    try:
        b.decode("utf-8"); enc = "utf-8"
    except UnicodeDecodeError:
        enc = "cp1252"
    want = prefix.encode(enc) + b
    if a != want:
        i = next((k for k in range(min(len(a), len(want))) if a[k] != want[k]), min(len(a), len(want)))
        fail(f"{len(a)} bytes saved, {len(want)} expected ({enc}); first difference at byte {i}: {a[max(0, i - 12):i + 12]!r} vs {want[max(0, i - 12):i + 12]!r}")
    print(f"ok: {len(a)} bytes, \"{prefix}\" then the original's {len(b)} bytes, still {enc}")


def csv(saved, orig, cell):
    a, b = open(saved, "rb").read(), open(orig, "rb").read()
    first = b.split(b",", 1)[0]
    want = cell.encode("utf-8") + b[len(first):]
    if a != want: fail(f"saved {a[:80]!r}..., expected {want[:80]!r}... ({len(a)} vs {len(want)} bytes)")
    print(f"ok: the first cell is now {cell!r}, every other byte as it was ({len(a)} bytes)")


def xlsx(saved, orig, cell):
    import openpyxl
    well_formed(saved)
    a, b = openpyxl.load_workbook(saved), openpyxl.load_workbook(orig)
    if a.sheetnames != b.sheetnames: fail(f"sheets {a.sheetnames} vs {b.sheetnames}")
    n = 0
    for i, name in enumerate(b.sheetnames):
        sa, sb = a[name], b[name]
        rows, cols = max(sa.max_row, sb.max_row), max(sa.max_column, sb.max_column)
        for r in range(1, rows + 1):
            for c in range(1, cols + 1):
                va, vb = sa.cell(r, c).value, sb.cell(r, c).value
                if i == 0 and r == 1 and c == 1:
                    if va != cell: fail(f"A1 is {va!r}, expected {cell!r}")
                elif va != vb: fail(f"{name}!{sa.cell(r, c).coordinate} is {va!r}, was {vb!r}")
                n += 1
    print(f"ok: A1 is {cell!r}; the other {n - 1} cells as they were; every part well-formed")


def word(saved, orig, prefix):
    def read(path):
        with zipfile.ZipFile(path) as z:
            parts = {n: z.read(n) for n in z.namelist()}
        doc = xml.dom.minidom.parseString(parts.pop("word/document.xml"))
        return "".join(t.firstChild.data if t.firstChild else "" for t in doc.getElementsByTagName("w:t")), parts
    well_formed(saved)
    (a, pa), (b, pb) = read(saved), read(orig)
    if a != prefix + b: fail(f"the text starts {a[:60]!r}, expected {(prefix + b)[:60]!r} ({len(a)} vs {len(prefix + b)} characters)")
    if pa != pb: fail("other parts changed: " + ", ".join(sorted(n for n in set(pa) | set(pb) if pa.get(n) != pb.get(n))))
    print(f"ok: {prefix!r}, then the original's {len(b)} characters; the other {len(pb)} parts as they were")


def pdf(saved, text, want):
    import pymupdf
    d = pymupdf.open(saved)
    if getattr(d, "is_repaired", False): fail("the PDF needed repairs to open")
    p = d[0]
    kinds = sorted({a.type[1] for a in p.annots()})
    for k in [w for w in want.split(",") if w]:
        kind, _, words = k.partition("=")
        if not any(a.type[1] == kind and words in a.info.get("content", "") for a in p.annots()):
            fail(f"page 1 has no {kind} annotation{' with ' + repr(words) if words else ''} (it has {[(a.type[1], a.info.get('content', '')) for a in p.annots()]})")
    said = p.get_text() + " " + " ".join(a.info.get("content", "") for a in p.annots())
    if not re.search(text, said): fail(f"{text!r} is not on page 1: its text {p.get_text()[:160]!r}, its annotations {[(a.type[1], a.info.get('content', ''), [round(v) for v in a.rect]) for a in p.annots()]}")
    print(f"ok: {d.page_count} pages, opened without repairs; page 1 annotations {kinds}; {text!r} on it")


def docx(saved, text, italic):
    well_formed(saved)
    x = zipfile.ZipFile(saved).read("word/document.xml").decode("utf-8")
    p = re.search(r"<w:p\b.*?</w:p>", x, re.S).group(0)
    plain = re.sub(r"<[^>]+>", "", p)
    if text not in plain: fail(f"the first paragraph is {plain[:80]!r}")
    if '<w:pStyle w:val="Heading1"/>' not in p: fail("the first paragraph is not a Heading 1")
    word = text.split()[0]
    runs = re.findall(r"<w:r\b[^>]*>.*?</w:r>", p, re.S)
    hit = [r for r in runs if re.sub(r"<[^>]+>", "", r).startswith(word)]
    if not hit: fail(f"no run starts with {word!r}: {[re.sub(r'<[^>]+>', '', r) for r in runs]}")
    if italic == "1" and not re.search(r"<w:i/>", hit[0]): fail(f"the run with {word!r} is not italic: {hit[0][:200]}")
    print(f"ok: the first paragraph holds {text!r}, is a Heading 1{', ' + repr(word) + ' is italic' if italic == '1' else ''}; every part well-formed")


if __name__ == "__main__":
    kind, args = sys.argv[1], sys.argv[2:]
    {"txt": txt, "csv": csv, "xlsx": xlsx, "pdf": pdf, "docx": docx, "word": word}[kind](*args)
