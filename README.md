# Lean Reader

## [⬇ Download the latest APK (v2.5)](release/LeanReader.apk?raw=true)

📖 **[Full feature guide & how to use](docs/GUIDE.md)**

Direct link: https://github.com/Tanay7/android-pdf-reader/raw/claude/practical-goodall-uzzjik/release/LeanReader.apk
CI rebuilds this file on every code push, so the link always points to the newest build. The repo is private, so sign in to GitHub in your browser first.

Developed by **Tanay C**. A lightweight PDF and text reader, viewer and annotator for **Android 16 and 17** (minSdk 36, targetSdk 37).
It works **fully offline**. The manifest removes the internet permission, so Android blocks every connection from the app. Everything it needs, including the OCR engine and its English model, is inside the APK.

## Features at a glance
- **Built-in file browser** (Downloads, Documents, internal storage, SD cards), recent files with reading progress, Share and Open-with support, and a "Continue reading" launcher shortcut
- **PDF reading:** scroll or page-by-page, two-page spreads, sharp zoom, a draggable scroll bar, table of contents, links, bookmarks, search with a results list, focus mode, theme tinting (night mode), read aloud and OCR
- **PDF annotating:** pen, highlighter, shapes, text boxes, sticky notes, text-selection highlights, eraser, undo/redo, form filling. Save a copy with your annotations (drawn into the pages so every app shows them, or as editable annotations), export a flattened copy, or print.
- **Text files:** highlights and notes, editing with save, word wrap, line numbers, Markdown styling, encoding detection and choice, read aloud, print
- 45 themes, any screen size, and keyboard and mouse support

Every feature, gesture and menu is described in the **[guide](docs/GUIDE.md)**.

## Build
JDK 17+ and Android SDK 37: `./gradlew assembleRelease`. The **Build APK** workflow runs on every code push. It runs the tests below, builds the APK, commits it to `release/`, then runs the on-device tests.
All builds are signed with `app/lean-reader.keystore`, so updates install over each other. That's fine for personal sideloading; use a private key for any store release.

## Tests
| What | How |
|---|---|
| JVM unit tests (20): the PDF engine (parsing, outline, every page rotation, both save modes, 600 corrupted files) and the pure helpers (page layout, tint matrix, encoding detection, search) | `./gradlew testDebugUnitTest` |
| Cross-engine check: MuPDF and poppler must open PDFs written by the app's engine in both save modes without repairs and draw each annotation where the app placed it | `python3 scripts/pdf-e2e/check.py` (needs PyMuPDF, poppler-utils) |
| On-device test on an Android 16 emulator: upgrade from v2.2, open every file in `testdata/` through each entry point, scripted screenshots of the main screens, then 20,000 random GUI events (monkey); fails on any crash or ANR. Contact sheets of the screenshots from the last tagged run are in `docs/screenshots/`. An Android 17 emulator job also runs, but it is experimental: GitHub's Android 17 image has not yet booted and run the test reliably | `scripts/device-test.sh` (CI) |
| Static analysis: Android lint | `./gradlew lintDebug` |

## Code
| File | What it does |
|---|---|
| `PdfView.java` | rendering, layouts, gestures, annotations, selection, links, forms, search |
| `PdfLite.java` | small built-in PDF engine: outline (TOC) and the editable-annotation writer |
| `Core.java` | pure helpers: page layout, tint matrix, text decoding, search, point encoding |
| `ViewerActivity.java` | PDF/text UI, menus, text editing/Markdown, read aloud, print, persistence |
| `MainActivity.java` / `Ui.java` | file browser and recents, themes, dialogs, About, shortcut |
| `Ocr.java` | offline OCR (Tesseract + `assets/tessdata/eng.traineddata`) |

Third-party code in the APK, used only for OCR: Tesseract4Android (Apache-2.0), which bundles Tesseract (Apache-2.0), Leptonica (BSD-2-Clause), libpng (libpng licence) and libjpeg. This software is based in part on the work of the Independent JPEG Group.
