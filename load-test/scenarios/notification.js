// notification 흐름 (PR 3): 일정 알림 SSE의 지연·누락·중복, 알림 끈 사용자·본인 제외
//   그룹마다 캘린더 하나: 쓰는 사용자 W(OWNER), 알림 켠 사용자 on명, 끈 사용자 off명 (끈 사용자는 쓰기 전에 끈다)
//   받는 VU: 사용자마다 SSE 하나. sse.open은 닫힐 때까지 VU를 막으므로 받는 동안 다른 일을 못 한다
//     닫은 뒤 같은 VU가 GET /notifications로 서버에 저장된 이번 실행의 알림을 모아 SSE로 받은 것과 대조한다
//   쓰는 VU: warmupSec 뒤 일정한 속도로 W가 자기 캘린더에 일정 하나를 만들기 → 수정 → 삭제
//   흐름: 일정 쓰기 → 이력 → 아웃박스 → 워커(2초 쉬고 최대 100건, 하나씩) → 알림 저장 → 커밋 뒤 SSE. 서버는 놓친 알림을 다시 보내지 않는다
import { check, sleep } from 'k6';
import exec from 'k6/execution';
import sse from 'k6/x/sse';
import { Counter, Trend } from 'k6/metrics';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { notifOptions, notifSize, flowSizes } from '../config/profiles.js';
import { req, send, api, batch, json } from '../lib/http.js';
import { emails, prepareUsers, prepareSharedCalendars, cleanupUsers } from '../lib/data.js';
import { writeSummary } from '../lib/summary.js';
import { runNotifProbe } from '../lib/notif-probe.js';
import { spreadDelayMs } from '../lib/stage.js';
import { TOKEN_RENEWAL, tok } from '../lib/token.js';

const FLOW = 'notification';
const HOUR = 3600 * 1000;
const DAY = 24 * HOUR;
// 닫기 직전 이 시간 안에 저장된 알림은 아직 전달 중일 수 있어 누락에 넣지 않는다
//   받는 사람이 많거나 DB가 느리면(저장 → 커밋 → SSE) 늘린다
const CLOSE_MARGIN_MS = Number(__ENV.NOTIF_CLOSE_MARGIN_MS || 1000);
// 쓰기가 아직 이어지는 중에 닫는 연결(spike 추가 연결)은 닫기 직전 이 시간 안에 저장된 알림을 대조에서 뺀다
//   저장 → 커밋 → SSE 사이에 닫혀 못 받은 것은 서버 탓이 아니다 (드레인 뒤에 닫는 연결은 CLOSE_MARGIN_MS로 미전달을 센다)
const MID_WRITE_SKIP_MS = 5000;
const PAGE_SIZE = 2000;
// soak: 서버 SSE emitter 타임아웃 (NotificationSseService 30분). 이 근처에서 닫히면 정상으로 보고 다시 연결한다
const SERVER_TIMEOUT_MS = 30 * 60 * 1000;
// soak 짧은 확인용: 이 시간마다 클라이언트가 직접 닫고 다시 연결한다 (서버 30분을 기다리지 않고 재연결·구간 대조 확인). 0이면 끔
const RECONNECT_SEC = TOKEN_RENEWAL ? Number(__ENV.NOTIF_RECONNECT_SEC || 0) : 0;
// 클라이언트가 직접 닫은 뒤 이 시간까지 저장된 알림은 재연결 틈으로 본다 (windowOf)
const CLIENT_GAP_MS = 31000;

assertEnv();
export const options = notifOptions();

