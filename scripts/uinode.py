"""Finds a node in a `uiautomator dump` read from stdin (used by device-test.sh).
`uinode.py TEXT` prints the centre "x y" of the node whose text or content-desc equals TEXT, else the first one
containing it (case-insensitive); `uinode.py --exact TEXT` only takes an equal one. `uinode.py --view` prints the
bounds of the app's largest plain View (the PDF view); `uinode.py --edit` those of its largest text field (the text being
read or edited); `uinode.py --scroll` those of the smallest scrollable node (an open menu or list)."""
import html, re, sys
exact = sys.argv[1] == "--exact"
want = sys.argv[-1].lower() if exact else sys.argv[1].lower(); best = None; part = None
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    a = {k: html.unescape(v) for k, v in re.findall(r'([\w-]+)="([^"]*)"', n)}
    b = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", a.get("bounds", ""))
    if not b: continue
    x0, y0, x1, y1 = map(int, b.groups())
    if want == "--scroll":
        if a.get("scrollable") == "true" and (best is None or (x1 - x0) * (y1 - y0) < best[0]): best = ((x1 - x0) * (y1 - y0), f"{x0} {y0} {x1} {y1}")
        continue
    if want == "--edit":
        if a.get("class") == "android.widget.EditText" and "tanay7" in a.get("package", "") and (best is None or (x1 - x0) * (y1 - y0) > best[0]):
            best = ((x1 - x0) * (y1 - y0), f"{x0} {y0} {x1} {y1}")
        continue
    if want == "--view":
        if a.get("class") == "android.view.View" and "tanay7" in a.get("package", "") and (best is None or (x1 - x0) * (y1 - y0) > best[0]):
            best = ((x1 - x0) * (y1 - y0), f"{x0} {y0} {x1} {y1}")
        continue
    texts = [a.get("text", "").lower(), a.get("content-desc", "").lower()]
    if want in texts: best = (0, f"{(x0 + x1) // 2} {(y0 + y1) // 2}"); break
    if not exact and part is None and any(want in t for t in texts): part = f"{(x0 + x1) // 2} {(y0 + y1) // 2}"
print(best[1] if best else part or "")
