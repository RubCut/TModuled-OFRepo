import test from "node:test";
import assert from "node:assert/strict";
import { DEFAULT_SORT, filterFacets, normalizeSort, safeUrl, validateCatalog, visibleModules } from "../site/catalog-model.mjs";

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

test("multiple categories are ORed and compose with author, status and search filters", () => {
  const other = { ...module, id: "other", name: "Скачать", type: "Загрузки", author: { name: "Другой" } };
  const archived = { ...module, id: "archived", status: "archived" };
  const missingAuthor = { ...module, id: "no-author", author: undefined };
  const records = [module, other, archived, missingAuthor];
  const selectedTypes = new Set(["Интерфейс", "Загрузки"]);
  assert.deepEqual(visibleModules(records, { ...options, selectedTypes, selectedAuthors: new Set(["Автор"]) }), [module]);
  assert.deepEqual(visibleModules(records, { ...options, selectedAuthors: new Set(["Автор не указан"]) }), [missingAuthor]);
  assert.deepEqual(visibleModules(records, { ...options, query: "  профиль   АВТОР " }), [module]);
  assert.deepEqual(visibleModules(records, { ...options, query: "профиль несуществующий" }), []);
});

test("facet counts respect the other filters while keeping alternatives in the same group available", () => {
  const other = { ...module, id: "other", type: "Загрузки", author: { name: "Другой" } };
  const archived = { ...module, id: "archived", status: "archived" };
  const facets = filterFacets([module, other, archived], {
    ...options, selectedTypes: new Set(["Интерфейс"]), selectedAuthors: new Set(["Автор"])
  });
  assert.deepEqual(Object.fromEntries(facets.statuses), { listed: 1, archived: 1 });
  assert.deepEqual(Object.fromEntries(facets.types), { "Интерфейс": 1 });
  assert.deepEqual(Object.fromEntries(facets.authors), { "Автор": 1 });
  const alternatives = filterFacets([module, other, archived], { ...options, selectedTypes: new Set(["Интерфейс"]) });
  assert.deepEqual(Object.fromEntries(alternatives.types), { "Интерфейс": 1, "Загрузки": 1 });
  assert.deepEqual(Object.fromEntries(alternatives.authors), { "Автор": 1 });
});

test("updated sort uses actual timestamps, not timezone string order", () => {
  const older = { ...module, id: "a", updatedAt: "2026-11-30T02:00:00+03:00" };
  const newer = { ...module, id: "b", updatedAt: "2026-11-30T00:00:00Z" };
  const input = [older, newer];
  assert.deepEqual(visibleModules(input, { ...options, sort: "updated" }), [newer, older]);
  assert.deepEqual(input, [older, newer]);
});

test("all sort modes produce deterministic natural ordering without mutating the catalog", () => {
  const records = [
    { ...module, id: "ten", name: "Модуль 10", updatedAt: "2026-12-02T00:00:00Z", author: { name: "Яна" }, type: "Регион" },
    { ...module, id: "two", name: "Модуль 2", updatedAt: "2026-12-01T00:00:00Z", author: { name: "Алекс" } },
    { ...module, id: "alpha", name: "Альфа", updatedAt: "2026-12-03T00:00:00Z", author: { name: "Яна" } },
    { ...module, id: "unknown", name: "Без даты", updatedAt: "invalid", author: undefined, type: undefined }
  ];
  const before = structuredClone(records);
  for (const [sort, expected] of Object.entries({
    updated: ["alpha", "ten", "two", "unknown"],
    oldest: ["two", "ten", "alpha", "unknown"],
    name: ["alpha", "unknown", "two", "ten"],
    "name-desc": ["ten", "two", "unknown", "alpha"],
    author: ["two", "alpha", "ten", "unknown"],
    type: ["alpha", "two", "ten", "unknown"]
  })) assert.deepEqual(visibleModules(records, { ...options, sort }).map(m => m.id), expected, sort);
  assert.deepEqual(records, before);
  assert.deepEqual(visibleModules(records, { ...options, query: "Модуль", sort: "name" }).map(m => m.id), ["two", "ten"]);
});

test("unknown dates stay last in both directions; equal names and dates have stable ID tiebreaks", () => {
  const unknown = { ...module, id: "unknown", updatedAt: "bad" };
  const older = { ...module, id: "z", updatedAt: "1969-12-31T00:00:00Z" };
  const tie = { ...older, id: "a" };
  const newer = { ...module, id: "newer", updatedAt: "1970-01-01T00:00:00Z" };
  assert.deepEqual(visibleModules([unknown, older, newer, tie], { ...options, sort: "oldest" }).map(m => m.id), ["a", "z", "newer", "unknown"]);
  assert.deepEqual(visibleModules([unknown, older, newer, tie], { ...options, sort: "updated" }).map(m => m.id), ["newer", "a", "z", "unknown"]);
  for (const sort of ["name", "name-desc"]) assert.deepEqual(visibleModules([older, tie], { ...options, sort }).map(m => m.id), ["a", "z"]);
});

test("missing or invalid saved sorting falls back to newest updates", () => {
  assert.equal(DEFAULT_SORT, "updated");
  for (const value of [null, undefined, "", "bogus", "__proto__"]) assert.equal(normalizeSort(value), DEFAULT_SORT);
  for (const value of ["updated", "oldest", "name", "name-desc", "author", "type"]) assert.equal(normalizeSort(value), value);
});

test("links only accept credential-free HTTPS", () => {
  for (const value of [undefined, "javascript:alert(1)", "http://example.com", "https://u:p@example.com", "https://example.com/#x"]) {
    assert.equal(safeUrl(value), "");
  }
  assert.equal(safeUrl("https://example.com/a"), "https://example.com/a");
});
