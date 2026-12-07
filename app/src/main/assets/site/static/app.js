"use strict";
const $ = (selector) => document.querySelector(selector);
const $$ = (selector) => [...document.querySelectorAll(selector)];
const weekdays = ["周一", "周二", "周三", "周四", "周五", "周六", "周日"];
const englishDays = ["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"];
let requestedWeek = Number(new URLSearchParams(location.search).get("week")) || 0;
const weekCache = new Map();
let latestCacheRevision = 0;
let cancelWeekSwipe = () => {};
let activeSync = null;
let syncFeedbackWeek = null;
const state = { meta: null, week: 1, data: null, serverData: null, manualCourses: [], editingId: null, editorColor: null, editorTimeCustom: false, detailId: null, filter: "all", view: "week", sequence: 0, loading: false, colors: new Map() };
const escapeHtml = (value) => String(value ?? "").replace(/[&<>"']/g, (char) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[char]));
const palette = [
  ["#edf2fa", "#cad7e9", "#718eb7", "#344d70"],
  ["#edf4ef", "#c5d9cb", "#749b80", "#3c6548"],
  ["#f1edf8", "#d7cbe8", "#a28abc", "#6b5189"],
  ["#faf3e7", "#e6d6b9", "#b79a62", "#80673b"],
  ["#eaf4f4", "#bfdbdc", "#6fa0a4", "#3e7377"],
  ["#f2f3e8", "#d7dbbd", "#a0a76b", "#6b723e"],
  ["#eef0f9", "#cbd1e7", "#8b96bf", "#56638e"],
  ["#f6eef6", "#dfcce1", "#b38fbb", "#80598a"],
  ["#eaf3fa", "#c0d9e9", "#739fba", "#3d6c88"],
  ["#f5efe7", "#decfbc", "#b49a76", "#7d6749"],
];
const darkPalette = [
  ["#172130", "#334963", "#8aabda", "#d7e5f8"],
  ["#17261e", "#35533f", "#8dba99", "#daeedf"],
  ["#241d32", "#4e3d67", "#b69bd4", "#eadff8"],
  ["#2b2418", "#5e4e30", "#cdb581", "#f2e6c9"],
  ["#15282a", "#315359", "#83b7bd", "#d4ecee"],
  ["#25291a", "#505a35", "#b8c489", "#e8edce"],
  ["#1d2234", "#414b6d", "#a4b0dc", "#e1e7fc"],
  ["#2b1e2d", "#5c3e62", "#c29fcb", "#f0ddf3"],
  ["#182733", "#35576d", "#8ebcd9", "#daedf9"],
  ["#292218", "#5b4b37", "#c4ac8a", "#ece1d0"],
];

function formatClock(minutes) {
  return `${String(Math.floor(minutes / 60)).padStart(2, "0")}:${String(minutes % 60).padStart(2, "0")}`;
}

function courseTime(course) {
  const clock = ScheduleLogic.clockRange(course);
  return clock ? `${formatClock(clock[0])}–${formatClock(clock[1])}` : "";
}

function timeRuleWarning(course) {
  const mismatch = ScheduleLogic.timeRuleMismatch(course);
  if (!mismatch) return "";
  const expected = `${formatClock(mismatch.expected[0])}–${formatClock(mismatch.expected[1])}`;
  if (!mismatch.actual) return `原始时间“${mismatch.raw}”无法识别，第 ${course.start}–${course.end} 节的标准时间为 ${expected}，请核对。`;
  const actual = `${formatClock(mismatch.actual[0])}–${formatClock(mismatch.actual[1])}`;
  return `课程时间 ${actual} 与第 ${course.start}–${course.end} 节的标准时间 ${expected} 不一致，请核对课程安排。`;
}

function courseTypeBadge(course) {
  const lab = course.kind === "lab";
  const icon = lab
    ? '<path d="M9 3h6m-5 0v7l-5.2 8.2A1.8 1.8 0 0 0 6.3 21h11.4a1.8 1.8 0 0 0 1.5-2.8L14 10V3M8 15h8"></path>'
    : '<path d="M12 7v14M12 7C9 5 6 4.5 3 5v14c3-.5 6 0 9 2 3-2 6-2.5 9-2V5c-3-.5-6 0-9 2Z"></path>';
  return `<span class="course-type ${lab ? "lab" : "theory"}" role="img" aria-label="${lab ? "实验课" : "理论课"}" title="${lab ? "实验课" : "理论课"}"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${icon}</svg></span>`;
}

function courseTimeMarkup(course, className = "course-time", compact = false) {
  const mismatch = ScheduleLogic.timeRuleMismatch(course);
  const actual = mismatch && !mismatch.actual ? mismatch.raw : courseTime(course);
  const parts = actual.split("–");
  const label = compact && parts.length === 2
    ? `<span class="clock-start">${escapeHtml(parts[0])}</span><span class="clock-end">${escapeHtml(parts[1])}</span>`
    : escapeHtml(actual);
  const classes = `${className}${compact ? " clock-range" : ""}${mismatch ? " actual-time" : ""}`;
  const time = `<span class="${classes}" aria-label="${escapeHtml(actual)}">${label}</span>`;
  if (!mismatch) return time;
  const warning = timeRuleWarning(course);
  return `<span class="course-time-row" title="${escapeHtml(warning)}">${time}${timeRuleMarker(warning)}</span>`;
}

function timeRuleMarker(warning) {
  return `<span class="time-rule-marker" role="img" aria-label="星号提醒：时间与节次标准不一致" title="${escapeHtml(warning)}"><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="3" stroke-linecap="square" aria-hidden="true"><path d="M12 3v18M4.2 7.5l15.6 9M4.2 16.5l15.6-9"></path></svg></span>`;
}

function updateEditorContext() {
  const day = weekdays[Number($("#manual-day").value) - 1];
  const time = courseTime({ start: Number($("#manual-start").value), end: Number($("#manual-end").value), time: `${$("#manual-time-start").value}–${$("#manual-time-end").value}` });
  $("#editor-context").textContent = `${day} · ${time} · 第 ${$("#manual-weeks").value || state.week} 周`;
}
function courseStyle(course) {
  if (!state.colors.has(course.name)) {
    let hash = 0;
    for (const char of course.name) hash = (hash * 31 + char.charCodeAt(0)) >>> 0;
    let index = hash % palette.length;
    const used = new Set(state.colors.values());
    for (let attempts = 0; attempts < palette.length && used.has(index); attempts++) index = (index + 1) % palette.length;
    state.colors.set(course.name, index);
  }
  const index = state.colors.get(course.name);
  return ["light", "dark"].flatMap(theme => {
    const colors = (theme === "dark" ? darkPalette : palette)[index];
    return ["bg", "border", "accent", "ink"].map((field, i) => `--course-${field}-${theme}:${colors[i]}`);
  }).join(";");
}

let toastTimer = null;
let undoAction = null;
function showToast(message, status, undo = null) {
  clearTimeout(toastTimer);
  undoAction = undo;
  $("#toast").dataset.state = status;
  $("#toast-message").textContent = message;
  $("#undo-action").hidden = !undo;
  $("#toast").hidden = false;
  toastTimer = setTimeout(() => { $("#toast").hidden = true; undoAction = null; }, 7000);
}

function manualStorageKey() {
  return `class-schedule:manual:v1:${state.meta.account}:${state.meta.year}:${state.meta.term}`;
}

function loadManualCourses() {
  try {
    const saved = JSON.parse(localStorage.getItem(manualStorageKey()) || "[]");
    state.manualCourses = Array.isArray(saved) ? saved.filter(course =>
      typeof course.id === "string" && course.id.startsWith("manual:") && typeof course.name === "string" &&
      Array.isArray(course.weeks) && course.weeks.every(week => Number.isInteger(week) && week >= 1 && week <= state.meta.totalWeeks) &&
      Number.isInteger(course.day) && course.day >= 1 && course.day <= 7 &&
      Number.isInteger(course.start) && Number.isInteger(course.end) && course.start >= 1 && course.end <= 12 && course.end >= course.start &&
      ["theory", "lab"].includes(course.kind)
    ).map(course => ({ ...course, ...ScheduleLogic.normalizeManualSlot(course.start, course.end) })) : [];
  } catch {
    state.manualCourses = [];
    showToast("无法读取此设备的手动课程，请检查应用存储空间。", "error");
  }
}

function manualForWeek(week) {
  return state.manualCourses.filter(course => course.weeks.includes(week)).map(course => ({
    id: course.id, name: course.name, kind: course.kind, day: course.day, start: course.start, end: course.end,
    period: course.end - course.start + 1, rooms: course.room ? [course.room] : [], teachers: course.teacher ? [course.teacher] : [],
    time: course.timeStart && course.timeEnd ? `${course.timeStart}–${course.timeEnd}` : "",
    week, weekLabel: `第 ${course.weekText} 周`, content: course.notes || "", experiment: null, batch: null, manual: true,
  }));
}

function rebuildSchedule() {
  if (!state.serverData) return;
  for (const course of state.manualCourses) {
    if (Number.isInteger(course.colorIndex) && course.colorIndex >= 0 && course.colorIndex < palette.length) state.colors.set(course.name, course.colorIndex);
  }
  const manual = manualForWeek(state.week);
  state.data = { ...state.serverData, courses: ScheduleLogic.markConflicts([...state.serverData.courses, ...manual])
    .sort((a, b) => a.day - b.day || a.start - b.start || a.end - b.end) };
  const conflicts = state.data.courses.filter(course => course.conflictsWith.length).length;
  $("#conflict-summary").hidden = !conflicts;
  $("#conflict-summary").textContent = `${conflicts} 项时间冲突`;
  $("#sync-label").textContent = `${state.serverData.warnings.length ? "部分课程未同步 · " : ""}${state.data.courses.length} 项课程${manual.length ? ` · ${manual.length} 项自建` : ""}`;
  renderScheduleWarnings();
  renderSchedule();
  refreshConflictComparison();
}

function renderScheduleWarnings() {
  const warnings = state.serverData?.warnings || [];
  const shownInSyncFeedback = syncFeedbackWeek === state.week && $("#sync-detail").textContent === warnings.join("\n");
  const notice = $("#schedule-notice");
  notice.dataset.state = "warning";
  notice.textContent = warnings.join("；");
  notice.hidden = !warnings.length || shownInSyncFeedback;
}

function saveManualCourses(courses) {
  try { localStorage.setItem(manualStorageKey(), JSON.stringify(courses)); }
  catch { showToast("保存失败，请检查设备存储空间。", "error"); return false; }
  state.manualCourses = courses;
  window.LoolcNative?.syncManualCourses(state.meta, courses);
  if (!state.serverData && !state.loading) {
    state.serverData = { week: state.week, courses: [], warnings: ["学校课表尚未读取，当前仅显示手动课程。"], sources: { theory: { ok: false }, lab: { ok: false } } };
    $("#schedule-error").hidden = true;
  }
  rebuildSchedule();
  return true;
}

function parseWeeks(value) {
  const normalized = value.replace(/周/g, "").replace(/[，、；;\s]+/g, ",").replace(/[~～—至]/g, "-").replace(/^,+|,+$/g, "");
  const weeks = new Set();
  for (const part of normalized.split(",")) {
    const match = part.match(/^(\d+)(?:-(\d+))?$/);
    if (!match) throw new Error("周次格式不正确，请使用 1-8,10,12 这样的格式。");
    const start = Number(match[1]), end = Number(match[2] || match[1]);
    if (start < 1 || end > state.meta.totalWeeks || start > end) throw new Error(`周次范围为 1–${state.meta.totalWeeks} 周，请检查输入。`);
    for (let week = start; week <= end; week++) weeks.add(week);
  }
  return [...weeks].sort((a, b) => a - b);
}

function updateColorChoices() {
  $("#manual-colors").innerHTML = `<button type="button" class="auto-color${state.editorColor === null ? " selected" : ""}" data-color="auto" aria-pressed="${state.editorColor === null}">自动</button>` + palette.map((colors, index) =>
    `<button type="button" class="color-choice${state.editorColor === index ? " selected" : ""}" data-color="${index}" style="--swatch:${colors[2]}" aria-label="课程颜色 ${index + 1}" aria-pressed="${state.editorColor === index}"><span></span></button>`).join("");
}

function openEditor(day = 1, start = 1, existing = null) {
  if (!state.meta) return;
  const slot = ScheduleLogic.normalizeManualSlot(existing?.start || start, existing?.end || Math.min(12, start + 1));
  const clock = ScheduleLogic.sectionClockRange(slot);
  const defaultStart = formatClock(clock[0]), defaultEnd = formatClock(clock[1]);
  $("#course-form").reset();
  $("#editor-advanced").open = false;
  state.editingId = existing?.id || null;
  state.editorColor = Number.isInteger(existing?.colorIndex) ? existing.colorIndex : null;
  state.editorTimeCustom = Boolean(existing?.timeStart && existing?.timeEnd && (existing.timeStart !== defaultStart || existing.timeEnd !== defaultEnd));
  $("#editor-title").textContent = existing ? "编辑课程" : "添加课程";
  $("#manual-name").value = existing?.name || "";
  $("#manual-room").value = existing?.room || "";
  $("#manual-teacher").value = existing?.teacher || "";
  $("#manual-kind").value = existing?.kind || (state.filter === "lab" ? "lab" : "theory");
  $("#manual-day").value = String(existing?.day || day);
  $("#manual-start").value = String(slot.start);
  $("#manual-end").value = String(slot.end);
  $("#manual-time-start").value = existing?.timeStart || defaultStart;
  $("#manual-time-end").value = existing?.timeEnd || defaultEnd;
  $("#manual-weeks").value = existing?.weekText || String(state.week);
  $("#manual-notes").value = existing?.notes || "";
  $("#editor-error").hidden = true;
  $("#editor-conflict").hidden = true;
  updateColorChoices();
  updateEditorContext();
  $("#course-editor").showModal();
  $("#manual-name").focus();
}

function readEditorCourse() {
  const name = $("#manual-name").value.trim();
  if (!name) throw new Error("请输入课程名称。");
  const { start, end } = ScheduleLogic.normalizeManualSlot(Number($("#manual-start").value), Number($("#manual-end").value));
  if (end < start) throw new Error("结束节次不能早于开始节次。");
  let timeStart = $("#manual-time-start").value, timeEnd = $("#manual-time-end").value;
  if (Boolean(timeStart) !== Boolean(timeEnd)) throw new Error("请同时填写开始和结束时间，或同时留空。");
  if (timeStart && timeEnd <= timeStart) throw new Error("结束时间需要晚于开始时间。");
  if (!timeStart) {
    const clock = ScheduleLogic.sectionClockRange({ start, end });
    timeStart = formatClock(clock[0]);
    timeEnd = formatClock(clock[1]);
  }
  return { id: state.editingId || `manual:${crypto.randomUUID()}`, name, kind: $("#manual-kind").value,
    day: Number($("#manual-day").value), start, end, timeStart, timeEnd,
    room: $("#manual-room").value.trim(), teacher: $("#manual-teacher").value.trim(),
    weekText: $("#manual-weeks").value.trim(), weeks: parseWeeks($("#manual-weeks").value),
    notes: $("#manual-notes").value.trim(), colorIndex: state.editorColor };
}

function updateEditorConflict() {
  updateEditorContext();
  $("#editor-conflict").hidden = true;
  try {
    const draft = readEditorCourse();
    if (!draft.weeks.includes(state.week)) return;
    const candidate = { ...draft, time: draft.timeStart ? `${draft.timeStart}–${draft.timeEnd}` : "" };
    const others = (state.data?.courses || []).filter(course => course.id !== draft.id);
    const marked = ScheduleLogic.markConflicts([...others, candidate]).at(-1);
    if (marked.conflictsWith.length) {
      $("#editor-conflict").textContent = `与本周的 ${[...new Set(marked.conflictsWith)].join("、")} 时间重叠，保存后会标红。`;
      $("#editor-conflict").hidden = false;
    }
  } catch { /* 输入完整后显示冲突提示。 */ }
}

async function api(path, { timeoutMs = 180000, timeoutMessage = "教务系统响应超时，请稍后重试。", ...options } = {}) {
  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetch(path, { credentials: "same-origin", signal: controller.signal, ...options });
    const data = await response.json();
    if (!response.ok) {
      const error = new Error(data.error || "读取失败，请重试。");
      error.status = response.status;
      throw error;
    }
    return data;
  } catch (error) {
    if (error.name === "AbortError") throw new Error(timeoutMessage);
    if (error instanceof TypeError) throw new Error("暂时无法连接教务系统，请检查手机网络后重试。");
    throw error;
  } finally { clearTimeout(timeout); }
}

function showLogin(message = "") {
  cancelWeekSwipe();
  $("#logout-dialog").close();
  $("#conflict-dialog").close();
  weekCache.clear();
  state.sequence++;
  state.meta = null;
  state.data = null;
  state.serverData = null;
  state.manualCourses = [];
  state.loading = false;
  activeSync = null;
  clearSyncFeedback();
  updateSyncControls();
  state.colors.clear();
  clearTimeout(toastTimer);
  undoAction = null;
  $("#toast").hidden = true;
  $("#dashboard").hidden = true;
  $("#login-page").hidden = false;
  $("#boot").hidden = true;
  $("#password").value = "";
  $("#login-error").hidden = !message;
  $("#login-error").textContent = message;
  document.title = "loolc · 每周课表";
}

function showDashboard(meta, cacheRevision = 0) {
  weekCache.clear();
  latestCacheRevision = Number(cacheRevision || 0);
  activeSync = null;
  state.meta = meta;
  state.week = meta.currentWeek;
  state.data = null;
  state.serverData = null;
  clearSyncFeedback();
  state.filter = "all";
  $("#schedule-content").innerHTML = "";
  $("#schedule-notice").hidden = true;
  $("#conflict-summary").hidden = true;
  $("#sync-label").textContent = "正在打开课表…";
  loadManualCourses();
  window.LoolcNative?.syncManualCourses(meta, state.manualCourses);
  $("#login-page").hidden = true;
  $("#boot").hidden = true;
  $("#dashboard").hidden = false;
  $("#term-label").textContent = meta.termLabel + " · 湖北民族大学";
  $("#profile-account").textContent = meta.account;
  updateWeekOptions();
  $("#password").value = "";
  updateToggles();
  loadWeek(requestedWeek >= 1 && requestedWeek <= meta.totalWeeks ? requestedWeek : meta.currentWeek);
}

window.openWidgetWeek = week => {
  if (!Number.isInteger(week) || week < 1 || week > 64) return;
  requestedWeek = week;
  if (state.meta) loadWeek(week);
};

$("#login-form").addEventListener("submit", async (event) => {
  event.preventDefault();
  const button = $("#login-button");
  button.disabled = true;
  button.textContent = "正在连接学校教务系统…";
  $("#login-error").hidden = true;
  try {
    const result = await api("/api/login", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ account: $("#account").value.trim(), password: $("#password").value, role: $("#role").value }) });
    showDashboard(result.meta, result.cacheRevision);
  } catch (error) {
    $("#login-error").textContent = error.message;
    $("#login-error").hidden = false;
  } finally {
    button.disabled = false;
    button.textContent = "登录并查看课表";
  }
});