const latency = new Trend('notif_latency', true);
const missing = new Counter('notif_missing');
const dup = new Counter('notif_dup');
// 알림 끈 사용자·본인이 받음, 다른 실행의 알림
const unexpected = new Counter('notif_unexpected');
const pendingAtClose = new Counter('notif_pending_at_close');
const expectedNotifs = new Counter('notif_expected');
const receivedNotifs = new Counter('notif_received');
// 켠 사용자에게 저장된 이번 실행의 알림 (= 성공한 쓰기 × 켠 사용자 수인지 요약에서 본다)
const stored = new Counter('notif_stored');
// 대조용 알림 목록을 못 가져온 받는 VU (그 VU는 대조가 빠지므로 기대 0)
const verifyFailed = new Counter('notif_verify_failed');
// createdAt을 읽지 못해 대조에서 빠진 알림 (기대 0)
const unparsed = new Counter('notif_unparsed');
const writesOk = new Counter('notif_writes_ok');
const sseOpened = new Counter('sse_conn_opened');
const sseClosed = new Counter('sse_conn_closed');
const sseErrors = new Counter('sse_errors');
// soak: 다시 연결한 수 (server_timeout: 서버 30분, client: NOTIF_RECONNECT_SEC), 다시 연결하는 틈에 저장돼 못 받은 알림 (기록만)
const sseReconnects = new Counter('sse_reconnects');
const reconnectGap = new Counter('notif_reconnect_gap');

// sizes: { users, groups, on, off, probe } (profiles.flowSizes). combined(PR 4)가 다른 규모를 넘길 수 있다
export function prepare(sizes = flowSizes(FLOW)) {
  const per = 1 + sizes.on + sizes.off;
  const users = prepareUsers(FLOW, sizes.users);
  const members = [];
  for (let k = 0; k < sizes.groups; k += 1) members.push(users.slice(k * per, (k + 1) * per));
  const calendars = prepareSharedCalendars(FLOW, members);
  // 끈 사용자는 쓰기 전에 끈다 (받는 사람은 워커가 처리하는 시점의 설정으로 정해진다)
  const offs = [];
  members.forEach((m, k) => m.slice(1 + sizes.on).forEach((u) => offs.push(req('PATCH', `/calendars/${calendars[k]}/notification`, {
    token: u.t, body: { notificationEnabled: false }, kind: 'setup', tags: { flow: FLOW }, name: 'PATCH /calendars/{id}/notification',
  }))));
  batch(offs).forEach((r, i) => {
    if (r.status !== 204) throw new Error(`알림 끄기 실패 (${i}번째): ${r.status} ${String(r.body || '').slice(0, 200)}`);
  });
  // 사용자는 객체째 둔다 (soak 토큰 갱신에 이메일·리프레시가 필요하다, lib/token.js)
  const groups = members.map((m, k) => ({ cal: calendars[k], w: m[0], on: m.slice(1, 1 + sizes.on), off: m.slice(1 + sizes.on) }));
  // 받는 VU 목록도 여기서 정한다 (combined가 다른 규모를 넘겨도 receive가 data와 맞게)
  const data = { n: sizes.users, groups, receivers: receivers(groups, sizes.self) };
  if (sizes.probe) {
    const [a, c] = users.slice(sizes.groups * per);
    const [cal1, cal2] = prepareSharedCalendars(FLOW, [[a, c], [a, c]]);
    data.probe = { a: a.t, c: c.t, cal1, cal2 };
  }
  return data;
}

// 받는 VU 목록: 켠 사용자, 끈 사용자, (smoke) 본인
function receivers(groups, self) {
  const list = [];
  groups.forEach((g) => {
    g.on.forEach((u) => list.push({ u, role: 'on' }));
    g.off.forEach((u) => list.push({ u, role: 'off' }));
    if (self) list.push({ u: g.w, role: 'self' });
  });
  return list;
}

// createdAt은 마이크로초까지 와서 소수점 아래 3자리로 자른 뒤 읽는다
function parseInstant(v) {
  return Date.parse(String(v).replace(/(\.\d{3})\d+/, '$1'));
}

// 제목 끝의 {runId}|{seq}|{sendMs}에서 보낸 시각을 읽는다
function sendMsOf(title) {
  const m = /\|(\d+)\|(\d+)$/.exec(String(title || ''));
  return m ? Number(m[2]) : NaN;
}

