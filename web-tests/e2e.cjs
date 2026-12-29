// End-to-end test of the web version in a real browser (Chromium via Playwright).
//
// It follows what the knitter does when she moves from the iPhone app to the web version:
// restore a backup made by the phone apps' own code (composeApp WebFixtureTest), check that it
// is all there after closing and reopening, open the attached PDF, count rows, read rows from the
// PDF, and make a new backup. Screenshots go to web-tests/out/.
//
// Usage: node web-tests/e2e.cjs <base url> <backup file>
// The app draws on a canvas; buttons are found through its accessibility tree, and a few
// fixed-position controls (top bar, row counter) by their place on a 390 × 844 phone screen.
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');

const BASE = process.argv[2] || 'http://localhost:8765/';
const BACKUP = process.argv[3];
const OUT = path.join(__dirname, 'out');
fs.mkdirSync(OUT, { recursive: true });

const W = 390, H = 844;
let step = 0;
async function shot(page, name) { await page.screenshot({ path: path.join(OUT, `${String(++step).padStart(2, '0')}-${name}.png`) }); }
function check(ok, what) { if (!ok) throw new Error('FAILED: ' + what); console.log('ok   ' + what); }

async function started(page) {
  await page.waitForFunction(() => globalThis.knit && (knit.status === 'started' || knit.status === 'failed'), null, { timeout: 90000 });
  const status = await page.evaluate(() => knit.status + ' ' + (knit.lastError || ''));
  check(status.startsWith('started'), 'app started (' + status.trim() + ')');
  await page.waitForTimeout(1200);
}
async function find(page, text, { role, exact, timeout = 15000 } = {}) {
  const loc = role ? page.getByRole(role, { name: text, exact: !!exact }) : page.getByText(text, { exact: !!exact });
  const deadline = Date.now() + timeout;
  while (Date.now() < deadline) {
    const n = await loc.count();
    for (let i = 0; i < n; i++) {
      const b = await loc.nth(i).boundingBox();
      if (b && b.width > 0 && b.y >= 0 && b.y < H) return b;
    }
    // The accessibility tree of a Compose page is brought up to date on input; nudge it.
    await page.mouse.move(W - 2, H / 2 + (Date.now() % 7));
    await page.waitForTimeout(150);
  }
  return null;
}
async function tap(page, text, opts = {}) {
  const b = await find(page, text, opts);
  if (!b) throw new Error('not found on screen: ' + text);
  await page.mouse.click(b.x + b.width / 2, b.y + b.height / 2);
  await page.waitForTimeout(opts.after ?? 700);
}
async function scrollTo(page, text) {
  await page.mouse.move(W / 2, H / 2);
  for (let i = 0; i < 30; i++) {
    const b = await find(page, text, { timeout: 300 });
    if (b && b.y > 60 && b.y + b.height < H - 70) return;
    await page.mouse.wheel(0, 300);
    await page.waitForTimeout(250);
  }
  throw new Error('could not scroll to: ' + text);
}
async function reopen(page) {
  // As when the app is put away and opened again: hidden first, so pending edits are saved.
  await page.evaluate(() => { Object.defineProperty(document, 'visibilityState', { value: 'hidden', configurable: true }); document.dispatchEvent(new Event('visibilitychange')); });
  await page.waitForTimeout(1500);
  await page.reload();
  await started(page);
}

// As on an iPhone that grants the wake lock: both the wake lock and the reserve video run while
// knitting, come back after the app was away, and stop when leaving the counter.
async function keepAwakeOnIphone(browser) {
  const { devices } = require('playwright');
  const ctx = await browser.newContext({ viewport: { width: W, height: H }, userAgent: devices['iPhone 13'].userAgent, hasTouch: true });
  await ctx.grantPermissions(['screen-wake-lock'], { origin: new URL(BASE).origin });
  const page = await ctx.newPage();
  const state = () => page.evaluate(() => knit.awakeState());
  const setVisible = (v) => page.evaluate((v) => {
    Object.defineProperty(document, 'visibilityState', { value: v ? 'visible' : 'hidden', configurable: true });
    document.dispatchEvent(new Event('visibilitychange'));
  }, v);
  try {
    await page.goto(BASE); await started(page);
    let s = await state();
    check(!s.wanted && !s.wakeLock && !s.video, 'iPhone: screen not held on the home screen');
    await tap(page, 'New pattern', { role: 'button' });
    const chooser = page.waitForEvent('filechooser', { timeout: 10000 });
    await tap(page, 'PDF pattern');
    await (await chooser).setFiles(path.join(path.dirname(BACKUP), 'pattern.pdf'));
    await page.waitForTimeout(3000);
    s = await state();
    check(s.wanted && s.wakeLock && s.video, 'iPhone: wake lock and reserve video both on at the row counter');
    await setVisible(false); await page.waitForTimeout(300);
    await setVisible(true); await page.waitForTimeout(1500);
    s = await state();
    check(s.wanted && s.wakeLock && s.video, 'iPhone: both on again after the app was put away');
    await page.mouse.click(22, 24); await page.waitForTimeout(1500);
    s = await state();
    check(!s.wanted && !s.wakeLock && !s.video, 'iPhone: both released after leaving the counter');
  } finally {
    await ctx.close();
  }
}

