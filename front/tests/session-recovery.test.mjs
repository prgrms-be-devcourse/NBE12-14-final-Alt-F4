import assert from "node:assert/strict";
import test from "node:test";
import { act } from "react";
import { setup, dom } from "./helpers/session-ui.mjs";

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
