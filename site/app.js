import { DEFAULT_SORT, filterFacets, moduleAuthor, normalizeSort, safeUrl, validateCatalog, visibleModules } from "./catalog-model.mjs";

(() => {
  "use strict";

  const state = {
    catalog: null,
    modules: [],
    query: "",
    selectedStatuses: new Set(["listed"]),
    selectedTypes: new Set(),
    selectedAuthors: new Set(),
    sort: DEFAULT_SORT
  };

  const $ = (s) => document.querySelector(s);
  const $$ = (s) => [...document.querySelectorAll(s)];
  const elements = {
    grid: $("#module-grid"),
    empty: $("#empty-state"),
    error: $("#load-error"),
    emptyTitle: $("#empty-title"),
    emptyDescription: $("#empty-description"),
    resultsSummary: $("#results-summary"),
    catalogCount: $("#catalog-count"),
    catalogCountLabel: $("#catalog-count-label"),
    statModules: $("#stat-modules"),
    search: $("#module-search"),
    clearSearch: $("#clear-search"),
    sort: $("#sort-modules"),
    reset: $("#reset-filters"),
    emptyReset: $("#empty-reset"),
    listedCount: $("#listed-count"),
    archivedCount: $("#archived-count"),
    catalogUpdated: $("#catalog-updated"),
    typeFilters: $("#type-filters"),
    authorFilters: $("#author-filters"),
    activeFilters: $("#active-filters"),
    activeFilterCount: $("#active-filter-count"),
    filtersApply: $("#filters-apply"),
    filters: $("#filters-panel"),
    mobileFilters: $("#mobile-filters"),
    navToggle: $("#nav-toggle"),
    nav: $("#main-nav"),
    themeToggle: $("#theme-toggle"),
    topbar: $("#topbar")
  };

  const icon = (name, cls = "icon") => {
    const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
    svg.setAttribute("class", cls);
    svg.setAttribute("aria-hidden", "true");
    const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
    use.setAttribute("href", `#i-${name}`);
    svg.append(use);
    return svg;
  };

  const text = (v, fallback = "") => typeof v === "string" && v.trim() ? v.trim() : fallback;

  function formatDate(value) {
    if (!value) return "дата не указана";
    const d = new Date(value);
    return Number.isNaN(d.getTime()) ? text(value) : new Intl.DateTimeFormat("ru-RU", { dateStyle: "medium" }).format(d);
  }
  function pluralize(n, one, few, many) {
    const m10 = n % 10, m100 = n % 100;
    if (m10 === 1 && m100 !== 11) return one;
    if (m10 >= 2 && m10 <= 4 && (m100 < 10 || m100 >= 20)) return few;
    return many;
  }

  // Theme
  function applyTheme(theme, persist = true) {
    const t = theme === "dark" ? "dark" : "light";
    document.documentElement.dataset.theme = t;
    const meta = document.querySelector('meta[name="theme-color"]');
    if (meta) meta.content = t === "dark" ? "#141218" : "#fef7ff";
    if (elements.themeToggle) {
      elements.themeToggle.setAttribute("aria-label", t === "dark" ? "Переключить на светлую тему" : "Переключить на тёмную тему");
    }
    if (persist) try { localStorage.setItem("tm-theme", t); } catch {}
  }
  function initTheme() {
    let t = "dark";
    try { t = localStorage.getItem("tm-theme") === "light" ? "light" : "dark"; } catch {}
    applyTheme(t, false);

  }

  // Nav / scroll
  function initNav() {
    const closeNav = () => {
      elements.nav?.classList.remove("open");
      elements.navToggle?.setAttribute("aria-expanded", "false");
      elements.navToggle?.querySelector("use")?.setAttribute("href", "#i-menu");
      document.body.classList.remove("nav-open");
    };
    elements.navToggle?.addEventListener("click", () => {
      const open = !elements.nav.classList.contains("open");
      elements.nav.classList.toggle("open", open);
      elements.navToggle.setAttribute("aria-expanded", String(open));
      elements.navToggle.querySelector("use")?.setAttribute("href", open ? "#i-close" : "#i-menu");
      document.body.classList.toggle("nav-open", open);
    });
    elements.nav?.addEventListener("click", (e) => { if (e.target.closest("a")) closeNav(); });
    document.addEventListener("click", (e) => {
      if (elements.nav?.classList.contains("open") && !e.target.closest(".main-nav") && !e.target.closest(".nav-toggle")) closeNav();
    });
    document.addEventListener("keydown", (event) => {
      if (event.key === "Escape" && elements.nav?.classList.contains("open")) {
        closeNav(); elements.navToggle.focus();
      }
    });
    window.addEventListener("resize", () => { if (window.innerWidth > 1024) closeNav(); });

    const onScroll = () => elements.topbar?.classList.toggle("scrolled", window.scrollY > 8);
    window.addEventListener("scroll", onScroll, { passive: true });
    onScroll();

    const sections = ["hero", "catalog", "process", "safety"].map((id) => document.getElementById(id)).filter(Boolean);
    const navLinks = $$(".nav-link[data-nav]");
    if ("IntersectionObserver" in window && sections.length) {
      const obs = new IntersectionObserver((entries) => {
        const visible = entries.filter((e) => e.isIntersecting).sort((a, b) => b.intersectionRatio - a.intersectionRatio)[0];
        if (!visible) return;
        navLinks.forEach((l) => l.classList.toggle("active", l.dataset.nav === visible.target.id));
      }, { rootMargin: "-20% 0px -70% 0px", threshold: [0, 0.2, 0.5] });
      sections.forEach((s) => obs.observe(s));
    }
  }

  // Reveal animations
  function initReveal() {
    const items = $$(".reveal");
    if (!("IntersectionObserver" in window) || matchMedia("(prefers-reduced-motion:reduce)").matches) {
      items.forEach((el) => el.classList.add("visible"));
      return;
    }
    const obs = new IntersectionObserver((entries) => {
      entries.forEach((e) => { if (e.isIntersecting) { e.target.classList.add("visible"); obs.unobserve(e.target); } });
    }, { threshold: 0, rootMargin: "0px 0px -24px 0px" });
    items.forEach((el, i) => { el.classList.add("reveal-pending"); el.style.transitionDelay = `${Math.min(i % 4, 3) * 60}ms`; obs.observe(el); });
  }

  // Catalog
  function getVisibleModules() {
    return visibleModules(state.modules, state);
  }

  function statusLabel(s) {
    return { listed: "Доступно", archived: "Архив" }[s] || "Статус не указан";
  }

  function makeTag(textVal, cls = "module-tag") {
    const s = document.createElement("span");
    s.className = cls;
    s.textContent = textVal;
    return s;
  }

  function createCard(module) {
    const article = document.createElement("article");
    article.className = "module-card";

    const top = document.createElement("div");
    top.className = "module-card-top";
    const mIcon = document.createElement("div");
    mIcon.className = "module-icon";
    mIcon.append(icon("package"));
    top.append(mIcon);
    article.append(top);

    const content = document.createElement("div");
    content.className = "module-content";
    const heading = document.createElement("div");
    heading.className = "module-heading";
    const h3 = document.createElement("h3");
    h3.textContent = text(module.name, "Без названия");
    heading.append(h3, makeTag(statusLabel(module.status), `status-badge ${module.status}`));
    content.append(heading);
    article.append(content);

    const summary = document.createElement("p");
    summary.className = "module-summary";
    summary.textContent = text(module.summary, text(module.description, "Описание отсутствует."));
    content.append(summary);

    const details = document.createElement("ul");
    details.className = "module-details";
    if (module.author?.name) {
      const li = document.createElement("li"); li.textContent = `Автор: ${module.author.name}`; details.append(li);
    }
    if (module.version) {
      const li = document.createElement("li"); li.append(icon("tag"), document.createTextNode(` v${module.version}`)); details.append(li);
    }
    const compat = [...(module.compatibility?.android || []), ...(module.compatibility?.versions || [])];
    if (compat.length) {
      const li = document.createElement("li"); li.textContent = `Совместимость: ${compat.slice(0, 2).join(" · ")}`; details.append(li);
    }
    if (details.children.length) content.append(details);

    if (module.archiveSha256) {
      const hash = document.createElement("ul");
      hash.className = "module-details module-hash";
      const li = document.createElement("li");
      const code = document.createElement("code");
      code.textContent = `SHA-256: ${module.archiveSha256}`;
      code.title = module.archiveSha256;
      li.append(code);
      hash.append(li);
      content.append(hash);
    }

    const tags = document.createElement("div");
    tags.className = "module-tags";
    [module.type, ...(module.tags || [])].filter(Boolean).slice(0, 4).forEach((t) => tags.append(makeTag(t)));
    if (tags.children.length) content.append(tags);

    const meta = document.createElement("div");
    meta.className = "module-meta";
    const id = document.createElement("span");
    id.className = "module-id";
    id.textContent = text(module.id, "id не указан");
    id.title = text(module.id, "");
    const updated = document.createElement("strong");
    updated.textContent = formatDate(module.updatedAt);
    meta.append(id, updated);
    content.append(meta);

    const actions = document.createElement("div");
    actions.className = "module-actions";
    const dl = safeUrl(module.downloadUrl);
    if (dl && module.status === "listed") {
      const a = document.createElement("a");
      a.className = "btn btn-filled btn-sm";
      a.href = dl; a.target = "_blank"; a.rel = "noopener noreferrer";
      a.append(icon("download"), document.createTextNode(" Скачать"));
      actions.append(a);
    }
    const repo = safeUrl(module.repository);
    if (repo) {
      const a = document.createElement("a");
      a.className = "btn btn-outlined btn-sm";
      a.href = repo; a.target = "_blank"; a.rel = "noopener noreferrer";
      a.append(icon("external"), document.createTextNode(" Исходники"));
      actions.append(a);
    }
    const manifest = safeUrl(module.manifestUrl);
    if (manifest) {
      const a = document.createElement("a");
      a.className = "btn btn-text btn-sm";
      a.href = manifest; a.target = "_blank"; a.rel = "noopener noreferrer";
      a.append(icon("code"), document.createTextNode(" Descriptor"));
      actions.append(a);
    }
    if (actions.children.length) article.append(actions);

    return article;
  }

  async function loadCatalog() {
    try {
      const resp = await fetch("data/catalog.json", { headers: { Accept: "application/json" } });
      if (!resp.ok) throw new Error(`HTTP ${resp.status}`);
      const data = validateCatalog(await resp.json());
      state.catalog = data;
      state.modules = data.modules.map((m) => ({ ...m, status: m.status || "listed" }));
      elements.catalogCount.textContent = state.modules.length;
      if (elements.statModules) elements.statModules.textContent = state.modules.length;
      elements.catalogCountLabel.textContent = pluralize(state.modules.length, "модуль", "модуля", "модулей");
      elements.catalogUpdated.textContent = data.generatedAt ? `Индекс обновлён ${formatDate(data.generatedAt)}` : "Индекс ещё не публиковался";
      renderTypes();
      render();
    } catch (e) {
      elements.grid.replaceChildren();
      elements.grid.setAttribute("aria-busy", "false");
      elements.empty.hidden = true;
      elements.error.hidden = false;
      elements.resultsSummary.textContent = "Каталог недоступен";
      elements.catalogCount.textContent = "—";
      elements.statModules.textContent = "—";
      elements.catalogCountLabel.textContent = "нет данных";
      elements.catalogUpdated.textContent = "Индекс недоступен";
      console.warn("Catalog load error:", e);
    }
  }

  function renderTypes() {
    if (!state.catalog) return;
    const types = state.catalog.categories || [...new Set(state.modules.map(m => m.type || "Без типа"))]
      .sort((a,b) => a.localeCompare(b, "ru-RU")).map(label => ({ label }));
    renderFilterOptions(elements.typeFilters, types, "type", state.selectedTypes);
    const authors = [...new Set(state.modules.map(moduleAuthor))].sort((a,b) => a.localeCompare(b, "ru-RU"));
    renderFilterOptions(elements.authorFilters, authors.map(label => ({ label })), "author", state.selectedAuthors);
  }

  function renderFilterOptions(container, options, name, selected) {
    container.replaceChildren();
    for (const option of options) {
      const label = document.createElement("label");
      label.className = "filter-option";
      if (option.description) label.title = option.description;
      const input = document.createElement("input");
      input.type = "checkbox"; input.name = name; input.value = option.label; input.checked = selected.has(option.label);
      input.addEventListener("change", () => { if (input.checked) selected.add(option.label); else selected.delete(option.label); render(); });
      const mark = document.createElement("span"); mark.className = "checkmark";
      const textLabel = document.createElement("span"); textLabel.className = "filter-option-label"; textLabel.textContent = option.label;
      const count = document.createElement("small"); count.textContent = "0"; count.setAttribute("aria-hidden", "true");
      label.append(input, mark, textLabel, count);
      container.append(label);
    }
    if (!options.length) {
      const p = document.createElement("p"); p.className = "filter-muted"; p.textContent = "В каталоге пока нет записей"; container.append(p);
    }
  }

  function renderActiveFilters() {
    const chips = [];
    if (state.query.trim()) chips.push([`Поиск: ${state.query.trim()}`, () => { state.query = ""; elements.search.value = ""; }]);
    for (const type of state.selectedTypes) chips.push([type, () => state.selectedTypes.delete(type)]);
    for (const author of state.selectedAuthors) chips.push([`Автор: ${author}`, () => state.selectedAuthors.delete(author)]);
    if (state.selectedStatuses.has("archived")) chips.push(["Архив", () => state.selectedStatuses.delete("archived")]);
    if (!state.selectedStatuses.has("listed")) chips.push(["Доступные скрыты", () => state.selectedStatuses.add("listed")]);
    elements.activeFilters.replaceChildren(...chips.map(([label, remove]) => {
      const button = document.createElement("button"); button.type = "button"; button.className = "filter-chip";
      button.append(document.createTextNode(label), icon("close"));
      button.setAttribute("aria-label", `Убрать фильтр: ${label}`);
      button.addEventListener("click", () => {
        remove();
        for (const input of elements.filters.querySelectorAll("input[name=type],input[name=author]")) {
          input.checked = (input.name === "type" ? state.selectedTypes : state.selectedAuthors).has(input.value);
        }
        $$("input[name=status]").forEach(input => { input.checked = state.selectedStatuses.has(input.value); });
        render(); elements.search.focus({ preventScroll: true });
      });
      return button;
    }));
    elements.activeFilters.hidden = chips.length === 0;
    elements.activeFilterCount.hidden = chips.length === 0;
    elements.activeFilterCount.textContent = chips.length;
  }

  function render() {
    if (!state.catalog) return;
    const visible = getVisibleModules();
    elements.grid.replaceChildren(...visible.map((module) => createCard(module)));
    elements.grid.setAttribute("aria-busy", "false");
    elements.empty.hidden = visible.length !== 0;
    elements.error.hidden = true;
    if (visible.length === 0) {
      const hasFilters = state.query || state.selectedTypes.size || state.selectedAuthors.size || state.selectedStatuses.size !== 1 || !state.selectedStatuses.has("listed");
      elements.emptyTitle.textContent = hasFilters ? "Ничего не нашли" : "Каталог пока пуст";
       elements.emptyDescription.textContent = hasFilters ? "Попробуйте изменить запрос или снять один из фильтров." : "Модули появятся здесь после добавления реальных пакетов в официальный репозиторий.";
    }
    const total = state.modules.length;
    elements.resultsSummary.textContent = visible.length ? `${visible.length} ${pluralize(visible.length, "запись", "записи", "записей")} из ${total}` : "Нет подходящих записей";
    elements.catalogCount.textContent = total;
    elements.catalogCountLabel.textContent = pluralize(total, "модуль", "модуля", "модулей");
    elements.clearSearch.hidden = !state.query;
    updateCounts();
    renderActiveFilters();
    elements.filtersApply.textContent = `Показать ${visible.length} ${pluralize(visible.length, "модуль", "модуля", "модулей")}`;
  }

  function updateCounts() {
    const facets = filterFacets(state.modules, state);
    elements.listedCount.textContent = String(facets.statuses.get("listed") || 0);
    elements.archivedCount.textContent = String(facets.statuses.get("archived") || 0);
    for (const input of elements.filters.querySelectorAll("input")) {
      const counts = input.name === "status" ? facets.statuses : input.name === "type" ? facets.types : facets.authors;
      const count = counts.get(input.value) || 0;
      const label = input.closest("label");
      label.querySelector("small").textContent = count;
      input.disabled = count === 0 && !input.checked;
      label.classList.toggle("is-disabled", input.disabled);
    }
  }

  function resetFilters() {
    state.query = ""; elements.search.value = "";
    state.selectedStatuses = new Set(["listed"]);
    state.selectedTypes.clear();
    state.selectedAuthors.clear();
    $$("input[name='status']").forEach((inp) => { inp.checked = inp.value === "listed"; });
    renderTypes();
    render();
  }

  // Controls
  function wireControls() {
    try { state.sort = normalizeSort(localStorage.getItem("tm-sort")); } catch {}
    elements.sort.value = state.sort;
    elements.search.addEventListener("input", () => { state.query = elements.search.value; render(); });
    elements.clearSearch.addEventListener("click", () => { elements.search.value = ""; state.query = ""; render(); elements.search.focus(); });
    elements.sort.addEventListener("change", () => {
      state.sort = normalizeSort(elements.sort.value);
      elements.sort.value = state.sort;
      try { localStorage.setItem("tm-sort", state.sort); } catch {}
      render();
    });
    elements.reset.addEventListener("click", resetFilters);
    elements.emptyReset.addEventListener("click", resetFilters);
    elements.mobileFilters.addEventListener("click", () => {
      elements.filters.classList.add("open"); document.body.classList.add("nav-open");
      elements.filters.setAttribute("role", "dialog"); elements.filters.setAttribute("aria-modal", "true");
      elements.mobileFilters.setAttribute("aria-expanded", "true");
      document.getElementById("filters-overlay")?.classList.add("open");
      document.getElementById("filters-close").focus();
    });
    $$("input[name='status']").forEach((inp) => inp.addEventListener("change", () => { if (inp.checked) state.selectedStatuses.add(inp.value); else state.selectedStatuses.delete(inp.value); render(); }));

    // Theme + nav already done above

    // Scroll spy
    const closeFilters = () => {
      const wasOpen = elements.filters.classList.contains("open");
      elements.filters.classList.remove("open");
      elements.filters.removeAttribute("role"); elements.filters.removeAttribute("aria-modal");
      elements.mobileFilters.setAttribute("aria-expanded", "false");
      if (!elements.nav.classList.contains("open")) document.body.classList.remove("nav-open");
      document.getElementById("filters-overlay")?.classList.remove("open");
      if (wasOpen && window.innerWidth <= 1024) elements.mobileFilters.focus();
    };
    window.addEventListener("resize", closeFilters);
    document.getElementById("filters-overlay")?.addEventListener("click", closeFilters);
    document.getElementById("filters-close")?.addEventListener("click", closeFilters);
    elements.filtersApply.addEventListener("click", closeFilters);
    document.addEventListener("keydown", (event) => {
      if (!elements.filters.classList.contains("open")) return;
      if (event.key === "Escape") { event.preventDefault(); closeFilters(); }
      if (event.key === "Tab") {
        const controls = [...elements.filters.querySelectorAll("button:not(:disabled), input:not(:disabled)")];
        const first = controls[0], last = controls.at(-1);
        if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus(); }
        else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus(); }
      }
    });

    elements.themeToggle?.addEventListener("click", () => {
      applyTheme(document.documentElement.dataset.theme === "dark" ? "light" : "dark");
    });
  }

  // Initialize
  initTheme();
  initNav();
  initReveal();
  wireControls();
  loadCatalog();
})();
