const $ = (s) => document.querySelector(s);
const paths = {
  overview:
    '<rect x="3" y="3" width="7" height="7" rx="1.5"/><rect x="14" y="3" width="7" height="7" rx="1.5"/><rect x="3" y="14" width="7" height="7" rx="1.5"/><rect x="14" y="14" width="7" height="7" rx="1.5"/>',
  releases:
    '<path d="M12 3v12m-4-4 4 4 4-4M4 16v4a1 1 0 0 0 1 1h14a1 1 0 0 0 1-1v-4"/>',
  installs:
    '<rect x="6" y="2" width="12" height="20" rx="2"/><path d="M10 18h4"/>',
  server:
    '<rect x="3" y="3" width="18" height="7" rx="2"/><rect x="3" y="14" width="18" height="7" rx="2"/><path d="M7 6.5h.01M7 17.5h.01M16 6.5h1M16 17.5h1"/>',
  audit: '<path d="M8 3h8l4 4v14H4V3h4zm8 0v5h4M8 12h8M8 16h6"/>',
  refresh:
    '<path d="M20 7v5h-5M4 17v-5h5M6.5 6.5a8 8 0 0 1 13 2M4.5 15.5a8 8 0 0 0 13 2"/>',
  shield: '<path d="m12 3 8 3v6c0 5-8 9-8 9S4 17 4 12V6l8-3zm-4 9 3 3 5-6"/>',
  arrow: '<path d="M5 12h14m-5-5 5 5-5 5"/>',
  logout: '<path d="M10 4H4v16h6m0-8h11m-4-4 4 4-4 4"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  check: '<path d="m5 12 4 4L19 6"/>',
  info: '<circle cx="12" cy="12" r="9"/><path d="M12 11v6m0-10h.01"/>',
};
const icon = (id) =>
  `<svg class="icon" viewBox="0 0 24 24" aria-hidden="true">${paths[id] || paths.info}</svg>`;
const esc = (s) =>
  String(s ?? "").replace(
    /[&<>"']/g,
    (c) =>
      ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" })[
        c
      ],
  );
const num = (n) => Number(n || 0).toLocaleString("ru-RU");
const date = (n) =>
  new Date(n).toLocaleString("ru-RU", {
    day: "2-digit",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
  });
const bytes = (n) =>
  n > 1e9 ? `${(n / 1e9).toFixed(1)} ГБ` : `${(n / 1e6).toFixed(1)} МБ`;
const labels = {
  overview: "Обзор",
  releases: "Обновления",
  installs: "Установки",
  server: "Сервер",
  audit: "Журнал",
};
const statuses = {
  draft: "Черновик",
  published: "Опубликован",
  revoked: "Отозван",
  healthy: "Работает",
  rollback: "Откат",
  disabled: "Выключен",
};
const badge = (s) =>
  `<span class="badge ${esc(s)}">${esc(statuses[s] || s)}</span>`;
let state = {
  page: "overview",
  days: 7,
  channel: "all",
  csrf: "",
  data: null,
  server: null,
  busy: false,
  search: "",
  chartMetric: "active",
};
let toastTimer,
  generation = 0,
  loadAgain = false;