// 서버에 저장된 이 사용자의 알림 중 이번 실행 것 (id로 중복 제거)
function storedNotifications(token, tags) {
  const byId = {};
  for (let page = 0; page < 50; page += 1) {
    // 사용자 흐름이 아니라 대조용 대량 조회라 kind:verify로 조회 기준값에서 뺀다 (받는 VU가 동시에 닫혀 한꺼번에 몰린다)
    const res = api('GET', '/notifications', { token, query: { page, size: PAGE_SIZE }, kind: 'verify', name: 'GET /notifications (대조)', tags });
    if (res.status !== 200) throw new Error(`알림 목록 실패: ${res.status}`);
    const body = json(res) || {};
    (body.content || []).forEach((n) => {
      if (String(n.eventTitle || '').includes(ENV.runId)) byId[String(n.id)] = n;
    });
    if (body.last !== false) break;
  }
  return Object.values(byId);
}

// SSE 연결 하나를 until까지 연다 (닫힐 때까지 VU를 막는다). 반환: { res, opened, connectedAt, closeAt, streamError }
function openOnce(token, until, tags, onNotification) {
  // sse.open의 timeout은 Go duration 문자열이어야 한다 (숫자면 예외)
  const timeoutSec = Math.max(1, Math.ceil((until - Date.now()) / 1000));
  const w = { res: null, opened: false, connectedAt: null, closeAt: null, streamError: null };
  let closed = false;
  w.res = sse.open(`${ENV.baseUrl}/v1/notifications/stream`, {
    headers: { Authorization: `Bearer ${token}` },
    tags: { ...tags, kind: 'sse', name: 'GET /notifications/stream' },
    timeout: `${timeoutSec}s`,
  }, (client) => {
    // close()를 두 번 부르면 멈출 수 있어 한 번만 부른다
    const close = () => {
      if (closed) return;
      closed = true;
      client.close();
    };
    client.on('open', () => {
      w.opened = true;
      sseOpened.add(1, tags);
    });
    client.on('event', (ev) => {
      const at = Date.now();
      // connected의 data는 JSON이 아니다. 하트비트는 이름이 빈 주석 이벤트로 온다
      if (ev.name === 'connected') {
        w.connectedAt = at;
        return;
      }
      if (ev.name === 'notification') onNotification(ev, at);
    });
    // timeout 마감도 error로 온다 → 마감이 지났으면 정상 종료. 어느 쪽이든 close()를 불러야 open이 끝난다
    // 서버가 닫으면(30분 타임아웃) error 없이 끝난다
    client.on('error', (e) => {
      if (Date.now() < until - 1000) w.streamError = e && typeof e.error === 'function' ? e.error() : String(e);
      close();
    });
  });
  w.closeAt = Date.now();
  if (w.opened) sseClosed.add(1, tags);
  return w;
}

