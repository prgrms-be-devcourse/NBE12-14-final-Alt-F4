import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
import { after } from "node:test";
import React, { act, useEffect, useState } from "react";
import { JSDOM } from "jsdom";
import ts from "typescript";

export const dom = new JSDOM("<!doctype html><body></body>", { url: "https://example.test/calendar" });
Object.assign(globalThis, { window: dom.window, document: dom.window.document, IS_REACT_ACT_ENVIRONMENT: true });
// jsdom은 top layer를 구현하지 않는다. 마운트·입력값·캐시 보존은 실제 React DOM으로 검사한다.
dom.window.HTMLDialogElement.prototype.showModal = function () { this.setAttribute("open", ""); };
dom.window.HTMLDialogElement.prototype.close = function () { this.removeAttribute("open"); };
const { createRoot } = await import("react-dom/client");
const require = createRequire(import.meta.url);
const { useQueryClient } = require("@tanstack/react-query");
const front = new URL("../../", import.meta.url);
after(() => dom.window.close());

export function setup({ withLogout = false } = {}) {
  const requests = [];
  const routes = [];
  let starts = 0, stops = 0;
  const mocks = {
    "@/shared/config/env": { API_URL: "https://api.example.test" },
    "next/navigation": { useRouter: () => ({ replace: (url) => routes.push(url) }) },
    "./connection": { startRealtimeSync: () => { starts++; return () => { stops++; }; } },
  };
  const cache = new Map();
  function load(path) {
    const url = new URL(path, front);
    if (cache.has(url.href)) return cache.get(url.href);
    const exports = {};
    cache.set(url.href, exports);
    const source = ts.transpileModule(readFileSync(url, "utf8"), {
      compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, jsx: ts.JsxEmit.ReactJSX },
      fileName: fileURLToPath(url),
    }).outputText;
    vm.runInNewContext(source, {
      exports, window, document, URL, Intl, Headers, URLSearchParams, FormData, TypeError, Error, HTMLElement: dom.window.HTMLElement,
      HTMLDialogElement: dom.window.HTMLDialogElement,
      fetch: (url, options) => new Promise((resolve, reject) => requests.push({ url, options, resolve, reject })),
      require: (name) => {
        if (mocks[name]) return mocks[name];
        if (name.startsWith("@/") || name.startsWith(".")) {
          const base = name.startsWith("@/") ? new URL(name.slice(2), front) : new URL(name, url);
          const extension = [".ts", ".tsx"].find((ext) => {
            try { readFileSync(new URL(base.href + ext)); return true; } catch { return false; }
          });
          assert.ok(extension, `Module not found: ${name}`);
          return load(base.href + extension);
        }
        return require(name);
      },
    }, { filename: fileURLToPath(url) });
    return exports;
  }
  const auth = load("shared/api/session.ts");
  const { Providers } = load("app/providers.tsx");
  const { AuthGuard } = load("features/auth/components/AuthGuard.tsx");
  const { RealtimeSync } = load("features/sync/RealtimeSync.tsx");
  const { useLogout } = load("features/auth/useLogout.ts");
  let logoutState;
  function LogoutControl() {
    logoutState = useLogout();
    const { LogoutErrorDialog } = load("features/auth/components/LogoutErrorDialog.tsx");
    return React.createElement(React.Fragment, null,
      React.createElement("button", { "data-testid": "logout", disabled: logoutState.pending,
        onClick: () => void logoutState.logout() }, logoutState.pending ? "로그아웃 중" : "로그아웃"),
      React.createElement(LogoutErrorDialog, { error: logoutState.error, pending: logoutState.pending,
        onRetry: () => void logoutState.logout(), onClose: logoutState.clearError }));
  }
  let queryClient;
  function CaptureClient() { queryClient = useQueryClient(); return null; }
  let mounts = 0;
  function DraftForm() {
    const [title, setTitle] = useState("");
    useEffect(() => { mounts++; }, []);
    return React.createElement("form", null,
      React.createElement("input", { "aria-label": "제목", value: title, readOnly: true }),
      React.createElement("button", { type: "button", "data-testid": "fill", onClick: () => setTitle("작성 중인 일정") }, "입력"));
  }
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  async function mount(authenticated = true) {
    if (authenticated) auth.session.signIn("original-token");
    await act(async () => root.render(React.createElement(Providers, null,
      React.createElement(CaptureClient),
      React.createElement(AuthGuard, null, React.createElement(RealtimeSync), React.createElement(DraftForm), withLogout && React.createElement(LogoutControl)))));
    if (authenticated) {
      await act(async () => { queryClient.setQueryData(["calendars"], ["내 캘린더"]); container.querySelector("[data-testid=fill]").click(); });
    }
  }
  async function failRefresh(kind = "503") {
    await act(async () => {
      const pending = auth.refreshSession();
      if (kind === "network") requests.at(-1).reject(new Error("offline"));
      else requests.at(-1).resolve({ status: 503, ok: false });
      await pending;
    });
  }
  async function finishRefresh(status = 200) {
    await act(async () => requests.at(-1).resolve({ status, ok: status === 200, json: async () => ({ accessToken: "renewed-token" }) }));
  }
  async function retry() {
    await act(async () => [...document.querySelectorAll("button")].find((el) => el.textContent === "다시 시도").click());
  }
  async function cleanup() { await act(async () => root.unmount()); queryClient?.clear(); container.remove(); }
  return { logoutState: () => logoutState, container, ...auth, mount, failRefresh, finishRefresh, retry, cleanup, requests, routes,
    input: () => container.querySelector("input"),
    cached: () => queryClient.getQueryData(["calendars"]),
    mounts: () => mounts,
    sync: () => ({ starts, stops }),
  };
}