$("#toggle-password").addEventListener("click", () => {
  const visible = $("#password").type === "password";
  $("#password").type = visible ? "text" : "password";
  $("#toggle-password").textContent = visible ? "隐藏" : "显示";
  $("#toggle-password").setAttribute("aria-label", visible ? "隐藏密码" : "显示密码");
});

function updateWeekControls() {
  $("#week-select").value = String(state.week);
  $("#loading-week").textContent = state.week;
  document.title = `loolc · 第 ${state.week} 周课表`;
}

function updateWeekOptions() {
  const meta = state.meta;
  if (!meta) return;
  $("#week-select").innerHTML = Array.from({ length: meta.totalWeeks }, (_, i) => `<option value="${i + 1}">第 ${i + 1} 周${i + 1 === meta.currentWeek ? " · 本周" : ""}</option>`).join("");
  $("#week-select").value = String(state.week);
}

function displayWeek(week, data) {
  state.week = week;
  state.serverData = data;
  updateWeekControls();
  $("#schedule-error").hidden = true;
  $("#schedule-loading").hidden = true;
  rebuildSchedule();
}

async function loadWeek(week) {
  cancelWeekSwipe();
  if (!state.meta) return;
  const targetWeek = Math.min(state.meta.totalWeeks, Math.max(1, Number(week)));
  const previousServerData = state.serverData;
  const sequence = ++state.sequence;
  const path = `/api/schedule?week=${targetWeek}`;
  state.loading = true;
  $("#schedule-error").hidden = true;
  $("#schedule-loading").hidden = true;
  updateSyncControls();
  try {
    const cached = weekCache.get(targetWeek);
    if (cached) {
      if (state.week !== targetWeek || state.serverData !== cached) displayWeek(targetWeek, cached);
      if (Number(cached.cacheRevision || 0) === latestCacheRevision) return;
    }
    const local = await api(`${path}&cache=only`);
    if (sequence !== state.sequence) return;
    let data = local.schedule;
    if (!data && cached) return;

    if (!data) {
      const preserveCurrent = state.week === targetWeek && state.serverData;
      state.week = targetWeek;
      updateWeekControls();
      if (!preserveCurrent) {
        state.data = null;
        state.serverData = null;
        $("#schedule-content").innerHTML = "";
        $("#schedule-notice").hidden = true;
        $("#conflict-summary").hidden = true;
        $("#schedule-loading").hidden = false;
      }
      $("#sync-label").textContent = "正在读取课表…";
      data = await api(path);
    }
    if (sequence !== state.sequence) return;
    latestCacheRevision = Math.max(latestCacheRevision, Number(data.cacheRevision || 0));
    weekCache.set(targetWeek, data);
    displayWeek(targetWeek, data);
  } catch (error) {
    if (sequence !== state.sequence) return;
    const fallback = (state.week === targetWeek && state.serverData)
      || (previousServerData && (weekCache.get(previousServerData.week) || previousServerData));
    if (fallback) {
      displayWeek(fallback.week, fallback);
      $("#schedule-notice").dataset.state = "error";
      $("#schedule-notice").textContent = error.message + " 已保留当前课表。";
      $("#schedule-notice").hidden = false;
      $("#sync-label").textContent = "暂未更新";
      return;
    }
    state.week = targetWeek;
    updateWeekControls();
    if (manualForWeek(targetWeek).length) {
      state.serverData = { week: state.week, courses: [], warnings: [error.message + " 当前仅显示手动课程。"], sources: { theory: { ok: false }, lab: { ok: false } } };
      rebuildSchedule();
      return;
    }
    $("#schedule-error-text").textContent = error.message;
    $("#schedule-error").hidden = false;
    $("#sync-label").textContent = "同步失败";
  } finally {
    if (sequence === state.sequence) {
      state.loading = false;
      $("#schedule-loading").hidden = true;
      updateSyncControls();
    }
  }
}

