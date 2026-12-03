import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import vm from "node:vm";
import ts from "typescript";

// 실제 에러 모듈을 실행하고 문구만 확인한다.
const source = ts.transpileModule(readFileSync(new URL("./errors.ts", import.meta.url), "utf8"), {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
}).outputText;

// TypeError를 넘긴다: vm의 새 context는 TypeError가 따로 있어, 넘기지 않으면 여기서 만든 TypeError가 instanceof에 걸리지 않는다
// (브라우저에서 fetch가 던지는 TypeError는 앱과 같은 TypeError다)
const exports = {};
vm.runInNewContext(source, { exports, TypeError });
const { ApiError, errorMessage, saveErrorMessage } = exports;

const UNKNOWN = "저장됐는지 확인하지 못했어요. 내용을 그대로 두고 다시 누르면 한 번만 저장돼요. 새로 입력한다면 먼저 목록에서 확인해 주세요.";
const CONNECTION = "서버에 연결할 수 없어요. 인터넷 연결을 확인해 주세요.";
const COMMON = "요청을 처리하지 못했어요. 잠시 후 다시 시도해 주세요.";

test("네트워크 오류(TypeError)는 저장 결과를 모른다는 문구", () => {
  assert.equal(saveErrorMessage(new TypeError("Failed to fetch")), UNKNOWN);
});

for (const status of [502, 503, 504]) {
  test(`앞단이 낸 ${status} 응답은 저장 결과를 모른다는 문구`, () => {
    assert.equal(saveErrorMessage(new ApiError(status, undefined, `요청이 실패했어요 (${status})`)), UNKNOWN);
  });
}

for (const [status, code, message, fieldErrors] of [
  [400, "INVALID_INPUT", "입력값이 올바르지 않습니다.", [{ field: "description", reason: "5000자 이하로 입력해 주세요." }]],
  [404, "CALENDAR_NOT_FOUND", "캘린더를 찾을 수 없습니다."],
  [409, "EVENT_VERSION_CONFLICT", "다른 곳에서 먼저 수정했습니다."],
  [422, "IDEMPOTENCY_KEY_REUSED", "이미 다른 요청에 쓴 Idempotency-Key입니다."],
  [500, "INTERNAL_SERVER_ERROR", "서버 오류가 발생했습니다."],
]) {
  test(`앱이 답한 ${status} 응답은 그 message 그대로`, () => {
    const error = new ApiError(status, code, message, fieldErrors);
    assert.equal(saveErrorMessage(error), message);
    assert.equal(saveErrorMessage(error), errorMessage(error));
  });
}

// 첫 요청이 아직 처리 중이라 결과를 모르지만, 서버 문구가 이미 "잠시 후 다시 시도"라 그대로 둔다
test("409 처리 중(IDEMPOTENCY_REQUEST_IN_PROGRESS)은 서버 문구 그대로", () => {
  const message = "같은 요청을 처리하고 있습니다. 잠시 후 다시 시도해 주세요.";
  assert.equal(saveErrorMessage(new ApiError(409, "IDEMPOTENCY_REQUEST_IN_PROGRESS", message)), message);
});

for (const value of ["x", null]) {
  test(`알 수 없는 값(${JSON.stringify(value)})은 공통 문구`, () => {
    assert.equal(saveErrorMessage(value), COMMON);
  });
}

test("errorMessage는 그대로: TypeError는 연결 문구", () => {
  assert.equal(errorMessage(new TypeError("Failed to fetch")), CONNECTION);
  assert.equal(errorMessage(new ApiError(503, undefined, "요청이 실패했어요 (503)")), "요청이 실패했어요 (503)");
});
