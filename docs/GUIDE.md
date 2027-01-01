# Lean Reader: features & how to use

Lean Reader is a reader, viewer and annotator for PDFs, office documents, e-books, e-mail, web pages, pictures, comics, audio, video, archives and text files on **Android 16 and 17**. It runs completely offline: the app has no internet permission, so nothing you open ever leaves your device.

**Contents:** [Install & update](#install--update) · [Home & file browser](#home--file-browser) · [Reading PDFs](#reading-pdfs) · [Annotating PDFs](#annotating-pdfs) · [Editing PDF text](#editing-pdf-text) · [Page tools](#page-tools-rotate-delete-reorder-merge-extract) · [Forms](#filling-in-pdf-forms) · [Saving, exporting & printing](#saving-exporting--printing) · [Text files](#text-files) · [Pictures](#pictures) · [Office documents & e-books](#office-documents--e-books) · [Spreadsheets](#spreadsheets) · [E-mail & web pages](#e-mail--web-pages) · [Audio & video](#audio--video) · [Archives & comic books](#archives--comic-books) · [Any other file](#any-other-file) · [Read aloud & OCR](#read-aloud--ocr) · [Themes & display](#themes--display) · [Keyboard & mouse](#keyboard--mouse) · [Privacy & storage](#privacy--where-your-data-lives) · [Troubleshooting](#troubleshooting)

---

## Install & update
1. Download **[the latest APK](../release/LeanReader.apk?raw=true)**.
2. Open the downloaded file and allow *Install unknown apps* for your browser or Files app if Android asks.
3. If Play Protect warns about an unknown app, tap **Install anyway**. The app is signed with the project's own key, not a Play Store key.

**Updating:** install the newer APK over the old one. Builds from v2.1 onward share one signing key, so updates install in place and keep your annotations. Earlier builds (v1.0, v2.0) were signed with throwaway keys, so uninstall those once before installing v2.1 or later. Uninstalling deletes in-app annotations, so first use *Save copy with annotations* on anything you want to keep.

---

## Home & file browser
The app opens straight into a **built-in file browser**.

- **First launch:** tap the banner **"Allow file access…"**, switch on *Allow access to manage all files*, and go back. Android 11+ requires this permission for an app to list documents in Downloads, Documents and similar folders. Lean Reader only uses it to show and open your files, and it cannot go online. **Prefer not to?** Tap **+ Add folder** instead and pick just the folders the app may see.
- **Places bar** (top row, swipe sideways for more):
  - **★ Recent**: files you opened, with progress ("p. 42/300", "37%") and when you last read them.
  - **Downloads**, **Documents**, **Internal shared storage**, **SD card / USB drive** (one chip per storage volume).
  - **📁 folders you added** with **+ Add folder** (Android's own folder picker): browse, open, rename and delete inside them without *All files access*. Long-press such a chip to remove it from the bar; the folder itself is not touched.
  - **Open with system picker…**: the Android picker, which also reaches Google Drive and other providers.
- **Browsing:** tap a folder to enter it. **⬆ Up one level** (or the back gesture) goes up. Back from the top of a storage goes to Recent, and back from Recent leaves the app. The app reopens in the last folder you used.
- Folders are listed first, then every file the app opens: PDFs, office documents, e-books, e-mail, web pages, pictures, comics, audio, video, archives, text and source code, and files without an extension. Each card shows a **thumbnail**, then the type, size and date. The thumbnail is a PDF's first page, the picture itself, a frame of a video (with a ▶ mark), an album's cover art, a book's cover (EPUB, FictionBook, Kindle), the preview Word, Excel, PowerPoint and LibreOffice keep inside their files, or a small page of the text of text files and other documents. Files without one (archives, damaged or locked files) and folders get a coloured tile with their type. Thumbnails are made in the background while a tile stands in, and kept in the app's cache, so they show at once next time. Hidden files are not shown. A picture opens in the [picture viewer](#pictures), where you can swipe through the other pictures of the folder; audio and video in the [player](#audio--video); an archive as a [list of its files](#archives--comic-books); a spreadsheet or CSV file in the [grid](#spreadsheets).
- **Menu (⋮):**
  - **New text file…** (Ctrl+N): creates an empty file in the folder you're browsing (or wherever you choose in the system's save screen) and opens it ready to type.
  - **Pictures to PDF…**: pick one or more photos or images; each becomes one page of a new PDF, upright and shaped like the picture (long side 842 pt, the height of A4), saved where you choose.
  - **Sort by: Name / Date / Size**: tap to switch. Folders always come first; Date is newest first, Size largest first.
  - **Theme** and **About**.
- **Long-press a file or folder** for more:
  - **Open in new window**: the document gets its own window, so two can sit side by side on tablets, foldables and in desktop windowing.
  - **Rename…**: the file keeps its notes, bookmarks and place in Recent.
  - **Delete…**: asks first. Folders can only be deleted when empty.
- **Recent:** long-press a card for **Open in new window** or **Remove from recent files** (this doesn't delete the file).
- **Other ways to open files:**
  - *Open with → Lean Reader* from any file manager.
  - **Share → Lean Reader** from WhatsApp, Gmail, Drive and other apps. Shared plain text opens too.
  - A file opened from Gmail or WhatsApp is only lent to the app while it is open, usually read-only. To keep it, use **Save as…** (PDFs, pictures, documents and text files) and pick any folder. Such files usually don't stay in Recent.
  - Long-press the app icon and choose **Continue: ‹last document›**.

---

## Reading PDFs
**Basic gestures** (with the ✋ *Pan / select text* tool):

| Gesture | Action |
|---|---|
| Drag / fling | Scroll (in page-by-page mode, swipe to turn pages) |
| Pinch | Zoom 0.5×–8× (pages re-render sharp after you stop) |
| Drag the bar on the right edge | Move quickly through the document. The bar appears whenever you scroll and hides after a moment; in page-by-page mode it flips through the pages. |
| Double-tap | Toggle 2.5× zoom at that spot |
| Tap a link | Internal links jump to their page (the back gesture returns, see below). Web links ask *Open in browser? / Copy*. |
| Tap a form field | Fill it in (see [Forms](#filling-in-pdf-forms)) |
| Tap a sticky note or text box | Edit or delete it |
| Tap anywhere else | Toggle **focus mode** (full screen, no bars) |
| Long-press text | Select text (see below) |

The pill at the bottom shows **page / total**. Your position and zoom are remembered for every document.

**Big documents open at once.** Only the first page (and the page you were reading) is measured before the document appears; the other pages are measured in the background between page drawings. If a page turns out to be a different size, the layout adjusts without moving what you are reading.

**Navigation (⋮ menu):**
- **Pages (thumbnails, rotate, delete, merge…)**: a grid of page thumbnails. Tap one to go there. The same screen holds the [page tools](#page-tools-rotate-delete-reorder-merge-extract).
- **Contents…**: the PDF's table of contents, indented by level with page numbers. Tap an entry to jump. Some PDFs simply don't include one.
- **Go to page…**: type a page number.
- **Back to page N**: after any jump (a link, Contents, Go to page, Bookmarks, Notes & highlights, a thumbnail or a search), the **back gesture** and this menu item return to where you were, step by step.
- **Bookmark this page**: toggles a red ribbon on the page corner. **Bookmarks…** lists them; tap to jump. Ctrl+B also toggles.
- **Text-only view**: shows each page's text as plain, wrapped text at your text size, handy on a phone. Back (or *Page view*) returns to the pages. It works best on simple one-column documents; tables and columns can come out mixed, and scanned pages have no text (use OCR).

**Search:**
1. Tap **🔍**, type a word or phrase and tap OK. The first match is shown as soon as it is found; the search continues in the background with a progress pill ("Searching… page 340 of 1700 · 12 found") while you keep reading. All matches are highlighted, the current one in orange, and the count is shown at the end. **Stop search** in the ⋮ menu stops it.
2. **Next match / Previous match** step through them (Ctrl+G / Shift+Ctrl+G).
3. **Search results…** lists every match with page number and surrounding text. Tap one to jump.

**Selecting text:** long-press a word (Pan tool), keep your finger down and drag to extend, then lift. A floating menu offers **Copy**, **Highlight** (exactly on the text, in the highlight colour), **Edit text** (see [Editing PDF text](#editing-pdf-text)), **Note** (highlight plus a sticky note), **Underline**, **Strike out**, **Squiggly** (in the pen colour), **Read aloud**, **Share**, and the "process text" actions of apps you have installed, such as an offline dictionary or translator. **Copy page text** in the ⋮ menu copies the whole current page.

**Password-protected PDFs** ask for the password when opened.

**View ▸:**
- **Page by page**: horizontal book-style paging that snaps to each page. The ←/→ keys turn pages.
- **Two-page spread**: pages side by side (1–2, 3–4, …), great on tablets, foldables and landscape. It combines with either scrolling or paging.
- **Tint pages with theme** (on by default): recolours pages to the theme's paper and ink. Dark themes become a true night mode. Turn it off to see original colours, including photos.
- **Trim white margins**: hides the empty margins so the text fills the screen. The app looks at the ink on the current pages and a few others and uses one crop for every page, so pages line up. Turn it off if a page with content near its edge gets cut.
- **Rotate view ↻**: turns the whole view by 90° at a time, for pages printed sideways. It doesn't change the file (see [page tools](#page-tools-rotate-delete-reorder-merge-extract) for that).
- **Auto-scroll…**: scrolls by itself at the speed you pick (1–20); in page-by-page mode it turns a page every few seconds instead. Touching the page stops it.
- **Volume keys turn pages**: volume down = next page, volume up = previous.
- **Focus mode** and **Keep screen on** (on by default).

---

## Annotating PDFs
Choose a tool with the **tool button** (first icon in the toolbar; it shows the current tool):

| Tool | How to use |
|---|---|
| ✋ Pan / select text | Normal reading, links, forms, text selection |
| ✎ Pen | Draw freehand with one finger or stylus |
| 🖍 Highlighter | Wide translucent marker stroke |
| ⌫ Eraser | Touch or drag over any annotation (ink, shape, highlight, text box, note) to delete it |
| 📝 Sticky note | Tap where it should go, then type. It shows as a yellow dot. |
| T Text box | Tap, then type text that sits visibly on the page |
| ╱ Line · ➚ Arrow · ▭ Rectangle · ◯ Oval | Drag from start to end (or corner to corner) |
| ⬚ Select · move · resize | Tap an annotation to choose it, then drag it to move it. The **blue dot** resizes it (pen drawings, shapes, text boxes, stamps, pictures, signatures) and the **red dot** deletes it. Tap a chosen note, text box or stamp again to edit its text. Highlights and other text marks can be chosen and deleted. |
| Aa Edit PDF text | Tap a word to change it (see [Editing PDF text](#editing-pdf-text)). Long-press and drag to choose more text. |

- With a drawing tool active, **two fingers** scroll and zoom.
- **Stylus:** once a pen is detected, the stylus draws and your fingers pan, so a resting palm won't draw. The stylus's eraser end always erases.
- **↶ Undo / ↷ Redo** cover drawing, erasing, adding, moving, resizing and editing annotations, and text edits (Ctrl+Z / Ctrl+Y or Ctrl+Shift+Z).
- **Pen & highlighter…**: 8 colours and a thickness slider for each. The pen colour is used by the pen, shapes, text boxes, underline, strike-out and squiggly lines; the highlighter colour by the highlighter and text highlights.
- **Insert ▸**
  - **Signature…**: draw your signature once in the white box; it is remembered. Next time choose *Place my signature*. It lands in the middle of the page, ready to drag into place and resize. It is a drawn signature, not a certificate-based digital signature.
  - **Picture…**: pick a photo or image (logo, scanned signature…). It is placed in the middle of the page to drag and resize. Pictures with transparency keep it.
  - **Stamp…**: APPROVED, REJECTED, DRAFT, CONFIDENTIAL, PAID, FINAL, RECEIVED, today's date, or your own text, as a framed bold stamp.
- **Edit or delete** a note, text box or stamp by tapping it. Clearing the text or pressing *Delete* removes it.
- **Notes & highlights…** lists sticky notes, text boxes, stamps, replaced text and text marks by page; tap to jump. **Share notes (Markdown)** sends them, grouped by page, to any app; **Save notes as a file…** saves the same summary as a Markdown file.
- Annotations save automatically inside the app as you work. Your PDF file is only changed when you save a copy (next sections).

---

## Editing PDF text
Choose the **Aa Edit PDF text** tool and tap a word, or select text with a long-press and choose **Edit text**. Type the new text and choose:
- **Replace** changes the text inside the PDF itself, **on Android 17, and on Android 16 with the QPR2 update** (or the matching Google Play system update), which added this to Android's own PDF engine. Nothing is added to the app's size. The change is saved with **Save copy with annotations…**, and Undo reverts it. Limits:
  - The edited text keeps the document's own font. PDFs usually contain only the letters they use, so a letter the original never used may show as blank. If that happens, undo and use *Cover & replace*.
  - PDFs store text in pieces (a line, a word, sometimes single letters). Replace works when the chosen text sits inside one piece and appears there only once; otherwise the app uses cover and replace and says why.
  - Paragraphs do not re-flow as in a word processor.
- **Cover & replace** (the only choice on other Android 16 phones) paints a white box over the old text and writes the new text on top in a Helvetica-like font. It works in every app and when printed, and you can edit or delete it like a text box. **The old text is still in the file underneath**, so it is not a way to remove private information.
- Scanned pages are pictures with no text to edit: use a text box, or OCR to get the text.
- Any change to a PDF breaks a digital signature it may carry. This is true in every editor.

---

## Page tools: rotate, delete, reorder, merge, extract
Open **⋮ → Pages (thumbnails, rotate, delete, merge…)**. Long-press thumbnails to select them (tap selects more once one is chosen), then use the buttons at the bottom:
- **↻ Rotate / ↺ Rotate**: turn the selected pages a quarter turn.
- **Delete**: drop the selected pages.
- **◀ Earlier / Later ▶**: move the selected pages one place.
- **+ Blank page**: insert an empty page after the selection (the size of the page before it).
- **+ Add PDF…**: append the pages of other PDFs (merge). Password-protected files can't be added; open one and save a copy without a password first.
- **Save as new PDF…**: writes the result as a new file, either all pages or only the selected ones (**extract**). The open document never changes. The new file keeps the pages' text, links, form fields and outline (from the first document); your annotations become part of the pages, and your form entries and text edits are included; password protection is removed. Pages that were deleted or not extracted are really gone from the new file, not just hidden. When it is done, *Open it* opens the new file.

---

## Filling in PDF forms
Fillable fields are tinted light blue. With the Pan tool:
- **Text fields:** tap, type, OK.
- **Checkboxes, radio buttons, buttons:** tap to toggle.
- **Dropdowns and lists:** tap and pick an option.

Form entries stay with the open document and survive screen rotation and theme changes. Save them with **Save copy with annotations…**; the app asks before you leave with unsaved entries.

---

## Saving, exporting & printing
- **Save as…** (Ctrl+Shift+S) saves the PDF under its own name in any folder you pick in Android's save screen (Downloads, Documents, an SD card, Google Drive…). It's the way to keep a PDF you opened from Gmail or WhatsApp. With no annotations it is an exact copy of the file. Form entries and text edits are always included, and if you have annotations it asks how to store them, as below.
- **Save copy with annotations…** (Ctrl+S) writes a copy named "…-annotated.pdf" with your form entries and text edits. When there are annotations, it asks how to store your drawings, highlights and text boxes:
  - **Part of the page** (recommended): they are drawn into the pages as vector graphics. Every PDF app shows them, including this one and Android's own viewers, and they print. The page text stays selectable. Sticky notes are saved as PDF comments.
  - **Editable annotations:** they are stored as PDF annotations that desktop editors such as Acrobat can move or delete. Android's built-in PDF engine, which Lean Reader uses, does not draw pen annotations, so pen drawings in such a copy do not show in Lean Reader or in other Android apps that rely on it. Highlights, text boxes and notes do show.
  - Either way the original content is kept byte-for-byte and the additions are appended, so the file stays a normal PDF.
- **Export flattened PDF…**: every page is redrawn as an image (~144 dpi) with annotations baked in. It looks the same everywhere, but text in the copy is no longer selectable. Use it for encrypted PDFs, where annotations can't be embedded.
- **Save page as picture (PNG)…**: the current page as an image (up to twice its size, 16 megapixels at most), with your annotations.
- **Print…** (Ctrl+P): the system print dialog. PDFs print with your annotations (as part of the page) and form entries, and you can also *Save as PDF* from here. Password-protected PDFs print as rendered pages.
- **None of these changes the PDF that is open:** each writes another file. If you pick the open PDF itself in Android's save screen, the app says so and writes nothing: choose another name. See [Known limits](#known-limits) for saving onto other files that already exist.

---

## Text files
Opens `txt, md, log, json, xml, yaml, ini, html`, subtitles, source code and more. CSV and TSV files open in the [spreadsheet grid](#spreadsheets); its ⋮ **View as text** shows them here, where they can be edited.

**Large files:** files over 250 KB (such as long logs) open in a fast **read-only view**. Find, search results, bookmarks, read aloud, print, font and size, and encoding all work there. Highlights, notes and editing are available for files under 250 KB.

**Very large files (over 4 MB, also many GB):** these are read straight from the file instead of being loaded, so they open at once whatever their size. The start shows right away while the app reads through the rest in the background ("Reading… 37%" under the title); until it has finished, the scroll bar covers the part read so far.
- **Find**, **Next / Previous match** and **Search results…** (the first 500, with line numbers) search the whole file in the background, with their progress under the title. ⋮ **Stop search** stops them.
- **Go to line…** takes a line number, or a percentage such as `50%`.
- Bookmarks, your place, Word count, Read aloud, text size, font and encoding work as usual, and **Save as…** saves an exact copy of the file. These files can't be printed.
- A file passed on by an app that only streams it (some cloud apps) is first copied into the app's private cache ("Copying…" under the title), then read in place. That needs free space for the copy; without it, the first 4 MB are shown.

- **A− / A+**: text size. **View ▸ Font** cycles Sans, Serif, Mono.
- **Highlights & notes:** select text (long-press, drag the handles). The selection menu adds **Highlight**, **Note** (an underlined highlight with your note), **Unmark** (removes highlights in the selection) and **Read aloud**.
- **Notes & highlights…** lists every highlight with its note; tap to jump and select it. **Share notes (Markdown)** exports them as quotes plus notes.
- **Bookmark this spot / Bookmarks…** bookmarks the line at the top of the screen.
- **Find / Next / Previous / Search results…** work as for PDFs, with case-insensitive matching and results shown as lines.
- **Find and replace…**: *Replace next* replaces the next match after the cursor and selects the result; *Replace all* replaces every match at once (case-insensitive). Editing turns on by itself; Undo reverts.
- **Word count**: words, characters (with and without spaces) and lines, plus the selection's counts when text is selected.
- **Editing:**
  1. Tap **Edit text** to type. Undo/redo appear in the toolbar, and highlights move with the text.
  2. Tap **Done editing** to save back to the file, if it's writable (files opened from the built-in browser usually are).
  3. **Save** writes now. **Save as…** writes a new file. Unsaved edits are also saved automatically when you leave the app. If the file can't be written in place, the app asks before you leave so the edits aren't lost.
  4. Text is saved in the file's own encoding. If you type a character that encoding can't store, the file is saved as UTF-8 so nothing turns into "?".
- **View ▸:**
  - **Word wrap**: off = long lines scroll sideways, handy for logs and code.
  - **Line numbers**: shown in the left margin.
  - **Markdown formatting** (.md files): styles headings, **bold**, *italic*, `code`, quotes, links and lists. The markup stays visible.
  - **Encoding…**: the app detects UTF-8, UTF-16 with BOM, and Windows-1252. If characters look wrong, pick the right one (UTF-16, Cyrillic, Japanese, Chinese, Korean…). Saving keeps that encoding.
  - **Auto-scroll…** and **Volume keys turn pages** (one screen at a time), as for PDFs.
  - **Focus mode** (press back to exit) and **Keep screen on**.
- **Print…** lays the text out on A4 pages, including your highlights.

---

## Pictures
Opens **JPEG, PNG, GIF, WebP, HEIC/HEIF, AVIF, BMP, ICO, CUR and WBMP**, and camera RAW files (DNG, CR2, NEF, NRW, ARW, ORF, RAF, RW2, PEF, SRW) through Android's own decoder, from the browser, *Open with* or *Share*. Animated GIF and WebP pictures play.

- **Zoom:** pinch, or double-tap to zoom in (2.5×) and double-tap again to fit. Zoomed in, drag to look around (up to 12×).
- **Next / previous picture:** swipe sideways (when not zoomed), the **‹ ›** buttons, or the arrow, Page Up/Down and Space keys. Opened from the browser, this goes through the pictures of that folder in the order shown.
- **Tap** for focus mode (the bars hide); tap again to bring them back.
- **Rotate ↻** turns the view a quarter turn. The file is not changed.
- **⋮ menu:**
  - **Picture info:** name, type, size in pixels and megapixels, file size and folder.
  - **Save as…** (Ctrl+S): an exact copy of the file in any folder.
  - **Save as PDF…:** the picture as a one-page PDF, upright, shaped like the picture.
  - **Edit (Photo Studio)** (the ✎ button): opens the picture in [Photo Studio](#photo-studio-editing-pictures), the editor built into the app.
  - **Open in Photo Studio (details, wallpaper…):** Photo Studio's own viewer for this picture: camera details, set as wallpaper or contact photo, open with.
  - **Photo gallery:** Photo Studio's gallery of the phone's photos.
  - **Share…:** sends the picture to another app. It appears for pictures opened from another app or from a folder added with **+ Add folder**; Android doesn't let the app pass on files it reaches through *All files access*.
- Very large pictures are shown at up to 24 megapixels, so they open fast and don't run out of memory. A damaged file shows the part that could be read.

### Photo Studio: editing pictures
Photo Studio, a gallery and photo editor by the same developer ([Tanay7/android-gallery-photo-editor](https://github.com/Tanay7/android-gallery-photo-editor), version 1.0.0), is part of the app. Open it from a picture with **Edit (Photo Studio)**, **Open in Photo Studio** or **Photo gallery**, or from another app with *Edit with → Photo Studio*. Its own [user guide](https://github.com/Tanay7/android-gallery-photo-editor/blob/main/docs/USER_GUIDE.md) describes every tool; in short:
- **Crop:** 14 shapes, rotate, flip, straighten (±45°), vertical and horizontal perspective.
- **Filters:** 30 looks with live previews and an intensity slider. **Adjust:** Auto, then exposure, brightness, contrast, highlights, shadows, whites, blacks, saturation, vibrance, warmth, tint, hue, sharpness, clarity, dehaze, noise reduction, vignette, grain and fade.
- **Curves and levels** per channel; **Color:** an HSL mixer and color grading.
- **Retouch:** spot heal, clone, smooth skin, blur, mosaic, lighten, darken, red eye. **Effects:** focus blur (radial or tilt-shift), 10 art effects, a frame.
- **Text** (12 fonts, outline, shadow, box), **stickers** (emoji, shapes, photos), **drawing** (pen, marker, highlighter, neon, spray, eraser, line, arrow, rectangle, oval).
- **Layers** with 17 blend modes, **undo, redo and history**, **compare** with the original.
- **Resize** to a percentage, an exact size or 34 ready-made sizes (WhatsApp and Instagram profile pictures, posts, stories, covers, passport photos…).
- **Save** as JPEG, PNG, WebP, and HEIF or AVIF where the phone can write them, with a quality or file-size limit, keeping or dropping the photo information: a copy in *Pictures/Photo Studio*, Save as… anywhere, Share, or Replace original. Replace original is offered only when the format is the picture's own, and not for moving pictures (they would stop moving). A percentage is of the original's size.
- **Gallery:** every photo by date and by album, favorites, a recycle bin, select several to share or delete. It asks for access to your photos the first time (all, or only the ones you pick).

The original is never changed unless you choose **Replace original**. Photo Studio uses no network either. Its screens are drawn with Jetpack Compose and follow the system's light or dark mode, not Lean Reader's themes.

---

## Office documents & e-books
Opens, from the browser, *Open with* or *Share* (for example an attachment in Gmail or WhatsApp):
- **Word:** `.docx`, `.docm`, templates, and old `.doc` from Word 97–2003.
- **Excel:** `.xlsx`, `.xlsm`, and old `.xls` from Excel 97–2003 (and Excel 5/95).
- **PowerPoint:** current and old PowerPoint files open [as their slides](#powerpoint-slides); their ⋮ **View as text** shows them here.
- **OpenDocument** (LibreOffice and others): `.odt`, `.ods`, `.odp`, `.odg`, their templates, flat XML `.fodt` / `.fods` / `.fodp`, and old OpenOffice `.sxw` / `.sxc` / `.sxi`.
- **RTF.**
- **E-books:** EPUB, FictionBook (`.fb2` and zipped `.fbz` / `.fb2.zip`), and Kindle and Palm books without DRM (`.mobi`, `.azw`, `.azw3`, `.prc`, `.pdb`).

They open **as text**, quickly and offline. The file itself is never changed, except a Word file whose text you [edit](#editing-word-files). Spreadsheets (Excel, OpenDocument `.ods` and their kin) open in the [spreadsheet grid](#spreadsheets) instead; its ⋮ **View as text** shows them here.
- **Word, OpenDocument text and RTF:** paragraphs and headings in order, list numbers and bullets (`1.`, `1.a)`, `•`), tables as one line per row with the cells separated by tabs, and footnotes where they are cited, as `[1: the note]`.
- **Zoom with two fingers** (v3.13), here and in text files, long files and a PDF's text view: spread or pinch, and the text, with a document's pictures, charts and tables, grows or shrinks as you move (8 to 64 points); when you lift your fingers it is laid out again at that size, with what was under them kept in place. A− and A+ change it a step at a time. **Tap a picture or chart** of a Word document to open it in the picture viewer, as sharp as the file has it (a chart, EMF or WMF picture drawn 2400 pixels large), where two fingers zoom into it up to 12×. PDF pages, pictures included, zoom with two fingers in the PDF view (up to 8×, drawn sharp again at each zoom).
- **Word `.docx` files also keep their look** (v3.13): bold, italic, underline, strike-through, text colours, highlighting and shading, sizes (as a share of the document's own text size, so the view's text size still sets them), raised and lowered text, centred and right-aligned paragraphs, indents, and what headings get from the document's styles; pictures and charts where they are in the text, as large as in the document but no wider than the screen (EMF and WMF pictures too; charts drawn from the values saved with them); tables drawn as rows of cells with their column widths, borders, shading and cells that span columns (a table wider than the screen is narrowed to fit). The text is the same as before, so search, copying and notes work on it: a table row is still one line, its cells' text side by side. Each picture or chart takes one character's place, so a note or highlight made in an earlier version of the app in a document with pictures can sit as many characters away from its text as there are pictures before it. In a dark theme, a text colour that can't be read on the dark page is left out, and text on shading or highlighting is drawn in a colour that can be read on it. Not shown: fonts, line and paragraph spacing, page layout, text boxes and shapes (their text is shown), pictures floating beside text (shown where they are anchored), and the look of tables set by table styles. A document over 250,000 characters opens as plain text, and its pictures are left out; pictures are kept while they come to 96 MB decoded and 128 MB in the file. On a dark theme, text colours too dim to read there are shown lighter in the same tint; the file keeps its own.
- **Spreadsheets** (**View as text**): each visible sheet under its name (`— Sheet1 —`), one line per row with the cells separated by tabs. Numbers, dates and formula results show as in the [grid](#spreadsheets). Hidden sheets stay hidden.
- **Slides** (OpenDocument `.odp`, and PowerPoint's **View as text**): each slide under `— Slide 1 —`, with its text boxes and tables in order. Speaker notes are left out.
- **E-books:** chapters in reading order, keeping headings, bold, italic and lists. Pictures are not shown.
- Comments, tracked deletions, headers and footers are left out.
- The type is read from the file's contents, so an attachment with the wrong extension (an old `.doc` renamed `.docx`, say) still opens. "Excel" files that are really web pages or tab-separated text (some web sites export those) open too.

**What works:** Find, Search results, Bookmarks, Read aloud, Word count, highlights and notes, text size and font, themes, auto-scroll, focus mode and Print, as for [text files](#text-files). **Save as…** saves an exact copy of the original file (not the text) in any folder you pick. Very long documents use the fast read-only view of large text files. Drag the **scroll bar** on the right edge to move through a long document quickly.

### PowerPoint slides
PowerPoint files open **as their slides**, in a screen of their own, as office suites show them: current files (`.pptx`, `.pptm`, the slide shows `.ppsx` / `.ppsm` and the templates `.potx` / `.potm`) and, since v3.13, old ones from PowerPoint 97–2003 (`.ppt`, `.pps`, `.pot`). The slides are shown one under another in their own colours and drawn as they come into view; pinch or double-tap to zoom, and they are drawn sharper again. Tap a slide to show or hide the top bar. A hidden slide is marked "Hidden slide". The PowerPoint file itself is never changed.
- **▶ Play from this slide**, or ⋮ **Play from the start** (F5, and Shift+F5 from this slide, on a keyboard): a slide show on the whole screen, with the slides' transitions (push, cover, uncover and wipe as such, the other kinds as a fade), hidden slides left out, and slides that go on by themselves after their time. Tap or swipe for the next slide and tap the left edge to go back; long-press for Next slide, Previous slide, Go to slide…, All slides…, Black screen and End show. Keys: the arrows, Page Up/Down, Space, Enter, N and P, the volume keys and presenter remotes; B or . for a black screen, Esc to end.
- **▦ All slides:** every slide, small, in a grid; tap one to go there.
- **⋮ Edit text** (v3.13; `.pptx` and the other current kinds, and old `.ppt` files): tap a text box or a table cell on a slide to change its text in a dialog, one line per paragraph (**↵** is a line break inside one). The text keeps its look: characters you didn't change stay in their runs, text you type takes the look of the text it replaced (or of the text before it), a new line takes the look of the line before it. **⋮ Save** writes the changed slides into the file (every other part of it is copied as it is) and reads it again; **Save as…** saves a copy with the changes. An old `.ppt` file is changed the way PowerPoint's own quick save changes it: the changed texts' records are written again (each character keeps the look of the one it came from, hyperlinks, bookmarks and date, header and footer fields move with the text) and added after the rest of the file with an edit record pointing to them, so everything already in the file stays as it was; the file grows by about the size of the slides changed. In a `.ppt` file, text that comes from the slide master, text holding a slide-number field, and a text box or table cell that is empty in the file can't be changed; the app says so as soon as you change one, and keeps the text as it was. Leaving with unsaved changes asks whether to save them. Not editable here: text in shapes of the layout or master, SmartArt, charts and speaker notes; text can't be added where there is no text box, and fonts, sizes and colours can't be changed.
- **🔍 Find:** in the slides' text and speaker notes.
- ⋮ **Speaker notes** shows the notes of the slide on screen in a pane below the slides. **Slide titles…** lists the slides (tap one to go there), and **Go to slide…** takes a number. **Save as PDF…** saves the slides as a PDF in any folder; **Print…** prints them; **Share…** shares the file. **View as text** shows the slides' text instead; in that view, ⋮ **View as slides** goes back.
- **Drawn:** slide backgrounds (colours, gradients, pictures, tiled textures), pictures (cropped, greyscale, brightness and contrast), every preset shape of the Office Open XML standard (callouts, stars, arrows, ribbons, flowchart shapes and the rest) and shapes drawn freehand, lines with their arrowheads and dash styles, outer shadows, text with its fonts' sizes, bold, italic, underline, strike-through, colours, alignment, bullets (picture bullets too) and numbering, spacing, shrink-on-overflow and vertical text, tables with their table style, cell colours and borders, groups, SmartArt (from the drawing PowerPoint saves with it), charts and slide numbers, with everything each slide takes from its layout and slide master and the theme's colours and fonts.
- **Charts** are drawn from the values saved with them: column and bar (side by side, stacked, stacked to 100%), line, area, pie and doughnut, scatter, bubble and radar charts, and charts that mix them, with their titles, legends, axes, gridlines, markers and data labels. 3-D charts are drawn flat. Surface charts and the chart types new in Office 2016 show as a box marked "Chart (not shown here)".
- **Fonts:** Calibri, Cambria, Arial and Times New Roman are drawn in fonts bundled with the app that have the same character widths (Carlito, Caladea, Liberation Sans and Liberation Serif), so lines break where they do in Office. Other fonts are drawn in the nearest of Android's sans-serif, serif and monospace, so their lines may wrap a little earlier or later. Fonts embedded in the file aren't used.
- **EMF and WMF pictures** (Windows metafiles, the pictures Office keeps for embedded objects, clip art and pasted drawings) are drawn by the app (v3.13): lines, curves, shapes, text, clipping and pictures inside them. Not drawn from them: EMF+ records (a picture that has only those shows nothing), text saved as glyph numbers, and raster operations other than copying.
- **Not drawn:** animations, video and audio (their poster picture is shown), glow, reflections, soft edges, inner shadows and 3-D effects.
- **Old `.ppt` files** are read by the app itself: slides, masters, colour schemes, text styles, bullets, picture bullets and numbered lists (also those set for a whole master level, or kept with the slides' outline text), shapes, pictures (JPEG, PNG, bitmaps, EMF and WMF), embedded objects such as charts and Excel tables (by the picture PowerPoint or LibreOffice saved with each, usually an EMF or WMF one), the date, footer and slide number in the master's places for them, speaker notes, hidden slides and transitions. Not shown from them: an embedded object saved without a picture (a box marked "Object (not shown here)" shows where it is), PICT and TIFF pictures, and the formula-based shapes LibreOffice writes into `.ppt` files (drawn as rectangles). A file whose edit history is damaged is read from what is left of it. Password-protected files and files from PowerPoint 95 or older can't be shown as slides: the app says why and opens the text view.
- A file that can't be drawn (damaged, or not really a PowerPoint file) opens as text, with a message saying why.

### Editing Word files
Word files (`.docx`, `.docm`, `.dotx`, `.dotm`) can be edited: **⋮ → Edit text**.
- The editor shows the document as it looks (v3.13): bold, italic, underline, colours, sizes and headings, centred and indented paragraphs, and its pictures and charts. Each paragraph is one line; a table's cells are lines too, one after another, each framed as its cell (a row's first cell has a thicker line above it). A line break inside a paragraph (Shift+Enter in Word, a page break) shows as **↵**. List numbers and footnotes are not shown while you edit.
- Type, delete, or press Enter for a new paragraph. A new paragraph is formatted like the one before it (after a heading: plain text, as in Word). Text typed at the end of a word takes that word's look.
- **Formatting:** select text, then choose **Bold**, **Italic** or **Underline** (on, or off if all of the selection has it; on a keyboard also **Ctrl+B**, **Ctrl+I**, **Ctrl+U**), **Colour** (Automatic or one of 11 colours), **Size** (8 to 72 points) or **Style** in the menu that comes up. **Style** (also **⋮ → Paragraph style…**, for the paragraph the cursor is in) makes the paragraphs Normal, Title, Heading 1, 2 or 3; they take the style's look, and what you set directly on some of their words (italic, say) stays, as in Word. A document that has no such style gets one, added to its styles; one with no styles at all can't take styles.
- **Pictures** are characters of their line: delete one to delete the picture, cut and paste it (or press Enter before it) to move it. Pictures can't be added or copied: a pasted extra copy is left out when saving.
- **Save** (or **Done editing**) writes the changes into the file. Only what you changed is written: the characters you typed or deleted, and for the look you changed, the runs of text split where it changes and only those properties set (fonts and everything else of the text stay). Pictures, tables, fields, headers and footers and the rest of the file stay as they were. **Save as…** saves the edited document under another name. Unsaved edits are also saved when you leave the app, as in a text file.
- A deleted line's paragraph goes if it held only text; if it held a field, a bookmark or a section break, only its text goes and an empty line stays.
- Before writing, the app reads the new document back to check it says exactly what you typed and is valid; if not, nothing is written and the reason is shown.
- After **Done editing**, the document shows again as it is read, with list numbers and footnotes. Highlights made before editing stay where they were in the text, so after big changes they may sit on other words.
- Not here: fonts, highlighting and shading, alignment and indents can be seen but not changed; lists, tables and pictures can't be added. Old `.doc` files, OpenDocument text and RTF stay read-only; text in text boxes, footnotes, headers and footers can't be edited here. Documents over 250,000 characters are too long to edit here.

---

## Spreadsheets
Excel (`.xlsx`, `.xlsm`, `.xltx`, `.xltm`, and old `.xls` / `.xlt`), OpenDocument (`.ods`, `.ots`, flat `.fods`, old `.sxc`), CSV and TSV files open in a **grid**. You can [change cells](#changing-cells) and save them in all of these but old `.xls` / `.xlt` and `.sxc` files, which are read-only; the file changes only when you save.
- Column letters along the top and row numbers down the side stay in place while you scroll. Each visible sheet has a **tab** at the bottom; hidden sheets stay hidden.
- **Tap a cell** to choose it: the bar above the grid shows its address and value. Tap the cell again, or tap the bar, to [change it](#changing-cells) (in a file that can't be changed, to see all of its value, select part of it, or **Copy** it). **Long-press** a cell to copy its value at once.
- Excel values show as the spreadsheet formats them: thousands separators, decimals, percentages, currencies, scientific notation, and the formats for negative numbers and zero (`1,234.50 €`, `12.5%`, `(5)`). Dates and times show as `2024-03-15`, `18:30` or `2024-03-15 18:30`, and formula cells their last saved result. OpenDocument files show each cell as LibreOffice saved it for display; CSV and TSV files show the text as it is in the file.
- Numbers, dates and times sit on the right of their cells, text on the left. Each column is as wide as the longest value in the first 200 rows, up to a limit; longer text ends in `…`, and a number too wide for its column shows `###` (tap it to see it). A cell with several lines shows its first line and ` …`.
- **Pinch** to zoom (or **A−** / **A+** in the bar), drag to scroll, fling, or drag the **bar on the right edge** to move through a long sheet.
- **⋮ menu:**
  - **Find** (🔍), **Next match** / **Previous match** (they go round the sheet), and **Search results…** (the first 500 matching cells; tap one to go there). Case doesn't matter, and matching cells are tinted. A long search shows how far it has got under the title; **Stop search** stops it.
  - **Go to cell…:** `B12`, a row number (`12`) or a column (`C`).
  - **Sheets…:** the list of sheets, handy when a workbook has many.
  - **Keep first row on screen:** the first row (usually the column names) stays at the top while the rest scrolls. It starts on for CSV and TSV files.
  - **View as text:** the [text view](#office-documents--e-books) the app used for spreadsheets before; for a CSV file, the [text editor](#text-files).
  - **Change cell…**, **Save**, **Discard changes**, and ↶ / ↷ in the bar: see [Changing cells](#changing-cells).
  - **Save as…** (the file with your changes, or an exact copy when there are none), **Theme…**, **About**.
- With a keyboard: the arrow keys move the chosen cell, Page Up / Page Down a screen, Home / End to the start or end of the row (with Ctrl, of the sheet), Enter down and Tab right; F2 changes the chosen cell; Ctrl+F, Ctrl+G and Shift+Ctrl+G find, Ctrl+= / Ctrl+− zoom, Ctrl+Z / Ctrl+Y undo and redo, Ctrl+S saves, Ctrl+Shift+S saves a copy.
- **Any size:** a workbook's sheets are written into the app's cache in pieces as the file is read ("Reading…"); a CSV or TSV file is read where it is. Rows are then read from there as they come into view, so even a sheet of millions of rows opens at once. Its rows are counted in the background ("Counting rows…" under the title, then the number of rows and columns), and you can scroll, search and go to the rows already counted meanwhile. The grid comes back to the sheet and cell you left.
- **CSV and TSV:** the separator (comma, semicolon, tab or `|`) is found from the first lines; a .tsv file always uses tabs. Quoted cells may hold separators, quotes (`""`) and line breaks. UTF-8 (with or without a byte-order mark) and Windows-1252 text are read as they are; UTF-16 text with a byte-order mark is first copied into the cache as UTF-8.
- "Excel" files that are really web pages (some web sites export those), and documents of another kind under a spreadsheet's name, open in the text view instead; "Excel" files that are really tab-separated text open in the grid. A password-protected workbook can't be opened; the app says so.

### Changing cells
- **Tap the chosen cell again** (or the bar above the grid, ⋮ **Change cell…**, or F2), type its new value and tap **OK**. **Clear** empties the cell. **OK** without a change leaves the cell as it was.
- **The editor starts with what you would type to get the cell as it is**, as the entry line of Excel or LibreOffice does: a formula for a cell that has one; for a number shown with a format, the plain number (`1234.5` for a cell that shows `1,234.50 €`, `12.5%` for a percentage; in an Excel file up to 15 digits, as Excel shows them); in an OpenDocument file a date as `2024-03-15` and a time as `18:30`, however the cell shows them. A formula that was filled in from another cell, and an OpenDocument formula that can't be written the way Excel writes it (one with an array in braces, a reference to another file, or a function such files name with a prefix: LibreOffice's own and some newer Excel ones), are not shown: the editor says so and starts with the cell's value, and what you type replaces the formula.
- A changed cell gets a small mark in its corner, and the number of changes not saved shows under the title. **↶** and **↷** in the bar undo and redo the sheet's changes, one at a time.
- To add rows or columns, type into the empty row below the last one and the empty column after the last one.
- **What you type is stored as what it looks like:**
  - `=` and a formula (`=SUM(A1:A9)`) is a formula. The app doesn't calculate formulas: a cell you give a formula shows it as typed until the file has been opened and saved in Excel or LibreOffice, which calculate it. A formula with a bracket or a quote left open, or one that ends in an operator, is not accepted (Excel would ask to repair the file); the app doesn't check formulas beyond that.
  - A number (`1234.5`, `1,234.5`, `-7`, `1e3`) is a number, and `TRUE` or `FALSE` a logical value. Once saved, an Excel cell shows the number in its own format (`1,234.50 €`); an OpenDocument cell shows it here as you typed it, and in its format in LibreOffice. The decimal sign is a dot and commas group thousands: `1,5`, `1.234,5`, `5 €` and `(5)` are text. A number too large or too small for a spreadsheet (`1e999`) is text too.
  - A percentage (`12.5%`), a date (`2024-03-15`, `2024-03-15 18:30`) or a time (`18:30`, `18:30:05`): in an Excel file, stored as such in a cell formatted for one, else as text; in an OpenDocument file, always stored as such (in a cell without such a format, LibreOffice then shows it its own standard way: a date typed here as `2024-03-15` showed as `03/15/2024 00:00:00` in a US-English LibreOffice 24.2, a time as `06:30:00 PM`). Dates and times spelled another way (`15/03/2024`, `6:30 PM`) are text.
  - Anything else is text, and so is what follows an apostrophe: `'007` is the text `007` (the apostrophe is not stored). In an Excel cell formatted as text, everything but a formula stays text (`007` keeps its zeros).
  - Spaces typed before or after a number, percentage, date, time or `TRUE` / `FALSE` don't count; text keeps its spaces. In CSV and TSV files every value is stored exactly as typed.
- **Save** (⋮ menu, Ctrl+S) writes your changes into the file when the app may write to it: files from the built-in browser, and files from other apps that allow it. Otherwise ⋮ **Save as…** saves the file with your changes wherever you choose, and the copy then opens in its place.
- **Everything else stays as it was:** only the changed cells are written anew, keeping their format; a new cell takes its row's or column's format, as in Excel. Other sheets, formatting, charts, pictures, notes and macros are kept.
- **Checked before the file is replaced:** the app first writes the new file into its cache, reads it back and checks every change (in an Excel file, that each cell holds the number, text or formula you typed; in the others, that each cell shows it). If anything is wrong it says so and leaves the file as it was. A file from the built-in browser is then replaced in one step; a file lent by another app is written into, and if that fails part-way the app says the file may be incomplete and keeps the new file ready: ⋮ **Save as…** puts it somewhere else.
- **Formulas that use a changed cell** keep their old result until they are calculated. An Excel file saved here carries the file format's request to calculate the whole workbook on opening; that has not been tried in Excel itself. LibreOffice 24.2, tried with files saved here, calculated an OpenDocument file when it opened it and kept the old results in an Excel file: there, choose Data ▸ Calculate ▸ Recalculate Hard (Ctrl+Shift+F9).
- **Leaving** with changes not saved asks whether to save them. If the app is closed before you decide, your changes come back the next time you open the file, unless the file's size or date has changed meanwhile. ⋮ **Discard changes** drops them.
- **Cells that can't be changed here** (the app says why when you tap one): the first cell of a formula that was filled into other cells (they share its formula), array formulas, a table's header and totals rows, pivot tables, cells hidden under a merged cell, protected sheets, and sheets whose rows or cells are stored out of order (rare; Excel and LibreOffice never write them so).
- **CSV and TSV files:** only the rows you change are written anew (with quotes where a value needs them); every other row stays byte for byte. The file keeps its encoding (UTF-8, Windows-1252 or UTF-16) and its line breaks; a character Windows-1252 can't hold makes the file UTF-8.
- **Headings of an Excel table** also name its columns, so the table is renamed with them when you save, as in Excel: a number becomes text, an emptied heading `Column3`, a second `Price` `Price2`. A heading that formulas use by name (`Sales[Price]`) can't be changed here; saving says which cell it is.

---

## E-mail & web pages
- **E-mail:** saved messages (`.eml`) and Outlook messages (`.msg`) open with their From, To, Cc, Date and Subject, then the message itself (its plain-text version when it has one, otherwise the formatted one).
  - **⋮ ▸ Attachments (N)…** lists the attached files with their sizes. Tap one, then **Open** to view it with the right viewer (a forwarded message opens as an e-mail too), or **Save as…** to keep it in any folder.
  - Pictures shown inside a message are not listed as attachments.
- **Saved web pages:** `.mht` / `.mhtml` (Chrome's *Download page*, Edge, Word) open formatted, with the page's title and the address it was saved from.
- **Web pages:** `.html` and `.htm` open formatted (headings, lists, tables, links' text). To see or edit the HTML itself, turn off **View ▸ Web page formatted**; it stays off until you turn it on again. Highlights, bookmarks and your place are kept separately for the formatted page and for the HTML.

---

## Audio & video
Plays **MP3, AAC / M4A, Ogg, Opus, FLAC, WAV, AMR and MIDI** audio, and **MP4, WebM, MKV, 3GP and MOV** video, with Android's own player, offline. Exactly which files play depends on the phone.
- Android's own controls show over the picture: play / pause, rewind, fast-forward and a position bar to drag. Tap the screen to show or hide them; for audio they stay up.
- Audio shows the track's title, artist and album when the file has them.
- **Zoom a video** (v3.13) with two fingers, up to 8×, around your fingers; while zoomed, drag with one finger to look around. Double-tap to zoom in 2.5× where you tap, or back to the whole picture. Turning the phone shows the whole picture again.
- The screen stays on in the player. Playback pauses when you leave; when you come back it is at the same place, ready to continue. On a keyboard, Space pauses and resumes.

---

## Archives & comic books
- **Archives:** `.zip`, `.tar`, `.tar.gz` / `.tgz` and `.gz` open as a list of the files inside, with their sizes, in natural order (`page 2` before `page 10`).
  - **Tap** a file to open it with the right viewer (a PDF in the PDF viewer, a picture in the picture viewer, and so on).
  - **Long-press** a file to **save** it anywhere.
  - **⋮ ▸ Extract all to a folder…** puts every file, in its folders, into a new folder named after the archive, inside a folder you pick.
  - A `.gz` file that holds a single file opens that file straight away.
  - Names that would point outside the folder (`../`) are cleaned, so extracting can't overwrite anything elsewhere.
  - **Big archives:** a .zip or .tar passed on by another app is read where it is when Android allows it, with no copy; otherwise it is first copied into the app's private cache. A .gz is always unpacked into the cache, with its progress shown, so it needs that much free space.
- **Comic books** (`.cbz`): open in the [picture viewer](#pictures) as a book, one page at a time, in page order. Swipe, use the **‹ ›** buttons or the arrow keys to turn pages; pinch to zoom. **Save as…** and **Share…** use the whole book. Like archives, a book passed on by another app is read where it is when Android allows it.

---

## Any other file
Files without an extension (`README`, `LICENSE`, `Makefile`...) are shown in the browser too, and the system picker (**Open with system picker…**) offers every file. The app reads the first bytes of a file whose name doesn't tell its type: PDFs, pictures, audio and video, archives, Word, Excel, PowerPoint and OpenDocument files (old and new), EPUB, RTF and Kindle books open in the right viewer, and anything that looks like text opens as text. For anything else it asks before showing it as text.

---

## Read aloud & OCR
- **Read aloud** (⋮ menu, or on a selection): PDFs are read from the current page and continue page after page, following along. Text files are read from the top of the screen. Tap **Stop reading aloud** to stop. Only **voices already installed on the phone** are used. The app picks the best offline voice for your device language.
- **Recognize text (OCR)…**: reads the text of the current page of a scanned or photo PDF using the bundled Tesseract engine and English model. A dialog shows the text with **Copy** and **Save…** (a text file). It takes a few seconds per page and works best on clear, upright scans. Read aloud uses OCR automatically on pages without a text layer.
- **Recognize text on many pages…**: type pages such as `1-20, 25`. The app uses **every processor core** at once: it counts the cores when you start and runs one recognizer per core, fewer if free memory is short, and shows how many run in parallel. Pages are prepared one at a time, so memory stays bounded. **Stop** ends it after the pages in progress. The result shows each page under a heading, ready to copy or save.

---

## Themes & display
**⋮ → Theme…** offers 45 themes:
- **System · Material You** follows your wallpaper colours and dark mode.
- Paper themes (Parchment, Sage, Jade, Delft, Kraft paper…).
- Classic themes (Mission control, Nebula, Daylight, High contrast…).
- Dark themes (Midnight, Walnut, Forest, AMOLED black…).

Picking a dark theme also switches menus and dialogs to dark. Layouts adapt to any screen: phones, foldables, tablets and desktop windows. The home grid adds columns as space allows, and text keeps a comfortable reading width.

**⋮ → About** (on the home screen and in the reader) shows the version and its build number, the developer credit (*Developed by Tanay C*), the offline promise and the open-source notices (Tesseract, Leptonica, libpng, libjpeg).

---

## Keyboard & mouse
| Keys | Action |
|---|---|
| Ctrl+O · Ctrl+N | Open with system picker · new text file (home) |
| Ctrl+F · Ctrl+G · Shift+Ctrl+G | Find · next · previous |
| Ctrl+Z · Ctrl+Y / Ctrl+Shift+Z | Undo · redo |
| Ctrl+S · Ctrl+Shift+S · Ctrl+P · Ctrl+B | Save (PDF: save copy with annotations) · Save as · print · bookmark |
| Ctrl+B · Ctrl+I · Ctrl+U (editing a Word file) | Bold · italic · underline of the selected text, as in Word |
| Ctrl+= / Ctrl+− · Ctrl+wheel | Zoom (PDF) |
| Space / Shift+Space · PgDn / PgUp | Next / previous screen or page |
| ↑ ↓ · ← → | Scroll · turn pages (page-by-page mode) |
| Mouse wheel | Scroll |
| ↑ ↓ ← → · PgUp / PgDn · Home / End · Enter · Tab | Spreadsheet grid: move the chosen cell · a screen up / down · start / end of the row (with Ctrl, of the sheet) · down · right |
| F2 · Ctrl+Z / Ctrl+Y · Ctrl+S | Spreadsheet grid: change the chosen cell · undo / redo a change · save |

---

## Privacy & where your data lives
- **No internet:** the app's manifest removes the network permissions, so Android blocks every connection from the app. The OCR engine and language model are bundled inside the APK.
- **Annotations, bookmarks and reading positions** are stored privately inside the app, one small file per document. Your documents are not modified unless you *Save*, *Save as* or *Save copy*.
- **Recent files and settings** are also stored privately. Cloud backup and phone-to-phone transfer of app data are both switched off, so this data stays on the device.
- Annotations belong to a file's location. Renaming a file in the app's browser keeps them, and deleting it there removes them. If you move or rename a file in another app, or open it through a different route (picker vs browser), it starts without them. Embed them with *Save copy with annotations* to keep them with the file.
- **Signature, pictures:** your saved signature (strokes only) and inserted pictures are kept privately inside the app, like annotations.
- **Thumbnails** of your files are kept in the app's private cache folder (40 MB at most; Android may clear it when space runs low), and made again when a file changes.
- **Spreadsheets** are written into the app's private cache while they are open (their sheets as plain cell files), and that copy is deleted when you close the spreadsheet. The sheet, cell and zoom you left are kept with the document's other data, and so are changes not yet saved, until you save or discard them.
- Uninstalling removes all of the app's private data.

---

## Known limits
- **Word editing** changes the text only: there are no tools for bold, fonts, styles or tables. It has been checked with documents made by LibreOffice (LibreOffice opens the saved files) and on Android 16 and 17 emulators, not in Microsoft Word.
- **Testing on devices:** the app is built against Android 17's SDK, and its automated on-device test runs on Android 16 and Android 17 emulators. The [README](../README.md#build) says which run passed last. It has every editable kind of file edited and saved in the app and the saved file checked against its original: a PDF's annotations and text, UTF-8 and Windows-1252 text, CSV, .xlsx, a Word file (typed text, Heading 1, italic from Ctrl+I) and .pptx and .ppt slide titles. Also: every test file through each entry point, scripted steps (including changing a spreadsheet cell, editing a Word file, opening Photo Studio, eight presentations that must open as slides and be drawn, four of them old .ppt files (one with picture bullets, one whose charts are embedded objects shown by their EMF pictures), a deck with every chart kind, a Word file whose picture, table shading and chart must be on screen, and a slide show), and random taps, with no crashes. Versions 3.0 to 3.10 were not tested on a device. Photo Studio's tools were not tried one by one on a device here; they have Photo Studio's own tests.
- **Very large PDFs** are read where they are (memory-mapped, in 1 GB windows past 2 GB), so the contents, annotations and page tools work at any size the phone can store, also over 2 GB. Saving a copy with annotations, or a new PDF from the page tools, needs free space for that copy, and the PDF written must stay under 10 GB (the limit of the PDF cross-reference table). A PDF passed on by an app that only streams it is copied into the cache first.
- **Editing PDF text** in the PDF itself needs Android 17 or Android 16 QPR2; see [Editing PDF text](#editing-pdf-text) for its other limits. Elsewhere the app covers and replaces.
- **Trim white margins** uses one crop for all pages, so a page with content close to its edge can be cut; turn it off for such pages.
- **Signatures** are drawn signatures, not certificate-based digital signatures.
- **Password-protected PDFs:** annotations cannot be added to a copy. *Export flattened PDF* and *Print* still include them.
- **Text boxes with non-Latin characters** (for example Hindi or Chinese) are saved as "?" by *Save copy with annotations*; the app tells you when that happens. *Export flattened PDF* keeps them.
- **OCR** recognises English only.
- **Text files over 250 KB** open read-only, and those over 4 MB can't be printed. A file passed on by an app that only streams it is copied into the cache first, so it needs that much free space.
- **Office documents, e-books and e-mail** are converted in memory, up to 64 MB of the parts the app reads. Old Word, Excel and PowerPoint files and Kindle books are read where they are, so their pictures, videos and the rest of the file don't count, whatever the file's size; for .docx, .pptx, OpenDocument and EPUB only their text parts count. In **View as text**, **Excel workbooks (.xlsx) too large for that** are converted a sheet at a time into the app's cache ("Converting…" under the title) and then shown like a very large text file, with search and Go to line; their shared strings must fit in 64 MB. A web page, e-mail, RTF or FictionBook file too large to convert opens as plain text instead, read straight from the file.
- **Office documents and e-books** (except PowerPoint files and Word `.docx` files) show their text, not their layout: fonts, pictures, charts, page headers and footers are not shown. Word `.docx` files show their formatting, pictures, charts and tables, but not their fonts, spacing or page layout (see [Office documents & e-books](#office-documents--e-books)). In the text view, PowerPoint bullets (which come from the slide master) and the list numbers of old `.doc` files are not shown either.
- **PowerPoint slides** are drawn by the app itself, not by PowerPoint: animations, video, EMF/WMF pictures, glow, reflections and 3-D effects, surface charts and Office 2016 chart types, and embedded fonts aren't drawn, and in old `.ppt` files neither are embedded objects (see [PowerPoint slides](#powerpoint-slides)). Lines in fonts other than the four bundled ones may wrap differently. The drawing was compared with LibreOffice's rendering of the same files (test decks made with python-pptx and LibreOffice, and Apache POI's test files for old `.ppt`), not with Microsoft PowerPoint's.
- **The spreadsheet grid** shows values, not the look of a sheet: fonts, colours, borders, merged cells, the column widths saved in the file, pictures and charts are not shown, hidden rows and columns are shown, and formulas show the result saved in the file (nothing is recalculated). An Excel number without a format shows up to 15 digits, whatever the column's width (Excel itself shows fewer in a narrow column). Number formats with fractions (`# ?/?`) or conditions show the number as General would. For an .xlsx file the text shared by its sheets must fit in 64 MB, and for an old .xls file its workbook part; at most 16,384 columns are shown. Rows are read 64 at a time, and if 64 rows hold more than 16 MB of text, only the first 16 MB of them is shown.
- **Changing spreadsheets** changes values only: rows and columns can't be inserted or deleted (new ones go after the last), formatting can't be changed, and formulas aren't calculated. Old Excel (`.xls`, `.xlt`) and old OpenOffice (`.sxc`) files can't be changed: Excel or LibreOffice can save them as `.xlsx` or `.ods`. An Excel cell holds at most 32,767 characters. Saving rewrites the whole file, so it needs free space for a copy of it, and a large file takes a while ("Saving…" under the title).
- **Saving onto a file that already exists** (picked in Android's save screen, which asks first) replaces it. A file that is being read for that very save can't be picked: the open PDF for a copy, its pages, a page picture or its notes; a picture or an archive for what is made from it; a PDF added in the page tools for the pages' new file. The app then says so and writes nothing. It knows such a file by its address, or by its size, date and number on the storage, which may not tell with every app that lends files. If a save fails before anything was written, a file that was there stays as it was; one the save had begun to write is removed, because it would be incomplete.
- **Not supported:** `.7z` and `.rar` archives and `.cbr` comics, TIFF pictures, Word 95 and older, password-protected office files and archives, DRM-protected (store-locked) e-books, and Kindle books that use the old "HUFF/CDIC" compression (converting them to EPUB with calibre helps). The app says so when you open one. SVG pictures open as their XML text.
- **E-mail:** pictures inside a message aren't shown, and messages attached inside Outlook `.msg` files (as opposed to `.eml`) aren't listed.
- **Audio and video** play with whatever the phone's Android supports; there is no playlist, and playback stops when you leave the player.

---

## Troubleshooting
| Problem | Fix |
|---|---|
| Browser shows only Recent | Tap the banner, or go to Settings › Apps › Lean Reader › *All files access* → allow |
| "Can't edit this document: Prefix string too short" | A fault of builds 85, 87 and 88 of version 3.13. Install the [latest APK](../release/LeanReader.apk?raw=true) over it; **About** then shows 3.14 or later. |
| "App not installed" when updating | The installed version uses a different signing key (v1.0 / v2.0). Uninstall once, then install. |
| Read aloud does nothing | Install or enable a text-to-speech engine and download an offline voice: Settings › System › Languages › Text-to-speech output |
| OCR returns nothing | The page may be blank or very low resolution. Only English is bundled. |
| A video or song says "This phone can't play this file" | Its format or codec isn't one your phone's Android can play (for example AVI or WMA files). |
| A document says "password-protected" or "DRM-protected" | The file is locked. Open it in the program or store app it came from, or ask the sender for an unlocked copy. |
| Copy page text is empty | It's a scanned page with no text layer. Use *Recognize text (OCR)*. |
| Edited PDF text has missing letters | The PDF's font lacks them. Undo, then use *Cover & replace*. |
| Text-only view shows "No text on this page" | It's a scanned page. Use *Recognize text (OCR)*. |
| Annotations missing after moving a file | They're tied to the old location. Open it from the old place, or embed them with *Save copy with annotations*. |
| Couldn't embed annotations | The PDF is encrypted or unusual. Use *Export flattened PDF*. |
