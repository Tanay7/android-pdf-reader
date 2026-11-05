# Lean Reader

## [⬇ Download the latest APK (v2.2)](release/LeanReader.apk?raw=true)

📖 **[Full feature guide & how to use](docs/GUIDE.md)**

Direct link: https://github.com/Tanay7/android-pdf-reader/raw/claude/practical-goodall-uzzjik/release/LeanReader.apk
CI rebuilds this file on every push, so the link always points to the newest version. The repo is private, so sign in to GitHub in your browser first.

Developed by **Tanay C**. A lightweight PDF and text reader, viewer and annotator for **Android 16 and 17** (minSdk 36, targetSdk 37).
It works **fully offline**. The app has no internet permission: the manifest strips it even if a library asks for it. Everything it needs is bundled in the APK.

## Features
**Built-in file browser**
- The app opens straight into your files: Downloads, Documents, internal storage and SD cards, plus Recent files with reading progress. Folders come first, sorted by name or date, and back goes up a folder.
- It asks once for *All files access*, which is needed on Android 11+ to list documents. With no internet permission, files never leave the device. The system picker stays available as an alternative.

**Reading**
- Continuous scroll or **page-by-page** swiping, **two-page spreads** for tablets and landscape, pinch/double-tap/Ctrl+wheel zoom (re-rendered sharp)
- **Table of contents** (PDF outline), **tappable links** (internal jumps; web links ask before opening the browser), go to page, **bookmarks**
- Search with highlighted matches, next/prev, and a **results list with snippets**
- **Focus mode** (tap the page margin to hide all bars), keep screen on, reading position remembered per document
- **Read aloud** with offline system voices, continuing from page to page. Scanned pages are read through OCR.
- **OCR** for scanned pages: offline Tesseract with the English model bundled
- 45 themes (Material You, DSP-1 and budget_book palettes). Pages are tinted to the theme, so dark themes give a real night mode.

**Annotating PDFs**
- Pen, highlighter, eraser, **line/arrow/rectangle/oval**, **text boxes**, sticky notes, **undo/redo**
- **Long-press to select text**, then copy, highlight exactly on the text, add a note, or read it aloud
- **Fill in PDF forms** (text fields, checkboxes, radio buttons, dropdowns)
- **Save copy with annotations**: annotations are written as real, editable PDF annotations (ink, highlight, free text, sticky notes) plus your form entries. The original content is untouched (incremental update). You can also choose **Export flattened PDF**.
- With a stylus, fingers pan and only the pen draws. The stylus eraser end erases.

**Text files** (txt, md, log, json, xml, csv…)
- Highlight or add notes on selections, then edit and save (or save as), with undo/redo
- Word wrap toggle, line numbers, basic **Markdown** formatting for .md files, font and size
- Encoding detection (BOM / UTF-8 / windows-1252) and manual choice (UTF-16, Cyrillic, CJK…)

**Everywhere**
- Notes list and **share notes as Markdown**, **Print** (PDFs print with their annotations), **Share → Lean Reader** from any app
- Home grid with reading progress ("p. 42/300 · 2 days ago") and a **Continue reading** shortcut on the launcher icon
- Any screen size (phones, foldables, tablets, desktop windows), edge-to-edge, predictive back
- Keys: Ctrl+O/F/G/Z/Y/S/P/B, Ctrl +/−, Space/PgUp/PgDn/arrows

## Build
JDK 17+, Android SDK 37: `./gradlew assembleRelease`. The **Build APK** workflow builds on every push and commits the APK to `release/`.
All builds are signed with `app/lean-reader.keystore`, so updates install over each other. This is fine for personal sideloading; use a private key for any store release.

## Code
| File | What it does |
|---|---|
| `PdfView.java` | rendering, layouts, gestures, annotations, selection, links, forms, search |
| `PdfLite.java` | tiny built-in PDF engine: outline (TOC) + editable-annotation writer |
| `ViewerActivity.java` | PDF/text UI, menus, text editing/Markdown, read aloud, print, persistence |
| `MainActivity.java` / `Ui.java` | home grid, themes, dialogs, recents, shortcut |
| `Ocr.java` | offline OCR (Tesseract + `assets/tessdata/eng.traineddata`) |

The only third-party code is Tesseract4Android (Apache-2.0), used for OCR and fully bundled in the APK.
