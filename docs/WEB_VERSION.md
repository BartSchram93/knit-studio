# Knit Studio on the web (Home Screen app)

The web version is the same Knit Studio, running in the browser. Added to the iPhone's Home Screen
it opens full screen like an app. It needs **no AltStore, no computer and no Apple ID**, and it
never expires.

**Address:** https://bartschram93.github.io/knit-studio/

> **Status.** Built and tested automatically in Chromium on every change (`web-tests/e2e.cjs`:
> start, restoring a backup made by the phone apps, PDF, row counter, reading rows from a PDF, a new
> backup, starting without internet). **It has not been tried in Safari on an iPhone yet**, so
> check it there before relying on it (see [First check on the iPhone](#first-check-on-the-iphone)).

## Install on iPhone

1. Open the address above in **Safari** (not Chrome or another browser).
2. Tap **Share** (the square with the arrow) › **Add to Home Screen** › **Add**.
3. From now on, open Knit Studio **from the Home Screen icon**.

Needs iOS 18.2 or later (WebAssembly garbage collection). Older versions show a message.

## Move your knitting from the iPhone app

The Home Screen app keeps its own data, separate from Safari tabs. Do these steps **in the Home
Screen app**:

1. In the **iPhone app** (AltStore): *Settings › Back up everything* › **Save to Files**.
2. In the **web version** (from the Home Screen): *Settings › Restore from a backup* › choose the
   file › **Merge — keep what I have**.
3. Check that the patterns, the stash and the attached PDFs are there.

Keep the iPhone app until you are happy with the web version: both can be on the phone at the same
time. They do not share data; the backup file carries it over.

## Where the data is, and how it is kept safe

- Everything stays **on this iPhone**, in the browser storage of the Home Screen app: the same
  SQLite database as the phone apps (run by [sql.js](https://github.com/sql-js/sql.js)) and the
  attached PDFs, both in IndexedDB. Nothing is sent to a server; the website only delivers the app.
- The database is written back shortly after every change and when the app is put away, always as
  one complete file. Once a day the previous copy is kept as a spare.
- The browser is asked for *persistent storage*. Safari removes website data that has not been used
  for a while, but apps added to the Home Screen are exempt, which is why it must be opened from
  the Home Screen.
- **Make a backup now and then** (*Settings › Back up everything* › Save to Files or iCloud Drive).
  Deleting the Home Screen icon, or *Settings › Safari › Clear History and Website Data*, can remove
  the data.

## Updates

Every change merged into `main` is published automatically. The app keeps an offline copy of
itself (`sw.js`), so it opens without internet; when it is online it fetches the newest version,
which is used from the next start. Updates never touch the knitting data. *Settings › About* shows
the version, e.g. `1.0.57 · Web`.

## What is different from the iPhone app

| | iPhone app (AltStore) | Web version |
|---|---|---|
| Expires after 7 days | yes, needs refreshing | no |
| Row on the lock screen, widgets | yes | no (a website cannot) |
| PDFs: view, read rows | PDFKit | pdf.js (Mozilla) |
| Keep screen on while knitting | yes | yes: Wake Lock plus a silent, invisible video as a reserve (see below) |
| Haptic ticks | yes | no |
| Export / backup | share sheet | share sheet (Save to Files, Mail, AirDrop…) |

## Keeping the screen on

While the row counter or Knit mode is open (and *Settings › Keep screen on while knitting* is on,
the default), the web version keeps the screen awake in two ways at once on iPhone: it asks Safari
for a wake lock, and it plays a tiny silent black video in a loop out of sight, which also keeps
iOS awake. Both stop as soon as the counter is closed. Tested in the browser test, including after
the app was put away and opened again; not yet tried on an iPhone.

If the screen still turns off on the iPhone: *Settings › Display & Brightness › Auto-Lock ›
Never* always works, but then the screen also stays on outside Knit Studio, so set it back (for
example to 2 minutes) after knitting.

## First check on the iPhone

Before moving everything over, try this once in the Home Screen app:

1. Create a pattern, type a name, count a few rows.
2. Close the app fully (swipe it away) and open it again: is it all there?
3. Restore the backup, open a PDF, add a yarn photo.
4. Open the row counter and leave the phone alone for longer than the Auto-Lock time: the screen
   should stay on.
5. Turn on flight mode and open the app: it should start.

## For developers

- Build: `./gradlew :composeApp:wasmJsBrowserDistribution -PwebVersion=1.0.<n>`; the site is in
  `composeApp/build/dist/wasmJs/productionExecutable/`.
- Code: `shared/src/wasmJsMain` (SQLite driver, file store), `composeApp/src/wasmJsMain` (platform
  bridges, `main.kt`, and in `resources/` the page, `knit-web.js` storage, `sw.js` offline cache).
- Browser test: `./gradlew :composeApp:jvmTest --tests studio.knit.ui.WebFixtureTest --rerun` writes a
  backup with the phone apps' code; serve the site and run
  `node web-tests/e2e.cjs http://localhost:8765/ "composeApp/build/web-fixture/Knit Studio backup.knitbackup"`
  (needs `playwright`).
- Publishing: the CI job *Publish the web version* deploys `main` to GitHub Pages. Pages must be
  enabled once: repository *Settings › Pages › Source: GitHub Actions*.
