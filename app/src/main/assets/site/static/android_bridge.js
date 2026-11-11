"use strict";
(function () {
  const originalFetch = window.fetch.bind(window);
  const pending = new Map();
  const prefix = Date.now().toString(36) + "_" + Math.random().toString(36).slice(2);
  let sequence = 0;

  if (window.crypto && typeof crypto.randomUUID !== "function") {
    crypto.randomUUID = () => {
      const bytes = crypto.getRandomValues(new Uint8Array(16));
      bytes[6] = (bytes[6] & 15) | 64;
      bytes[8] = (bytes[8] & 63) | 128;
      const hex = [...bytes].map(value => value.toString(16).padStart(2, "0"));
      return hex.slice(0, 4).join("") + "-" + hex.slice(4, 6).join("") + "-"
        + hex.slice(6, 8).join("") + "-" + hex.slice(8, 10).join("") + "-" + hex.slice(10).join("");
    };
  }

  Object.defineProperty(window, "LoolcNative", {
    value: Object.freeze({
      receiveBase64(encoded) {
        try {
          const bytes = Uint8Array.from(atob(encoded), character => character.charCodeAt(0));
          const message = JSON.parse(new TextDecoder().decode(bytes));
          const request = pending.get(message.id);
          if (request) request.complete(message);
        } catch { /* 忽略不完整的原生响应。 */ }
      },
      syncManualCourses(meta, courses) {
        if (!meta) return;
        nativeRequest("/native/manual-courses", "POST", {
          account: meta.account, year: meta.year, term: meta.term, courses,
        }).catch(() => {});
      },
    }),
    writable: false,
  });

  function nativeRequest(path, method, body, signal) {
    return new Promise((resolve, reject) => {
      if (signal?.aborted) { reject(new DOMException("Aborted", "AbortError")); return; }
      const id = prefix + ":" + (++sequence);
      let timer;
      const cleanup = () => {
        clearTimeout(timer);
        pending.delete(id);
        signal?.removeEventListener("abort", abort);
      };
      const abort = () => { cleanup(); reject(new DOMException("Aborted", "AbortError")); };
      pending.set(id, { complete(message) { cleanup(); resolve(message); } });
      signal?.addEventListener("abort", abort, { once: true });
      timer = setTimeout(() => {
        cleanup();
        reject(new Error("教务系统响应超时，请稍后同步。"));
      }, 180000);
      try {
        if (!window.NativeApi?.postMessage) throw new Error("应用连接尚未就绪，请重新打开课表。");
        window.NativeApi.postMessage(JSON.stringify({ id, path, method, body }));
      } catch (error) { cleanup(); reject(error); }
    });
  }

  window.fetch = async function (input, options = {}) {
    const request = input instanceof Request ? input : null;
    const url = new URL(request ? request.url : input, location.href);
    if (url.origin !== location.origin || !url.pathname.startsWith("/api/")) return originalFetch(input, options);
    const method = (options.method || request?.method || "GET").toUpperCase();
    const text = options.body ?? (request && method !== "GET" ? await request.clone().text() : null);
    const body = text ? JSON.parse(text) : null;
    const result = await nativeRequest(url.pathname + url.search, method, body, options.signal || request?.signal);
    return new Response(JSON.stringify(result.body), {
      status: result.status,
      headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
    });
  };

  function syncTheme() {
    nativeRequest("/native/theme", "POST", { theme: document.documentElement.dataset.theme === "light" ? "light" : "dark" })
      .catch(() => {});
  }
  new MutationObserver(syncTheme).observe(document.documentElement, { attributes: true, attributeFilter: ["data-theme"] });
  document.addEventListener("DOMContentLoaded", syncTheme, { once: true });
})();