export function receive(data) {
  const s = notifSize();
  const me = data.receivers[exec.scenario.iterationInTest % data.receivers.length];
  const tags = { flow: FLOW, role: me.role };

  // D5: 검증 지표는 먼저 add(0)
  [missing, dup, pendingAtClose, sseOpened, sseClosed, verifyFailed, unparsed, reconnectGap].forEach((m) => m.add(0, tags));
  for (const reason of ['disabled', 'self', 'other_run']) unexpected.add(0, { ...tags, reason });
  for (const reason of ['connect', 'stream', 'late_connect', 'early_close', 'reconnect']) sseErrors.add(0, { ...tags, reason });
  for (const reason of ['server_timeout', 'client']) sseReconnects.add(0, { ...tags, reason });

  // 시간은 시험 시작 기준이다: 쓰기 시작 = warmupSec. 단계·급증 시나리오는 늦게 시작해서 env로 자기 시작·연결 기한·닫는 때를 받는다
  const t0 = exec.scenario.startTime - Number(__ENV.STAGE_START_SEC || 0) * 1000;
  const writeStart = t0 + s.warmupSec * 1000;
  // soak는 닫는 때를 VU마다 0~27초 엇갈린다 (닫은 뒤 대조용 알림 목록 조회가 한꺼번에 몰리지 않게)
  const stagger = TOKEN_RENEWAL ? (exec.scenario.iterationInTest % 10) * 3000 : 0;
  const deadline = t0 + Number(__ENV.NOTIF_CLOSE_SEC || s.warmupSec + s.holdSec + s.drainSec) * 1000 + stagger;
  const connectBy = t0 + Number(__ENV.NOTIF_CONNECT_BY_SEC || s.warmupSec) * 1000;
  const midWrite = deadline < writeStart + s.holdSec * 1000;
  // 단계·급증 추가 연결은 같은 사용자의 연결을 더 연 것이다 (사용자 단위로 세는 값은 기본 연결에서만)
  const baseConn = Number(__ENV.STAGE_START_SEC || 0) === 0;
  // 급증 시나리오는 연결을 SPREAD_MS에 걸쳐 나눠 연다 (아직 연결 전이라 sleep을 써도 된다)
  const delay = spreadDelayMs();
  if (delay > 0) sleep(delay / 1000);

  const got = []; // { id, type, title, at }
  let formatChecked = false;
  const latSeen = new Set();
  const onNotification = (ev, at) => {
    let n;
    try {
      n = JSON.parse(ev.data);
    } catch (e) {
      unexpected.add(1, { ...tags, reason: 'other_run' });
      return;
    }
    got.push({ id: String(n.id), type: n.type, title: n.eventTitle, at });
    // 지연은 받는 순간 기록한다: 만들기·수정 알림만 (삭제 알림 제목은 삭제 전 제목이라 보낸 시각을 모른다), 처음 받은 것만
    if (me.role === 'on' && (n.type === 'EVENT_CREATED' || n.type === 'EVENT_UPDATED') && !latSeen.has(String(n.id))
      && String(n.eventTitle || '').includes(ENV.runId)) {
      latSeen.add(String(n.id));
      const sendMs = sendMsOf(n.eventTitle);
      if (!Number.isNaN(sendMs)) {
        const phase = sendMs - writeStart < (s.holdSec * 1000) / 2 ? 'early' : 'late';
        latency.add(at - sendMs, { ...tags, type: n.type, phase });
      }
    }
    if (!formatChecked) {
      formatChecked = true;
      check(ev, {
        'SSE 이벤트 id = 알림 id': (e) => String(e.id) === String(n.id),
        '알림 본문 필드': () => ['id', 'type', 'calendarId', 'calendarName', 'eventId', 'eventTitle', 'params', 'isRead', 'createdAt'].every((key) => key in n),
      });
    }
  };

  // 연결 구간: soak는 서버가 30분에 닫으면(또는 NOTIF_RECONNECT_SEC마다 직접 닫고) 새 토큰으로 다시 연결한다
  //   다른 유형은 연결 하나 (지금과 같음)
  const windows = [];
  for (;;) {
    const until = RECONNECT_SEC > 0 ? Math.min(deadline, Date.now() + RECONNECT_SEC * 1000) : deadline;
    const w = openOnce(tok(me.u, { own: true }), until, tags, onNotification);
    windows.push(w);
    const first = windows.length === 1;
    const failed = !w.res || w.res.error || w.res.status !== 200;
    // 연결 실패는 error 핸들러를 등록하기 전에 끝나고, 401 등은 정상 종료처럼 끝난다 → 반환값으로 판정한다
    if (failed) {
      sseErrors.add(1, { ...tags, reason: first ? 'connect' : 'reconnect' });
      console.warn(`[notification] SSE ${first ? '연결' : '다시 연결'} 실패: status ${w.res && w.res.status}, ${w.res && w.res.error}`);
    } else if (w.streamError) {
      sseErrors.add(1, { ...tags, reason: 'stream' });
      console.warn(`[notification] SSE 오류: ${w.streamError}`);
    } else if (first && (!w.connectedAt || w.connectedAt > connectBy)) {
      // 서버가 다시 보내 주지 않아서 쓰기 시작 전(단계·급증은 자기 연결 기한 전)에 연결돼 있어야 한다
      sseErrors.add(1, { ...tags, reason: 'late_connect' });
    } else if (w.closeAt < deadline - 1000) {
      if (TOKEN_RENEWAL && w.closeAt >= until - 1000 && until < deadline) {
        w.reason = 'client';
      } else if (TOKEN_RENEWAL && w.connectedAt && w.closeAt - w.connectedAt >= SERVER_TIMEOUT_MS - 60000) {
        w.reason = 'server_timeout';
      } else {
        sseErrors.add(1, { ...tags, reason: 'early_close' });
      }
      if (w.reason) sseReconnects.add(1, { ...tags, reason: w.reason });
    }
    if (exec.scenario.iterationInTest === 0) {
      console.log(`[notification] sse.open 반환: status ${w.res && w.res.status}, error "${w.res && w.res.error}", 받은 알림 ${got.length}개`);
    }
    if (!TOKEN_RENEWAL || Date.now() >= deadline - 1000) break;
    // 정상 재연결(서버 30분·직접 닫음)이 아니면 잠깐 쉬고 다시 연다 (바로 다시 열면 같은 실패를 빠르게 되풀이한다)
    if (failed || w.streamError || !w.reason) sleep(2);
  }
  const closeAt = windows[windows.length - 1].closeAt;

  // 대조: 닫은 뒤 서버에 저장된 이번 실행의 알림을 모은다 (이제 연결이 없으니 동기 http를 써도 된다)
  let all;
  try {
    all = storedNotifications(tok(me.u, { own: true }), { flow: FLOW });
  } catch (e) {
    verifyFailed.add(1, tags);
    console.warn(`[notification] 대조용 알림 목록 실패: ${e}`);
    return;
  }
  const receivedIds = {};
  got.forEach((g) => {
    receivedIds[g.id] = (receivedIds[g.id] || 0) + 1;
  });

  if (me.role !== 'on') {
    // 끈 사용자·본인: SSE로 받았거나 저장된 이번 실행 알림이 하나라도 있으면 안 된다 (저장된 것은 사용자마다 한 번만 센다)
    const ids = new Set([...Object.keys(receivedIds), ...(baseConn ? all.map((n) => String(n.id)) : [])]);
    unexpected.add(ids.size, { ...tags, reason: me.role === 'off' ? 'disabled' : 'self' });
    return;
  }

  // "저장 / 기대"는 사용자마다 한 번만 센다 (stress·spike의 추가 연결은 같은 사용자라 빼야 쓰기 × 켠 사용자 수와 맞는다)
  if (baseConn) stored.add(all.length, tags);
  // 다른 실행이나 알 수 없는 알림이 SSE로 왔는가 (이번 실행 알림은 닫은 뒤 모두 저장돼 있어야 한다)
  got.filter((g) => !String(g.title || '').includes(ENV.runId)).forEach(() => unexpected.add(1, { ...tags, reason: 'other_run' }));

  for (const n of all) {
    const created = parseInstant(n.createdAt);
    if (Number.isNaN(created)) {
      unparsed.add(1, tags);
      continue;
    }
    const count = receivedIds[String(n.id)] || 0;
    if (midWrite && created >= closeAt - MID_WRITE_SKIP_MS && !count) continue;
    const where = windowOf(windows, created);
    if (where === 'close') {
      if (!count) pendingAtClose.add(1, tags);
      continue;
    }
    // 연결되기 전에 저장된 알림은 서버가 다시 보내 주지 않으므로 대조하지 않는다
    if (where === 'before') continue;
    // 다시 연결하는 틈에 저장된 알림도 서버가 다시 보내 주지 않는다 → 누락이 아니라 따로 센다 (기록만)
    if (where === 'gap') {
      if (!count) reconnectGap.add(1, tags);
      continue;
    }
    expectedNotifs.add(1, tags);
    receivedNotifs.add(Math.min(count, 1), tags);
    if (!count) missing.add(1, tags);
    if (count > 1) dup.add(count - 1, tags);
  }
}