function updateSyncControls() {
  const syncing = Boolean(activeSync);
  const refresh = $("#refresh");
  refresh.disabled = state.loading || syncing;
  refresh.classList.toggle("is-syncing", syncing);
  refresh.setAttribute("aria-label", syncing ? "正在同步课表" : "同步课表");
  refresh.setAttribute("aria-busy", String(syncing));
  $("#retry").disabled = state.loading || syncing;
  $("#retry").textContent = syncing ? "正在同步…" : "重新读取";
}

function showSyncFeedback(week, status, title, message = "") {
  syncFeedbackWeek = week;
  const feedback = $("#sync-feedback");
  const pending = status === "pending";
  feedback.dataset.state = status;
  feedback.hidden = false;
  $("#sync-title").textContent = title;
  $("#sync-detail").textContent = message;
  $("#sync-detail").hidden = !message;
  $("#sync-spinner").hidden = !pending;
  $("#dismiss-sync").hidden = pending;
  if (week === state.week) renderScheduleWarnings();
}

function clearSyncFeedback() {
  const restoreWarnings = syncFeedbackWeek === state.week;
  syncFeedbackWeek = null;
  $("#sync-feedback").hidden = true;
  if (restoreWarnings) renderScheduleWarnings();
}

async function syncWeek() {
  if (!state.meta || state.loading || activeSync) return;
  const sync = { week: state.week };
  activeSync = sync;
  updateSyncControls();
  $("#schedule-error").hidden = true;
  showSyncFeedback(sync.week, "pending", `正在同步第 ${sync.week} 周课表…`);
  try {
    const data = await api(`/api/schedule?week=${sync.week}&refresh=1`, {
      timeoutMs: 180000,
      timeoutMessage: "同步等待超时，请稍后重试。",
    });
    if (activeSync !== sync) return;
    const warnings = data.warnings.join("\n");
    const refreshed = [data.sources.theory, data.sources.lab].filter(source => source?.ok && !source.cached).length;
    if (!refreshed) throw new Error(warnings || "未能从教务系统获取课表，请重试。");
    latestCacheRevision = Math.max(latestCacheRevision, Number(data.cacheRevision || 0));
    weekCache.set(sync.week, data);
    if (state.week === sync.week && !state.loading) {
      const listScroll = $(".daily-list")?.scrollTop;
      displayWeek(sync.week, data);
      if (listScroll) $(".daily-list").scrollTop = listScroll;
    }
    if (refreshed === 2) {
      showSyncFeedback(sync.week, "success", `第 ${sync.week} 周课表同步完成`);
    } else {
      showSyncFeedback(sync.week, "partial", `第 ${sync.week} 周部分课程未同步`, warnings);
    }
  } catch (error) {
    if (activeSync !== sync) return;
    showSyncFeedback(sync.week, "error", `第 ${sync.week} 周课表同步失败`, error.message);
    if (state.week === sync.week && !state.loading && !state.serverData) {
      $("#schedule-error-text").textContent = error.message;
      $("#schedule-error").hidden = false;
    }
  } finally {
    if (activeSync === sync) {
      activeSync = null;
      updateSyncControls();
    }
  }
}