function toast(message) {
  $("#toast").textContent = message;
  $("#toast").classList.add("show");
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => $("#toast").classList.remove("show"), 5500);
}
async function api(path, options = {}) {
  const headers = { ...options.headers };
  if (
    options.body &&
    typeof options.body !== "string" &&
    !(options.body instanceof Blob)
  )
    options.body = JSON.stringify(options.body);
  if (options.body && typeof options.body === "string")
    headers["Content-Type"] = "application/json";
  if (options.method && options.method !== "GET")
    headers["X-CSRF-Token"] = state.csrf;
  const res = await fetch(path, {
    ...options,
    headers,
    credentials: "same-origin",
    signal: AbortSignal.timeout(30000),
  });
  const data = await res.json();
  if (!res.ok) {
    if (res.status === 401 && path !== "/api/login")
      login("Сессия истекла. Войдите снова.");
    throw new Error(data.error || `Ошибка ${res.status}`);
  }
  return data;
}
function login(message = "") {
  generation++;
  state.csrf = "";
  state.data = null;
  $("#app").innerHTML =
    `<main class="login"><section class="login-card"><div class="brand"><img src="/fox.svg" alt=""><span>FoxTok<small>Control center</small></span></div><div class="eyebrow">Рабочее пространство</div><h1>Управление FoxTok</h1><p>Релизы, совместимость и состояние продукта в одном месте.</p><form id="login-form"><label>Пароль администратора<input type="password" name="password" autocomplete="current-password" required autofocus maxlength="256"></label><div id="login-error" role="alert">${message ? `<div class="error-banner">${esc(message)}</div>` : ""}</div><button class="primary" type="submit">Войти в панель ${icon("arrow")}</button></form><footer>${icon("shield")} Доступ только для администраторов.<br>Аналитика пользователей — исключительно с согласия.</footer></section></main>`;
  $("#login-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const button = e.currentTarget.querySelector("button");
    button.disabled = true;
    try {
      state.csrf = (
        await api("/api/login", {
          method: "POST",
          body: { password: new FormData(e.currentTarget).get("password") },
        })
      ).csrf;
      shell();
      await load();
    } catch (err) {
      $("#login-error").innerHTML =
        `<div class="error-banner">${esc(err.message)}</div>`;
      button.disabled = false;
    }
  });
}
function shell() {
  const nav = Object.keys(labels)
    .map(
      (k) =>
        `<button data-page="${k}" ${k === state.page ? 'class="active" aria-current="page"' : ""}>${icon(k)}${labels[k]}</button>`,
    )
    .join("");
  $("#app").innerHTML =
    `<div class="shell"><aside class="sidebar"><div class="brand"><img src="/fox.svg" alt=""><span>FoxTok<small>Control center</small></span></div><div class="nav-label">Рабочее пространство</div><nav aria-label="Основная навигация">${nav}</nav><div class="side-bottom"><div class="connection"><i class="dot"></i> Подключение защищено сессией</div><p>FoxTok Engine · 0.1<br>Независимые обновления правил</p></div></aside><div class="workspace"><header class="topbar"><div class="context">Рабочее пространство <span>/</span> <b id="breadcrumb">${labels[state.page]}</b></div><div class="mobile-brand"><img src="/fox.svg" alt="">FoxTok</div><div class="tools"><time id="sync-time">Подключение…</time><button id="refresh" class="ghost" aria-label="Обновить данные">${icon("refresh")}Обновить</button><span class="avatar" aria-label="Администратор">A</span><button id="logout" class="ghost" aria-label="Выйти">${icon("logout")}</button></div></header><main class="content" id="content"><div class="loading" role="status">Загрузка данных…</div></main></div><nav class="mobile-nav" aria-label="Мобильная навигация">${nav}</nav></div>`;
  document
    .querySelectorAll("[data-page]")
    .forEach((el) =>
      el.addEventListener("click", () => navigate(el.dataset.page)),
    );
  $("#refresh").addEventListener("click", load);
  $("#logout").addEventListener("click", async () => {
    try {
      await api("/api/admin/logout", { method: "POST" });
      login();
    } catch (e) {
      toast(e.message);
    }
  });
}
async function load() {
  if (!state.csrf) return;
  if (state.busy) {
    loadAgain = true;
    return;
  }
  state.busy = true;
  const current = ++generation;
  $("#refresh").disabled = true;
  try {
    const [data, server] = await Promise.all([
      api(`/api/admin/overview?days=${state.days}&channel=${state.channel}`),
      api("/api/admin/server"),
    ]);
    if (current !== generation) return;
    state.data = data;
    state.server = server;
    render();
    $("#sync-time").textContent =
      `Обновлено ${new Date().toLocaleTimeString("ru-RU", { hour: "2-digit", minute: "2-digit" })}`;
  } catch (e) {
    if (current === generation && $("#content"))
      $("#content").innerHTML =
        `<div class="error-banner" role="alert">${esc(e.message)} <button id="retry">Повторить</button></div>`;
    $("#retry")?.addEventListener("click", load);
  } finally {
    state.busy = false;
    if ($("#refresh")) $("#refresh").disabled = false;
    if (loadAgain) {
      loadAgain = false;
      await load();
    }
  }
}
function navigate(page) {
  state.page = page;
  state.search = "";
  $("#breadcrumb").textContent = labels[page];
  document.querySelectorAll("[data-page]").forEach((el) => {
    el.classList.toggle("active", el.dataset.page === page);
    if (el.dataset.page === page) el.setAttribute("aria-current", "page");
    else el.removeAttribute("aria-current");
  });
  render();
  window.scrollTo({ top: 0, behavior: "instant" });
}
const empty = (type, title, text, action = "") =>
  `<div class="empty">${icon(type)}<h3>${title}</h3><p>${text}</p>${action}</div>`;