// 알림이 저장된 시각(created)이 연결 구간 어디에 드는지
//   before: 첫 연결 전, expect: 연결 구간 안(받아야 함), gap: 다시 연결하는 틈, close: 마지막 연결을 닫기 직전 CLOSE_MARGIN_MS
//   구간 i는 [연결된 때, 닫힌 때 - CLOSE_MARGIN_MS). 연결 실패한 구간은 연결된 때가 없어 비어 있다
//   클라이언트가 직접 닫은 연결은 서버가 다음 전송에서야 끊긴 것을 알고, 그 전송이 실패하면 같은 사용자의 새 연결도
//   그 알림을 못 받을 수 있다 (추정) → 닫은 뒤 CLIENT_GAP_MS(하트비트 30초 + 1초)까지를 틈으로 본다
//   서버가 30분에 닫은 구간은 쓰기 도중에 닫혀서, 닫기 직전 MID_WRITE_SKIP_MS 안에 저장된 알림은 전달 중이었을 수 있어 틈으로 본다
function windowOf(windows, created) {
  const last = windows[windows.length - 1];
  if (created >= last.closeAt - CLOSE_MARGIN_MS) return 'close';
  for (let i = 0; i < windows.length; i += 1) {
    const w = windows[i];
    const prev = windows[i - 1];
    let lower = w.connectedAt ?? w.closeAt;
    if (prev && prev.reason === 'client') lower = Math.max(lower, prev.closeAt + CLIENT_GAP_MS);
    if (created < lower) return i === 0 ? 'before' : 'gap';
    if (created < w.closeAt - (w.reason === 'server_timeout' ? MID_WRITE_SKIP_MS : CLOSE_MARGIN_MS)) return 'expect';
  }
  return 'gap';
}