function filteredCourses() {
  return (state.data?.courses || []).filter((course) => state.filter === "all" || course.kind === state.filter);
}

function courseRoomsMarkup(course, className = "course-place") {
  const rooms = course.rooms.filter(room => String(room).trim());
  return `<span class="${className}">${(rooms.length ? rooms : ["教室待定"]).map(room => `<span class="course-room">${escapeHtml(room)}</span>`).join("")}</span>`;
}

function weekCourseMarkup(course) {
  const conflict = course.conflictsWith.length > 0;
  const warning = timeRuleWarning(course);
  const title = `${course.kind === "lab" ? "实验课" : "理论课"} · ${courseTime(course)} ${course.name}\n${course.rooms.join(" / ")}\n${course.teachers.join("、")}${warning ? "\n* " + warning : ""}${conflict ? "\n时间冲突：" + course.conflictsWith.join("、") : ""}`;
  return `<button class="course ${course.kind}${conflict ? " conflict" : ""}${warning ? " has-time-warning" : ""}${course.manual ? " manual-course" : ""}" data-course="${escapeHtml(course.id)}" title="${escapeHtml(title)}" style="${courseStyle(course)}" aria-label="${escapeHtml(`${course.kind === "lab" ? "实验课" : "理论课"} ${weekdays[course.day - 1]} ${courseTime(course)} ${course.name} ${course.rooms.join("、")} ${course.teachers.join("、")}${warning ? " 时间与节次不一致" : ""}${conflict ? " 时间冲突" : ""}`)}">${courseTypeBadge(course)}<span class="course-main">${courseTimeMarkup(course, "course-time", true)}${conflict ? '<span class="conflict-label">冲突</span>' : ""}<strong>${escapeHtml(course.name)}</strong><span class="course-location">${courseRoomsMarkup(course)}<span class="course-teacher">${escapeHtml(course.teachers.join("、") || "教师待定")}</span></span></span>${course.manual ? '<span class="manual-marker" aria-label="手动课程">✎</span>' : ""}</button>`;
}

