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

export function visibleModules(modules, { query, selectedStatuses, selectedTypes, sort }) {
  const q = query.trim().toLocaleLowerCase("ru-RU");
  return modules.filter((module) => {
    const searchable = [module.name, module.summary, module.description, module.type, module.id,
      module.author?.name, ...module.tags, ...(module.compatibility?.versions || []),
      ...(module.compatibility?.android || [])].filter(Boolean).join(" ").toLocaleLowerCase("ru-RU");
    return selectedStatuses.has(module.status) && (!selectedTypes.size || selectedTypes.has(module.type || "Без типа"))
      && (!q || searchable.includes(q));
  }).sort((a, b) => sort === "updated"
    ? (Date.parse(b.updatedAt) || 0) - (Date.parse(a.updatedAt) || 0)
    : a.name.localeCompare(b.name, "ru-RU"));
}
