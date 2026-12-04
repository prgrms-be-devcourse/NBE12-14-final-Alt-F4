// auth 흐름: 로그인 → 내 정보. 로그인은 비밀번호 해시라 무거워서 kind:auth로 따로 본다 (D5 기준값 밖)
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { restOptions, flowSizes } from '../config/profiles.js';
import { api, expect, json } from '../lib/http.js';
import { login } from '../lib/auth.js';
import { identity, emails, prepareUsers, cleanupUsers } from '../lib/data.js';
import { writeSummary } from '../lib/summary.js';

const FLOW = 'auth';
assertEnv();
export const options = restOptions(FLOW);

export function prepare(sizes = flowSizes(FLOW)) {
  prepareUsers(FLOW, sizes.users);
  return { n: sizes.users };
}

export function run(data) {
  const n = (exec.vu.idInTest - 1) % data.n;
  const { email } = identity(SHORT, FLOW, n);

  const res = login(email, { kind: 'auth', tags: { flow: FLOW }, name: 'POST /auth/login' });
  const token = json(res, 'accessToken');
  check(res, {
    '로그인 200': (r) => r.status === 200,
    '토큰 Bearer·만료 1800초': (r) => json(r, 'tokenType') === 'Bearer' && json(r, 'expiresIn') === 1800,
  });

  const me = api('GET', '/users/me', { token, name: 'GET /users/me' });
  check(me, {
    '내 정보 200': (r) => r.status === 200,
    '내 이메일': (r) => json(r, 'email') === email,
  });

  if (exec.vu.iterationInScenario === 0) {
    const anon = api('GET', '/users/me', { kind: 'probe', expected: expect(401), name: 'GET /users/me (토큰 없음)' });
    check(anon, { '토큰 없으면 401': (r) => r.status === 401 });
  }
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
