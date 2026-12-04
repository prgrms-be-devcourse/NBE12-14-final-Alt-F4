// calendar 흐름: 그룹 목록 → 캘린더 만들기 → 상세 → 수정 → 초대 링크 → 다른 사용자 수락 → 알림 끄기 → 삭제 → 404
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { restOptions, flowSizes } from '../config/profiles.js';
import { api, expect, json } from '../lib/http.js';
import { emails, prepareUsers, cleanupUsers } from '../lib/data.js';
import { writeSummary } from '../lib/summary.js';
import { tok } from '../lib/token.js';

const FLOW = 'calendar';
assertEnv();
export const options = restOptions(FLOW);

export function prepare(sizes = flowSizes(FLOW)) {
  return { n: sizes.users, users: prepareUsers(FLOW, sizes.users) };
}

export function run(data) {
  const n = data.users.length;
  const i = (exec.vu.idInTest - 1) % n;
  const owner = data.users[i];
  const partner = data.users[(i + 1) % n];
  // soak: 이웃 VU와 사용자를 같이 써서 VU마다 다시 로그인한다 (lib/token.js)
  const ownerT = tok(owner);
  const partnerT = tok(partner);
  const name = `k6 ${SHORT} cal v${exec.vu.idInTest} i${exec.vu.iterationInScenario}`;

  const groups = api('GET', '/groups', { token: ownerT, name: 'GET /groups' });
  check(groups, { '그룹 목록 200': (r) => r.status === 200 && Array.isArray(json(r)) });

  const created = api('POST', '/calendars', {
    token: ownerT, kind: 'write', idem: true, name: 'POST /calendars',
    body: { name, color: '#3366FF', timezone: 'UTC', groupId: owner.g },
  });
  const id = json(created, 'id');
  check(created, {
    '캘린더 만들기 201': (r) => r.status === 201,
    '만든 사람 OWNER·내 그룹': (r) => json(r, 'role') === 'OWNER' && json(r, 'groupId') === owner.g,
  });
  if (!id) return sleep(ENV.thinkSec);

  const detail = api('GET', `/calendars/${id}`, { token: ownerT, name: 'GET /calendars/{id}' });
  check(detail, { '캘린더 상세 200·이름': (r) => r.status === 200 && json(r, 'name') === name });

  // PATCH는 모든 칸을 보낸다 (안 보낸 칸은 비워진다)
  const updated = api('PATCH', `/calendars/${id}`, {
    token: ownerT, kind: 'write', name: 'PATCH /calendars/{id}',
    body: { name: `${name} 수정`, description: 'k6', color: '#22AA66', timezone: 'UTC' },
  });
  check(updated, { '캘린더 수정 200·이름 바뀜': (r) => r.status === 200 && json(r, 'name') === `${name} 수정` });

  const link = api('POST', `/calendars/${id}/invite-links`, {
    token: ownerT, kind: 'write', name: 'POST /calendars/{id}/invite-links', body: { role: 'EDITOR' },
  });
  check(link, { '초대 링크 201·EDITOR': (r) => r.status === 201 && json(r, 'role') === 'EDITOR' });

  const accepted = api('POST', `/calendar-invite-links/${json(link, 'token')}/accept`, {
    token: partnerT, kind: 'write', name: 'POST /calendar-invite-links/{token}/accept', body: { groupId: partner.g },
  });
  check(accepted, { '초대 수락 200·캘린더 id': (r) => r.status === 200 && json(r, 'calendarId') === id });

  const notif = api('PATCH', `/calendars/${id}/notification`, {
    token: partnerT, kind: 'write', name: 'PATCH /calendars/{id}/notification', body: { notificationEnabled: false },
  });
  check(notif, { '알림 끄기 204': (r) => r.status === 204 });

  const del = api('DELETE', `/calendars/${id}`, { token: ownerT, kind: 'write', name: 'DELETE /calendars/{id}' });
  check(del, { '캘린더 삭제 204': (r) => r.status === 204 });

  const gone = api('GET', `/calendars/${id}`, {
    token: ownerT, kind: 'probe', expected: expect(404), name: 'GET /calendars/{id} (삭제 뒤)',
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
export const handleSummary = (data) => writeSummary(data);
