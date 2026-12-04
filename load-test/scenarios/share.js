// share 흐름 (D7 최소): 캘린더 만들기 → 공개 공유 → 공유 상세 → 다른 사용자 구독 → 탐색 홈 → 공유·캘린더 삭제
// 일정을 쓰지 않는 별도 캘린더에서 한다 (공유 구독자도 알림 대상이라 다른 흐름을 오염시킨다). 이미지 업로드는 하지 않는다 (실제 S3)
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { restOptions, flowSizes } from '../config/profiles.js';
import { api, json } from '../lib/http.js';
import { emails, prepareUsers, cleanupUsers } from '../lib/data.js';
import { writeSummary } from '../lib/summary.js';
import { tok } from '../lib/token.js';

const FLOW = 'share';
assertEnv();
export const options = restOptions(FLOW);

export function prepare(sizes = flowSizes(FLOW)) {
  return { n: sizes.users, users: prepareUsers(FLOW, sizes.users) };
}

export function run(data) {
  const n = data.users.length;
  const i = (exec.vu.idInTest - 1) % n;
  const owner = data.users[i];
  const subscriber = data.users[(i + 1) % n];
  // soak: 이웃 VU와 사용자를 같이 써서 VU마다 다시 로그인한다 (lib/token.js)
  const ownerT = tok(owner);
  const subscriberT = tok(subscriber);
  const title = `k6 ${SHORT} share v${exec.vu.idInTest} i${exec.vu.iterationInScenario}`;

  const cal = api('POST', '/calendars', {
    token: ownerT, kind: 'write', idem: true, name: 'POST /calendars',
    body: { name: title, timezone: 'UTC', groupId: owner.g },
  });
  const calendarId = json(cal, 'id');
  check(cal, { '공유용 캘린더 201': (r) => r.status === 201 });
  if (!calendarId) return sleep(ENV.thinkSec);

  const share = api('POST', '/shares', {
    token: ownerT, kind: 'write', name: 'POST /shares',
    body: { title, calendarIds: [calendarId], isPublic: true, tags: ['k6'] },
  });
  const shareId = json(share, 'shareId');
  check(share, { '공유 만들기 201·공유 id': (r) => r.status === 201 && !!shareId });

  if (shareId) {
    const detail = api('GET', `/shares/${shareId}`, { name: 'GET /shares/{id}' });
    check(detail, { '공유 상세 200(로그인 없이)': (r) => r.status === 200 && json(r, 'title') === title });

    const sub = api('POST', `/shares/${shareId}/subscriptions`, {
      token: subscriberT, kind: 'write', name: 'POST /shares/{id}/subscriptions',
      body: { groupName: `k6 ${SHORT} 구독`, calendarIds: [calendarId] },
    });
    check(sub, { '공유 구독 201': (r) => r.status === 201 });
  }

  const home = api('GET', '/explore-home', { name: 'GET /explore-home' });
  check(home, { '탐색 홈 200(로그인 없이)': (r) => r.status === 200 });

  if (shareId) {
    const delShare = api('DELETE', `/shares/${shareId}`, { token: ownerT, kind: 'write', name: 'DELETE /shares/{id}' });
    check(delShare, { '공유 삭제 204': (r) => r.status === 204 });
  }
  const delCal = api('DELETE', `/calendars/${calendarId}`, { token: ownerT, kind: 'write', name: 'DELETE /calendars/{id}' });
  check(delCal, { '캘린더 삭제 204': (r) => r.status === 204 });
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
