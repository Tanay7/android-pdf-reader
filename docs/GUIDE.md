# Lean Reader: features & how to use

Lean Reader is a PDF and text reader, viewer and annotator for **Android 16 and 17**. It runs completely offline: the app has no internet permission, so nothing you open ever leaves your device.

**Contents:** [Install & update](#install--update) · [Home & file browser](#home--file-browser) · [Reading PDFs](#reading-pdfs) · [Annotating PDFs](#annotating-pdfs) · [Forms](#filling-in-pdf-forms) · [Saving, exporting & printing](#saving-exporting--printing) · [Text files](#text-files) · [Read aloud & OCR](#read-aloud--ocr) · [Themes & display](#themes--display) · [Keyboard & mouse](#keyboard--mouse) · [Privacy & storage](#privacy--where-your-data-lives) · [Troubleshooting](#troubleshooting)

---

## Install & update
1. Download **[the latest APK](../release/LeanReader.apk?raw=true)**. Sign in to GitHub in your browser first, because the repo is private.
2. Open the downloaded file and allow *Install unknown apps* for your browser or Files app if Android asks.
3. If Play Protect warns about an unknown app, tap **Install anyway**. The app is signed with the project's own key, not a Play Store key.

**Updating:** install the newer APK over the old one. Builds from v2.1 onward share one signing key, so updates install in place and keep your annotations. Earlier builds (v1.0, v2.0) were signed with throwaway keys, so uninstall those once before installing v2.1 or later. Uninstalling deletes in-app annotations, so first use *Save copy with annotations* on anything you want to keep.

---

## Home & file browser
The app opens straight into a **built-in file browser**.

- **First launch:** tap the banner **"Allow file access…"**, switch on *Allow access to manage all files*, and go back. Android 11+ requires this permission for an app to list documents in Downloads, Documents and similar folders. Lean Reader only uses it to show and open your files, and it cannot go online.
- **Places bar** (top row, swipe sideways for more):
  - **★ Recent**: files you opened, with progress ("p. 42/300", "37%") and when you last read them.
  - **Downloads**, **Documents**, **Internal shared storage**, **SD card / USB drive** (one chip per storage volume).
  - **Open with system picker…**: the Android picker, which also reaches Google Drive and other providers. Use it if you prefer not to grant file access.
- **Browsing:** tap a folder to enter it. **⬆ Up one level** (or the back gesture) goes up. Back from the top of a storage goes to Recent, and back from Recent leaves the app. The app reopens in the last folder you used.
- Folders are listed first, then PDFs and text files (`pdf, txt, md, log, json, xml, csv, yaml, ini, html, srt, tex`, source code and more). Each card shows type, size and date. Hidden files are not shown.
- **Menu (⋮):** *Sort by date* (newest first; off = A–Z) and *Theme*.
- **Recent:** long-press a card to remove it from the list. This doesn't delete the file.
- **Other ways to open files:**
  - *Open with → Lean Reader* from any file manager.
  - **Share → Lean Reader** from WhatsApp, Gmail, Drive and other apps. Shared plain text opens too.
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
| Tap a link | Internal links jump to their page. Web links ask *Open in browser? / Copy*. |
| Tap a form field | Fill it in (see [Forms](#filling-in-pdf-forms)) |
| Tap a sticky note or text box | Edit or delete it |
| Tap anywhere else | Toggle **focus mode** (full screen, no bars) |
| Long-press text | Select text (see below) |

The pill at the bottom shows **page / total**. Your position and zoom are remembered for every document.

**Navigation (⋮ menu):**
- **Contents…**: the PDF's table of contents, indented by level with page numbers. Tap an entry to jump. Some PDFs simply don't include one.
- **Go to page…**: type a page number.
- **Bookmark this page**: toggles a red ribbon on the page corner. **Bookmarks…** lists them; tap to jump. Ctrl+B also toggles.

**Search:**
1. Tap **🔍**, type a word or phrase and tap OK. All matches are highlighted, the first is selected in orange, and the match count is shown.
2. **Next match / Previous match** step through them (Ctrl+G / Shift+Ctrl+G).
3. **Search results…** lists every match with page number and surrounding text. Tap one to jump.

**Selecting text:** long-press a word (Pan tool), keep your finger down and drag to extend, then lift. A floating menu offers **Copy**, **Highlight** (exactly on the text, in the highlight colour), **Note** (highlight plus a sticky note) and **Read aloud**. **Copy page text** in the ⋮ menu copies the whole current page.

**Password-protected PDFs** ask for the password when opened.

**View ▸:**
- **Page by page**: horizontal book-style paging that snaps to each page. The ←/→ keys turn pages.
- **Two-page spread**: pages side by side (1–2, 3–4, …), great on tablets, foldables and landscape. It combines with either scrolling or paging.
- **Tint pages with theme** (on by default): recolours pages to the theme's paper and ink. Dark themes become a true night mode. Turn it off to see original colours, including photos.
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

- With a drawing tool active, **two fingers** scroll and zoom.
- **Stylus:** once a pen is detected, the stylus draws and your fingers pan, so a resting palm won't draw. The stylus's eraser end always erases.
- **↶ Undo / ↷ Redo** cover drawing, erasing and adding notes (Ctrl+Z / Ctrl+Y or Ctrl+Shift+Z).
- **Colour…** sets the pen colour when Pen, a shape or Text box is active. Otherwise it sets the highlight colour, which is used by the highlighter and by text highlights. There are 8 colours.
- **Edit or delete** a note or text box by tapping it. Clearing the text or pressing *Delete* removes it.
- **Notes & highlights…** lists sticky notes, text boxes and text highlights by page; tap to jump. **Share notes (Markdown)** sends them as a Markdown list to any app.
- Annotations save automatically inside the app as you work. Your PDF file is only changed when you save a copy (next sections).

---

## Filling in PDF forms
Fillable fields are tinted light blue. With the Pan tool:
- **Text fields:** tap, type, OK.
- **Checkboxes, radio buttons, buttons:** tap to toggle.
- **Dropdowns and lists:** tap and pick an option.

Form entries stay with the open document and survive screen rotation and theme changes. Save them with **Save copy with annotations…**; the app asks before you leave with unsaved entries.

---

## Saving, exporting & printing
- **Save copy with annotations…** (Ctrl+S) writes a copy with your form entries and asks how to store your drawings, highlights and text boxes:
  - **Part of the page** (recommended): they are drawn into the pages as vector graphics. Every PDF app shows them, including this one and Android's own viewers, and they print. The page text stays selectable. Sticky notes are saved as PDF comments.
  - **Editable annotations:** they are stored as PDF annotations that desktop editors such as Acrobat can move or delete. Android's built-in PDF engine, which Lean Reader uses, does not draw pen annotations, so pen drawings in such a copy do not show in Lean Reader or in other Android apps that rely on it. Highlights, text boxes and notes do show.
  - Either way the original content is kept byte-for-byte and the additions are appended, so the file stays a normal PDF.
- **Export flattened PDF…**: every page is redrawn as an image (~144 dpi) with annotations baked in. It looks the same everywhere, but text in the copy is no longer selectable. Use it for encrypted PDFs, where annotations can't be embedded.
- **Print…** (Ctrl+P): the system print dialog. PDFs print with your annotations (as part of the page) and form entries, and you can also *Save as PDF* from here. Password-protected PDFs print as rendered pages.

---

## Text files
Opens `txt, md, log, json, xml, csv, yaml, ini, html`, subtitles, source code and more.

**Large files:** files over 250 KB (such as long logs) open in a fast **read-only view** that stays smooth at any size. Find, search results, bookmarks, read aloud, print, font and size, and encoding all work there. Highlights, notes and editing are available for files under 250 KB. Files over 4 MB show their first 4 MB.

- **A− / A+**: text size. **View ▸ Font** cycles Sans, Serif, Mono.
- **Highlights & notes:** select text (long-press, drag the handles). The selection menu adds **Highlight**, **Note** (an underlined highlight with your note), **Unmark** (removes highlights in the selection) and **Read aloud**.
- **Notes & highlights…** lists every highlight with its note; tap to jump and select it. **Share notes (Markdown)** exports them as quotes plus notes.
- **Bookmark this spot / Bookmarks…** bookmarks the line at the top of the screen.
- **Find / Next / Previous / Search results…** work as for PDFs, with case-insensitive matching and results shown as lines.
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
  - **Focus mode** (press back to exit) and **Keep screen on**.
- **Print…** lays the text out on A4 pages, including your highlights.

---

## Read aloud & OCR
- **Read aloud** (⋮ menu, or on a selection): PDFs are read from the current page and continue page after page, following along. Text files are read from the top of the screen. Tap **Stop reading aloud** to stop. Only **voices already installed on the phone** are used. The app picks the best offline voice for your device language.
- **Recognize text (OCR)…**: reads the text of a scanned page or photo PDF using the bundled Tesseract engine and English model. A dialog shows the text with **Copy** and **Read aloud**. It takes a few seconds per page and works best on clear, upright scans. Read aloud uses OCR automatically on pages without a text layer.

---

## Themes & display
**⋮ → Theme…** offers 45 themes:
- **System · Material You** follows your wallpaper colours and dark mode.
- Paper themes (Parchment, Sage, Jade, Delft, Kraft paper…).
- Classic themes (Mission control, Nebula, Daylight, High contrast…).
- Dark themes (Midnight, Walnut, Forest, AMOLED black…).

Picking a dark theme also switches menus and dialogs to dark. Layouts adapt to any screen: phones, foldables, tablets and desktop windows. The home grid adds columns as space allows, and text keeps a comfortable reading width.

**⋮ → About** (on the home screen and in the reader) shows the version, the developer credit (*Developed by Tanay C*), the offline promise and the open-source notices (Tesseract, Leptonica, libpng, libjpeg).

---

## Keyboard & mouse
| Keys | Action |
|---|---|
| Ctrl+O | Open with system picker (home) |
| Ctrl+F · Ctrl+G · Shift+Ctrl+G | Find · next · previous |
| Ctrl+Z · Ctrl+Y / Ctrl+Shift+Z | Undo · redo |
| Ctrl+S · Ctrl+P · Ctrl+B | Save · print · bookmark |
| Ctrl+= / Ctrl+− · Ctrl+wheel | Zoom (PDF) |
| Space / Shift+Space · PgDn / PgUp | Next / previous screen or page |
| ↑ ↓ · ← → | Scroll · turn pages (page-by-page mode) |
| Mouse wheel | Scroll |

---

## Privacy & where your data lives
- **No internet:** the app's manifest removes the network permissions, so Android blocks every connection from the app. The OCR engine and language model are bundled inside the APK.
- **Annotations, bookmarks and reading positions** are stored privately inside the app, one small file per document. Your documents are not modified unless you *Save*, *Save as* or *Save copy*.
- **Recent files and settings** are also stored privately. Cloud backup and phone-to-phone transfer of app data are both switched off, so this data stays on the device.
- Annotations belong to a file's location. If you move or rename a file, or open it through a different route (picker vs browser), it starts without them. Embed them with *Save copy with annotations* to keep them with the file.
- Uninstalling removes all of the app's private data.

---

## Known limits
- **Android 17:** the app is built and checked against Android 17's SDK, but the automated on-device test only runs on Android 16 (GitHub's Android 17 emulator does not boot reliably yet).
- **Very large PDFs (over roughly 60 MB):** reading works, but the table of contents and *Save copy with annotations* are unavailable. Use *Export flattened PDF*.
- **Password-protected PDFs:** annotations cannot be added to a copy. *Export flattened PDF* and *Print* still include them.
- **Text boxes with non-Latin characters** (for example Hindi or Chinese) are saved as "?" by *Save copy with annotations*; the app tells you when that happens. *Export flattened PDF* keeps them.
- **OCR** recognises English only.
- **Text files over 250 KB** open read-only; over 4 MB only the first 4 MB is shown.

---

## Troubleshooting
| Problem | Fix |
|---|---|
| Browser shows only Recent | Tap the banner, or go to Settings › Apps › Lean Reader › *All files access* → allow |
| "App not installed" when updating | The installed version uses a different signing key (v1.0 / v2.0). Uninstall once, then install. |
| Read aloud does nothing | Install or enable a text-to-speech engine and download an offline voice: Settings › System › Languages › Text-to-speech output |
| OCR returns nothing | The page may be blank or very low resolution. Only English is bundled. |
| Copy page text is empty | It's a scanned page with no text layer. Use *Recognize text (OCR)*. |
| Annotations missing after moving a file | They're tied to the old location. Open it from the old place, or embed them with *Save copy with annotations*. |
| Couldn't embed annotations | The PDF is encrypted or unusual. Use *Export flattened PDF*. |
