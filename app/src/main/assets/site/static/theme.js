"use strict";
(function () {
  const storageKey = "loolc.schedule.theme";
  const root = document.documentElement;
  const browserColors = { light: "#fdfdfd", dark: "#0a0a0a" };
  let currentTheme = "dark";
  let transitioning = false;

  try {
    const saved = localStorage.getItem(storageKey);
    if (saved === "light" || saved === "dark") currentTheme = saved;
  } catch { /* 存储不可用时保留当前页面内的主题选择。 */ }

  function updateBrowserColor() {
    document.querySelector('meta[name="theme-color"]')?.setAttribute("content", browserColors[currentTheme]);
  }

  function updateButtons() {
    document.querySelectorAll("[data-theme-toggle]").forEach(button => {
      const label = currentTheme === "dark" ? "切换到日间模式" : "切换到黑暗模式";
      button.title = label;
      button.setAttribute("aria-label", label);
      button.setAttribute("aria-pressed", String(currentTheme === "dark"));
      button.disabled = transitioning;
    });
  }

  function applyTheme(theme, persist = true, syncBrowserColor = true) {
    currentTheme = theme;
    root.dataset.theme = theme;
    if (persist) {
      try { localStorage.setItem(storageKey, theme); }
      catch { /* 主题切换独立于浏览器存储。 */ }
    }
    updateButtons();
    if (syncBrowserColor) updateBrowserColor();
  }

  async function toggleTheme(event) {
    if (transitioning) return;
    const nextTheme = currentTheme === "dark" ? "light" : "dark";
    const button = event.currentTarget;
    const rect = button.getBoundingClientRect();
    const point = event.clientX || event.clientY ? { x: event.clientX, y: event.clientY } : { x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 };
    transitioning = true;
    updateButtons();
    try {
      const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
      if (reducedMotion || typeof document.startViewTransition !== "function" || !window.CSS?.supports("clip-path", "circle(0px at 0px 0px)")) {
        applyTheme(nextTheme);
        return;
      }
      const viewport = window.visualViewport;
      const width = Math.max(innerWidth, (viewport?.width || 0) + (viewport?.offsetLeft || 0));
      const height = Math.max(innerHeight, (viewport?.height || 0) + (viewport?.offsetTop || 0));
      const radius = Math.ceil(Math.hypot(Math.max(point.x, width - point.x), Math.max(point.y, height - point.y)));
      root.style.setProperty("--theme-reveal-x", `${point.x}px`);
      root.style.setProperty("--theme-reveal-y", `${point.y}px`);
      root.style.setProperty("--theme-reveal-radius", `${radius}px`);
      root.classList.add("theme-transition-circle");
      const transition = document.startViewTransition(() => applyTheme(nextTheme, true, false));
      transition.ready.catch(() => {});
      await transition.finished;
    } catch {
      applyTheme(nextTheme);
    } finally {
      root.classList.remove("theme-transition-circle");
      for (const property of ["--theme-reveal-x", "--theme-reveal-y", "--theme-reveal-radius"]) root.style.removeProperty(property);
      transitioning = false;
      updateButtons();
      updateBrowserColor();
    }
  }

  applyTheme(currentTheme, false);
  document.addEventListener("DOMContentLoaded", () => {
    document.querySelectorAll("[data-theme-toggle]").forEach(button => button.addEventListener("click", toggleTheme));
    updateButtons();
  });
  window.addEventListener("storage", event => {
    if (event.key === storageKey && (event.newValue === "light" || event.newValue === "dark")) applyTheme(event.newValue, false);
  });
})();