function conflictGroupMarkup(courses, compact = false) {
  const names = courses.map(course => course.name).join("、");
  const times = courses.map(ScheduleLogic.clockRange).filter(Boolean);
  let time = "";
  if (times.length) {
    const start = formatClock(Math.min(...times.map(range => range[0])));
    const end = formatClock(Math.max(...times.map(range => range[1])));
    const label = compact ? `<span>${start}</span><span>${end}</span>` : `${start}–${end}`;
    time = `<span class="conflict-group-time" aria-label="课程时间范围 ${start}–${end}">${label}</span>`;
  }
  const warning = courses.some(course => ScheduleLogic.timeRuleMismatch(course));
  return `<button type="button" class="${compact ? "course" : "daily-course"} conflict conflict-group" data-conflict-group="${courses[0].conflictGroup}" aria-haspopup="dialog" aria-label="${escapeHtml(`${courses.length} 节课时间冲突，查看对比：${names}`)}">
    ${time}<span class="conflict-group-info"><strong>冲突 ${courses.length}</strong><span class="conflict-group-names">${escapeHtml(names)}</span></span>
    ${warning ? timeRuleMarker("组内有课程时间与节次不一致，请核对。") : ""}</button>`;
}

function weekTable(courses, week = state.week) {
  const now = new Date();
  let monday = new Date(`${state.meta.firstWeekMonday}T12:00:00`);
  if (Number.isNaN(monday.getTime())) {
    const weekday = (now.getDay() + 6) % 7;
    monday = new Date(now.getFullYear(), now.getMonth(), now.getDate() - weekday + (week - state.meta.currentWeek) * 7, 12);
  } else {
    monday.setDate(monday.getDate() + (week - 1) * 7);
  }
  const dates = weekdays.map((_, index) => {
    const date = new Date(monday);
    date.setDate(monday.getDate() + index);
    return date;
  });
  const today = dates.findIndex(date => date.toDateString() === now.toDateString());
  let html = '<div class="timetable-scroll"><div class="timetable"><div class="time-head" aria-label="节次"></div>';
  weekdays.forEach((day, index) => {
    const date = dates[index];
    const month = date.getMonth() + 1, dayOfMonth = date.getDate();
    const iso = `${date.getFullYear()}-${String(month).padStart(2, "0")}-${String(dayOfMonth).padStart(2, "0")}`;
    const active = today === index;
    html += `<div class="day-head${active ? " today" : ""}"><time class="day-date" datetime="${iso}"${active ? ' aria-current="date"' : ""}>${month}/${dayOfMonth}</time><strong>${day}</strong></div>`;
  });
  html += '<div class="time-column">';
  for (let i = 0; i < 6; i++) html += `<div class="time-slot">${i * 2 + 1}<span>${i * 2 + 2}</span></div>`;
  html += '</div>';
  for (let day = 1; day <= 7; day++) {
    const stacks = ScheduleLogic.stackCourses(courses.filter(course => course.day === day));
    html += `<div class="day-column${today === day - 1 ? " today" : ""}">`;
    for (let start = 1; start <= 11; start += 2) html += `<button type="button" class="empty-slot" data-add-day="${day}" data-add-start="${start}" style="grid-row:${start} / span 2;grid-column:1" aria-label="${weekdays[day - 1]}第${start}至${start + 1}节添加课程"></button>`;
    for (const stack of stacks) {
      const cards = stack.entries.map(({ courses }) => courses.length > 1 ? conflictGroupMarkup(courses, true) : weekCourseMarkup(courses[0]));
      html += `<div class="course-stack${cards.length > 1 ? " stacked" : ""}" style="grid-row:${stack.start} / ${stack.end + 1};grid-column:1">${cards.join("")}</div>`;
    }
    html += '</div>';
  }
  return html + '</div></div>';
}

function dailyCourseMarkup(course) {
  return `<button class="daily-course ${course.kind}${course.conflictsWith.length ? " conflict" : ""}${ScheduleLogic.timeRuleMismatch(course) ? " has-time-warning" : ""}" style="${courseStyle(course)}" data-course="${escapeHtml(course.id)}" title="${escapeHtml(timeRuleWarning(course))}">${courseTimeMarkup(course, "daily-period")}<span class="daily-info"><strong>${escapeHtml(course.name)}</strong>${course.conflictsWith.length ? '<span class="conflict-label">时间冲突</span>' : ""}<span class="daily-location">${courseRoomsMarkup(course, "daily-rooms")}<span class="daily-teachers">${escapeHtml(course.teachers.join("、") || "教师待定")}${course.manual ? " · 自建" : ""}</span></span></span>${courseTypeBadge(course)}</button>`;
}