const filterControls = () =>
  `<div class="filters"><label>Период<select id="days" aria-label="Период"><option value="7" ${state.days === 7 ? "selected" : ""}>Последние 7 дней</option><option value="30" ${state.days === 30 ? "selected" : ""}>Последние 30 дней</option><option value="90" ${state.days === 90 ? "selected" : ""}>Последние 90 дней</option></select></label><label>Канал<select id="channel" aria-label="Канал"><option value="all" ${state.channel === "all" ? "selected" : ""}>Все каналы</option><option value="stable" ${state.channel === "stable" ? "selected" : ""}>Stable</option><option value="beta" ${state.channel === "beta" ? "selected" : ""}>Beta</option></select></label></div>`;
const heading = (title, description, controls = "") =>
  `<div class="page-heading"><div><div class="eyebrow">${state.page === "overview" ? "Состояние продукта" : "Рабочее пространство"}</div><h1>${title}</h1><p>${description}</p></div>${controls}</div>`;
function chart() {
  const usage = state.chartMetric === "usage";
  const value = (r) => usage ? (r.usageMs || 0) / 60000 : r.active;
  const rows = new Map(state.data.series.map((r) => [r.day, r]));
  const points = [];
  for (let i = state.days - 1; i >= 0; i--) {
    const d = new Date(Date.now() - i * 86400000).toISOString().slice(0, 10);
    points.push({ day: d, active: 0, rollbacks: 0, ...rows.get(d) });
  }
  const width = window.innerWidth <= 700 ? 334 : 888;
  const max = Math.max(4, ...points.map(value));
  const y = (n) => 184 - (n / max) * 156;
  const x = (i) => 30 + (i / (points.length - 1)) * (width - 52);
  const line = points
    .map(
      (r, i) => `${i ? "L" : "M"}${x(i).toFixed(1)},${y(value(r)).toFixed(1)}`,
    )
    .join(" ");
  const grid = [0, 0.25, 0.5, 0.75, 1]
    .map(
      (r) =>
        `<line class="grid" x1="30" x2="${width - 22}" y1="${y(max * r)}" y2="${y(max * r)}"/><text x="20" y="${y(max * r) + 4}" text-anchor="end">${Math.round(max * r)}</text>`,
    )
    .join("");
  const marks = [
    0,
    Math.floor((points.length - 1) / 3),
    Math.floor(((points.length - 1) * 2) / 3),
    points.length - 1,
  ]
    .map(
      (i) =>
        `<text x="${x(i)}" y="219" text-anchor="middle">${new Date(points[i].day + "T12:00:00Z").toLocaleDateString("ru-RU", { day: "numeric", month: "short", timeZone: "UTC" })}</text>`,
    )
    .join("");
  return `<section class="panel"><div class="panel-heading"><div><h2>${usage ? "Время использования" : "Активные установки"}</h2><p>${usage ? "Только отдельное согласие на время использования" : "Уникальные установки с добровольной аналитикой"} · UTC</p></div><label class="chart-select">Показатель<select id="chart-metric" aria-label="Показатель графика"><option value="active" ${usage ? "" : "selected"}>Установки</option><option value="usage" ${usage ? "selected" : ""}>Минуты</option></select></label></div><div class="chart-wrap"><svg class="chart" viewBox="0 0 ${width} 232" role="img" aria-label="${usage ? "Время использования" : "Активные установки"} по дням">${grid}<path class="area" d="${line} L${width - 22},184 L30,184 Z"/><path class="line" d="${line}"/>${points.map((r, i) => {
    const detail = `${r.day} · ${r.active} установок · ${r.rollbacks} откатов · ${num(Math.round((r.usageMs || 0) / 60000))} мин`;
    return `<circle class="chart-point" tabindex="0" role="img" aria-label="${esc(detail)}" data-tooltip="${esc(detail)}" cx="${x(i)}" cy="${y(value(r))}" r="${state.days > 30 ? 2 : 3.5}"/>`;
  }).join("")}${marks}</svg>${points.some((r) => value(r) > 0) ? "" : '<div class="chart-empty">Пока нет данных<br>Первые события появятся после согласия пользователей</div>'}<div class="chart-tooltip" id="chart-tooltip">Наведите на точку для подробностей</div></div></section>`;
}

