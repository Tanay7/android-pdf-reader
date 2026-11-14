# Lean Reader

## [⬇ Download the latest APK (v3.7)](release/LeanReader.apk?raw=true)

📖 **[Full feature guide & how to use](docs/GUIDE.md)**

Direct link: https://github.com/Tanay7/android-pdf-reader/raw/claude/practical-goodall-uzzjik/release/LeanReader.apk
Every release replaces this file, so the link always points to the newest build. The repo is private, so sign in to GitHub in your browser first.

Developed by **Tanay C**. A lightweight reader, viewer and annotator for PDFs, office documents, e-books, e-mail, web pages, pictures, comics, audio, video, archives and text files on **Android 16 and 17** (minSdk 36, targetSdk 37).
It works **fully offline**. The manifest removes the internet permission, so Android blocks every connection from the app. Everything it needs, including the OCR engine and its English model, is inside the APK.

## Features at a glance
- **Built-in file browser** (Downloads, Documents, internal storage, SD cards, and folders picked with Android's folder picker, which need no "All files access") with a thumbnail for every file (PDF first pages, pictures, video frames, album art, book covers, document previews, type tiles), sort by name, date or size, rename, delete, open in a new window, new text file, pictures to PDF, recent files with reading progress, Share and Open-with support, and a "Continue reading" launcher shortcut
- **PDF reading:** big documents open at once (1,700 pages are no slower than 1; files over 2 GB keep their contents, annotations and page tools), scroll or page-by-page, two-page spreads, sharp zoom, page thumbnails, a draggable scroll bar, table of contents, links with a way back, bookmarks, search that shows matches as it finds them, text-only view, trimmed margins, rotate view, auto-scroll, volume-key page turns, focus mode, theme tinting (night mode), read aloud, and OCR of many pages on every processor core
- **PDF annotating:** pen and highlighter with thickness, shapes, text boxes, stamps, signatures, pictures, sticky notes, highlight / underline / strike-out / squiggly on text, select-move-resize, eraser, undo/redo, form filling, and editing the PDF's own text (Android 17 and 16 QPR2) or cover and replace (any Android 16). Save as (an exact copy in any folder, e.g. of a PDF opened from Gmail or WhatsApp), save a copy with your annotations, export a flattened copy, save a page as a picture, or print.
- **Page tools:** rotate, delete, reorder and insert blank pages, merge PDFs, extract pages, all saved as a new PDF
- **Pictures:** JPEG, PNG, GIF and WebP (animated too), HEIC/HEIF, AVIF, BMP, ICO, and camera RAW (DNG, CR2, NEF, ARW and more) through Android's own decoder; pinch and double-tap zoom, swipe through the folder's pictures, rotate, picture info, Save as, Save as PDF, share
- **Spreadsheets in a grid (read-only):** Excel (.xlsx and old .xls), OpenDocument (.ods, flat and old OpenOffice files) and CSV/TSV files, with column letters and row numbers that stay in place, sheet tabs, the first row kept on screen if you like, Excel number formats (thousands separators, decimals, percentages, currencies), tap a cell for its whole value, find with matching cells tinted, go to a cell, zoom, and View as text. Sheets of any size open at once and fill in while their rows are counted
- **Office documents & e-books (read-only):** Word (.docx and old .doc), PowerPoint (.pptx and old .ppt), OpenDocument (.odt, .odp, flat and old OpenOffice files), RTF, and e-books (EPUB, FictionBook .fb2, Kindle and Palm books without DRM) open as text with list numbers, tables, footnotes and dates kept, and so do spreadsheets with View as text; find, bookmarks, highlights, read aloud and Save as work. Old Office files and Kindle books of any size are read in place, and in the text view Excel workbooks too large for memory are converted a sheet at a time
- **E-mail & web pages:** .eml and Outlook .msg messages with their attachments (open or save each one), saved web pages (.mht / .mhtml) and formatted .html
- **Audio & video:** MP3, M4A, Ogg, Opus, FLAC, WAV; MP4, WebM, MKV, 3GP with Android's own player
- **Archives & comics:** .zip, .tar, .tar.gz and .gz listed, opened file by file, saved or extracted; .cbz comic books page by page
- **Any other file:** files without an extension, or with one the app doesn't know, are recognised from their first bytes
- **Text files:** highlights and notes, editing with save, find and replace, word count, word wrap, line numbers, Markdown styling, encoding detection and choice, read aloud, print; files of any size (also many GB, like huge logs and data dumps) open at once, read straight from the file, with search, go to line, bookmarks and word count
- 45 themes, any screen size, and keyboard and mouse support

Every feature, gesture and menu is described in the **[guide](docs/GUIDE.md)**.

## Build
JDK 17+ and Android SDK 37: `./gradlew assembleRelease`. The **Build APK** workflow runs on every code push. It runs the tests below, builds the APK, commits it to `release/`, then runs the on-device tests.
All builds are signed with `app/lean-reader.keystore`, so updates install over each other. That's fine for personal sideloading; use a private key for any store release.

## Tests
| What | How |
|---|---|
| JVM unit tests (95): the PDF engine (parsing in place from heap and memory-mapped buffers, objects across the scanner's 1 MB window, outline, every page rotation, both save modes, underline/strike-out/squiggly, stamps, cover boxes, pictures, rewriting chosen pages, merging, pictures to PDF, 600 corrupted files, nesting 200,000 levels deep, a stream that inflates to 256 MB) and the pure helpers (page layout, tint matrix, encoding detection, search, word count, page ranges, margin trimming, thread count) and document reading (real Word, old Word, Excel, PowerPoint, OpenDocument, RTF and EPUB files made by LibreOffice and pandoc; list numbering, tables, footnotes, Excel dates, wrong file extensions; 400 damaged old Word files and 3,000 random RTF snippets); old Excel and PowerPoint, e-mail, Outlook, saved web pages, FictionBook, Kindle and Palm books (files from LibreOffice, Python and calibre, damaged copies of each); tar listings from Python in three formats; file types from first bytes; documents inside ZIP files known by their content; a password-protected OpenDocument file saved by LibreOffice; how much of a text file is read and where notes are kept; text files read in place (every chunk boundary in 12 encodings, search over boundaries and round the ends, counts, line numbers, a 2.3 GB file, closing mid-read, the faster search finding exactly what the plain one finds); PDFs read through windows as small as 16 bytes giving byte-identical results, and a 2.3 GB PDF annotated past 2 GB; old Office and Kindle files read in place (only the streams they need); a 300,000-row workbook converted piece by piece exactly as in memory; Excel numbers as General format shows them, and Excel number formats (sections, grouping, scaling, percentages, scientific, currencies, literals); the spreadsheet grid's data (every cell where it is from Excel, old Excel and LibreOffice files, read in pieces as small as 3 characters, the values LibreOffice itself shows, CSV quoting, separators and encodings, a 300,000-row CSV read in place, rows longer than the cache holds, search round the sheet either way while rows are still being counted, password-protected workbooks, cell addresses, the CSV file of the on-device test); book covers for thumbnails (EPUB from pandoc, Kindle .mobi and .azw3 from calibre, FictionBook, damaged copies); which viewer opens what | `./gradlew testDebugUnitTest` |
| Cross-engine check: MuPDF and poppler must open PDFs written by the app's engine without repairs and draw every annotation kind where the app placed it, on every page rotation and in both save modes; rewritten and merged files must keep their pages' size, rotation, text and outline; pictures to PDF must show the picture | `python3 scripts/pdf-e2e/check.py` (needs PyMuPDF, poppler-utils) |
| On-device test on an Android 16 emulator: upgrade from v2.2 to v3.2 to the new build, open every file in `testdata/` through each entry point, a 1,700-page PDF must show its first page within 10 s and a 38 MB log the start of its text within 5 s, scripted screenshots of the main screens and new tools, then 20,000 random GUI events (monkey); fails on any crash or ANR. A run for a commit whose message contains `[shots]` publishes contact sheets of the screenshots, and the test's output, to `docs/screenshots/`. An Android 17 emulator job runs the same test; it is still marked experimental because GitHub's Android 17 image has been slow and flaky (it now boots and passes, but 2 of its first 5 full runs recorded a "no focused window" ANR under heavy load, with the app's main thread idle) | `scripts/device-test.sh` (CI) |
| Static analysis: Android lint | `./gradlew lintDebug` |

## Code
| File | What it does |
|---|---|
| `PdfView.java` | rendering, lazy page sizes, layouts, gestures, annotations, select/move/resize, text editing, selection, links and back history, forms, search, auto-scroll, parallel OCR, saving |
| `PdfLite.java` | small built-in PDF engine: reads files in place (64-bit positions, mapped windows past 2 GB), outline (TOC), the annotation writer, page rewriting (rotate, delete, reorder, merge, extract) and pictures to PDF |
| `Pages.java` | page thumbnails and page tools |
| `Core.java` | pure helpers: page layout, tint matrix, text decoding, search, point encoding, counts, page ranges, margin trimming |
| `BigFile.java` | text files of any size read in place: background index of chunk starts and lines, decoding on demand, search, counts |
| `Thumbs.java` | thumbnails for the file browser: made in the background, newest first, cached in memory and on disk |
| `SheetActivity.java` / `SheetView.java` | spreadsheet grid: a workbook's sheets written into cell files in the cache (CSV and TSV read in place), sheet tabs, the chosen cell's value, find, go to cell; the grid with column letters and row numbers that stay in place, zoom, fling and a draggable scroll bar |
| `Sheets.java` / `NumFmt.java` | spreadsheet data: Excel, old Excel and OpenDocument sheets into cell files a piece at a time, CSV/TSV parsing, rows read in place a block at a time, search; Excel number formats |
| `Docs.java` | document reading: Word, Excel and PowerPoint (current and 97-2003), OpenDocument, RTF, e-mail (.eml, Outlook .msg), saved web pages, EPUB, FictionBook, Kindle and Palm books, with lists, tables, footnotes and attachments; file type from the first bytes |
| `ImageActivity.java` | picture viewer: zoom, swipe through a folder, rotate, info, Save as, Save as PDF, share; .cbz comic books |
| `MediaActivity.java` | audio and video with Android's own player |
| `ArchiveActivity.java` / `Archives.java` | archive viewer (ZIP, tar, gzip): open, save or extract the files inside; tar listings, natural order, safe names |
| `ViewerActivity.java` | PDF/text/document UI, menus, text editing/Markdown, read aloud, print, persistence |
| `MainActivity.java` / `Ui.java` | file browser (incl. picked folders), file actions, new text file, pictures to PDF, recents, themes, dialogs, About, shortcut |
| `Ocr.java` | offline OCR (Tesseract + `assets/tessdata/eng.traineddata`), one engine per thread |

Third-party code in the APK, used only for OCR: Tesseract4Android (Apache-2.0), which bundles Tesseract (Apache-2.0), Leptonica (BSD-2-Clause), libpng (libpng licence) and libjpeg. This software is based in part on the work of the Independent JPEG Group.
