export function safeUrl(value) {
  if (typeof value !== "string") return "";
  try {
    const url = new URL(value);
    return url.protocol === "https:" && !url.username && !url.password && !url.hash ? url.href : "";
  } catch { return ""; }
}

export function validateCatalog(data) {
  if (data?.schemaVersion !== 1 || !Array.isArray(data.modules)) throw new Error("Invalid catalog schema");
  const ids = new Set();
  for (const module of data.modules) {
    if (!module || typeof module.id !== "string" || ids.has(module.id)
      || typeof module.name !== "string" || !["listed", "archived"].includes(module.status)
      || typeof module.archiveSha256 !== "string" || !/^[a-f0-9]{64}$/.test(module.archiveSha256)
      || /^0+$/.test(module.archiveSha256)
      || !safeUrl(module.downloadUrl) || !safeUrl(module.manifestUrl)
      || !Array.isArray(module.tags) || !module.tags.every((tag) => typeof tag === "string")
      || (module.compatibility && ["versions", "android"].some((key) => module.compatibility[key] !== undefined
        && (!Array.isArray(module.compatibility[key]) || !module.compatibility[key].every((v) => typeof v === "string"))))) {
      throw new Error("Invalid catalog module");
    }
    ids.add(module.id);
  }
  return data;
}

export const DEFAULT_SORT = "updated";
const sortModes = new Set(["updated", "oldest", "name", "name-desc", "author", "type"]);
const collator = new Intl.Collator("ru-RU", { numeric: true, sensitivity: "base" });

export function normalizeSort(value) {
  return sortModes.has(value) ? value : DEFAULT_SORT;
}

const compareName = (a, b) => collator.compare(a.name, b.name) || collator.compare(a.id, b.id);
const groupText = value => typeof value === "string" ? value.trim() : "";

function compareModules(a, b, sort) {
  if (sort === "name") return compareName(a, b);
  if (sort === "name-desc") return collator.compare(b.name, a.name) || collator.compare(a.id, b.id);
  if (sort === "author" || sort === "type") {
    const av = groupText(sort === "author" ? a.author?.name : a.type);
    const bv = groupText(sort === "author" ? b.author?.name : b.type);
    if (!av || !bv) return av ? -1 : bv ? 1 : compareName(a, b);
    return collator.compare(av, bv) || compareName(a, b);
  }
  const ad = Date.parse(a.updatedAt), bd = Date.parse(b.updatedAt);
  // Unknown dates stay last in either direction, including before the Unix epoch.
  if (!Number.isFinite(ad) || !Number.isFinite(bd)) {
    return Number.isFinite(ad) ? -1 : Number.isFinite(bd) ? 1 : compareName(a, b);
  }
  return (sort === "oldest" ? ad - bd : bd - ad) || compareName(a, b);
}

export const moduleAuthor = module => module.author?.name?.trim() || "Автор не указан";

export function visibleModules(modules, { query, selectedStatuses, selectedTypes, selectedAuthors = new Set(), sort }) {
  const terms = query.trim().toLocaleLowerCase("ru-RU").split(/\s+/).filter(Boolean);
  return modules.filter((module) => {
    const searchable = [module.name, module.summary, module.description, module.type, module.id,
      module.author?.name, ...module.tags, ...(module.compatibility?.versions || []),
      ...(module.compatibility?.android || [])].filter(Boolean).join(" ").toLocaleLowerCase("ru-RU");
    return selectedStatuses.has(module.status) && (!selectedTypes.size || selectedTypes.has(module.type || "Без типа"))
      && (!selectedAuthors.size || selectedAuthors.has(moduleAuthor(module)))
      && terms.every(term => searchable.includes(term));
  }).sort((a, b) => compareModules(a, b, normalizeSort(sort)));
}

export function filterFacets(modules, options) {
  const count = (records, key) => {
    const values = new Map();
    for (const module of records) {
      const value = key(module);
      values.set(value, (values.get(value) || 0) + 1);
    }
    return values;
  };
  return {
    statuses: count(visibleModules(modules, { ...options, selectedStatuses: new Set(["listed", "archived"]) }), m => m.status),
    types: count(visibleModules(modules, { ...options, selectedTypes: new Set() }), m => m.type || "Без типа"),
    authors: count(visibleModules(modules, { ...options, selectedAuthors: new Set() }), moduleAuthor)
  };
}