// 쓰는 VU: 연결을 들고 있지 않아서 동기 http를 쓴다. 만들기·수정은 Idempotency-Key, 수정·삭제는 version
export function write(data) {
  const k = exec.scenario.iterationInTest % data.groups.length;
  const g = data.groups[k];
  const seq = exec.scenario.iterationInTest;
  const tags = { flow: FLOW };
  // soak: 쓰는 VU 여럿이 W를 같이 써서 VU마다 다시 로그인한다 (lib/token.js)
  const w = tok(g.w);
  const at = Math.floor((Date.now() + DAY + (seq % 600) * 60000) / 60000) * 60000;
  const iso = (ms) => new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
  const title = (step) => `k6 ${SHORT} notif ${step} ${ENV.runId}|${seq}|${Date.now()}`;
  const body = (t, version) => ({ categoryId: null, title: t, description: null, location: null, isAllDay: false,
    startAt: iso(at), endAt: iso(at + HOUR), timezone: 'UTC', ...(version !== undefined ? { version } : {}) });

  const created = send(req('POST', '/events', { token: w, kind: 'write', idem: true, name: 'POST /events', tags, body: { calendarId: g.cal, ...body(title('c')) } }));
  if (!check(created, { '알림 쓰기: 만들기 201': (r) => r.status === 201 })) return;
  writesOk.add(1, { ...tags, step: 'create' });
  const id = json(created, 'id');
  const updated = send(req('PATCH', `/events/${id}`, { token: w, kind: 'write', idem: true, name: 'PATCH /events/{id}', tags, body: body(title('u'), json(created, 'version')) }));
  if (!check(updated, { '알림 쓰기: 수정 200': (r) => r.status === 200 })) return;
  writesOk.add(1, { ...tags, step: 'update' });
  const deleted = send(req('DELETE', `/events/${id}`, { token: w, kind: 'write', name: 'DELETE /events/{id}', tags, query: { version: json(updated, 'version') } }));
  if (check(deleted, { '알림 쓰기: 삭제 204': (r) => r.status === 204 })) writesOk.add(1, { ...tags, step: 'delete' });
}