function dailyList(courses) {
  let html = '<div class="daily-list">';
  for (let day = 1; day <= 7; day++) {
    const daily = courses.filter((course) => course.day === day);
    html += `<section class="daily-section"><div class="daily-title"><h2>${weekdays[day - 1]}</h2><span>${englishDays[day - 1]} · ${daily.length} 项安排</span><button class="daily-add text-button" data-add-day="${day}" data-add-start="1" aria-label="${weekdays[day - 1]}添加课程">＋ 添加</button></div><div class="daily-courses">`;
    if (!daily.length) html += '<div class="daily-empty">无课程</div>';
    for (const entry of ScheduleLogic.groupCourses(daily)) {
      html += entry.courses.length > 1 ? conflictGroupMarkup(entry.courses) : dailyCourseMarkup(entry.courses[0]);
    }
    html += '</div></section>';
  }
  return html + '</div>';
}

function renderSchedule() {
  cancelWeekSwipe();
  if (!state.data) return;
  const courses = filteredCourses();
  const hasTimeWarning = courses.some(course => ScheduleLogic.timeRuleMismatch(course));
  $("#schedule-hint").textContent = hasTimeWarning ? "* 请核对时间" : "点击空白格添加课程 · 时间冲突标红";
  $("#schedule-hint").classList.toggle("time-rule-hint", hasTimeWarning);
  let empty = "";
  if (!courses.length) {
    const complete = state.filter === "all" ? !state.data.warnings.length : state.data.sources[state.filter].ok;
    empty = `<div class="week-empty">${complete ? `第 ${state.week} 周${state.filter === "lab" ? "没有实验课" : state.filter === "theory" ? "没有理论课" : "没有课程"}安排` : "部分课表未能读取，请点击同步课表重试。"}</div>`;
  }
  $("#schedule-content").innerHTML = empty + (state.view === "week" ? weekTable(courses) : dailyList(courses));
}

function updateToggles() {
  for (const category of ["filter", "view"]) $$(`[data-${category}]`).forEach((button) => {
    const active = button.dataset[category] === state[category];
    button.classList.toggle("selected", active);
    button.setAttribute("aria-pressed", String(active));
  });
}

for (const category of ["filter", "view"]) $$(`[data-${category}]`).forEach((button) => button.addEventListener("click", () => { state[category] = button.dataset[category]; updateToggles(); renderSchedule(); }));
$("#week-select").addEventListener("change", (event) => loadWeek(event.target.value));
$("#current-week").addEventListener("click", () => loadWeek(state.meta.currentWeek));
$("#refresh").addEventListener("click", syncWeek);
$("#retry").addEventListener("click", syncWeek);
$("#dismiss-sync").addEventListener("click", clearSyncFeedback);

function enableWeekSwipe() {
  const area = $("#schedule-viewport");
  const left = $("#week-preview-left"), right = $("#week-preview-right");
  let gesture = null, settling = false, settleTimer = null, suppressClickUntil = 0, generation = 0;

  function reset() {
    generation++;
    clearTimeout(settleTimer);
    gesture = null;
    settling = false;
    area.classList.remove("swipe-active", "swipe-settling");
    area.style.removeProperty("--week-drag");
    left.innerHTML = right.innerHTML = "";
  }
  cancelWeekSwipe = reset;

  function preview(panel, week) {
    if (week < 1 || week > state.meta.totalWeeks) { panel.innerHTML = ""; return; }
    const cached = weekCache.get(week);
    if (!cached) { panel.innerHTML = `<span class="week-preview-label">第 ${week} 周</span>`; return; }
    const courses = ScheduleLogic.markConflicts([...cached.courses, ...manualForWeek(week)])
      .sort((a, b) => a.day - b.day || a.start - b.start || a.end - b.end);
    panel.innerHTML = state.view === "week" ? weekTable(courses, week) : dailyList(courses);
  }

  function paint(x, width) {
    const atEdge = (x > 0 && state.week === 1) || (x < 0 && state.week === state.meta.totalWeeks);
    const distance = atEdge ? x * .22 : x;
    area.style.setProperty("--week-drag", `${Math.max(-width, Math.min(width, distance))}px`);
  }

  function settle(offset, week = null) {
    settling = true;
    const version = generation;
    area.classList.add("swipe-settling");
    requestAnimationFrame(() => {
      if (settling && generation === version) area.style.setProperty("--week-drag", `${offset}px`);
    });
    const reduced = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
    settleTimer = setTimeout(() => {
      if (generation !== version) return;
      reset();
      if (week !== null) loadWeek(week);
    }, reduced ? 1 : 250);
  }

  area.addEventListener("touchstart", event => {
    if (settling) return;
    suppressClickUntil = 0;
    reset();
    if (event.touches.length !== 1 || !state.meta || state.loading || document.querySelector("dialog[open]")
        || event.target.closest("input, select, textarea, a, [contenteditable], .daily-add")) return;
    const touch = event.touches[0], now = performance.now();
    gesture = {
      id: touch.identifier, x: touch.clientX, y: touch.clientY, width: area.clientWidth,
      lastX: touch.clientX, lastAt: now, velocity: 0,
      sequence: state.sequence, week: state.week, view: state.view, axis: null,
    };
    preview(left, state.week - 1);
    preview(right, state.week + 1);
  }, { passive: true });

  area.addEventListener("touchmove", event => {
    if (!gesture) return;
    if (event.touches.length !== 1) { reset(); return; }
    const touch = [...event.touches].find(item => item.identifier === gesture.id);
    if (!touch) { reset(); return; }
    const x = touch.clientX - gesture.x, y = touch.clientY - gesture.y;
    if (!gesture.axis && Math.max(Math.abs(x), Math.abs(y)) >= 9) {
      if (Math.abs(x) > Math.abs(y) * 1.35) gesture.axis = "horizontal";
      else if (Math.abs(y) > Math.abs(x) * 1.1) gesture.axis = "vertical";
    }
    const now = performance.now();
    gesture.velocity = (touch.clientX - gesture.lastX) / Math.max(1, now - gesture.lastAt);
    gesture.lastX = touch.clientX;
    gesture.lastAt = now;
    if (gesture.axis === "horizontal") {
      suppressClickUntil = now + 600;
      area.classList.add("swipe-active");
      paint(x, gesture.width);
      if (event.cancelable) event.preventDefault();
    }
  }, { passive: false });

  area.addEventListener("touchend", event => {
    const completed = gesture;
    gesture = null;
    if (!completed || event.touches.length) { if (!settling) reset(); return; }
    const touch = [...event.changedTouches].find(item => item.identifier === completed.id);
    if (!touch) { reset(); return; }
    const x = touch.clientX - completed.x, y = touch.clientY - completed.y;
    const horizontal = completed.axis === "horizontal"
      || (!completed.axis && Math.abs(x) >= 12 && Math.abs(x) > Math.abs(y) * 1.4);
    if (!horizontal) { reset(); return; }
    suppressClickUntil = performance.now() + 600;
    if (state.loading || !state.meta || state.sequence !== completed.sequence || state.week !== completed.week
        || state.view !== completed.view || document.querySelector("dialog[open]")) { reset(); return; }
    const velocity = performance.now() - completed.lastAt < 100 ? completed.velocity : 0;
    const threshold = Math.min(88, Math.max(48, completed.width * .16));
    const flick = Math.abs(x) >= 24 && Math.abs(velocity) > .45 && Math.sign(velocity) === Math.sign(x);
    const week = state.week + (x < 0 ? 1 : -1);
    const commit = (Math.abs(x) >= threshold || flick) && Math.abs(x) > Math.abs(y) * 1.4
      && week >= 1 && week <= state.meta.totalWeeks;
    area.classList.add("swipe-active");
    settle(commit ? (x < 0 ? -completed.width : completed.width) : 0, commit ? week : null);
  }, { passive: true });

  area.addEventListener("touchcancel", () => {
    if (gesture?.axis === "horizontal") { gesture = null; settle(0); }
    else reset();
  }, { passive: true });
  area.addEventListener("click", event => {
    if (event.detail > 0 && performance.now() < suppressClickUntil) {
      event.preventDefault();
      event.stopImmediatePropagation();
    }
  }, { capture: true });
  window.addEventListener("resize", reset);
  document.addEventListener("visibilitychange", () => { if (document.visibilityState === "hidden") reset(); });
}
enableWeekSwipe();