// As on an iPhone with a notch and a home indicator: the bars stay clear of both, also after
// turning the phone. Chromium has no notch, so the safe-area values are given to the probe.
async function safeAreaOnIphone(browser) {
  const { devices } = require('playwright');
  const ctx = await browser.newContext({ viewport: { width: W, height: H }, userAgent: devices['iPhone 13'].userAgent, hasTouch: true });
  await ctx.addInitScript(() => {
    document.addEventListener('DOMContentLoaded', () => {
      const st = document.createElement('style');
      st.id = 'test-safe-area';
      st.textContent = '#knit-safe-area { padding: 47px 0px 34px 0px !important; }';
      document.head.appendChild(st);
    });
  });
  const page = await ctx.newPage();
  try {
    await page.goto(BASE); await started(page);
    const sa = await page.evaluate(() => knit.safeArea());
    check(sa === '47,0,34,0', 'iPhone: safe area read from the browser (' + sa + ')');
    let home = await find(page, 'Home', { role: 'button', exact: true });
    check(home && home.y + home.height <= H - 34 + 0.5, 'iPhone: tab bar sits above the home indicator (bottom ' + (home && Math.round(home.y + home.height)) + ')');
    // The + in the top bar (the highest of the two "New pattern" buttons).
    const topButton = async () => {
      await find(page, 'New pattern', { role: 'button' });
      const all = page.getByRole('button', { name: 'New pattern' });
      const boxes = [];
      for (let i = 0; i < await all.count(); i++) { const b = await all.nth(i).boundingBox(); if (b) boxes.push(b); }
      return boxes.sort((a, b) => a.y - b.y)[0];
    };
    const plus = await topButton();
    check(plus && plus.y >= 47, 'iPhone: top buttons sit below the status bar (top ' + (plus && Math.round(plus.y)) + ')');
    await shot(page, 'iphone-safe-area');
    // Turned sideways: the notch is on the left, the home indicator lower.
    await page.evaluate(() => { document.getElementById('test-safe-area').textContent = '#knit-safe-area { padding: 0px 47px 21px 47px !important; }'; });
    await page.setViewportSize({ width: H, height: W });
    await page.waitForTimeout(1200);
    check((await page.evaluate(() => knit.safeArea())) === '0,47,21,47', 'iPhone sideways: safe area followed');
    const title = await find(page, 'Knit Studio', { exact: true });
    check(title && title.x >= 47, 'iPhone sideways: content clear of the notch (left ' + (title && Math.round(title.x)) + ')');
    const plusSideways = await topButton();
    check(plusSideways && plusSideways.x + plusSideways.width <= H - 47 + 0.5, 'iPhone sideways: top buttons clear of the notch (right ' + (plusSideways && Math.round(plusSideways.x + plusSideways.width)) + ')');
    await shot(page, 'iphone-sideways');
  } finally {
    await ctx.close();
  }
}