function activityMetrics() {
  const m = state.data.metrics;
  const rows = [["DAU", m.dau, "Сегодня · UTC"], ["WAU", m.wau, "7 календарных дней · UTC"],
    ["MAU", m.mau, "30 календарных дней · UTC"], ["Сейчас онлайн", m.online, "Открыто приложение · связь ≤ 2 мин"]];
  return `<div class="metrics">${rows.map(([title, n, note]) => `<div class="metric"><div class="metric-label">${esc(title)}</div><div class="metric-value">${num(n)}</div><div class="metric-note">${esc(note)}</div></div>`).join("")}</div><div class="usage-summary"><span>Время использования за период: <strong>${num(Math.floor(m.usageMs / 3600000))} ч ${num(Math.floor(m.usageMs / 60000) % 60)} мин</strong></span><span>Активность, онлайн и время — только при отдельном согласии.</span></div>`;
}

function versionDistribution() {
  const rows = state.data.versions;
  return `<section class="panel version-distribution"><div class="panel-heading"><h2>Распределение версий</h2></div>${rows.length ? `<div class="table-scroll"><table><thead><tr><th>Движок</th><th>Ядро TikTok</th><th>Установки</th><th>Доля</th></tr></thead><tbody>${rows.map((r) => `<tr><td>${r.engine}</td><td>${r.core}</td><td>${num(r.installs)}</td><td>${(r.installs / Math.max(1, state.data.counts.total) * 100).toFixed(1)}%</td></tr>`).join("")}</tbody></table></div>` : empty("installs", "Версий пока нет", "Распределение появится после согласия пользователей.")}</section>`;
}

