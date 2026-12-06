// event 흐름: 만들기 → 상세 → 기간 조회 → 수정 → 같은 version 동시 수정 5개 → 삭제 → 404
// 두 명(OWNER·EDITOR)이 캘린더 하나를 함께 쓰고, 관계 없는 사용자 1명이 403을 확인한다
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { restOptions, flowSizes } from '../config/profiles.js';
import { api, batch, req, expect, json, errorCode } from '../lib/http.js';
import { emails, prepareUsers, prepareSharedCalendars, cleanupUsers } from '../lib/data.js';
import { eventConflict, concurrentUnexpected, touchEventCounters, CONFLICT_CODES } from '../lib/metrics.js';
import { writeSummary, conflictLines } from '../lib/summary.js';
import { tok } from '../lib/token.js';

const FLOW = 'event';
const CONCURRENT = 5;
const HOUR = 3600 * 1000;
const DAY = 24 * HOUR;
assertEnv();
export const options = restOptions(FLOW);

export function prepare(sizes = flowSizes(FLOW)) {
  const users = prepareUsers(FLOW, sizes.users);
  const outsider = users.pop();
  const pairs = [];
  for (let k = 0; k + 1 < users.length; k += 2) pairs.push([users[k], users[k + 1]]);
  const calendars = prepareSharedCalendars(FLOW, pairs);
  return { n: sizes.users, users, calendars, outsider };
}

function iso(ms) {
  return new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
}

function body(title, startMs, version) {
  const b = { categoryId: null, title, description: null, location: null, isAllDay: false,
    startAt: iso(startMs), endAt: iso(startMs + HOUR), timezone: 'UTC' };
  if (version !== undefined) b.version = version;
  return b;
}

export function run(data) {
  if (exec.vu.iterationInScenario === 0) touchEventCounters();
  const i = (exec.vu.idInTest - 1) % data.users.length;
  const me = data.users[i];
  // soak: VU 번호가 돌아 같은 사용자를 쓸 수 있어 VU마다 다시 로그인한다 (lib/token.js). 관계 없는 사용자는 첫 반복에서만 쓴다
  const meT = tok(me);
  const calendarId = data.calendars[Math.floor(i / 2)];
  const title = `k6 ${SHORT} ev v${exec.vu.idInTest} i${exec.vu.iterationInScenario}`;
  // 내일 이후 시각 (VU·반복마다 흩어 놓는다), 분 단위
  const start = Math.floor((Date.now() + DAY + ((exec.vu.idInTest * 97 + exec.vu.iterationInScenario * 13) % 600) * 60000) / 60000) * 60000;

  const created = api('POST', '/events', {
    token: meT, kind: 'write', idem: true, name: 'POST /events', body: { calendarId, ...body(title, start) },
  });
  const id = json(created, 'id');
  check(created, {
    '일정 만들기 201': (r) => r.status === 201,
    '만든 일정 version 0·제목·시작': (r) => json(r, 'version') === 0 && json(r, 'title') === title
      && Date.parse(json(r, 'startAt')) === start,
  });
  if (!id) return sleep(ENV.thinkSec);

  const detail = api('GET', `/events/${id}`, { token: meT, name: 'GET /events/{id}' });
  check(detail, { '일정 상세 200·제목': (r) => r.status === 200 && json(r, 'title') === title });

  const range = api('GET', '/events', {
    token: meT, name: 'GET /events (기간)',
    query: { from: iso(start - DAY), to: iso(start + DAY), timezone: 'UTC', calendarIds: calendarId },
  });
  check(range, { '기간 조회에 만든 일정': (r) => r.status === 200 && (json(r) || []).some((e) => e.id === id) });

  const updated = api('PATCH', `/events/${id}`, {
    token: meT, kind: 'write', idem: true, name: 'PATCH /events/{id}', body: body(`${title} 수정`, start + HOUR, 0),
  });
  check(updated, {
    '일정 수정 200·version 증가': (r) => r.status === 200 && json(r, 'version') > 0,
    '수정한 제목·시간': (r) => json(r, 'title') === `${title} 수정` && Date.parse(json(r, 'startAt')) === start + HOUR,
  });
  let version = json(updated, 'version');

  // 같은 version으로 동시에 5개: 하나만 성공하고 나머지는 409 (Idempotency-Key는 서로 다르게)
  const reqs = Array.from({ length: CONCURRENT }, (_, k) => req('PATCH', `/events/${id}`, {
    token: meT, kind: 'write', idem: true, expected: expect(409), name: 'PATCH /events/{id} (동시)',
    body: body(`${title} 동시${k}`, start, version),
  }));
  const results = batch(reqs);
  let ok = 0;
  for (const r of results) {
    if (r.status === 200) {
      ok += 1;
      version = Math.max(version, json(r, 'version'));
    } else if (r.status === 409) {
      const code = errorCode(r);
      eventConflict.add(1, { code: CONFLICT_CODES.includes(code) ? code : 'OTHER' });
    }
  }
  if (ok !== 1) concurrentUnexpected.add(1);
  check(results, {
    '동시 수정 성공 1개': () => ok === 1,
    '나머지는 409': (rs) => rs.every((r) => r.status === 200 || r.status === 409),
  });

  if (exec.vu.iterationInScenario === 0) {
    const anon = api('GET', `/events/${id}`, { kind: 'probe', expected: expect(401), name: 'GET /events/{id} (토큰 없음)' });
    check(anon, { '토큰 없으면 401': (r) => r.status === 401 });
    const stranger = api('GET', `/events/${id}`, {
      token: data.outsider.t, kind: 'probe', expected: expect(403), name: 'GET /events/{id} (관계 없음)',
    });
    check(stranger, { '관계 없는 사용자 403': (r) => r.status === 403 });
  }

  const del = api('DELETE', `/events/${id}`, {
    token: meT, kind: 'write', name: 'DELETE /events/{id}', query: { version },
  });
  check(del, { '일정 삭제 204': (r) => r.status === 204 });

  const gone = api('GET', `/events/${id}`, {
    token: meT, kind: 'probe', expected: expect(404), name: 'GET /events/{id} (삭제 뒤)',
  });
  check(gone, { '삭제 뒤 404': (r) => r.status === 404 });
  sleep(ENV.thinkSec);
}

export function cleanup(data) {
  cleanupUsers(emails(SHORT, FLOW, data.n));
}

export function setup() {
  try {
    return prepare();
  } catch (e) {
    cleanupUsers(emails(SHORT, FLOW, flowSizes(FLOW).users), { drain: false });
    throw e;
  }
}
export default run;
export const teardown = cleanup;
export const handleSummary = (data) => writeSummary(data, conflictLines(data));
