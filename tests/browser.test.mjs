// Dependency-free integration checks in a real browser via the Chrome DevTools Protocol.
import test from "node:test";
import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { createServer } from "node:http";
import { readFile, mkdtemp, rm, mkdir, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { once } from "node:events";

// Ubuntu runners provide native Chrome; chromium may be a slow snap launcher.
const candidates = [process.env.BROWSER_BIN, "google-chrome", "chromium", "chromium-browser"].filter(Boolean);
const browserBin = candidates.find((bin) => spawnSync(bin, ["--version"], { timeout: 5000 }).status === 0);

test("real browser: empty, populated, filters, failures, mobile and links", {
  skip: !browserBin && process.env.REQUIRE_BROWSER !== "1", timeout: 90000
}, async (t) => {
  assert.ok(browserBin, "Install Chromium/Chrome or set BROWSER_BIN");
  const fixture = {
    schemaVersion: 1, generatedAt: "2026-11-30T00:00:00Z", modules: [
      { id: "example.banner", name: "Баннер", summary: "<img src=x onerror=alert(1)>", type: "Интерфейс", tags: ["профиль"],
        author: { name: "Автор" }, version: "1.0", status: "listed", updatedAt: "2026-11-30T00:00:00Z",
        archiveSha256: "a".repeat(64), downloadUrl: "https://example.com/a.zip",
        manifestUrl: "https://example.com/a.json", repository: "https://github.com/example/banner" },
      { id: "example.other", name: "Архивный", type: "Другой", tags: [], status: "archived", archiveSha256: "b".repeat(64),
        downloadUrl: "https://example.com/b.zip", manifestUrl: "https://example.com/b.json" }
    ]
  };
  const sortingFixture = { ...fixture, modules: [
    { ...fixture.modules[0], id: "ten", name: "Модуль 10", updatedAt: "2026-12-02T00:00:00Z", author: { name: "Яна" }, type: "Регион" },
    { ...fixture.modules[0], id: "two", name: "Модуль 2", updatedAt: "2026-12-01T00:00:00Z", author: { name: "Алекс" } },
    { ...fixture.modules[0], id: "alpha", name: "Альфа", updatedAt: "2026-12-03T00:00:00Z", author: { name: "Яна" } },
    { ...fixture.modules[0], id: "unknown", name: "Без даты", updatedAt: "invalid", author: undefined, type: undefined }
  ] };
  const server = createServer(async (req, res) => {
    try {
      const url = new URL(req.url, "http://localhost");
      if (url.pathname === "/store/data/catalog.json") {
        const mode = new URL(req.headers.referer || "http://localhost").searchParams.get("mode");
        res.setHeader("Content-Type", "application/json");
        if (mode === "error") { res.writeHead(503); res.end("{}"); return; }
        res.end(JSON.stringify(mode === "empty" ? { ...fixture, modules: [] } : mode === "malformed" ? { modules: {} } : mode === "sorting" ? sortingFixture : fixture));
        return;
      }
      const name = url.pathname.replace(/^\/store\//, "") || "index.html";
      if (!["index.html", "styles.css", "app.js", "catalog-model.mjs", "author-guide.html", "app-logo.svg", "module-categories.json", "assets/google-sans.woff"].includes(name)) {
        res.writeHead(404); res.end(); return;
      }
      const mime = name.endsWith("json") ? "application/json" : name.endsWith("woff") ? "font/woff" : name.endsWith("svg") ? "image/svg+xml" : name.endsWith("css") ? "text/css" : /\.(m?js)$/.test(name) ? "text/javascript" : "text/html";
      res.setHeader("Content-Type", mime);
      res.end(await readFile(new URL(`../site/${name}`, import.meta.url)));
    } catch { res.writeHead(500); res.end(); }
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => new Promise((resolve) => { server.closeAllConnections(); server.close(resolve); }));
  const base = `http://127.0.0.1:${server.address().port}/store/`;
  const profile = await mkdtemp(fileURLToPath(new URL("../.browser-test-", import.meta.url)));
  const browser = spawn(browserBin, [...(process.env.BROWSER_HEADED === "1" ? [] : ["--headless=new"]), "--no-sandbox", "--disable-dev-shm-usage",
    "--disable-background-networking", "--no-first-run", "--no-default-browser-check",
    "--remote-debugging-port=0", `--user-data-dir=${profile}`, "about:blank"], { stdio: ["ignore", "ignore", "pipe"] });
  let closeBrowser;
  t.after(async () => {
    if (browser.exitCode === null) {
      const exited = once(browser, "exit");
      const fallback = setTimeout(() => browser.kill("SIGTERM"), 3000);
      if (closeBrowser) closeBrowser(); else browser.kill("SIGTERM");
      await exited.catch(() => {}); clearTimeout(fallback);
    }
    await rm(profile, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 });
  });
  const endpoint = await new Promise((resolve, reject) => {
    let log = "";
    const timer = setTimeout(() => reject(new Error(`Browser startup timeout (${browserBin}): ${log}`)), 30000);
    browser.stderr.on("data", (chunk) => {
      log += chunk;
      const match = log.match(/DevTools listening on (ws:\/\/[^\s]+)/);
      if (match) { clearTimeout(timer); resolve(match[1]); }
    });
    browser.once("error", (error) => { clearTimeout(timer); reject(error); });
    browser.once("exit", () => { clearTimeout(timer); reject(new Error(`Browser exited: ${log}`)); });
  });
  const ws = new WebSocket(endpoint);
  await once(ws, "open");
  closeBrowser = () => ws.send(JSON.stringify({ id: 99999, method: "Browser.close" }));
  t.after(() => ws.close());
  let id = 0;
  const pending = new Map();
  ws.addEventListener("message", (event) => {
    const data = JSON.parse(event.data);
    if (!data.id) return;
    const item = pending.get(data.id);
    if (item) {
      pending.delete(data.id); clearTimeout(item.timer);
      if (data.error) item.reject(new Error(JSON.stringify(data.error))); else item.resolve(data.result);
    }
  });
  const send = (method, params = {}, sessionId) => new Promise((resolve, reject) => {
    const requestId = ++id;
    const timer = setTimeout(() => { pending.delete(requestId); reject(new Error(`CDP timeout: ${method}`)); }, 15000);
    pending.set(requestId, { resolve, reject, timer });
    ws.send(JSON.stringify({ id: requestId, method, params, ...(sessionId ? { sessionId } : {}) }));
  });
  const { targetInfos } = await send("Target.getTargets");
  const { targetId } = targetInfos.find(target => target.type === "page");
  const { sessionId } = await send("Target.attachToTarget", { targetId, flatten: true });
  await send("Page.enable", {}, sessionId);
  await send("Page.bringToFront", {}, sessionId);
  await send("Emulation.setFocusEmulationEnabled", { enabled: true }, sessionId);
  const loaded = () => new Promise((resolve, reject) => {
    const timer = setTimeout(() => { ws.removeEventListener("message", listener); reject(new Error("Page load timeout")); }, 10000);
    const listener = (event) => {
      const data = JSON.parse(event.data);
      if (data.sessionId === sessionId && data.method === "Page.loadEventFired") {
        clearTimeout(timer); ws.removeEventListener("message", listener); resolve();
      }
    };
    ws.addEventListener("message", listener);
  });
  const evaluate = async (expression) => {
    const result = await send("Runtime.evaluate", { expression, returnByValue: true, awaitPromise: true }, sessionId);
    assert.ok(!result.exceptionDetails, JSON.stringify(result.exceptionDetails));
    return result.result.value;
  };
  const navigate = async (mode, width = 1280) => {
    await send("Emulation.setDeviceMetricsOverride", { width, height: 900, deviceScaleFactor: 1, mobile: width < 500 }, sessionId);
    const ready = loaded();
    await send("Page.navigate", { url: mode === "live" ? process.env.LIVE_SITE_URL : `${base}?mode=${mode}` }, sessionId);
    await ready;
    await evaluate(`new Promise((resolve, reject) => {
      const ready = () => document.querySelector('#module-grid')?.getAttribute('aria-busy') === 'false';
      if (ready()) return resolve(true);
      const timer = setTimeout(() => { observer.disconnect(); reject(new Error('Catalog did not settle')); }, 10000);
      const observer = new MutationObserver(() => { if (ready()) { clearTimeout(timer); observer.disconnect(); resolve(true); } });
      observer.observe(document, {subtree:true, childList:true, attributes:true});
    })`);
    await evaluate("new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(() => resolve(true))))");
  };
  const check = async (expression) => assert.equal(await evaluate(expression), true, expression);
  const pressEscape = async () => {
    await send("Page.bringToFront", {}, sessionId);
    await evaluate(`window.__escapeDelivered = new Promise((resolve, reject) => {
      const timer = setTimeout(() => { document.removeEventListener('keyup', onKey); reject(new Error('Escape key was not delivered')); }, 5000);
      function onKey(event) { if (event.key === 'Escape') { clearTimeout(timer); document.removeEventListener('keyup', onKey); resolve(true); } }
      document.addEventListener('keyup', onKey);
    }); true`);
    for (const type of ["rawKeyDown", "keyUp"]) await send("Input.dispatchKeyEvent", { type, key: "Escape", code: "Escape", windowsVirtualKeyCode: 27 }, sessionId);
    await evaluate("window.__escapeDelivered");
  };
  const checkLogo = async () => {
    await check(`document.querySelectorAll('img.brand-mark').length > 0 && [...document.querySelectorAll('img.brand-mark')].every(img => img.complete && img.naturalWidth > 0 && img.getAttribute('src') === 'app-logo.svg')`);
    await check(`document.querySelector('link[rel="icon"]').getAttribute('href') === 'app-logo.svg'`);
  };
  const screenshot = async (name) => {
    if (!process.env.BROWSER_SCREENSHOTS) return;
    await mkdir(process.env.BROWSER_SCREENSHOTS, { recursive: true });
    await evaluate(`document.querySelectorAll('.reveal').forEach(el => el.classList.add('visible'))`);
    const { data } = await send("Page.captureScreenshot", { format: "png", captureBeyondViewport: true }, sessionId);
    await writeFile(`${process.env.BROWSER_SCREENSHOTS}/${name}.png`, Buffer.from(data, "base64"));
  };

  await navigate("empty");
  await checkLogo();
  await check(`!document.querySelector('#empty-state').hidden && document.querySelector('#load-error').hidden && document.querySelector('#module-grid').children.length === 0`);
  await check(`document.querySelector('#catalog-count').textContent === '0'`);
  await check(`getComputedStyle(document.querySelector('#nav-toggle')).display === 'none'`);
  await screenshot("desktop-empty");
  await navigate("populated");
  await check(`document.querySelector('#empty-state').hidden && document.querySelectorAll('.module-card').length === 1`);
  await check(`getComputedStyle(document.querySelector('.module-card')).opacity === '1'`);
  await check(`document.querySelector('.module-summary').textContent.includes('<img') && !document.querySelector('.module-summary img')`);
  await check(`[...document.querySelectorAll('.module-actions a')].every(a => a.protocol === 'https:' && a.rel.includes('noopener'))`);
  await check(`document.querySelector('.module-hash code').textContent.includes('${"a".repeat(64)}')`);
  await screenshot("desktop-populated");
  await evaluate(`document.querySelector('#module-search').value='несуществующий'; document.querySelector('#module-search').dispatchEvent(new Event('input'))`);
  await check(`!document.querySelector('#empty-state').hidden && document.querySelectorAll('.module-card').length === 0`);
  await evaluate(`document.querySelector('#clear-search').click()`);
  await check(`document.querySelectorAll('.module-card').length === 1 && document.querySelector('#clear-search').hidden`);
  await evaluate(`document.querySelector('input[value="archived"]').click(); document.querySelector('#sort-modules').value='updated'; document.querySelector('#sort-modules').dispatchEvent(new Event('change'))`);
  await check(`document.querySelectorAll('.module-card').length === 2`);
  await evaluate(`document.querySelector('#type-filters input').click()`);
  await check(`document.querySelectorAll('.module-card').length === 1`);
  await evaluate(`for(let i=0;i<3;i++) document.querySelector('#reset-filters').click()`);
  await check(`document.querySelectorAll('#type-filters input').length === 2 && !document.querySelector('input[value="archived"]').checked && document.querySelector('#sort-modules').value === 'updated' && document.querySelectorAll('.module-card').length === 1`);
  await evaluate(`document.querySelector('#theme-toggle').click()`);
  const theme = await evaluate(`document.documentElement.dataset.theme`);
  await navigate("populated", 390);
  await check(`getComputedStyle(document.querySelector('#nav-toggle')).display !== 'none'`);
  assert.equal(await evaluate(`document.documentElement.dataset.theme`), theme);
  await check(`document.documentElement.scrollWidth <= innerWidth`);
  await evaluate(`document.querySelector('#catalog').scrollIntoView({behavior:'instant'})`);
  await screenshot("mobile-catalog");
  await evaluate(`document.querySelector('#mobile-filters').click()`);
  await check(`document.querySelector('#filters-panel').classList.contains('open') && document.activeElement.id === 'filters-close'`);
  await pressEscape();
  await check(`!document.querySelector('#filters-panel').classList.contains('open') && !document.body.classList.contains('nav-open')`);
  await navigate("populated", 900);
  await check(`document.documentElement.scrollWidth <= innerWidth`);
  await evaluate(`document.querySelector('#mobile-filters').click(); document.querySelector('#filters-close').click()`);
  await check(`!document.querySelector('#filters-panel').classList.contains('open') && !document.body.classList.contains('nav-open')`);
  await evaluate(`document.querySelector('#nav-toggle').focus(); document.querySelector('#nav-toggle').click()`);
  await check(`document.querySelector('#main-nav').classList.contains('open')`);
  await pressEscape();
  await check(`!document.querySelector('#main-nav').classList.contains('open')`);
  for (const mode of ["error", "malformed"]) {
    await navigate(mode);
    await check(`!document.querySelector('#load-error').hidden && document.querySelector('#empty-state').hidden && document.querySelector('#module-grid').getAttribute('aria-busy') === 'false'`);
  }
  await navigate("sorting");
  await check(`document.querySelector('#sort-modules').options.length === 6 && document.querySelector('#sort-modules').value === 'updated'`);
  for (const [sort, expected] of Object.entries({
    updated: ["alpha", "ten", "two", "unknown"], oldest: ["two", "ten", "alpha", "unknown"],
    name: ["alpha", "unknown", "two", "ten"], "name-desc": ["ten", "two", "unknown", "alpha"],
    author: ["two", "alpha", "ten", "unknown"], type: ["alpha", "two", "ten", "unknown"]
  })) {
    await evaluate(`document.querySelector('#sort-modules').value=${JSON.stringify(sort)}; document.querySelector('#sort-modules').dispatchEvent(new Event('change'))`);
    assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el=>el.textContent)`), expected);
    await navigate("sorting");
    await check(`document.querySelector('#sort-modules').value === ${JSON.stringify(sort)}`);
    assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el=>el.textContent)`), expected);
  }
  await evaluate(`document.querySelector('#sort-modules').value='oldest'; document.querySelector('#sort-modules').dispatchEvent(new Event('change'));document.querySelector('#module-search').value='Модуль'; document.querySelector('#module-search').dispatchEvent(new Event('input'))`);
  assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el=>el.textContent)`), ["two", "ten"]);
  await evaluate(`document.querySelector('#reset-filters').click()`);
  await check(`document.querySelector('#sort-modules').value === 'oldest'`);
  await evaluate(`localStorage.setItem('tm-sort','invalid')`);
  await navigate("sorting");
  await check(`document.querySelector('#sort-modules').value === 'updated'`);
  await evaluate(`document.querySelector('#type-filters input[value="Регион"]').click()`);
  assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el=>el.textContent)`), ["ten"]);
  await check(`document.querySelector('#author-filters input[value="Алекс"]').disabled && !document.querySelector('#author-filters input[value="Яна"]').disabled`);
  await evaluate(`document.querySelector('#author-filters input[value="Яна"]').click(); document.querySelector('#type-filters input[value="Интерфейс"]').click()`);
  assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el=>el.textContent)`), ["alpha", "ten"]);
  await check(`document.querySelectorAll('#active-filters button').length === 3`);
  await evaluate(`document.querySelector('button[aria-label="Убрать фильтр: Регион"]').click()`);
  assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el=>el.textContent)`), ["alpha"]);
  await check(`!document.querySelector('#type-filters input[value="Регион"]').checked`);
  await evaluate(`document.querySelector('#module-search').value='Альфа Яна';document.querySelector('#module-search').dispatchEvent(new Event('input'))`);
  await check(`document.querySelectorAll('.module-card').length === 1 && document.querySelectorAll('#active-filters button').length === 3`);
  await evaluate(`document.querySelector('#reset-filters').click()`);
  await check(`document.querySelectorAll('.module-card').length === 4 && document.querySelector('#active-filters').hidden && document.querySelectorAll('#author-filters input:checked').length === 0`);
  await navigate("sorting", 390);
  await evaluate(`document.querySelector('#mobile-filters').click();document.querySelector('#type-filters input[value="Интерфейс"]').click()`);
  await check(`document.querySelector('#filters-apply').textContent === 'Показать 2 модуля' && document.querySelector('#filters-panel').getAttribute('aria-modal') === 'true'`);
  await evaluate(`document.querySelector('#filters-apply').click()`);
  await check(`!document.querySelector('#filters-panel').classList.contains('open') && document.activeElement.id === 'mobile-filters' && document.querySelector('#active-filter-count').textContent === '1'`);
  await evaluate(`document.querySelector('#reset-filters').click()`);
  const guideLoaded = loaded();
  await send("Page.navigate", { url: `${base}author-guide.html` }, sessionId);
  await guideLoaded;
  await checkLogo();
  await check(`document.title.includes('Авторам') && document.querySelector('h1').textContent === 'Предложить модуль'`);
  assert.equal((await fetch(`${base}author-guide.html`)).status, 200);
  if (process.env.LIVE_SITE_URL) {
    const indexResponse = await fetch(new URL("catalog.json", process.env.LIVE_SITE_URL));
    assert.equal(indexResponse.status, 200);
    const expectedIds = (await indexResponse.json()).modules.map(module => module.id).sort();
    assert.ok(expectedIds.length > 0);
    for (const width of [1280, 390]) {
      await navigate("live", width);
      await checkLogo();
      await check(`document.querySelector('#load-error').hidden && document.querySelectorAll('.module-card').length === ${expectedIds.length}`);
      await check(`document.documentElement.scrollWidth <= innerWidth`);
      assert.deepEqual(await evaluate(`[...document.querySelectorAll('.module-id')].map(el => el.textContent).sort()`), expectedIds);
      await check(`document.querySelectorAll('.module-actions a.btn-filled').length === ${expectedIds.length}`);
      await evaluate(`document.querySelector('#catalog').scrollIntoView({behavior:'instant'})`);
      await screenshot(width === 1280 ? "live-desktop" : "live-mobile");
    }
    t.diagnostic(`Public GitHub Pages rendered ${expectedIds.length} approved modules: ${process.env.LIVE_SITE_URL}`);
  }
});