async function logout() {
  $("#logout").disabled = true;
  try {
    await api("/api/logout", { method: "POST", headers: { "Content-Type": "application/json" }, body: "{}" });
    showLogin();
  } catch (error) {
    showToast(error.message || "退出登录失败，请重试。", "error");
  } finally { $("#logout").disabled = false; }
}
$("#logout").addEventListener("click", () => $("#logout-dialog").showModal());
$("#confirm-logout").addEventListener("click", () => {
  $("#logout-dialog").close();
  logout();
});

function coursesInConflictGroup(group) {
  return group == null ? [] : (state.data?.courses || []).filter(course => course.conflictGroup === group);
}

function renderConflictComparison(courses) {
  const first = courses[0];
  const dialog = $("#conflict-dialog");
  dialog.dataset.courseId = first.id;
  dialog.dataset.week = state.week;
  $("#conflict-context").textContent = `第 ${state.week} 周 · ${weekdays[first.day - 1]} · ${courses.length} 节课`;
  $("#conflict-comparison").innerHTML = courses.map(course => `
    <button type="button" class="comparison-course" style="${courseStyle(course)}" data-course="${escapeHtml(course.id)}" aria-haspopup="dialog">
      ${courseTypeBadge(course)}
      <strong>${escapeHtml(course.name)}</strong>
      <span class="comparison-field"><span class="comparison-label">时间</span>${courseTimeMarkup(course, "comparison-time")}</span>
      <span class="comparison-field"><span class="comparison-label">教室</span>${courseRoomsMarkup(course, "comparison-rooms")}</span>
      <span class="comparison-field"><span class="comparison-label">老师</span>${escapeHtml(course.teachers.join("、") || "教师待定")}</span>
    </button>`).join("");
}

function refreshConflictComparison() {
  const dialog = $("#conflict-dialog");
  if (!dialog.open) return;
  const anchor = state.data.courses.find(course => course.id === dialog.dataset.courseId);
  const courses = coursesInConflictGroup(anchor?.conflictGroup);
  if (Number(dialog.dataset.week) !== state.week || courses.length < 2) dialog.close();
  else renderConflictComparison(courses);
}

$("#schedule-content").addEventListener("click", (event) => {
  const slot = event.target.closest("[data-add-day]");
  if (slot) { openEditor(Number(slot.dataset.addDay), Number(slot.dataset.addStart)); return; }
  const group = event.target.closest("[data-conflict-group]");
  if (group) {
    const courses = coursesInConflictGroup(Number(group.dataset.conflictGroup));
    if (courses.length < 2) return;
    renderConflictComparison(courses);
    const dialog = $("#conflict-dialog");
    dialog.showModal();
    dialog.scrollTop = 0;
    return;
  }
  const button = event.target.closest("[data-course]");
  if (button) showCourseDetails(button.dataset.course);
});
$("#conflict-comparison").addEventListener("click", event => {
  const button = event.target.closest("[data-course]");
  if (button) showCourseDetails(button.dataset.course);
});
$("#close-conflicts").addEventListener("click", () => $("#conflict-dialog").close());

function showCourseDetails(id) {
  const course = state.data?.courses.find(item => item.id === id);
  if (!course) return;
  state.detailId = course.id;
  $("#course-dialog").style.cssText = courseStyle(course);
  $("#course-dialog").classList.toggle("conflict", course.conflictsWith.length > 0);
  $("#manual-detail-actions").hidden = !course.manual;
  $("#detail-title").textContent = course.name;
  $("#detail-kind").textContent = (course.kind === "lab" ? "实验课" : "理论课") + (course.manual ? " · 自建" : "") + (course.conflictsWith.length ? " · 时间冲突" : "");
  $("#detail-kind").className = `course-kind${course.conflictsWith.length ? " conflict" : ""}`;
  const fields = [
    ["星期", weekdays[course.day - 1]], ["上课时间", courseTime(course)], ["上课周次", course.weekLabel],
    ...(timeRuleWarning(course) ? [["时间提醒", "* " + timeRuleWarning(course)]] : []),
    ["上课教室", course.rooms.join(" / ") || "待公布"], ["授课教师", course.teachers.join("、") || "待公布"],
    ...(course.conflictsWith.length ? [["冲突课程", [...new Set(course.conflictsWith)].join("、")]] : []),
    ...(course.experiment ? [["实验序号", `实验 ${course.experiment}`]] : []),
    ...(course.batch ? [["实验批次", `第 ${course.batch} 批次`]] : []),
    ...(course.content ? [[course.manual ? "备注" : "实验内容", course.content]] : []),
  ];
  $("#detail-fields").innerHTML = fields.map(([label, value]) => `<dt>${escapeHtml(label)}</dt><dd${label === "时间提醒" ? ' class="time-rule-detail"' : ""}>${escapeHtml(value)}</dd>`).join("");
  $("#course-dialog").showModal();
}
$("#close-dialog").addEventListener("click", () => $("#course-dialog").close());
$("#course-dialog").addEventListener("click", (event) => { if (event.target === $("#course-dialog") && (event.offsetX < 0 || event.offsetY < 0 || event.offsetX > event.target.clientWidth || event.offsetY > event.target.clientHeight)) event.target.close(); });

