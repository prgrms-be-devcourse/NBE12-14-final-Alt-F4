// sync smoke 전용 probe (D7: 부하 시나리오에는 넣지 않고 한 번만 확인한다)
//   토큰 없는 CONNECT, Origin 세 가지, 관계 없는 사용자의 구독, /topic 직접 SEND, RECEIPT, 하트비트를 멈췄을 때 끊기는 시간
import { check } from 'k6';
import { Trend } from 'k6/metrics';
import { SHORT, IS_PROD, PROD_FRONT_ORIGIN } from '../config/env.js';
import { req, sendAsync, json } from './http.js';
import { StompConnection } from './stomp.js';

const receiptMs = new Trend('probe_receipt', true);
const heartbeatCloseMs = new Trend('probe_heartbeat_close', true);

const ALLOWED_ORIGIN = IS_PROD ? PROD_FRONT_ORIGIN : 'http://localhost:3000';  // 로컬은 프론트 개발 서버
const OTHER_ORIGIN = 'http://evil.example';
const HEARTBEAT_WAIT_MS = 75000;

export function runProbe(p) {
  if (!p) return;
  const topic = `/topic/calendars/${p.cal}`;
  const tags = { flow: 'sync', role: 'probe' };
  const log = (msg) => console.log(`[probe] ${msg}`);
  const t0 = Date.now();

  // 1. 토큰 없는 CONNECT: HTTP 업그레이드는 성공하고 STOMP ERROR 프레임 뒤 1002로 닫힌다
  const noToken = { error: null, code: null };
  new StompConnection({
    role: 'probe', tags, expectError: true,
    onError: (f) => { if (f.command === 'ERROR') noToken.error = f.headers.message; },
    onClose: (e) => {
      noToken.code = e && e.code;
      log(`토큰 없음: ERROR "${noToken.error}", 종료 코드 ${noToken.code}`);
      check(noToken, {
        'probe 토큰 없는 CONNECT → ERROR 프레임': (x) => !!x.error,
        'probe 토큰 없는 CONNECT → 1002 종료': (x) => x.code === 1002,
      });
    },
  }).open();

  // 2. Origin: 허용 → 연결, 다른 곳 → 핸드셰이크 실패, 없음 → 같은 출처로 보고 연결 (아래 main)
  const other = { handshakeError: null, connected: false };
  new StompConnection({
    token: p.owner.t, origin: OTHER_ORIGIN, role: 'probe', tags, expectError: true,
    onConnected: () => { other.connected = true; },
    onError: (f) => { if (f.command === 'WS_ERROR') other.handshakeError = f.headers.message; },
    onClose: () => {
      log(`다른 Origin(${OTHER_ORIGIN}): 연결 ${other.connected ? '됨' : '안 됨'}, 오류 "${other.handshakeError}"`);
      check(other, { 'probe 다른 Origin → 핸드셰이크 실패': (x) => !x.connected && !!x.handshakeError });
    },
  }).open();

  const allowed = new StompConnection({
    token: p.owner.t, origin: ALLOWED_ORIGIN, role: 'probe', tags,
    onConnected: () => {
      log(`허용 Origin(${ALLOWED_ORIGIN}): 연결됨`);
      check(true, { 'probe 허용 Origin → 연결': (x) => x });
      allowed.close();
    },
  }).open();

  // 3. main: Origin 없이 연결해 구독(RECEIPT), outsider: 관계 없는 사용자의 구독 (서버가 조용히 버린다)
  const state = { mainSignals: [], outsiderSignals: [], outsiderReceipt: false, mainReceipt: null, createdId: null };
  const main = new StompConnection({
    token: p.owner.t, role: 'probe', tags,
    onConnected: () => {
      const sentAt = Date.now();
      main.subscribe(topic, (at) => {
        state.mainReceipt = at - sentAt;
        receiptMs.add(state.mainReceipt, tags);
      });
    },
    onMessage: (f) => state.mainSignals.push(f.body),
  }).open();
  const outsider = new StompConnection({
    token: p.outsider.t, role: 'probe', tags,
    onConnected: () => outsider.subscribe(topic, () => { state.outsiderReceipt = true; }),
    onMessage: (f) => state.outsiderSignals.push(f.body),
  }).open();

  // 4. 3초 뒤: /topic으로 가짜 신호 SEND(버려져야 함) → 일정 하나 만들기 → 4초 뒤 판정
  setTimeout(() => {
    main.send(topic, JSON.stringify({ type: 'EVENTS_CHANGED', calendarId: p.cal, eventId: -1 }));
    const at = Math.floor((Date.now() + 2 * 86400000) / 60000) * 60000;
    sendAsync(req('POST', '/events', {
      token: p.owner.t, kind: 'write', idem: true, name: 'POST /events', tags: { flow: 'sync' },
      body: { calendarId: p.cal, title: `k6 ${SHORT} probe`, isAllDay: false,
        startAt: new Date(at).toISOString(), endAt: new Date(at + 3600000).toISOString(), timezone: 'UTC' },
    })).then((res) => { state.createdId = json(res, 'id'); });

    setTimeout(() => {
      const ids = state.mainSignals.map((b) => { try { return JSON.parse(b).eventId; } catch (e) { return null; } });
      // RECEIPT는 판정하지 않고 기록만 한다 (이 서버는 보내지 않음)
      log(`RECEIPT: 허용된 구독 ${state.mainReceipt === null ? '안 옴' : `${state.mainReceipt}ms`}, 거부된 구독 ${state.outsiderReceipt ? '옴' : '안 옴'}`);
      log(`신호: 내 연결 ${ids.length}개 (eventId ${ids.join(',')}), 관계 없는 사용자 ${state.outsiderSignals.length}개, /topic 직접 SEND 전달 ${ids.includes(-1) ? '됨' : '안 됨'}`);
      check(state, {
        'probe 관계 없는 사용자 신호 0개': (x) => x.outsiderSignals.length === 0,
        'probe /topic 직접 SEND 무시': () => !ids.includes(-1),
        'probe 내 쓰기 신호 1개': (x) => ids.length === 1 && ids[0] === x.createdId,
      });
      main.close();
      outsider.close();
    }, 4000);
  }, 3000);

  // 5. 하트비트를 선언(10초)하고 보내지 않으면 서버가 언제 끊는가
  let silentTimer = null;
  const silent = new StompConnection({
    token: p.owner.t, role: 'probe', tags, sendHeartbeat: false, expectError: true,
    onClose: () => {
      if (silentTimer) clearTimeout(silentTimer);
      if (silent.closedByMe) return;
      const took = Date.now() - t0;
      heartbeatCloseMs.add(took, tags);
      log(`하트비트를 안 보낸 연결: ${(took / 1000).toFixed(1)}초 뒤 서버가 닫음`);
      check(took, { 'probe 하트비트 없으면 서버가 끊음': (x) => x < HEARTBEAT_WAIT_MS });
    },
  }).open();
  silentTimer = setTimeout(() => {
    if (!silent.closed) {
      log(`하트비트를 안 보낸 연결: ${HEARTBEAT_WAIT_MS / 1000}초 동안 안 끊김`);
      check(false, { 'probe 하트비트 없으면 서버가 끊음': (x) => x });
      silent.close();
    }
  }, HEARTBEAT_WAIT_MS);
}

export function probeLines(data) {
  const m = (key, stat) => {
    const x = data.metrics[key];
    return x && x.values ? x.values[stat] : undefined;
  };
  const checks = data.metrics['checks{scenario:probe}'];
  if (!checks || !checks.values || (checks.values.passes ?? 0) + (checks.values.fails ?? 0) === 0) return [];
  const ms = (x) => (x === undefined ? '-' : `${x.toFixed(0)}ms`);
  return [
    '',
    `probe        check 통과 ${checks.values.passes}, 실패 ${checks.values.fails}`,
    `             RECEIPT ${m('probe_receipt', 'max') === undefined ? '안 옴' : ms(m('probe_receipt', 'max'))}, 하트비트 없을 때 끊김 ${ms(m('probe_heartbeat_close', 'max'))}`,
  ];
}
