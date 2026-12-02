import assert from "node:assert/strict";
import test from "node:test";
import { act } from "react";
import { setup } from "./helpers/session-ui.mjs";

async function clickLogout(app) {
  await act(async () => app.container.querySelector("[data-testid=logout]").click());
}

async function finish(app, kind) {
  await act(async () => {
    const request = app.requests.at(-1);
    if (kind === "network") request.reject(new TypeError("offline"));
    else request.resolve(new Response(kind === 204 ? null : JSON.stringify({ detail: "서버 오류" }), {
      status: kind, headers: { "Content-Type": "application/json" },
    }));
  });
}

for (const kind of ["network", 503]) {
  test(`로그아웃 ${kind} 실패는 세션·입력·캐시를 지우거나 이동하지 않는다`, async () => {
    const app = setup({ withLogout: true });
    try {
      await app.mount(); await clickLogout(app); await finish(app, kind);
      assert.equal(app.session.getStatus(), "authenticated");
      assert.equal(app.input()?.value, "작성 중인 일정");
      assert.deepEqual(app.cached(), ["내 캘린더"]);
      assert.equal(app.routes.length, 0);
      assert.equal(app.logoutState().pending, false);
      assert.ok(app.logoutState().error);
    } finally { await app.cleanup(); }
  });
}

test("로그아웃 성공을 확인한 뒤 세션과 캐시를 지우고 로그인 화면으로 이동한다", async () => {
  const app = setup({ withLogout: true });
  try {
    await app.mount(); await clickLogout(app);
    assert.equal(app.session.getStatus(), "authenticated");
    assert.equal(app.requests[0].url, "https://api.example.test/api/v1/auth/logout");
    assert.equal(app.requests[0].options.credentials, "include");
    assert.equal(app.requests[0].options.headers.has("Authorization"), false);
    await finish(app, 204);
    assert.equal(app.session.getStatus(), "anonymous");
    assert.equal(app.session.wasSignedOutByUser(), true);
    assert.equal(app.cached(), undefined);
    assert.equal(app.input() === null, true);
    assert.equal(app.routes.at(-1), "/login");
  } finally { await app.cleanup(); }
});

test("같은 순간에 로그아웃을 두 번 호출해도 요청은 하나만 보낸다", async () => {
  const app = setup({ withLogout: true });
  try {
    await app.mount();
    await act(async () => {
      void app.logoutState().logout();
      void app.logoutState().logout();
    });
    assert.equal(app.requests.length, 1);
    await finish(app, 204);
  } finally { await app.cleanup(); }
});

test("로그아웃 실패 뒤 다시 시도해서 성공할 수 있다", async () => {
  const app = setup({ withLogout: true });
  try {
    await app.mount(); await clickLogout(app); await finish(app, 503);
    await clickLogout(app);
    assert.equal(app.requests.length, 2);
    assert.equal(app.logoutState().pending, true);
    await finish(app, 204);
    assert.equal(app.session.getStatus(), "anonymous");
    assert.equal(app.routes.at(-1), "/login");
  } finally { await app.cleanup(); }
});

test("실패 안내창의 재시도는 창을 유지한 채 성공 후 로그아웃한다", async () => {
  const app = setup({ withLogout: true });
  try {
    await app.mount(); await clickLogout(app); await finish(app, "network");
    const dialog = document.querySelector("dialog");
    assert.equal(dialog?.open, true);
    assert.match(dialog.textContent, /로그아웃을 완료하지 못했어요/);
    assert.match(dialog.textContent, /서버에 연결할 수 없어요/);
    await act(async () => [...dialog.querySelectorAll("button")].find(el => el.textContent === "다시 시도").click());
    assert.equal(document.querySelector("dialog") === dialog, true);
    assert.equal(app.requests.length, 2);
    assert.equal([...dialog.querySelectorAll("button")].every(el => el.disabled), true);
    await finish(app, 204);
    assert.equal(app.session.getStatus(), "anonymous");
    assert.equal(document.querySelector("dialog") === null, true);
  } finally { await app.cleanup(); }
});

test("실패 안내창을 취소하면 로그인과 작성 내용을 유지한다", async () => {
  const app = setup({ withLogout: true });
  try {
    await app.mount(); await clickLogout(app); await finish(app, 503);
    await act(async () => [...document.querySelectorAll("button")].find(el => el.textContent === "취소").click());
    assert.equal(document.querySelector("dialog") === null, true);
    assert.equal(app.session.getStatus(), "authenticated");
    assert.equal(app.input()?.value, "작성 중인 일정");
    assert.deepEqual(app.cached(), ["내 캘린더"]);
    assert.equal(app.routes.length, 0);
    assert.equal(app.logoutState().error, null);
  } finally { await app.cleanup(); }
});
