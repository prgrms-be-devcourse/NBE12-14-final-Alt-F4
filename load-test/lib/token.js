// soak 토큰 갱신. 액세스 토큰은 30분(+ 서버 시계 오차 60초)이면 만료돼서 오래 돌리면 다시 받아야 한다
//   soak가 아니면 setup 토큰을 그대로 쓴다 (smoke·load·stress·spike는 지금과 같음)
//   사용자(이메일)마다 VU 안에 { access, rt, due }를 둔다 (모듈 변수는 VU마다 따로)
//   own: 이 사용자를 이 VU만 쓰면 setup에서 받은 리프레시로 재발급한다 (회전까지 확인)
//     여러 VU가 같은 사용자를 쓰면 VU마다 다시 로그인한다. 같은 리프레시를 30초 넘게 간격을 두고 두 번 쓰면
//     서버가 그 사용자의 토큰 가족을 모두 폐기하기 때문이다
//   쿠키는 직접 넘긴다: VU 쿠키 저장소는 iteration마다 비워지고, VU 하나가 사용자 여럿을 써서 서로 덮어쓴다
//   재발급·로그인이 실패하면 token_refresh_failed를 세고, 5초 뒤 확인 때 로그인으로 되살린다
//   동기(tok): 연결을 들고 있지 않은 VU. 비동기(renewDue + current): STOMP VU (동기 http는 이벤트 루프를 막아 하트비트가 끊긴다)
import { Counter } from 'k6/metrics';
import { ENV } from '../config/env.js';
import { req, send, sendAsync, json } from './http.js';
import { loginReq } from './auth.js';

export const TOKEN_RENEWAL = ENV.testType === 'soak';
// 갱신 시각: 기본은 발급 뒤 만료 시간(expiresIn)의 80% (30분이면 24분). REFRESH_AFTER_SEC로 덮어쓴다 (짧은 확인용)
const AFTER_SEC = __ENV.REFRESH_AFTER_SEC ? Number(__ENV.REFRESH_AFTER_SEC) : null;
// setup이 몇 초 안에 모두 발급해서 갱신이 한꺼번에 몰리지 않게 사용자마다 최대 60초(갱신 간격의 10% 이하) 흩뜨린다
const JITTER_MAX_MS = 60000;
const RETRY_MS = 5000;

const renewed = new Counter('token_renewed');
const failed = new Counter('token_refresh_failed');
const entries = {};
let touched = false;

function refreshCookie(res) {
  const c = res && res.cookies && res.cookies.refresh_token;
  return c && c.length ? c[0].value : null;
}

// setup 로그인 응답에서 갱신에 필요한 값: e 이메일, rt 리프레시, at 발급 시각, x 만료까지 초
export function tokenFields(email, res) {
  return { e: email, rt: refreshCookie(res), at: Date.now(), x: json(res, 'expiresIn') || 1800 };
}

function dueAt(at, expiresInSec) {
  const span = AFTER_SEC !== null ? AFTER_SEC * 1000 : expiresInSec * 1000 * 0.8;
  return at + span + Math.random() * Math.min(JITTER_MAX_MS, span * 0.1);
}

function entry(user) {
  if (!touched) {
    // D5: 검증 지표는 먼저 add(0)
    touched = true;
    failed.add(0);
    renewed.add(0, { how: 'refresh' });
    renewed.add(0, { how: 'login' });
  }
  let e = entries[user.e];
  if (!e) {
    e = { access: user.t, rt: user.rt, due: dueAt(user.at, user.x), busy: false };
    entries[user.e] = e;
  }
  return e;
}

function renewReq(user, e, own) {
  if (own && e.rt) {
    return ['refresh', req('POST', '/auth/refresh', {
      kind: 'token', name: 'POST /auth/refresh', cookies: { refresh_token: { value: e.rt, replace: true } },
    })];
  }
  return ['login', loginReq(user.e, { kind: 'token', name: 'POST /auth/login (토큰 갱신)' })];
}

function apply(user, e, res, how) {
  e.busy = false;
  const access = res && res.status === 200 ? json(res, 'accessToken') : null;
  if (!access) {
    failed.add(1, { how });
    console.warn(`[token] ${how} 실패: ${res && res.status} ${user.e}`);
    // 결과를 모르는 재발급도 서버가 리프레시를 썼을 수 있어 다시 쓰지 않는다 (30초 뒤 재사용이면 가족 폐기)
    e.rt = null;
    e.due = Date.now() + RETRY_MS;
    return;
  }
  e.access = access;
  e.rt = refreshCookie(res) || e.rt;
  e.due = dueAt(Date.now(), json(res, 'expiresIn') || 1800);
  renewed.add(1, { how });
}

// 동기: 갱신 시각이 지났으면 바로 재발급(또는 로그인)하고 지금 토큰을 돌려준다
export function tok(user, { own = false } = {}) {
  if (!TOKEN_RENEWAL) return user.t;
  const e = entry(user);
  if (!e.busy && Date.now() >= e.due) {
    const [how, r] = renewReq(user, e, own);
    apply(user, e, send(r), how);
  }
  return e.access;
}

// 지금 토큰 (갱신하지 않음). STOMP VU는 이것과 renewDue를 쓴다
export function current(user) {
  return TOKEN_RENEWAL ? entry(user).access : user.t;
}

// 비동기: 갱신 시각이 지난 사용자를 http.asyncRequest로 갱신한다 (타이머로 주기적으로 부른다)
export function renewDue(users, { own = true } = {}) {
  if (!TOKEN_RENEWAL) return;
  const now = Date.now();
  for (const user of users) {
    const e = entry(user);
    if (e.busy || now < e.due) continue;
    e.busy = true;
    const [how, r] = renewReq(user, e, own);
    sendAsync(r).then((res) => apply(user, e, res, how), () => apply(user, e, { status: 0 }, how));
  }
}

// 요약 줄 (combined handleSummary)
export function tokenLines(data) {
  const c = (key) => {
    const m = data.metrics[key];
    return (m && m.values && m.values.count) || 0;
  };
  return ['', `토큰 갱신    재발급 ${c('token_renewed{how:refresh}')}, 다시 로그인 ${c('token_renewed{how:login}')}, 실패 ${c('token_refresh_failed')}`];
}