function serverErrors() {
  const rows = state.data.serverErrors;
  return `<section class="panel version-distribution"><div class="panel-heading"><div><h2>Ошибки сервера</h2><p>Сводка за 30 дней · без адресов, содержимого запросов и токенов</p></div></div>${rows.length ? `<div class="table-scroll"><table><thead><tr><th>Тип</th><th>Компонент</th><th>Количество</th><th>Последняя ошибка</th></tr></thead><tbody>${rows.map((r) => `<tr><td>${esc(r.code)}</td><td>${esc(r.route)}</td><td>${num(r.count)}</td><td>${date(r.lastSeen)}</td></tr>`).join("")}</tbody></table></div>` : empty("shield", "Ошибок не зарегистрировано", "Непредвиденные ошибки API появятся здесь автоматически.")}</section>`;
}
function serverSummary() {
  const s = state.server;
  return `<div class="server-summary"><div class="server-row"><span>API обновлений</span><b class="badge healthy">Доступен</b></div><div class="server-row"><span>Время работы</span><b>${Math.floor(s.uptime / 3600)} ч ${Math.floor(s.uptime / 60) % 60} мин</b></div><div class="server-row stack"><div class="meter-heading"><span>Память сервера</span><b>${bytes(s.memory.used)} / ${bytes(s.memory.total)}</b></div><meter min="0" max="${s.memory.total}" value="${s.memory.used}"></meter></div><div class="server-row"><span>Свободно на диске</span><b>${bytes(s.disk.free)}</b></div><div class="server-row"><span>База данных</span><b>${bytes(s.databaseBytes)}</b></div></div>`;
}
function releaseTable(rows, compact = false) {
  if (!rows.length)
    return empty(
      "releases",
      "Релизы ещё не опубликованы",
      "Импортируйте подписанный пакет. Перед публикацией сервер проверит подпись и совместимость.",
      compact ? "<button data-import>Импортировать пакет</button>" : "",
    );
  return `<div class="table-scroll"><table><thead><tr><th>Релиз</th><th>Канал</th><th>Состояние</th>${compact ? "" : "<th>Совместимость</th><th>Охват</th><th>Действия</th>"}</tr></thead><tbody>${rows.map((r) => `<tr><td><strong>${esc(r.id)}</strong><span class="sub">${r.kind === "rules" ? "Правила" : "Движок"} · №${r.sequence}</span></td><td><span class="badge">${esc(r.channel)}</span></td><td>${badge(r.state)}</td>${compact ? "" : `<td class="mono">Engine ${r.manifest.engineMin}–${r.manifest.engineMax}<span class="sub">TikTok ${r.manifest.core.versionCode}</span></td><td>${r.rollout}%</td><td><div class="actions"><button data-detail="${esc(r.id)}">Подробнее</button>${r.state === "draft" ? `<button data-publish="${esc(r.id)}">Опубликовать</button>${r.kind === "engine" ? `<button data-artifact="${esc(r.id)}">Загрузить APK</button>` : ""}` : r.state === "published" ? `<button class="danger" data-revoke="${esc(r.id)}">Отозвать</button>` : ""}</div></td>`}</tr>`).join("")}</tbody></table></div>`;
}
function render() {
  if (!state.data || !$("#content")) return;
  const d = state.data;
  let html = "";
  if (state.page === "overview") {
    html =
      heading(
        "Обзор",
        "Совместимость, обновления и здоровье FoxTok.",
        filterControls(),
      ) +
      `<div class="metrics"><div class="metric"><div class="metric-label">${icon("installs")}Активные установки</div><div class="metric-value">${num(d.counts.total)}</div><div class="metric-note">За выбранный период</div></div><div class="metric"><div class="metric-label">${icon("shield")}Без отката</div><div class="metric-value">${d.counts.total ? (((d.counts.total - d.counts.rollbacks) / d.counts.total) * 100).toFixed(1) + "%" : "—"}</div><div class="metric-note">По последнему состоянию</div></div><div class="metric"><div class="metric-label">${icon("releases")}Опубликовано</div><div class="metric-value">${num(d.releases.filter((r) => r.state === "published" && (state.channel === "all" || r.channel === state.channel)).length)}</div><div class="metric-note">Правила и движок</div></div><div class="metric"><div class="metric-label">${icon("server")}Версии движка</div><div class="metric-value">${num(d.counts.versions)}</div><div class="metric-note">Среди активных установок</div></div></div>` +
      activityMetrics() + chart() + versionDistribution() +
      `<div class="grid-bottom"><section class="panel"><div class="panel-heading"><div><h2>Последние обновления</h2><p>Подписанные пакеты FoxTok</p></div><button data-go="releases" class="ghost">Все релизы ${icon("arrow")}</button></div>${releaseTable(d.releases.slice(0, 4), true)}</section><section class="panel"><div class="panel-heading"><h2>Состояние сервера</h2><button data-go="server" class="ghost" aria-label="Подробнее о сервере">${icon("arrow")}</button></div>${serverSummary()}</section></div>`;
  } else if (state.page === "releases") {
    html =
      heading(
        "Обновления",
        "Независимые релизы правил и исполняемого движка.",
        '<button class="primary" data-import>' +
          icon("plus") +
          "Импортировать пакет</button>",
      ) +
      `<div class="notice">${icon("shield")}<p><strong>Ключ подписи хранится вне сервера.</strong><br>Публикуются только пакеты с доверенной подписью. Отзыв блокирует выдачу релиза; уже установленные правила откатываются локальной защитой или заменяются новым подписанным пакетом.</p></div><section class="panel">${releaseTable(d.releases)}</section>`;
  } else if (state.page === "installs") {
    html =
      heading(
        "Установки",
        "Только пользователи, давшие согласие на аналитику.",
        filterControls(),
      ) +
      `<div class="toolbar"><input id="search" type="search" placeholder="Поиск по ID или версии" aria-label="Поиск установок" value="${esc(state.search)}"><span class="muted">До 500 последних установок · хранение 90 дней</span></div><section class="panel" id="install-table">${installsTable()}</section>`;
  } else if (state.page === "server") {
    html =
      heading("Сервер", "Текущее состояние backend и хранилища обновлений.") +
      `<div class="detail-grid"><section class="panel"><div class="panel-heading"><h2>Ресурсы</h2>${badge("healthy")}</div>${serverSummary()}</section><section class="panel"><div class="panel-heading"><h2>Среда выполнения</h2></div><div class="server-summary"><div class="server-row"><span>Node.js</span><b>${esc(state.server.node)}</b></div><div class="server-row"><span>Память процесса</span><b>${bytes(state.server.memory.process)}</b></div><div class="server-row"><span>Загрузка за 1 / 5 / 15 мин</span><b>${state.server.load.map((n) => n.toFixed(2)).join(" / ")}</b></div><div class="server-row"><span>Время сервера</span><b>${date(state.server.now)}</b></div><div class="server-row"><span>Срок хранения аналитики</span><b>90 дней</b></div></div></section><section class="panel privacy"><h2>Приватность по умолчанию</h2><p>Обновления работают без аналитики. Сервер не сохраняет IP-адреса или содержимое TikTok.</p><ul><li>Случайный ID установки, отдельный токен удаления.</li><li>Версии движка, правил, Android и ядра TikTok.</li><li>Канал обновлений и состояние защиты.</li><li>При отзыве согласия данные и события удаляются.</li></ul></section><section class="panel privacy"><h2>Безопасность обновлений</h2><p>ECDSA P-256 / SHA-256. Подписываются исходные байты манифеста, проверяются сроки, последовательность и точное ядро.</p><p>APK движка имеет отдельный SHA-256 и отпечаток сертификата. Новые правила проходят пробный запуск; повторный сбой возвращает последнюю рабочую версию.</p></section></div>`;
  } else if (state.page === "audit") {
    const names = {
      "release.import": "Импорт пакета",
      "release.publish": "Публикация",
      "release.revoke": "Отзыв релиза",
      "artifact.upload": "Загрузка APK",
    };
    html =
      heading(
        "Журнал действий",
        "Последние 40 операций с обновлениями. Хранение — 365 дней.",
      ) +
      `<section class="panel">${d.audit.length ? `<div class="table-scroll"><table><thead><tr><th>Время</th><th>Действие</th><th>Объект</th></tr></thead><tbody>${d.audit.map((r) => `<tr><td>${date(r.at)}</td><td>${esc(names[r.action] || r.action)}</td><td class="mono">${esc(r.target)}</td></tr>`).join("")}</tbody></table></div>` : empty("audit", "Действий пока нет", "Операции с релизами появятся здесь автоматически.")}</section>`;
  }
  if (state.page === "server") html += serverErrors();
  html += `<footer class="footer"><span>${icon("shield")} Аналитика только с согласия · Без содержимого TikTok</span><span>FoxTok Control Center · 0.1.0</span></footer>`;
  $("#content").innerHTML = html;
  $("#days")?.addEventListener("change", (e) => {
    state.days = Number(e.target.value);
    load();
  });
  $("#chart-metric")?.addEventListener("change", (e) => {
    state.chartMetric = e.target.value;
    render();
  });
  $("#channel")?.addEventListener("change", (e) => {
    state.channel = e.target.value;
    load();
  });
  $("#search")?.addEventListener("input", (e) => {
    state.search = e.target.value;
    $("#install-table").innerHTML = installsTable();
  });
  document
    .querySelectorAll("[data-go]")
    .forEach((el) =>
      el.addEventListener("click", () => navigate(el.dataset.go)),
    );
  document
    .querySelectorAll("[data-import]")
    .forEach((el) => el.addEventListener("click", importDialog));
  document
    .querySelectorAll("[data-publish]")
    .forEach((el) =>
      el.addEventListener("click", () =>
        releaseAction(el.dataset.publish, "publish"),
      ),
    );
  document
    .querySelectorAll("[data-revoke]")
    .forEach((el) =>
      el.addEventListener("click", () =>
        releaseAction(el.dataset.revoke, "revoke"),
      ),
    );
  document
    .querySelectorAll("[data-detail]")
    .forEach((el) =>
      el.addEventListener("click", () => details(el.dataset.detail)),
    );
  document
    .querySelectorAll("[data-artifact]")
    .forEach((el) =>
      el.addEventListener("click", () => artifactDialog(el.dataset.artifact)),
    );
  document
    .querySelectorAll(".chart-point")
    .forEach((el) =>
      ["mouseenter", "focus"].forEach((event) =>
        el.addEventListener(
          event,
          () => ($("#chart-tooltip").textContent = el.dataset.tooltip),
        ),
      ),
    );
}
function installsTable() {
  const q = state.search.toLowerCase();
  const rows = state.data.installs.filter((i) =>
    `${i.id} ${i.engine} ${i.core} ${i.rules}`.toLowerCase().includes(q),
  );
  if (!rows.length)
    return empty(
      "installs",
      q ? "Ничего не найдено" : "Установок пока нет",
      q
        ? "Попробуйте другой ID или номер версии."
        : "Пользователи появятся после включения добровольной аналитики в FoxTok.",
    );
  return `<div class="table-scroll"><table><thead><tr><th>Установка</th><th>Версии</th><th>Канал</th><th>Состояние</th><th>Активность</th><th>Время за период</th><th>Последняя связь</th></tr></thead><tbody>${rows.map((i) => `<tr><td class="mono">${esc(i.id.slice(0, 12))}<span class="sub">Android API ${i.android}</span></td><td>Engine ${i.engine}<span class="sub">${esc(i.rules || "Нет правил")} · Core ${i.core}</span></td><td>${esc(i.channel)}</td><td>${badge(i.status)}</td><td>${i.consentVersion === 2 ? i.foreground && i.presenceAt >= state.data.generatedAt - 120000 ? '<span class="badge healthy">Онлайн</span>' : i.lastActive ? date(i.lastActive) : "Нет активности" : "Нет согласия на активность"}</td><td>${i.consentVersion === 2 ? num(Math.floor(i.usageMs / 60000)) + " мин" : "—"}</td><td>${date(i.lastSeen)}</td></tr>`).join("")}</tbody></table></div>`;
}
function modal(html) {
  const d = $("#dialog");
  d.innerHTML = html;
  d.showModal();
  d.querySelector("[data-cancel]")?.addEventListener("click", () => d.close());
  return d;
}
function importDialog() {
  const d = modal(
    `<h2>Импорт подписанного пакета</h2><p>JSON-конверт, созданный локальной утилитой release. Сервер проверит подпись; пакет сохранится как черновик.</p><form id="import-form"><label>Файл пакета<input type="file" id="package-file" accept=".json,application/json"></label><label>Или вставьте конверт<textarea id="envelope" placeholder='{"keyId":"…","payload":"…","signature":"…"}'></textarea></label><div class="dialog-error" role="alert"></div><div class="dialog-actions"><button type="button" data-cancel>Отмена</button><button class="primary" type="submit">Проверить и импортировать</button></div></form>`,
  );
  $("#package-file").addEventListener("change", async (e) => {
    const f = e.target.files[0];
    if (f) {
      if (f.size > 131072) return toast("Пакет больше 128 КБ");
      $("#envelope").value = await f.text();
    }
  });
  $("#import-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const button = e.currentTarget.querySelector("[type=submit]");
    button.disabled = true;
    try {
      await api("/api/admin/releases", {
        method: "POST",
        body: JSON.parse($("#envelope").value),
      });
      d.close();
      toast("Подпись проверена. Черновик импортирован.");
      await load();
    } catch (err) {
      d.querySelector(".dialog-error").textContent = err.message;
    } finally {
      button.disabled = false;
    }
  });
}
function releaseAction(id, action) {
  const r = state.data.releases.find((r) => r.id === id);
  const publish = action === "publish";
  const d = modal(
    `<h2>${publish ? "Опубликовать" : "Отозвать"} ${esc(id)}</h2><p>${publish ? "Пакет начнёт выдаваться совместимым установкам выбранного канала." : "Сервер перестанет выдавать этот релиз. Для замены уже установленных правил выпустите пакет с новым номером последовательности."}</p><form id="release-action">${publish ? '<label>Охват<select id="rollout"><option value="5">5% — проверочная группа</option><option value="25">25% установок</option><option value="100">100% установок</option></select></label>' : ""}<pre>${esc(r.manifest.notes)}\n\nКанал: ${esc(r.channel)}\nTikTok: ${r.manifest.core.versionCode}\nEngine: ${r.manifest.engineMin}–${r.manifest.engineMax}</pre><div class="dialog-error" role="alert"></div><div class="dialog-actions"><button type="button" data-cancel>Отмена</button><button type="submit" class="${publish ? "primary" : "danger"}">${publish ? "Опубликовать" : "Отозвать релиз"}</button></div></form>`,
  );
  $("#release-action").addEventListener("submit", async (e) => {
    e.preventDefault();
    const b = e.currentTarget.querySelector("[type=submit]");
    b.disabled = true;
    try {
      await api(`/api/admin/releases/${id}/${action}`, {
        method: "POST",
        body: { rollout: Number($("#rollout")?.value || 100) },
      });
      d.close();
      toast(publish ? "Релиз опубликован" : "Релиз отозван");
      await load();
    } catch (err) {
      d.querySelector(".dialog-error").textContent = err.message;
    } finally {
      b.disabled = false;
    }
  });
}
function details(id) {
  const r = state.data.releases.find((r) => r.id === id);
  modal(
    `<h2>${esc(id)}</h2><p>${esc(r.manifest.notes)}</p><pre>${esc(JSON.stringify(r.manifest, null, 2))}</pre><div class="dialog-actions"><button data-cancel>Закрыть</button></div>`,
  );
}
function artifactDialog(id) {
  const d = modal(
    `<h2>APK движка</h2><p>Размер и SHA-256 файла должны совпадать с подписанным манифестом.</p><form id="artifact-form"><label>APK<input type="file" id="apk" accept=".apk" required></label><div class="dialog-error" role="alert"></div><div class="dialog-actions"><button type="button" data-cancel>Отмена</button><button class="primary" type="submit">Загрузить и проверить</button></div></form>`,
  );
  $("#artifact-form").addEventListener("submit", async (e) => {
    e.preventDefault();
    const b = e.currentTarget.querySelector("[type=submit]");
    b.disabled = true;
    try {
      const f = $("#apk").files[0];
      if (f.size > 64 * 1024 * 1024) throw new Error("APK больше 64 МБ");
      await api(`/api/admin/releases/${id}/artifact`, {
        method: "PUT",
        headers: { "Content-Type": "application/vnd.android.package-archive" },
        body: f,
      });
      d.close();
      toast("APK проверен и сохранён");
    } catch (err) {
      d.querySelector(".dialog-error").textContent = err.message;
    } finally {
      b.disabled = false;
    }
  });
}
try {
  state.csrf = (await api("/api/admin/session")).csrf;
  shell();
  await load();
} catch {
  login();
}