(async () => {
  const browser = await chromium.launch();
  const ctx = await browser.newContext({ viewport: { width: W, height: H }, timezoneId: 'Europe/Brussels', acceptDownloads: true });
  const page = await ctx.newPage();
  const errors = [];
  page.on('pageerror', (e) => errors.push(e.message));
  try {
    await page.goto(BASE);
    await started(page);
    check(!!(await find(page, 'Start your first pattern')), 'empty start screen');
    await shot(page, 'start');

    // 1. Restore the backup from the phone.
    await tap(page, 'Settings', { role: 'button', exact: true });
    await scrollTo(page, 'Restore from a backup');
    const chooser = page.waitForEvent('filechooser', { timeout: 10000 });
    await tap(page, 'Restore from a backup');
    await (await chooser).setFiles(BACKUP);
    await page.waitForTimeout(1000);
    await shot(page, 'restore-choice');
    await tap(page, 'Merge — keep what I have', { after: 2500 });
    await reopen(page);
    check(!!(await find(page, 'Dekentje')) && !!(await find(page, 'Balaclava')), 'restored patterns are there after reopening');
    check(!!(await find(page, '30 min')), 'knitting time from the phone came along');
    await shot(page, 'home-restored');

    // 2. The yarn stash with its photo.
    await tap(page, 'Tools', { role: 'button', exact: true });
    await tap(page, 'Yarn & needle stash', { after: 1500 });
    check(!!(await find(page, '1 yarn · 6 skeins')), 'yarn stash restored');
    await shot(page, 'stash');
    await page.goto(BASE); await started(page);

    // 3. The PDF: shown page by page.
    await tap(page, 'Balaclava', { after: 1500 });
    await tap(page, 'Open PDF', { role: 'button', after: 4000 });
    check(!!(await find(page, 'Page 1', { role: 'img' })), 'PDF page drawn');
    const awake = await page.evaluate(() => knit.awakeState());
    // This browser refuses a wake lock, so the reserve (the silent video) has to do it.
    check(awake.wanted && awake.video, 'screen kept on while counting rows (reserve video)');
    await shot(page, 'pdf');

    // 4. Count three rows, put the app away, reopen.
    for (let i = 0; i < 3; i++) { await page.mouse.click(314, 806); await page.waitForTimeout(300); }
    await reopen(page);
    await tap(page, 'Balaclava', { after: 1500 });
    await tap(page, 'Open PDF', { role: 'button', after: 3000 });
    check(!!(await find(page, '· 3 rows')), 'row counter kept 3 rows after reopening');

    // 5. Read rows from the PDF (pdf.js text).
    await page.mouse.click(363, 24); await page.waitForTimeout(900);
    await shot(page, 'pdf-menu');
    await page.mouse.click(265, 80); await page.waitForTimeout(5000);
    await shot(page, 'rows-from-pdf');
    // After a menu the page's accessibility tree is stale until reloaded: add the rows, reopen,
    // and check them in the pattern.
    await page.mouse.click(W / 2, 808); await page.waitForTimeout(2000);
    await reopen(page);
    await tap(page, 'Balaclava', { after: 1500 });
    // The pattern now has rows to knit, so it opens in Knit mode at the first one.
    check(!!(await find(page, 'K2, p2 to end.')), 'rows read from the PDF were added to the pattern');
    await shot(page, 'pattern-rows');

    // 6. A new backup from the web version holds the patterns and the PDF.
    await page.goto(BASE); await started(page);
    await tap(page, 'Settings', { role: 'button', exact: true });
    await scrollTo(page, 'Back up everything');
    const download = page.waitForEvent('download', { timeout: 15000 });
    await tap(page, 'Back up everything');
    const file = await (await download).path();
    const text = fs.readFileSync(file, 'utf8');
    check(text.includes('Dekentje') && text.includes('Balaclava') && text.includes('Holst'), 'backup from the web holds the patterns and stash');
    check(text.length > fs.readFileSync(BACKUP, 'utf8').length * 0.9, 'backup from the web holds the PDF and photo');
    // 7. Without internet the app still opens, from the offline copy kept by sw.js.
    await page.waitForFunction(() => !!navigator.serviceWorker.controller, null, { timeout: 30000 }).catch(() => {});
    await ctx.setOffline(true);
    await page.reload();
    await started(page);
    check(!!(await find(page, 'Dekentje')), 'opens without internet, with the patterns');
    await shot(page, 'offline');
    await ctx.setOffline(false);
    check(errors.length === 0, 'no page errors' + (errors.length ? ': ' + errors.join(' | ') : ''));
    await keepAwakeOnIphone(browser);
    await safeAreaOnIphone(browser);
    console.log('All web checks passed.');
  } catch (e) {
    await shot(page, 'failure').catch(() => {});
    console.error((await page.locator('body').ariaSnapshot().catch(() => '')).slice(0, 1500));
    console.error(String(e && e.stack || e));
    if (errors.length) console.error('page errors: ' + errors.join(' | '));
    process.exitCode = 1;
  } finally {
    await browser.close();
  }
})();
