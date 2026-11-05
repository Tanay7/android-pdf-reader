# Lean Reader

A very small PDF and text reader, viewer and annotator for **Android 16 and 17** (minSdk 36, targetSdk 37).
It has no libraries at all. It uses only the platform `PdfRenderer`, `PdfDocument` and framework widgets, so the minified APK is tiny.

## Features
- **PDF**: continuous scrolling, pinch/double-tap/Ctrl+wheel zoom, and sharp re-rendering of the visible area when zoomed. Also go to page, full-text search with highlighted hits (next/prev), copy page text, and password-protected files.
- **Annotate PDFs**: pen, highlighter, stroke eraser, sticky notes and undo. When a stylus is detected, fingers pan and only the pen draws (palm-friendly); the stylus eraser end erases. **Export annotated PDF** writes a flattened copy.
- **Text files** (txt, md, log, json, xml, csv…): highlight or add notes on any selection, unmark, find next/prev, font (sans/serif/mono) and size.
- **Notes**: list and jump to them, or share all notes/highlights as Markdown.
- **45 themes**: Material You plus the DSP-1 palettes (Parchment, Sage, Jade, Delft, Mission control, Nebula, High contrast…) and the budget_book palettes (Sepia, Kraft paper, Walnut, Midnight, Forest, AMOLED…). PDF pages are tinted to the theme's paper and ink, so dark themes act as a true night mode (you can turn this off with *Tint pages with theme*).
- **Any screen size**: phones, foldables, tablets and desktop windows. The recents grid adapts its column count, text keeps a readable column width, and resizing or rotating keeps your place. Supports edge-to-edge and predictive back.
- **Keyboard/mouse**: Ctrl+O open, Ctrl+F find, Ctrl+G / Shift+Ctrl+G next/prev, Ctrl+Z undo, Ctrl +/− zoom, Space/PgUp/PgDn/arrows scroll.
- Annotations and the reading position are saved automatically, per document, in app storage. Your files are never modified.

## Build
Requires JDK 17+ and Android SDK platform 37.
```
./gradlew assembleRelease      # app/build/outputs/apk/release/app-release.apk
```
Every push runs the **Build APK** GitHub Action, which commits the APK to [`release/LeanReader.apk`](release/LeanReader.apk) (also kept as a run artifact).
The release build is signed with the debug key so it installs directly. Use your own keystore before publishing.

## Code
| File | What it does |
|---|---|
| `PdfView.java` | rendering, gestures, ink/notes, search, export |
| `ViewerActivity.java` | PDF + text reader UI, menus, text highlights, persistence |
| `MainActivity.java` | open file + recents grid |
| `Ui.java` | themes, dialogs, insets, recents |
