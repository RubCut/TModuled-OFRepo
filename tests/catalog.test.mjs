import test from "node:test";
import assert from "node:assert/strict";
import { safeUrl, validateCatalog, visibleModules } from "../site/catalog-model.mjs";

const module = { id: "example.module", name: "Баннер", summary: "Профиль", author: { name: "Автор" },
  status: "listed", type: "Интерфейс", tags: ["баннер"], compatibility: { android: ["Android 12"] },
  archiveSha256: "a".repeat(64), downloadUrl: "https://example.com/a.zip", manifestUrl: "https://example.com/a.json" };
const options = { query: "", selectedStatuses: new Set(["listed"]), selectedTypes: new Set(), sort: "name" };

test("catalog accepts genuine empty and populated states", () => {
  for (const modules of [[], [module]]) assert.equal(validateCatalog({ schemaVersion: 1, modules }).modules, modules);
});

test("catalog rejects malformed and demonstration records", () => {
  for (const change of [{ archiveSha256: "0".repeat(64) }, { status: "example-not-live" },
    { tags: "bad" }, { compatibility: { versions: "bad" } }, { downloadUrl: "javascript:alert(1)" }]) {
    assert.throws(() => validateCatalog({ schemaVersion: 1, modules: [{ ...module, ...change }] }));
  }
  for (const data of [null, {}, { schemaVersion: 2, modules: [] }, { schemaVersion: 1, modules: [module, module] }]) {
    assert.throws(() => validateCatalog(data));
  }
});

test("search covers author, tags and compatibility, case-insensitively", () => {
  for (const query of ["  БАННЕР ", "автор", "профиль", "android 12"]) {
    assert.deepEqual(visibleModules([module], { ...options, query }), [module]);
  }
  assert.deepEqual(visibleModules([module], { ...options, query: "no match" }), []);
});

test("status and type selections compose without changing input", () => {
  assert.deepEqual(visibleModules([module], { ...options, selectedStatuses: new Set() }), []);
  assert.deepEqual(visibleModules([module], { ...options, selectedTypes: new Set(["Другой"]) }), []);
  assert.deepEqual(visibleModules([module], options), [module]);
});

test("updated sort uses actual timestamps, not timezone string order", () => {
  const older = { ...module, id: "a", updatedAt: "2026-11-30T02:00:00+03:00" };
  const newer = { ...module, id: "b", updatedAt: "2026-11-30T00:00:00Z" };
  const input = [older, newer];
  assert.deepEqual(visibleModules(input, { ...options, sort: "updated" }), [newer, older]);
  assert.deepEqual(input, [older, newer]);
});

test("links only accept credential-free HTTPS", () => {
  for (const value of [undefined, "javascript:alert(1)", "http://example.com", "https://u:p@example.com", "https://example.com/#x"]) {
    assert.equal(safeUrl(value), "");
  }
  assert.equal(safeUrl("https://example.com/a"), "https://example.com/a");
});
