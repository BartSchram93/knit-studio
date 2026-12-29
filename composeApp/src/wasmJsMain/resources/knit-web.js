// Storage for the web version of Knit Studio.
//
// Everything stays in this browser on this device: the SQLite database (run by sql.js) and the
// attached PDFs are kept in IndexedDB. Nothing is sent anywhere. The Kotlin side talks to
// `globalThis.knit` (see WebDriver.kt and WebFileStore.kt).
//
// Safety:
// - the database is written back shortly after every change and when the app goes to the
//   background, as one complete file, so a write is never half done;
// - once a day the previous copy is kept as "db-backup" before it is replaced;
// - the browser is asked to keep this storage ("persistent storage").
(function () {
  'use strict';
  const IDB_NAME = 'knit-studio';
  const KV = 'kv';
  const SAVE_DELAY_MS = 400;
  const DAY_MS = 86400000;

  function openIdb() {
    return new Promise((resolve, reject) => {
      const r = indexedDB.open(IDB_NAME, 1);
      r.onupgradeneeded = () => r.result.createObjectStore(KV);
      r.onsuccess = () => resolve(r.result);
      r.onerror = () => reject(r.error);
    });
  }
  function tx(idb, mode, fn) {
    return new Promise((resolve, reject) => {
      const t = idb.transaction(KV, mode);
      const store = t.objectStore(KV);
      let result;
      const req = fn(store);
      if (req) req.onsuccess = () => { result = req.result; };
      t.oncomplete = () => resolve(result);
      t.onerror = () => reject(t.error);
      t.onabort = () => reject(t.error || new Error('aborted'));
    });
  }
  const idbGet = (idb, key) => tx(idb, 'readonly', (s) => s.get(key));
  const idbPut = (idb, key, value) => tx(idb, 'readwrite', (s) => { s.put(value, key); });
  const idbDelete = (idb, key) => tx(idb, 'readwrite', (s) => { s.delete(key); });
  const idbEntries = (idb, prefix) => new Promise((resolve, reject) => {
    const out = [];
    const t = idb.transaction(KV, 'readonly');
    const req = t.objectStore(KV).openCursor(IDBKeyRange.bound(prefix, prefix + '\uffff'));
    req.onsuccess = () => {
      const c = req.result;
      if (c) { out.push([c.key, c.value]); c.continue(); }
    };
    t.oncomplete = () => resolve(out);
    t.onerror = () => reject(t.error);
  });

  // Bytes travel to and from Kotlin as "binary strings" (one character per byte).
  function bytesFromBinary(s) {
    const out = new Uint8Array(s.length);
    for (let i = 0; i < s.length; i++) out[i] = s.charCodeAt(i);
    return out;
  }
  function binaryFromBytes(bytes) {
    let s = '';
    const CHUNK = 0x8000;
    for (let i = 0; i < bytes.length; i += CHUNK) s += String.fromCharCode.apply(null, bytes.subarray(i, i + CHUNK));
    return s;
  }

  const knit = (globalThis.knit = globalThis.knit || {});
  knit.bytesFromBinary = bytesFromBinary;
  knit.binaryFromBytes = binaryFromBytes;
  knit.status = 'loading';

  let idb = null;
  let db = null;
  let saveTimer = null;
  let saving = Promise.resolve();
  let lastBackup = 0;
  const pendingFiles = new Map(); // id -> Uint8Array | null (delete)
  const files = new Map();

  async function saveNow() {
    if (saveTimer) { clearTimeout(saveTimer); saveTimer = null; }
    if (!db || !idb) return;
    const run = async () => {
      const bytes = db.export();
      const now = Date.now();
      if (now - lastBackup > DAY_MS) {
        const previous = await idbGet(idb, 'db');
        if (previous) await idbPut(idb, 'db-backup', previous);
        lastBackup = now;
        await idbPut(idb, 'db-backup-time', now);
      }
      await idbPut(idb, 'db', bytes);
      for (const [id, value] of Array.from(pendingFiles)) {
        pendingFiles.delete(id);
        if (value === null) await idbDelete(idb, 'file:' + id);
        else await idbPut(idb, 'file:' + id, value);
      }
      knit.lastSaved = now;
    };
    saving = saving.then(run, run).catch((e) => { knit.lastError = String(e); console.error('Knit Studio: saving failed', e); });
    return saving;
  }
  knit.saveNow = saveNow;
  knit.changed = function () {
    if (saveTimer) clearTimeout(saveTimer);
    saveTimer = setTimeout(saveNow, SAVE_DELAY_MS);
  };

  // --- SQL statements, by handle ------------------------------------------------------------
  const statements = new Map();
  let nextHandle = 1;
  function stmt(h) {
    const s = statements.get(h);
    if (!s) throw new Error('unknown statement ' + h);
    return s;
  }
  function bindOnce(s) {
    if (!s.bound) { s.st.bind(s.params); s.bound = true; }
  }
  knit.sql = {
    prepare(sql) {
      const h = nextHandle++;
      statements.set(h, { st: db.prepare(sql), params: [], bound: false, row: null });
      return h;
    },
    bind(h, i, v) { stmt(h).params[i] = v; },
    step(h) {
      const s = stmt(h);
      bindOnce(s);
      const has = s.st.step();
      s.row = has ? s.st.get() : null;
      return has;
    },
    run(h) {
      const s = stmt(h);
      bindOnce(s);
      s.st.step();
      return db.getRowsModified();
    },
    free(h) {
      const s = statements.get(h);
      if (s) { s.st.free(); statements.delete(h); }
    },
    isNull(h, i) { const r = stmt(h).row; return r[i] === null || r[i] === undefined; },
    number(h, i) { return Number(stmt(h).row[i]); },
    string(h, i) { const v = stmt(h).row[i]; return typeof v === 'string' ? v : String(v); },
    bytes(h, i) {
      const v = stmt(h).row[i];
      return v instanceof Uint8Array ? v : new TextEncoder().encode(String(v));
    },
    exec(sql) { db.exec(sql); },
    userVersion() {
      const r = db.exec('PRAGMA user_version');
      return r.length ? Number(r[0].values[0][0]) : 0;
    },
  };

  // --- Attached files ----------------------------------------------------------------------
  knit.files = {
    read(id) { const b = files.get(id); return b ? binaryFromBytes(b) : null; },
    write(id, binary) { const b = bytesFromBinary(binary); files.set(id, b); pendingFiles.set(id, b); knit.changed(); },
    remove(id) { files.delete(id); pendingFiles.set(id, null); knit.changed(); },
    exists(id) { return files.has(id); },
  };

  // --- Sharing, files and photos ------------------------------------------------------------
  // Exports go through the share sheet ("Save to Files", Mail, AirDrop…); where a browser cannot
  // share files the file is downloaded instead.
  knit.share = function (name, mime, binary) {
    const bytes = bytesFromBinary(binary);
    const file = new File([bytes], name, { type: mime || 'application/octet-stream' });
    if (navigator.canShare && navigator.canShare({ files: [file] })) {
      navigator.share({ files: [file] }).catch((e) => {
        if (e && e.name !== 'AbortError') download(file);
      });
    } else {
      download(file);
    }
  };
  function download(file) {
    const url = URL.createObjectURL(file);
    const a = document.createElement('a');
    a.href = url;
    a.download = file.name;
    document.body.appendChild(a);
    a.click();
    a.remove();
    setTimeout(() => URL.revokeObjectURL(url), 60000);
  }

  // Opens the file chooser now (it must happen during the tap) and resolves with the file, or
  // null when cancelled.
  function choose(accept) {
    return new Promise((resolve) => {
      const input = document.createElement('input');
      input.type = 'file';
      if (accept) input.accept = accept;
      input.style.display = 'none';
      let done = false;
      const finish = (v) => { if (!done) { done = true; input.remove(); resolve(v); } };
      input.addEventListener('change', () => finish(input.files && input.files[0] ? input.files[0] : null));
      input.addEventListener('cancel', () => finish(null));
      document.body.appendChild(input);
      input.click();
    });
  }
  knit.pickFile = async function () {
    const file = await choose('');
    if (!file) return null;
    const bytes = new Uint8Array(await file.arrayBuffer());
    return { name: file.name, data: binaryFromBytes(bytes) };
  };
  // A photo as JPEG, at most maxSide pixels on its long side.
  knit.pickImage = async function (maxSide, quality) {
    const file = await choose('image/*');
    if (!file) return null;
    try {
      const bitmap = await createImageBitmap(file);
      const scale = Math.min(1, maxSide / Math.max(bitmap.width, bitmap.height));
      const canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.round(bitmap.width * scale));
      canvas.height = Math.max(1, Math.round(bitmap.height * scale));
      canvas.getContext('2d').drawImage(bitmap, 0, 0, canvas.width, canvas.height);
      const blob = await new Promise((r) => canvas.toBlob(r, 'image/jpeg', quality));
      return { name: file.name, data: binaryFromBytes(new Uint8Array(await blob.arrayBuffer())) };
    } catch (e) {
      console.error('Knit Studio: photo could not be read', e);
      return null;
    }
  };

  // --- PDF (pdf.js, loaded the first time a PDF is opened) ----------------------------------
  let pdfjs = null;
  async function pdfLib() {
    if (!pdfjs) {
      pdfjs = await import(new URL('pdf.min.mjs', document.baseURI).href);
      pdfjs.GlobalWorkerOptions.workerSrc = new URL('pdf.worker.min.mjs', document.baseURI).href;
    }
    return pdfjs;
  }
  knit.pdf = {
    async open(binary) {
      const lib = await pdfLib();
      return lib.getDocument({ data: bytesFromBinary(binary) }).promise;
    },
    // One page as a PNG image (binary string), width pixels wide.
    async page(doc, index, width) {
      const page = await doc.getPage(index + 1);
      const base = page.getViewport({ scale: 1 });
      const viewport = page.getViewport({ scale: width / base.width });
      const canvas = document.createElement('canvas');
      canvas.width = Math.ceil(viewport.width);
      canvas.height = Math.ceil(viewport.height);
      const ctx = canvas.getContext('2d');
      ctx.fillStyle = '#fff';
      ctx.fillRect(0, 0, canvas.width, canvas.height);
      await page.render({ canvasContext: ctx, viewport }).promise;
      page.cleanup();
      const blob = await new Promise((r) => canvas.toBlob(r, 'image/png'));
      return binaryFromBytes(new Uint8Array(await blob.arrayBuffer()));
    },
    close(doc) { try { doc.destroy(); } catch (e) { /* already closed */ } },
    // The text in reading order, a line break at the end of each line and page; "" for a scan.
    async text(binary) {
      let doc = null;
      try {
        doc = await knit.pdf.open(binary);
        const pages = [];
        for (let i = 1; i <= doc.numPages; i++) {
          const content = await (await doc.getPage(i)).getTextContent();
          let line = '';
          const lines = [];
          for (const item of content.items) {
            if (typeof item.str !== 'string') continue;
            line += item.str;
            if (item.hasEOL) { lines.push(line); line = ''; }
          }
          if (line) lines.push(line);
          pages.push(lines.join('\n'));
        }
        return pages.join('\n');
      } catch (e) {
        console.error('Knit Studio: PDF could not be read', e);
        return null;
      } finally {
        if (doc) knit.pdf.close(doc);
      }
    },
  };

  // --- Keep the screen on while knitting ----------------------------------------------------
  // First choice: the Wake Lock API. As a reserve, a tiny silent black video plays in a loop
  // out of sight, which also keeps a phone awake (the trick NoSleep.js uses). On iPhone and iPad
  // both run, because there a wake lock can be granted and still not hold in a Home Screen app;
  // elsewhere the video only starts when the wake lock is refused.
  const isApple = /iPhone|iPad|iPod/.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1);
  let wakeLock = null;
  let wantAwake = false;
  let video = null;
  function startVideo() {
    if (!video) {
      video = document.createElement('video');
      video.setAttribute('playsinline', '');
      video.setAttribute('muted', '');
      video.muted = true;
      video.loop = true;
      video.setAttribute('aria-hidden', 'true');
      video.style.cssText = 'position:fixed;left:0;top:0;width:1px;height:1px;opacity:0.01;pointer-events:none;z-index:-1;';
      for (const [src, type] of [['awake.mp4', 'video/mp4'], ['awake.webm', 'video/webm']]) {
        const s = document.createElement('source');
        s.src = src; s.type = type;
        video.appendChild(s);
      }
      document.body.appendChild(video);
    }
    const p = video.play();
    if (p && p.catch) p.catch((e) => { knit.awakeError = String(e); });
  }
  function stopVideo() {
    if (video) { video.pause(); video.remove(); video = null; }
  }
  async function requestWake() {
    if (!wantAwake || document.visibilityState !== 'visible') return;
    if (isApple) startVideo();
    if (wakeLock) return;
    if (!navigator.wakeLock) { startVideo(); return; }
    try {
      wakeLock = await navigator.wakeLock.request('screen');
      wakeLock.addEventListener('release', () => { wakeLock = null; });
      if (!wantAwake) { wakeLock.release().catch(() => {}); wakeLock = null; }
    } catch (e) {
      wakeLock = null;
      startVideo();
    }
  }
  knit.keepAwake = function (on) {
    wantAwake = on;
    if (on) requestWake();
    else {
      if (wakeLock) { wakeLock.release().catch(() => {}); wakeLock = null; }
      stopVideo();
    }
  };
  // What is keeping the screen on right now (for the browser test and for troubleshooting).
  knit.awakeState = function () {
    return { wanted: wantAwake, wakeLock: !!wakeLock, video: !!(video && !video.paused) };
  };
  // Both are dropped when the app is hidden; take them again when it comes back.
  document.addEventListener('visibilitychange', () => { if (document.visibilityState === 'visible') requestWake(); });

  knit.started = function () {
    const splash = document.getElementById('splash');
    if (splash) splash.remove();
    knit.status = 'started';
  };

  // --- Start ---------------------------------------------------------------------------------
  knit.ready = (async function start() {
    try {
      if (navigator.storage && navigator.storage.persist) {
        try { knit.persisted = await navigator.storage.persist(); } catch (e) { knit.persisted = false; }
      }
      // sql-wasm.js defines initSqlJs; its .wasm file sits next to this page.
      const SQL = await globalThis.initSqlJs({ locateFile: (f) => f });
      idb = await openIdb();
      const bytes = await idbGet(idb, 'db');
      db = bytes ? new SQL.Database(bytes) : new SQL.Database();
      lastBackup = (await idbGet(idb, 'db-backup-time')) || 0;
      for (const [key, value] of await idbEntries(idb, 'file:')) files.set(key.slice(5), value);
      knit.status = 'ready';
    } catch (e) {
      knit.status = 'failed';
      knit.lastError = String(e && e.stack || e);
      throw e;
    }
  })();

  // ---- Safe area (notch, status bar, home indicator) ----
  // The browser only tells CSS about these, so a hidden probe element carries them as padding.
  let probe = null;
  knit.safeArea = function () {
    // It hangs on <html>, not <body>: the app takes over the body and may replace what is in it.
    if (!probe || !probe.isConnected) {
      probe = document.createElement('div');
      probe.id = 'knit-safe-area';
      probe.style.cssText = 'position:fixed;left:0;top:0;width:0;height:0;visibility:hidden;pointer-events:none;' +
        'padding:env(safe-area-inset-top,0px) env(safe-area-inset-right,0px) env(safe-area-inset-bottom,0px) env(safe-area-inset-left,0px);';
      document.documentElement.appendChild(probe);
    }
    const cs = getComputedStyle(probe);
    return [cs.paddingTop, cs.paddingRight, cs.paddingBottom, cs.paddingLeft].map((v) => parseFloat(v) || 0).join(',');
  };
  function safeAreaChanged() {
    if (knit.onSafeArea) { try { knit.onSafeArea(); } catch (e) { console.error(e); } }
  }
  // Turning the phone moves the notch; iOS settles the values a moment after the resize event.
  window.addEventListener('resize', () => { safeAreaChanged(); setTimeout(safeAreaChanged, 300); });
  window.addEventListener('orientationchange', () => setTimeout(safeAreaChanged, 300));

  // Save at once when the app is put away or closed.
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'hidden') {
      if (knit.beforeHide) { try { knit.beforeHide(); } catch (e) { console.error(e); } }
      saveNow();
    }
  });
  window.addEventListener('pagehide', () => {
    if (knit.beforeHide) { try { knit.beforeHide(); } catch (e) { console.error(e); } }
    saveNow();
  });
})();