for (const id of ["#manual-start", "#manual-end"]) $(id).innerHTML = Array.from({ length: 12 }, (_, index) => `<option value="${index + 1}">第 ${index + 1} 节</option>`).join("");
for (const id of ["#close-editor", "#cancel-editor"]) $(id).addEventListener("click", () => $("#course-editor").close());
function updateEditorSlot() {
  if (Number($("#manual-end").value) < Number($("#manual-start").value)) $("#manual-end").value = String(Math.min(12, Number($("#manual-start").value) + 1));
  const slot = ScheduleLogic.normalizeManualSlot(Number($("#manual-start").value), Number($("#manual-end").value));
  $("#manual-start").value = String(slot.start);
  $("#manual-end").value = String(slot.end);
  if (!state.editorTimeCustom) {
    const clock = ScheduleLogic.sectionClockRange(slot);
    $("#manual-time-start").value = formatClock(clock[0]);
    $("#manual-time-end").value = formatClock(clock[1]);
  }
  updateEditorConflict();
}
$("#manual-start").addEventListener("change", updateEditorSlot);
$("#manual-end").addEventListener("change", updateEditorSlot);
for (const id of ["#manual-time-start", "#manual-time-end"]) {
  for (const event of ["input", "change"]) $(id).addEventListener(event, () => { state.editorTimeCustom = Boolean($("#manual-time-start").value || $("#manual-time-end").value); });
}
$("#editor-this-week").addEventListener("click", () => { $("#manual-weeks").value = state.week; updateEditorConflict(); });
$("#editor-all-weeks").addEventListener("click", () => { $("#manual-weeks").value = `1-${state.meta.totalWeeks}`; updateEditorConflict(); });
$("#manual-colors").addEventListener("click", event => {
  const button = event.target.closest("[data-color]");
  if (!button) return;
  state.editorColor = button.dataset.color === "auto" ? null : Number(button.dataset.color);
  updateColorChoices();
});
$("#course-form").addEventListener("input", updateEditorConflict);
$("#course-form").addEventListener("change", updateEditorConflict);
$("#course-form").addEventListener("submit", event => {
  event.preventDefault();
  $("#editor-error").hidden = true;
  try {
    const course = readEditorCourse();
    const updated = state.editingId ? state.manualCourses.map(item => item.id === course.id ? course : item) : [...state.manualCourses, course];
    if (!saveManualCourses(updated)) return;
    if (state.filter !== "all" && state.filter !== course.kind) { state.filter = "all"; updateToggles(); renderSchedule(); }
    $("#course-editor").close();
    showToast(`${state.editingId ? "课程已保存" : "课程已添加"}${course.weeks.includes(state.week) ? "" : "，可切换到对应周查看"}`, "success");
  } catch (error) {
    if (error.message !== "请输入课程名称。") $("#editor-advanced").open = true;
    $("#editor-error").textContent = error.message;
    $("#editor-error").hidden = false;
  }
});
$("#edit-course").addEventListener("click", () => {
  const course = state.manualCourses.find(item => item.id === state.detailId);
  if (!course) return;
  $("#course-dialog").close();
  openEditor(course.day, course.start, course);
});
$("#delete-course").addEventListener("click", () => {
  const course = state.manualCourses.find(item => item.id === state.detailId);
  if (!course) return;
  if (!saveManualCourses(state.manualCourses.filter(item => item.id !== course.id))) return;
  $("#course-dialog").close();
  showToast("手动课程已删除", "success", () => {
    if (saveManualCourses([...state.manualCourses, course])) showToast("课程已恢复", "success");
  });
});
$("#undo-action").addEventListener("click", () => { const action = undoAction; if (action) action(); });
$("#close-toast").addEventListener("click", () => { clearTimeout(toastTimer); $("#toast").hidden = true; undoAction = null; });
window.addEventListener("storage", event => {
  if (state.meta && event.key === manualStorageKey()) { loadManualCourses(); rebuildSchedule(); }
});

let sessionMaintenance = null;
let automaticRefreshAt = 0;
async function maintainSession() {
  if (!state.meta || document.visibilityState !== "visible" || sessionMaintenance) return;
  const previousMeta = state.meta;
  sessionMaintenance = api("/api/session");
  try {
    const { meta, cacheRevision } = await sessionMaintenance;
    if (state.meta !== previousMeta || meta.account !== previousMeta.account) return;
    if (meta.year !== previousMeta.year || meta.term !== previousMeta.term) {
      document.querySelectorAll("dialog[open]").forEach(dialog => dialog.close());
      requestedWeek = 0;
      showDashboard(meta, cacheRevision);
      return;
    }
    const followCurrentWeek = state.week === previousMeta.currentWeek && meta.currentWeek !== previousMeta.currentWeek;
    state.meta = meta;
    latestCacheRevision = Math.max(latestCacheRevision, Number(cacheRevision || 0));
    updateWeekOptions();
    if (followCurrentWeek && !state.loading) {
      await loadWeek(meta.currentWeek);
      return;
    }
    const cacheChanged = state.serverData && latestCacheRevision !== Number(state.serverData.cacheRevision || 0);
    const syncFailed = syncFeedbackWeek === state.week && ["error", "partial"].includes($("#sync-feedback").dataset.state);
    const needsRetry = !state.serverData || state.serverData.warnings?.length > 0 || syncFailed;
    if (!state.loading && !activeSync && needsRetry && Date.now() - automaticRefreshAt >= 30000) {
      automaticRefreshAt = Date.now();
      await syncWeek();
      return;
    }
    if (!state.loading && !activeSync && cacheChanged) {
      automaticRefreshAt = Date.now();
      await loadWeek(state.week);
    }
  }
  catch { /* 后台续登失败时保留已显示的课表，后续请求继续尝试。 */ }
  finally { sessionMaintenance = null; }
}
setInterval(maintainSession, 60000);
document.addEventListener("visibilitychange", () => { if (document.visibilityState === "visible") maintainSession(); });
window.addEventListener("online", maintainSession);
window.onAppResume = () => {
  maintainSession();
};

async function restoreSession() {
  try {
    const { meta, cacheRevision } = await api("/api/session");
    showDashboard(meta, cacheRevision);
  }
  catch (error) {
    if (error.status === 401) { showLogin(); return; }
    $("#boot").textContent = "暂时无法连接学校，正在重试…";
    setTimeout(restoreSession, 30000);
  }
}
restoreSession();
