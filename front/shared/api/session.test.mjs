import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";
import ts from "typescript";

// 실제 세션 모듈을 실행하고 요청의 완료 순서만 제어한다.
const source = ts.transpileModule(readFileSync(new URL("./session.ts", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
}).outputText;

function deferred() {
  let resolve, reject;
  const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}

function setup(navigator) {
  const requests = [];
  const exports = {};
  vm.runInNewContext(source, {
    exports,
    require: (name) => {
      assert.equal(name, "@/shared/config/env");
      return { API_URL: "https://api.example.test" };
    },
    fetch: () => {
      const request = deferred();
      requests.push(request);
      return request.promise;
    },
    navigator,
  });
  return { ...exports, requests };
}

const response = (status, token = "refreshed-token") => ({
  status, ok: status >= 200 && status < 300, json: async () => ({ accessToken: token }),
});

for (const outcome of ["401", "503", "success", "network-error"]) {
  test(`새 로그인 뒤 도착한 기존 갱신 ${outcome}은 새 세션을 바꾸지 않는다`, async () => {
    const { session, refreshSession, requests } = setup();
    const pending = refreshSession();
    session.signIn("new-login-token");
    if (outcome === "network-error") requests[0].reject(new Error("offline"));
    else requests[0].resolve(response(outcome === "success" ? 200 : Number(outcome)));
    assert.equal(await pending, true);
    assert.equal(session.getStatus(), "authenticated");
    assert.equal(session.getAccessToken(), "new-login-token");
  });
}

test("JSON을 기다리는 중 로그인해도 갱신 토큰으로 덮어쓰지 않는다", async () => {
  const { session, refreshSession, requests } = setup();
  const body = deferred();
  const pending = refreshSession();
  requests[0].resolve({ status: 200, ok: true, json: () => body.promise });
  await Promise.resolve();
  session.signIn("new-login-token");
  body.resolve({ accessToken: "old-refresh-token" });
  await pending;
  assert.equal(session.getAccessToken(), "new-login-token");
});

test("로그아웃 뒤 도착한 갱신 성공은 다시 로그인시키지 않는다", async () => {
  const { session, refreshSession, requests } = setup();
  session.signIn("original-token");
  const pending = refreshSession();
  session.signOut(true);
  requests[0].resolve(response(200));
  assert.equal(await pending, false);
  assert.equal(session.getStatus(), "anonymous");
  assert.equal(session.wasSignedOutByUser(), true);
  assert.equal(session.getAccessToken(), null);
});

test("다른 탭 로그인으로 reset한 뒤에는 새 갱신을 기다린다", async () => {
  const { session, restoreSession, refreshSession, requests } = setup();
  const old = restoreSession();
  session.reset();
  const current = restoreSession();
  assert.notEqual(current, old);
  assert.equal(requests.length, 2);
  requests[0].resolve(response(401));
  assert.equal(await old, false);
  assert.equal(session.getStatus(), "unknown");
  // 옛 요청의 finally가 새 요청의 single-flight를 지우면 안 된다.
  assert.equal(refreshSession(), current);
  requests[1].resolve(response(200, "other-tab-token"));
  assert.equal(await current, true);
  assert.equal(session.getAccessToken(), "other-tab-token");
});

test("Web Lock 대기 중 로그아웃하면 이전 세대의 요청을 보내지 않는다", async () => {
  let run;
  const { session, refreshSession, requests } = setup({
    locks: { request: (_name, task) => new Promise((resolve) => { run = () => resolve(task()); }) },
  });
  const pending = refreshSession();
  session.signOut(true);
  run();
  assert.equal(requests.length, 0);
  assert.equal(await pending, false);
});

test("같은 세대의 갱신 호출들은 한 요청을 공유한다", async () => {
  const { session, refreshSession, requests } = setup();
  const first = refreshSession();
  assert.equal(refreshSession(), first);
  assert.equal(requests.length, 1);
  requests[0].resolve(response(200));
  assert.equal(await first, true);
  assert.equal(session.getStatus(), "authenticated");
});

for (const outcome of ["401", "503", "network-error"]) {
  test(`현재 세대의 갱신 ${outcome}은 원래 상태 규칙을 따른다`, async () => {
    const { session, refreshSession, requests } = setup();
    session.signIn("original-token");
    const pending = refreshSession();
    if (outcome === "network-error") requests[0].reject(new Error("offline"));
    else requests[0].resolve(response(Number(outcome)));
    assert.equal(await pending, false);
    assert.equal(session.getStatus(), outcome === "401" ? "anonymous" : "unreachable");
    assert.equal(session.getAccessToken(), null);
  });
}
