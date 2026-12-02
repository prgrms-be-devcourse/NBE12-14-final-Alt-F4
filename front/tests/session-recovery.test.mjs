import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { createRequire } from "node:module";
import { fileURLToPath } from "node:url";
import vm from "node:vm";
import test, { after } from "node:test";
import React, { act, useEffect, useState } from "react";
import { JSDOM } from "jsdom";
import ts from "typescript";

const dom = new JSDOM("<!doctype html><body></body>", { url: "https://example.test/calendar" });
Object.assign(globalThis, { window: dom.window, document: dom.window.document, IS_REACT_ACT_ENVIRONMENT: true });
// jsdom은 top layer를 구현하지 않는다. 마운트·입력값·캐시 보존은 실제 React DOM으로 검사한다.
dom.window.HTMLDialogElement.prototype.showModal = function () { this.setAttribute("open", ""); };
dom.window.HTMLDialogElement.prototype.close = function () { this.removeAttribute("open"); };
const { createRoot } = await import("react-dom/client");
const require = createRequire(import.meta.url);
const { useQueryClient } = require("@tanstack/react-query");
const front = new URL("../", import.meta.url);
after(() => dom.window.close());

function setup() {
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
      exports, window, document, URL, Intl, HTMLElement: dom.window.HTMLElement,
      HTMLDialogElement: dom.window.HTMLDialogElement,
      fetch: () => new Promise((resolve, reject) => requests.push({ resolve, reject })),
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
  let queryClient;
  function CaptureClient() { queryClient = useQueryClient(); return null; }
  let mounts = 0;
  function DraftForm() {
    const [title, setTitle] = useState("");
    useEffect(() => { mounts++; }, []);
    return React.createElement("form", null,
      React.createElement("input", { "aria-label": "제목", value: title, readOnly: true }),
      React.createElement("button", { type: "button", onClick: () => setTitle("작성 중인 일정") }, "입력"));
  }
  const container = document.createElement("div");
  document.body.append(container);
  const root = createRoot(container);
  async function mount(authenticated = true) {
    if (authenticated) auth.session.signIn("original-token");
    await act(async () => root.render(React.createElement(Providers, null,
      React.createElement(CaptureClient),
      React.createElement(AuthGuard, null, React.createElement(RealtimeSync), React.createElement(DraftForm)))));
    if (authenticated) {
      await act(async () => { queryClient.setQueryData(["calendars"], ["내 캘린더"]); container.querySelector("button").click(); });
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
  return { ...auth, mount, failRefresh, finishRefresh, retry, cleanup, requests, routes,
    input: () => container.querySelector("input"),
    cached: () => queryClient.getQueryData(["calendars"]),
    mounts: () => mounts,
    sync: () => ({ starts, stops }),
  };
}

for (const kind of ["503", "network"]) {
  test(`갱신 ${kind} 후 재시도·복구까지 작성 폼과 조회 캐시가 유지된다`, async () => {
    const app = setup();
    try {
      await app.mount();
      const original = app.input();
      await app.failRefresh(kind);
      assert.equal(app.session.getStatus(), "unreachable");
      assert.equal(app.input() === original, true, "연결 실패로 작성 폼이 언마운트됐다");
      assert.equal(app.input().value, "작성 중인 일정");
      assert.deepEqual(app.cached(), ["내 캘린더"]);
      assert.equal(document.querySelector("dialog")?.open, true);
      const cancel = new dom.window.Event("cancel", { cancelable: true });
      document.querySelector("dialog").dispatchEvent(cancel);
      assert.equal(cancel.defaultPrevented, true);
      assert.deepEqual(app.sync(), { starts: 1, stops: 1 });
      await app.retry();
      assert.equal(app.session.getStatus(), "unknown");
      assert.equal(app.input() === original, true);
      await app.finishRefresh();
      assert.equal(app.session.getStatus(), "authenticated");
      assert.equal(app.input() === original, true);
      assert.equal(app.input().value, "작성 중인 일정");
      assert.equal(app.mounts(), 1);
      assert.equal(document.querySelector("dialog") === null, true);
      assert.deepEqual(app.sync(), { starts: 2, stops: 1 });
    } finally { await app.cleanup(); }
  });
}

test("연결 재시도가 다시 실패해도 입력값과 캐시를 유지한다", async () => {
  const app = setup();
  try {
    await app.mount(); await app.failRefresh(); await app.retry();
    await app.finishRefresh(503);
    assert.equal(app.input()?.value, "작성 중인 일정");
    assert.deepEqual(app.cached(), ["내 캘린더"]);
  } finally { await app.cleanup(); }
});

for (const transition of ["401", "logout", "other-tab-login"]) {
  test(`장애 후 ${transition}이면 이전 작성 화면과 캐시는 지운다`, async () => {
    const app = setup();
    try {
      await app.mount(); await app.failRefresh();
      if (transition === "401") { await app.retry(); await app.finishRefresh(401); }
      else await act(async () => transition === "logout" ? app.session.signOut(true) : app.session.reset());
      assert.equal(app.input() === null, true);
      assert.equal(app.cached(), undefined);
      assert.equal(document.querySelector("dialog") === null, true);
      if (transition === "other-tab-login") {
        await app.finishRefresh();
        assert.equal(app.input()?.value, "");
      } else assert.match(app.routes.at(-1), /^\/login/);
    } finally { await app.cleanup(); }
  });
}

test("처음 접속한 세션의 복구 실패에는 보호된 화면을 표시하지 않는다", async () => {
  const app = setup();
  try {
    await app.mount(false);
    await app.finishRefresh(503);
    assert.equal(app.session.getStatus(), "unreachable");
    assert.equal(app.input() === null, true);
    assert.equal(app.mounts(), 0);
  } finally { await app.cleanup(); }
});

test("복구 요청을 기다리는 중 계정 전환이 와도 이전 폼을 즉시 내린다", async () => {
  const app = setup();
  try {
    await app.mount(); await app.failRefresh(); await app.retry();
    const old = app.requests.at(-1);
    await act(async () => app.session.reset());
    assert.equal(app.input() === null, true);
    assert.equal(app.cached(), undefined);
    assert.notEqual(app.requests.at(-1), old, "계정 전환 뒤 새 복구 요청이 필요하다");
    await act(async () => old.resolve({ status: 401, ok: false }));
    await app.finishRefresh();
    assert.equal(app.input()?.value, "");
  } finally { await app.cleanup(); }
});