export function probe(data) {
  runNotifProbe(data.probe);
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
export default receive;
export const teardown = cleanup;
export const handleSummary = (data) => writeSummary(data, notifLines(data));

function v(data, key, stat) {
  const m = data.metrics[key];
  return m && m.values ? m.values[stat] : undefined;
}

// s: 요약에 쓸 규모. combined는 계획 규모를 넘긴다 (운영 load 계획 값은 __ENV에 없어서 기본값으로 보이지 않게)
export function notifLines(data, s = notifSize()) {
  const ms = (x) => (x === undefined ? '-' : `${x.toFixed(0)}ms`);
  const c = (key) => v(data, key, 'count') ?? 0;
  const writes = c('notif_writes_ok');
  const lines = [
    '',
    `SSE 연결     열림 ${c('sse_conn_opened')}, 닫힘 ${c('sse_conn_closed')}, 오류 ${c('sse_errors')} (연결 실패 ${c('sse_errors{reason:connect}')}, 스트림 ${c('sse_errors{reason:stream}')}, 늦은 연결 ${c('sse_errors{reason:late_connect}')}, 일찍 닫힘 ${c('sse_errors{reason:early_close}')}, 다시 연결 실패 ${c('sse_errors{reason:reconnect}')})`,
    `알림         성공 쓰기 ${writes} (초당 ${s.writesPerSec.toFixed(1)}건 계획), 저장 ${c('notif_stored')} / 기대 ${writes * s.on} (= 쓰기 × 켠 사용자 ${s.on}명)`,
    `             대조 ${c('notif_expected')}, 받음 ${c('notif_received')}, 누락 ${c('notif_missing')}, 중복 ${c('notif_dup')}, 닫을 때 미전달 ${c('notif_pending_at_close')}`,
    `             끈 사용자 수신 ${c('notif_unexpected{reason:disabled}')}, 본인 수신 ${c('notif_unexpected{reason:self}')}, 다른 실행 ${c('notif_unexpected{reason:other_run}')}`,
    ...(TOKEN_RENEWAL ? [`SSE 재연결   서버 30분 ${c('sse_reconnects{reason:server_timeout}')}, 직접 닫음 ${c('sse_reconnects{reason:client}')}, 틈에 저장돼 못 받음 ${c('notif_reconnect_gap')} (기록만)`] : []),
    `알림 지연    p95 ${ms(v(data, 'notif_latency', 'p(95)'))} (만들기 ${ms(v(data, 'notif_latency{type:EVENT_CREATED}', 'p(95)'))}, 수정 ${ms(v(data, 'notif_latency{type:EVENT_UPDATED}', 'p(95)'))}), p99 ${ms(v(data, 'notif_latency', 'p(99)'))}`,
    `             앞 절반 p95 ${ms(v(data, 'notif_latency{phase:early}', 'p(95)'))}, 뒤 절반 p95 ${ms(v(data, 'notif_latency{phase:late}', 'p(95)'))} (뒤가 크게 늘면 아웃박스 적체)`,
  ];
  const probeChecks = data.metrics['checks{scenario:probe}'];
  if (probeChecks && probeChecks.values && (probeChecks.values.passes ?? 0) + (probeChecks.values.fails ?? 0) > 0) {
    lines.push('', `probe        check 통과 ${probeChecks.values.passes}, 실패 ${probeChecks.values.fails}`);
  }
  return lines;
}
