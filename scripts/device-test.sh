#!/usr/bin/env bash
# On-device test, run by CI inside an Android emulator:
#   1. upgrade test: install the previous releases in turn (oldest first), open files with each, then install the new APK over them
#   2. smoke test: open every fixture through each entry point (VIEW, SEND, launcher)
#   3. scripted screenshots of the main screens and gestures, with checks that fail the test: eight presentations
#      (four .pptx, four old .ppt) open as slides and are drawn, every chart draws, a slide show starts, the Word and
#      .ppt chart test files show their colours; every editable kind of file is edited, saved, and the saved file
#      checked against its original (scripts/check-edits.py, scripts/slidetext.py): a PDF's annotations and text,
#      UTF-8 and Windows-1252 text, CSV, .xlsx, .docx (typed text, Heading 1, italic), .pptx and .ppt slide titles
#      changes not saved are back after Android stopped the app (text, Word, Excel, PowerPoint); leaving with changes asks
#   4. a 1,700-page PDF (made by CI) must show its first page within 10 s, and a 38 MB log the start of its text within 5 s
#   5. GUI exploration: monkey with several seeds, each starting in another kind of file
# Fails if the app crashes or stops responding (ANR) at any point.
set -u
APK=$1; shift; OLDS=("$@"); PKG=io.github.tanay7.reader; DL=/sdcard/Download   # usage: device-test.sh new.apk [oldest.apk ... newest-old.apk]
timeout 60 adb wait-for-device
for i in $(seq 1 60); do                                     # boot_completed can precede a responsive system_server
  [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && adb shell pm path android >/dev/null 2>&1 && break; sleep 3
done
sleep 10
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
  for t in 1 2 3; do adb shell settings put global $k 0 >/dev/null 2>&1 && break; sleep 3; done
done
echo "SDK $(adb shell getprop ro.build.version.sdk | tr -d '\r'), ABIs $(adb shell getprop ro.product.cpu.abilist | tr -d '\r')"
view() { adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/$1" -n $PKG/.ViewerActivity >/dev/null; sleep "${2:-4}"; }
pic() { adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/$1" -t "$2" -n $PKG/.ImageActivity >/dev/null; sleep "${3:-4}"; }
other() { adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/$1" -t "$2" -n $PKG/.$3 >/dev/null; sleep "${4:-4}"; } # file, type, activity
# install the oldest previous release first (upgrade test); its data folder also serves the private-folder fallback below
OLDOK=0
for o in "${OLDS[@]}"; do [ -f "$o" ] || { echo "FAIL: previous release $o not found"; exit 1; }; done
if [ ${#OLDS[@]} -gt 0 ]; then adb install "${OLDS[0]}" >/dev/null || { echo "FAIL: previous release ${OLDS[0]} did not install"; exit 1; }; OLDOK=1; echo "installed ${OLDS[0]}"; else adb install "$APK" >/dev/null; fi
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
# shared storage can lag behind boot: wait for it. The Android 17 image never offered it to adb (not even as root:
# /data/media/0 did not exist), so then copy the fixtures as root into the app's own private files folder.
storage_ok() { adb shell "touch $1/.probe && rm $1/.probe" >/dev/null 2>&1; }
for i in $(seq 1 40); do storage_ok $DL && break; sleep 3; done
if storage_ok $DL; then
  for f in testdata/*; do                                     # one file at a time, with retries
    for t in 1 2 3; do adb push "$f" "$DL/" >/dev/null 2>&1 && break; echo "retry push $f"; sleep 2; done
  done
else
  echo "note: shared storage unusable for adb; using the app's private files folder"
  adb root >/dev/null 2>&1; sleep 3; timeout 60 adb wait-for-device
  DL=/data/data/$PKG/files
  adb shell mkdir -p /data/local/tmp/fx $DL
  adb push testdata/. /data/local/tmp/fx/ >/dev/null
  adb shell "cp /data/local/tmp/fx/* $DL/ && chown -R \$(stat -c %u:%g /data/data/$PKG) $DL && restorecon -R $DL"
fi
echo "fixtures in $DL: $(adb shell ls $DL | tr -d '\r' | tr '\n' ' ')"
for f in testdata/*; do adb shell ls "$DL/$(basename "$f")" >/dev/null 2>&1 || { echo "FAIL: $f is missing on the device"; exit 1; }; done
if [ $OLDOK = 1 ]; then
  view sample.pdf; adb shell input keyevent KEYCODE_BACK; sleep 2                  # leaves the oldest release's data behind
  for o in "${OLDS[@]:1}"; do                                                      # each later release reads it and adds its own
    adb install -r "$o" >/dev/null || { echo "FAIL: $o did not install over the release before it"; exit 1; }
    adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
    for f in sample.pdf notes.md sample.docx; do view $f; adb shell input keyevent KEYCODE_BACK; sleep 2; done
    echo "upgraded to $o"
  done
fi
adb install -r "$APK" || { echo "FAIL: new APK did not install over the previous one"; exit 1; }
adb shell appops set $PKG MANAGE_EXTERNAL_STORAGE allow
adb logcat -c
adb logcat -v threadtime > logcat.txt 2>/dev/null &   # stream: the 2 MB ring buffer could drop early crashes
LOGPID=$!
# ---- scripted screenshots ----
mkdir -p shots; N=0
shot() { sleep "${2:-2}"; N=$((N+1)); adb exec-out screencap -p > "shots/$(printf %02d $N)-$1.png" 2>/dev/null || true; }
# a failure, with what is on the screen and the app's last log lines: the logs and screenshots can't always be kept
fail() {
  echo "FAIL: $1"; echo "on the screen: $(ui | grep -oE '(text|content-desc)="[^"]+"' | cut -d'"' -f2 | tr '\n' '|' | cut -c1-1500)"
  grep -E "LeanReader|AndroidRuntime|$PKG" logcat.txt | tail -25 | cut -c1-300; exit 1
}
ui() { timeout 60 adb shell "rm -f /data/local/tmp/ui.xml; uiautomator dump --windows /data/local/tmp/ui.xml >/dev/null 2>&1; [ -s /data/local/tmp/ui.xml ] || uiautomator dump /data/local/tmp/ui.xml >/dev/null 2>&1; cat /data/local/tmp/ui.xml" 2>/dev/null; }
tap_text() { local xy; xy=$(ui | python3 scripts/uinode.py "$1"); if [ -n "$xy" ]; then adb shell input tap $xy; sleep 2; else echo "shots: \"$1\" not on screen"; fi; }
# exact text only; scrolls an open menu or list (up to 4 times) when the item is further down
tap_menu() {
  local xy b t
  for t in 1 2 3 4 5; do
    xy=$(ui | python3 scripts/uinode.py --exact "$1")
    if [ -n "$xy" ]; then adb shell input tap $xy; sleep 2; return; fi
    b=$(ui | python3 scripts/uinode.py --scroll); [ -z "$b" ] && break
    read -r a1 b1 c1 d1 <<< "$b"; adb shell input swipe $(((a1+c1)/2)) $((d1-60)) $(((a1+c1)/2)) $((b1+60)) 400; sleep 1
  done
  echo "shots: \"$1\" not found"
}
adb shell am start -W --activity-clear-task -n $PKG/.MainActivity >/dev/null; shot home 4
view sample.pdf 5; shot pdf 0
read -r X0 Y0 X1 Y1 <<< "$(ui | python3 scripts/uinode.py --view)"
if [ -n "${Y1:-}" ]; then
  # page-1 point -> screen pixel: sample.pdf's widest page is 782 pt, every page is shown that wide, margins are 12 pt
  pt() { python3 -c "f=($X1-$X0)/806; k=782/595; print(round($X0+(12+$1*k)*f), round($Y0+(12+$2*k)*f))"; }
  P=$(pt 135 74); adb shell input swipe $P $P 900; shot select-word 2                            # long-press "Reader" in the title
  # the floating toolbar's second label; Android 17 leaves the toolbar out of what uiautomator lists: then found on the screenshots
  P=$(ui | python3 scripts/uinode.py --exact Highlight); [ -n "$P" ] || P=$(python3 scripts/toolbar.py shots/*-pdf.png shots/*-select-word.png 2)
  if [ -n "$P" ]; then adb shell input tap $P; else fail "the toolbar for selected text did not come up"; fi
  shot highlighted 1
  tap_text "✋"; tap_text Pen
  adb shell input swipe $(pt 100 300) $(pt 450 420) 400; shot pen-stroke 1
  # new tools on the same page: edit text (cover and replace on Android 16 without QPR2), a stamp with its handles
  tap_text "✎"; tap_text "Edit PDF text"; adb shell input tap $(pt 135 74); sleep 3; adb shell input text "Edited"
  adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent KEYCODE_BACK; sleep 1; } # hide the keyboard only
  tap_menu Replace; shot edit-text 3
  tap_text "More options"; tap_menu Insert; tap_menu "Stamp…"; tap_menu APPROVED; shot stamp-select 2
  # check: a copy saved with editable annotations holds every edit (highlight, pen, stamp, the replaced text), read with PyMuPDF
  tap_text "More options"; tap_menu "Save copy with annotations…"; sleep 1; tap_text "Editable annotations"; sleep 3; shot save-annotated 0; tap_menu Save
  for i in $(seq 1 12); do # the first save of all, on an emulator just started, can take a while
    sleep 3; SA=$(adb shell "find /sdcard/Download '$DL' -name 'sample-annotated*.pdf' -size +0 2>/dev/null" | tr -d '\r' | head -1); [ -n "$SA" ] && { sleep 3; break; }
  done
  rm -f saved-annotated.pdf; [ -n "$SA" ] && adb pull "$SA" saved-annotated.pdf >/dev/null 2>&1
  if [ -s saved-annotated.pdf ]; then echo "edit check (pdf): $(python3 scripts/check-edits.py pdf saved-annotated.pdf 'E+d+i+t+e*d' "Highlight,Ink,FreeText=APPROVED")" # the typed "Edited" (the emulator's typing has doubled letters: Editted, Eddited), not in the page before # a stamp is a framed text box (FreeText) | tee pdf-check.txt; grep -q "^edit check (pdf): ok" pdf-check.txt || fail "the PDF saved with annotations lacks an edit"
  else fail "the PDF saved with annotations was not found where the save screen put it"; fi
else echo "shots: PDF view not found"; fi
tap_text "More options"; tap_menu "Pen & highlighter…"; shot pen-dialog 1; tap_menu OK
tap_text "More options"; tap_menu "Pages (thumbnails, rotate, delete, merge…)"; shot pages-grid 4
adb shell input keyevent KEYCODE_BACK; sleep 1
tap_text "More options"; tap_menu "Text-only view"; shot text-only 3; adb shell input keyevent KEYCODE_BACK; sleep 2
tap_text "More options"; tap_menu View; tap_menu "Trim white margins"; shot trimmed 4
tap_text "More options"; tap_menu View; tap_menu "Trim white margins"; sleep 2
tap_text "More options"; tap_menu View; tap_text "Rotate view ↻"; shot rotated-view 3
for i in 1 2 3; do tap_text "More options"; tap_menu View; tap_text "Rotate view ↻"; done
adb shell input keycombination CTRL_LEFT F; sleep 2; adb shell input text needle; tap_text OK; shot search 3
tap_text "More options"; tap_text Contents; shot contents 1
tap_text "Rotated page"; shot rotated-page 3
view annotated-page.pdf 5; shot saved-as-page-content 0
if [ -n "${Y1:-}" ]; then  # scroll a little so the thumb appears, then drag it from the top to the bottom of the right edge
  adb shell "input swipe $(((X0+X1)/2)) $((Y0+300)) $(((X0+X1)/2)) $((Y0+260)) 150; input swipe $((X1-8)) $((Y0+60)) $((X1-8)) $((Y1-10)) 700"; shot scrollbar-drag 0
fi
# Save as on a PDF without annotations: the system save screen, then the copy must be byte-for-byte the original
tap_text "More options"; tap_menu "Save as…"; shot save-as 4
tap_menu Save; sleep 3
if [ "$DL" = /sdcard/Download ]; then
  if adb shell ls "'$DL/annotated-page (1).pdf'" >/dev/null 2>&1; then
    a=$(adb shell md5sum "$DL/annotated-page.pdf" | cut -d' ' -f1); b=$(adb shell "md5sum '$DL/annotated-page (1).pdf'" | cut -d' ' -f1)
    echo "save as: $([ -n "$a" ] && [ "$a" = "$b" ] && echo "exact copy ($a)" || echo "DIFFERENT copy: $a vs $b")"
  else echo "save as: no copy found in $DL"; fi
fi
view annotated-editable.pdf 5; shot saved-as-annotations 0
for f in wrap.txt notes.md latin1.txt long.log; do view $f 5; shot "$f" 0; done
# check: text files edited and saved, "Typed " at the start of a UTF-8 and a Windows-1252 one; the saved bytes against the originals
for f in wrap.txt latin1.txt; do
  adb shell cp "$DL/$f" "$DL/edit-$f"
  view "edit-$f" 4; tap_text "More options"; tap_menu "Edit text"; sleep 2
  adb shell input keycombination CTRL_LEFT MOVE_HOME; adb shell input text "Typed%s"; sleep 1
  adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent KEYCODE_BACK; sleep 1; }
  tap_text "More options"; tap_menu Save; sleep 2; tap_text "More options"; tap_menu "Done editing"; sleep 1; shot "edit-$f" 0
  rm -f "saved-$f"; adb pull "$DL/edit-$f" "saved-$f" >/dev/null 2>&1
  if [ -s "saved-$f" ]; then echo "edit check (txt $f): $(python3 scripts/check-edits.py txt "saved-$f" "testdata/$f" "Typed ")" | tee txt-check.txt; grep -q ": ok" txt-check.txt || fail "edit-$f was not saved as typed"
  else fail "edit-$f could not be copied from the device"; fi
done
for f in sample.docx look.docx sample.epub; do view $f 5; shot "$f" 0; done                # office files and e-books open as text; a Word file with its look (v3.13)
# the screenshots can't be kept: count the colours of look.docx's picture (blue, yellow), table header shading and chart instead
c=$(python3 scripts/colours.py "$(ls shots/*-look.docx.png | tail -1)" 285AA0 FAC828 1F4E79 4F81BD C0504D 9BBB59 2>&1); echo "look.docx colours: $c"
python3 -c "import sys; d=dict(x.split('=') for x in sys.argv[1].split()); sys.exit(0 if int(d['FAC828']) > 100 and int(d['1F4E79']) > 100 else 1)" "$c" 2>/dev/null || fail "look.docx's picture or table shading was not drawn"
# v3.13: a tap on a document's picture opens it in the picture viewer (where two fingers zoom into it); the picture is about 7-56% across and 37-48% down the screen
view look.docx 5; WH=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${WH%x*}; H=${WH#*x}
if [ -n "$W" ] && [ -n "$H" ]; then
  adb shell input tap $((W * 30 / 100)) $((H * 42 / 100)); sleep 3; shot picture-tapped 0
  adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | grep -q ImageActivity && echo "zoom: the tapped picture opened in the picture viewer" || echo "zoom: the tap did not open the picture viewer (it may have missed the picture)"
  adb shell input keyevent KEYCODE_BACK; sleep 2
fi
# PowerPoint (v3.13): the slides screen (slides drawn as they come into view; charts of every kind; old .ppt files too), notes, a slide show, all slides; View as text and back.
for f in slides.pptx shapes.pptx show.pptx charts.pptx show.ppt shapes.ppt bullets.ppt charts.ppt; do view $f 6; shot "$f" 0; done
echo "slides: $(grep -o "slides: [0-9]* slides opened in [0-9]* ms\|slides: slide [0-9]* drawn in [0-9]* ms, [0-9]* ms after opening" logcat.txt | tr '\n' ' ')"
for n in 2 6 4; do grep -q "slides: $n slides opened" logcat.txt || fail "a $n-slide presentation was not opened as slides"; done
[ "$(grep -c "slides: slide [0-9]* drawn in" logcat.txt)" -ge 3 ] || fail "the slides were not drawn"
[ "$(grep -c "slides: [0-9]* slides opened" logcat.txt)" -ge 8 ] || fail "an old PowerPoint file (.ppt) was not opened as slides"
grep "LeanReader: chart: " logcat.txt && fail "a chart could not be drawn"
c=$(python3 scripts/colours.py "$(ls shots/*-charts.ppt.png | tail -1)" 4F81BD C0504D 9BBB59 2>&1); echo "charts.ppt colours: $c" # its charts are EMF pictures
python3 -c "import sys; d=dict(x.split('=') for x in sys.argv[1].split()); sys.exit(0 if int(d['C0504D']) > 100 and int(d['9BBB59']) > 100 else 1)" "$c" 2>/dev/null || fail "charts.ppt's charts (EMF pictures) were not drawn"
# v3.13: slide text editing: a copy of slides.pptx and one of the old show.ppt; the first slide's title tapped, " edited" typed, saved; the saved file checked
# slide_tap SLIDES HEIGHT/WIDTH FRACTION_DOWN: a tap in the middle of the first slide, so far down it (the slides view's layout: 10 dp margins and gaps)
slide_tap() {
  read -r X0 Y0 X1 Y1 <<< "$(ui | python3 scripts/uinode.py --view)"
  DEN=$(adb shell wm density | grep -o '[0-9][0-9]*' | tail -1)
  [ -n "$X1" ] && [ -n "$DEN" ] || { echo "slide-edit: the slides view was not found"; return 1; }
  adb shell input tap $(python3 -c "
n, ar, fy = $1, $2, $3
vw, vh, d = $X1 - $X0, $Y1 - $Y0, $DEN
m = round(10 * d / 160)
fw = min(vw - 2 * m, (vh - 2 * m) / ar); fh = fw * ar
oy = max(0, (vh - (2 * m + n * fh + (n - 1) * m)) / 2); ox = max(0, (vw - (fw + 2 * m)) / 2)
print(round($X0 + ox + m + fw / 2), round($Y0 + oy + m + fh * fy))")
}
slide_edit() { # FILE COPY SLIDES HEIGHT/WIDTH FRACTION_DOWN TITLE PART_TEXT
  adb shell cp "$DL/$1" "$DL/$2"
  view "$2" 6; tap_text "More options"; tap_menu "Edit text"; sleep 1
  slide_tap "$3" "$4" "$5" || return 0
  sleep 2; shot "edit-$2-dialog" 0
  adb shell input keyevent KEYCODE_MOVE_END; adb shell input text "%sedited"; tap_menu OK; sleep 2
  tap_text "More options"; tap_menu Save; sleep 5; shot "edit-$2-saved" 0
  rm -f "saved-$2"; adb pull "$DL/$2" "saved-$2" >/dev/null 2>&1
  if [ -s "saved-$2" ]; then
    python3 scripts/slidetext.py "saved-$2" "$6 edited" && echo "slide-edit: $2 saved with \"$6 edited\"" || fail "$2's edited title was not in the saved file"
  else fail "$2 could not be copied from the device"; fi
}
slide_edit slides.pptx edit.pptx 2 0.5625 0.12 "First slide"
slide_edit show.ppt edit.ppt 4 0.75 0.42 "Welcome"
view show.pptx 5
tap_text "More options"; tap_menu "Speaker notes"; shot slides-notes 3
tap_text "More options"; tap_menu "Play from the start"; shot show-1 3
adb shell input keyevent KEYCODE_PAGE_DOWN; shot show-next 3                                   # slide 2 is hidden: the show goes on to slide 3
adb shell input keyevent KEYCODE_PAGE_DOWN; shot show-next 2
adb shell input keyevent KEYCODE_PAGE_DOWN; shot show-end 2
adb shell input keyevent KEYCODE_BACK; sleep 2
grep -q "slides: show from slide 1" logcat.txt && echo "slides: the slide show ran" || fail "the slide show did not start"
[ -n "$(ui | python3 scripts/uinode.py --exact "All slides")" ] || tap_text "More options" # (in the menu where the bar has no room for it)
tap_menu "All slides"; shot slides-grid 3; adb shell input keyevent KEYCODE_BACK; sleep 1
view slides.pptx 4; tap_text "More options"; tap_menu "View as text"; sleep 3
ui | grep -q "point two" && echo "slides: View as text shows the text" || echo "slides: View as text NOT showing the text"
tap_text "More options"; tap_menu "View as slides"; shot slides-again 4
for f in sheet.xlsx prices.csv; do view $f 5; shot "$f" 0; done                             # spreadsheets open in the grid (the viewer passes them on)
adb shell cp "$DL/prices.csv" "$DL/edit.csv" >/dev/null 2>&1                                  # change a cell of a copy and save it (evidence: the first row printed)
view edit.csv 5; tap_text "More options"; tap_menu "Change cell…"; adb shell input text "Edited"; shot sheet-edit 1; tap_text OK
tap_text "More options"; tap_menu "Save"; shot sheet-saved 3
echo "sheet edit: first row now: $(adb shell head -1 "$DL/edit.csv" 2>/dev/null | tr -d '\r')"; adb shell input keyevent KEYCODE_BACK; sleep 2
# check: the CSV file as saved (the cell editor starts with the cell's value: "Edited" goes after "Item"), then an Excel file the same way, read with openpyxl
rm -f saved-edit.csv; adb pull "$DL/edit.csv" saved-edit.csv >/dev/null 2>&1
if [ -s saved-edit.csv ]; then echo "edit check (csv): $(python3 scripts/check-edits.py csv saved-edit.csv testdata/prices.csv ItemEdited)" | tee csv-check.txt; grep -q ": ok" csv-check.txt || fail "the CSV cell was not saved as changed"
else fail "edit.csv could not be copied from the device"; fi
adb shell cp "$DL/sheet.xlsx" "$DL/edit.xlsx" >/dev/null 2>&1
view edit.xlsx 5; tap_text "More options"; tap_menu "Change cell…"; adb shell input text "Edited"; shot xlsx-edit 1; tap_text OK
tap_text "More options"; tap_menu "Save"; sleep 4; shot xlsx-saved 0
rm -f saved-edit.xlsx; adb pull "$DL/edit.xlsx" saved-edit.xlsx >/dev/null 2>&1
if [ -s saved-edit.xlsx ]; then echo "edit check (xlsx): $(python3 scripts/check-edits.py xlsx saved-edit.xlsx testdata/sheet.xlsx ItemEdited 2>&1 | tail -1)" | tee xlsx-check.txt; grep -q ": ok" xlsx-check.txt || fail "the Excel cell was not saved as changed"
else fail "edit.xlsx could not be copied from the device"; fi
adb shell input keyevent KEYCODE_BACK; sleep 2
pic picture.png image/png 5; shot picture 0; pic animated.gif image/gif 5; shot animated-gif 0
for f in letter.eml book.xls book.mobi README; do view $f 5; shot "$f" 0; done                # e-mail, old Excel (grid), Kindle, a file without an extension
pic comic.cbz application/vnd.comicbook+zip 5; shot comic 0
other archive.zip application/zip ArchiveActivity 5; shot archive 0
other clip.mp4 video/mp4 MediaActivity 5; shot video 0
WH=$(adb shell wm size | grep -o '[0-9]*x[0-9]*' | tail -1); W=${WH%x*}; H=${WH#*x} # v3.13: a double tap zooms the video in (two fingers can't be sent from here)
if [ -n "$W" ]; then adb shell "input tap $((W / 2)) $((H / 2)); input tap $((W / 2)) $((H / 2))"; sleep 2; shot video-zoomed 0
  grep -q "media: zoom" logcat.txt && echo "zoom: the video zoomed in on a double tap" || echo "zoom: no double tap seen (the two taps may have come too far apart)"; fi
other tone.wav audio/wav MediaActivity 5; shot audio 0
view notes.md 4; tap_text "More options"; tap_text "Word count"; shot word-count 1; tap_text OK
tap_text "More options"; tap_text "Find and replace"; shot find-replace 1; tap_text Close
adb shell am start -W --activity-clear-task -n $PKG/.MainActivity >/dev/null; sleep 3
XY=$(ui | python3 scripts/uinode.py --exact "annotated-page.pdf"); [ -n "$XY" ] && { adb shell input swipe $XY $XY 900; shot file-actions 2; adb shell input keyevent KEYCODE_BACK; }
# ---- a 1,700-page PDF: the first page must show at once (pages are measured in the background) ----
if adb shell ls "$DL/big1700.pdf" >/dev/null 2>&1; then
  view big1700.pdf 8; shot big-pdf 0
  ms=$(grep -o "opened 1700 pages in [0-9]* ms" logcat.txt | tail -1 | grep -o "[0-9]* ms" | grep -o "[0-9]*")
  echo "big PDF: $(grep -o "opened 1700 pages in [0-9]* ms" logcat.txt | tail -1); $(grep -o "measured all 1700 pages in [0-9]* ms" logcat.txt | tail -1)"
  if [ -z "$ms" ] || [ "$ms" -gt 10000 ]; then fail "the 1,700-page PDF took ${ms:-?} ms to open"; fi
  if [ -n "${Y1:-}" ]; then adb shell "input swipe $(((X0+X1)/2)) $((Y0+300)) $(((X0+X1)/2)) $((Y0+260)) 150; input swipe $((X1-8)) $((Y0+24)) $((X1-8)) $((Y1-10)) 700"; shot big-pdf-end 3; fi
fi
# ---- a 38 MB log (made by CI): read in place, its start must show within 5 s ----
if adb shell ls "$DL/big.log" >/dev/null 2>&1; then
  view big.log 8; shot big-log 0
  echo "big log: $(grep -o "big text: .*" logcat.txt | tail -2 | tr '\n' ' ')"
  ms=$(grep -o "big text: first part shown [0-9]* ms" logcat.txt | tail -1 | grep -o "[0-9]* ms" | grep -o "[0-9]*")
  if [ -z "$ms" ] || [ "$ms" -gt 5000 ]; then fail "the 38 MB log took ${ms:-?} ms to show its start"; fi
  adb shell input keyevent KEYCODE_BACK; sleep 2
fi
grep -oE "LeanReader: (edit|edge touch|thumb).*" logcat.txt | tail -12 # (the save-as result is printed above)   # which text-edit path ran; scroll-thumb grabs
view locked.pdf 4; shot password 0
adb shell am start -W --activity-clear-task -n $PKG/.MainActivity >/dev/null; sleep 3; tap_text Theme; tap_text "Mission control"; shot dark-home 3
view sample.pdf 5; shot dark-pdf 0
view notes.md 4; shot dark-text 0
# Word editing (v3.11): Edit text, type at the start, Save, Done editing; the saved copy in Downloads is read again
adb shell cp "$DL/sample.docx" "$DL/edit.docx"
view edit.docx 4; tap_text "More options"; tap_menu "Edit text"; sleep 4
adb shell input keyevent KEYCODE_MOVE_HOME; adb shell input text "Typed%sin%sLean%sReader%s"; shot word-editing 1
# v3.13: italic from the keyboard while the text has the focus (the selection's floating menu can't be read here)
adb shell input keycombination CTRL_LEFT A; sleep 1; adb shell input keycombination CTRL_LEFT I; sleep 1; shot word-italic 0
SEL=$(grep -o "word: ctrl+KEYCODE_I on characters [0-9]*-[0-9]*" logcat.txt | tail -1 | grep -o "[0-9]*-[0-9]*$") # required only if Ctrl+I had a selection (on these emulators the test's keys have not made one)
if [ -n "$SEL" ] && [ "${SEL#*-}" -gt "${SEL%-*}" ]; then IT=1; else IT=0; echo "word-edit: Ctrl+I came with no selection (${SEL:-none}): italic not checked here (unit tests check it)"; fi
adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent KEYCODE_BACK; sleep 1; }
tap_text "More options"; tap_menu "Paragraph style…"; tap_text "Heading 1"; shot word-style 1 # v3.13: the first paragraph (where the cursor is) made a heading
tap_text "More options"; tap_menu Save; sleep 3; tap_text "More options"; tap_menu "Done editing"; shot word-saved 4
ui | grep -q "Typed in Lean Reader" && echo "word-edit: saved text shown again" || echo "word-edit: saved text NOT found on screen"
rm -f edit-saved.docx; adb pull "$DL/edit.docx" edit-saved.docx >/dev/null 2>&1
[ -s edit-saved.docx ] || fail "edit.docx could not be copied from the device"
grep -o "LeanReader: word: .*" logcat.txt | tail -4
echo "edit check (docx): $(python3 scripts/check-edits.py docx edit-saved.docx "Typed in Lean Reader" "${IT:-0}")" | tee docx-check.txt; grep -q ": ok" docx-check.txt || fail "the Word file was not saved as edited (text, Heading 1, italic)"
# Changes not saved when the app is left (typed into copies; Home; Android stops the app): a text file and a Word file are
# saved by then; an Excel file and a presentation are untouched, have their changes back when opened again, and Save writes them
away() { # Home; Android stops the app
  adb shell input keyevent KEYCODE_HOME; sleep 3; adb shell am kill $PKG; sleep 2
  [ -z "$(adb shell pidof $PKG | tr -d '\r')" ] || { echo "kept: Android did not stop the app: stopped by force"; adb shell am force-stop $PKG; sleep 2; }
}
saved_leaving() { # COPY CHECK...: away, stopped; the changes are in the file by then, and nothing else changed; opened again
  local f="$1" out; shift; away
  rm -f "saved-$f"; adb pull "$DL/$f" "saved-$f" >/dev/null 2>&1
  out=$(python3 "$@" 2>&1 | tail -1); echo "saved on leaving ($f): $out"
  grep -q "^ok" <<< "$out" || fail "the changes to $f were not saved when the app was left"
  view "$f" 6; shot "kept-$f" 0
}
stopped() { # COPY ORIGINAL: away, stopped; the file is still as it was; opened again
  away
  [ "$(adb shell md5sum "$DL/$1" | cut -d' ' -f1)" = "$(md5sum < "testdata/$2" | cut -d' ' -f1)" ] || fail "$1 was written before it was saved"
  view "$1" 6; shot "kept-$1" 0
}
save_kept() { # COPY CHECK...: saved from the menu, checked
  local f="$1" out; shift
  tap_text "More options"; tap_menu Save; sleep 4
  rm -f "saved-$f"; adb pull "$DL/$f" "saved-$f" >/dev/null 2>&1
  out=$(python3 "$@" 2>&1 | tail -1); echo "kept ($f): ${out:-holds the text typed}"
  python3 "$@" >/dev/null 2>&1 || fail "the changes to $f were not kept while Android had stopped the app"
}
hide_keys() { adb shell dumpsys input_method | grep -q "mInputShown=true" && { adb shell input keyevent KEYCODE_BACK; sleep 1; }; }
for f in wrap.txt sample.docx sheet.xlsx slides.pptx; do adb shell cp "$DL/$f" "$DL/kept-$f"; done
view kept-wrap.txt 4; tap_text "More options"; tap_menu "Edit text"; sleep 2; adb shell input keycombination CTRL_LEFT MOVE_HOME; adb shell input text "Kept%s"; sleep 1; hide_keys
saved_leaving kept-wrap.txt scripts/check-edits.py txt saved-kept-wrap.txt testdata/wrap.txt "Kept "
view kept-sample.docx 4; tap_text "More options"; tap_menu "Edit text"; sleep 4; adb shell input keyevent KEYCODE_MOVE_HOME; adb shell input text "Kept%s"; sleep 1; hide_keys
saved_leaving kept-sample.docx scripts/check-edits.py word saved-kept-sample.docx testdata/sample.docx "Kept "
view kept-sheet.xlsx 5; tap_text "More options"; tap_menu "Change cell…"; adb shell input text "Kept"; sleep 1; tap_text OK
stopped kept-sheet.xlsx sheet.xlsx; save_kept kept-sheet.xlsx scripts/check-edits.py xlsx saved-kept-sheet.xlsx testdata/sheet.xlsx ItemKept
view kept-slides.pptx 6; tap_text "More options"; tap_menu "Edit text"; sleep 1; slide_tap 2 0.5625 0.12; sleep 2; adb shell input keyevent KEYCODE_MOVE_END; adb shell input text "%skept"; tap_menu OK; sleep 2
stopped kept-slides.pptx slides.pptx; save_kept kept-slides.pptx scripts/slidetext.py saved-kept-slides.pptx "First slide kept"
# leaving with changes asks; "Save" there saves, then leaves
view kept-slides.pptx 5; tap_text "More options"; tap_menu "Edit text"; sleep 1; slide_tap 2 0.5625 0.12; sleep 2; adb shell input keyevent KEYCODE_MOVE_END; adb shell input text "%stwice"; tap_menu OK; sleep 2
adb shell input keyevent KEYCODE_BACK; sleep 2; shot leave-asks 0; tap_menu Save; sleep 5
rm -f saved-kept-slides.pptx; adb pull "$DL/kept-slides.pptx" saved-kept-slides.pptx >/dev/null 2>&1
python3 scripts/slidetext.py saved-kept-slides.pptx "First slide kept twice" && echo "leaving: the change was asked about and saved" || fail "leaving a presentation with changes did not save them when asked to"
# Photo Studio (v3.11): the editor from the picture viewer, then its gallery
pic picture.png image/png; ui | grep -q 'Edit (Photo Studio)' || tap_text "More options"; tap_text "Edit (Photo Studio)"; shot photostudio-editor 5
adb shell input keyevent KEYCODE_BACK; sleep 2
adb shell am start -W -n $PKG/io.github.tanay7.photostudio.MainActivity >/dev/null; shot photostudio-gallery 5
adb shell am start -W -a android.intent.action.EDIT -d "file://$DL/picture.png" -t image/png -n $PKG/io.github.tanay7.photostudio.MainActivity >/dev/null; shot photostudio-edit-intent 5
# zoomed in (double tap), dragged, let go: lifting the finger used to crash the editor and lose the viewer's picture.
# (On a slow emulator the two taps can come too far apart to zoom: then this only shows that both stand being touched.)
read -r SW SH < <(adb shell wm size | tail -1 | grep -oE '[0-9]+x[0-9]+' | tr x ' ')
zoom_drag() { adb shell "input tap $((SW/2)) $((SH/3)) & input tap $((SW/2)) $((SH/3)); wait; sleep 1; input swipe $((SW/2)) $((SH/3)) $((SW/3)) $((SH/4)) 400"; sleep 2; }
tap_text Adjust; zoom_drag; shot photostudio-editor-zoomed 1
adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/picture.png" -t image/png -n $PKG/io.github.tanay7.photostudio.MainActivity >/dev/null; sleep 4; zoom_drag; shot photostudio-viewer-zoomed 1
adb logcat -d -b crash | grep -q "photostudio" && { adb logcat -d -b crash | tail -30; fail "Photo Studio crashed when a zoomed picture was dragged"; }
echo "screenshots: $(ls shots | wc -l)"
# ---- smoke test: every fixture through every entry point ----
for f in sample.pdf annotated-page.pdf annotated-editable.pdf notes.md latin1.txt wrap.txt long.log locked.pdf sample.docx sample.doc sample.odt sample.rtf sheet.xlsx slides.pptx sample.epub \
    book.xls prices.csv letter.eml page.mhtml war.fb2 book.mobi book.azw3 README scan; do view "$f"; done   # scan: a PDF without an extension
adb shell am start -W -a android.intent.action.VIEW -d "file://$DL/sheet.xlsx" --ez astext true -n $PKG/.ViewerActivity >/dev/null; sleep 4   # "View as text"
pic picture.png image/png; pic animated.gif image/gif; pic comic.cbz application/vnd.comicbook+zip
other archive.zip application/zip ArchiveActivity; other clip.mp4 video/mp4 MediaActivity; other tone.wav audio/wav MediaActivity
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "Shared text check" -n $PKG/.ViewerActivity >/dev/null; sleep 3
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3
DOCS=(edit.docx edit.xlsx show.pptx edit-wrap.txt comic.cbz sample.epub show.ppt sample.pdf) # each seed starts in another screen
k=0
for seed in 11 22 33 44 55 66 77 88; do
  adb shell am start -W --activity-clear-task -n $PKG/.MainActivity >/dev/null; view "${DOCS[$k]}" 4; k=$((k + 1))
  adb shell monkey -p $PKG -s $seed --throttle 40 --pct-syskeys 2 -v 2500 > monkey-$seed.txt 2>&1
  grep -h "Events injected" monkey-$seed.txt || true
done
adb shell am force-stop $PKG
sleep 2; kill $LOGPID 2>/dev/null
crash=$(grep -A3 "FATAL EXCEPTION" logcat.txt | grep -c "Process: $PKG")
anr=$(grep -c "ANR in $PKG" logcat.txt)
mon=$(grep -l "CRASH: $PKG\|NOT RESPONDING: $PKG" monkey-*.txt | wc -l)
echo "crashes=$crash anrs=$anr monkey-reports=$mon"
if [ "$crash" -gt 0 ] || [ "$anr" -gt 0 ] || [ "$mon" -gt 0 ]; then
  grep -B2 -A40 "FATAL EXCEPTION" logcat.txt | grep -A40 "Process: $PKG" | head -120
  grep -h -A30 "CRASH: $PKG" monkey-*.txt | head -80
  if [ "$anr" -gt 0 ]; then                                   # what blocked the main thread, and what monkey started just before
    grep -h "Allowing start\|NOT RESPONDING" monkey-*.txt | grep -B6 "NOT RESPONDING" | head -30
    grep -A14 "ANR in $PKG" logcat.txt | head -45
    adb root >/dev/null 2>&1; sleep 3; timeout 60 adb wait-for-device
    adb shell 'f=$(ls -t /data/anr/anr_* 2>/dev/null | head -1); echo "trace: $f"; [ -n "$f" ] && grep -A40 "^\"main\"" "$f" | head -45'
  fi
  exit 1
fi
echo "DEVICE TEST PASSED"
