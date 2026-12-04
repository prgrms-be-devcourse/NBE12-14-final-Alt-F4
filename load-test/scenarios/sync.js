// sync 흐름 (PR 2a): 캘린더 동기화 STOMP 신호의 지연·누락·중복
//   VU 하나가 캘린더 하나를 통째로 맡는다: 쓰는 사용자 A1(OWNER)·A2(EDITOR), 받는 사용자 B·C(EDITOR)
//   네 명 모두 STOMP로 구독하고, A1·A2가 번갈아 일정을 만들기·수정·삭제한다
//   신호가 HTTP 응답보다 먼저 올 수 있어서, 받은 신호를 전부 쌓아 두고 마감 뒤에 eventId마다 한 번에 대조한다
//   지연은 시간축으로 보려고 대조를 기다리지 않고, 성공한 쓰기와 그 신호가 둘 다 모이는 순간 기록한다
import { check } from 'k6';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { syncOptions, syncSize, flowSizes, SYNC_GROUP } from '../config/profiles.js';
import { req, sendAsync, json, expect } from '../lib/http.js';
import { StompConnection } from '../lib/stomp.js';
import { emails, prepareUsers, prepareSharedCalendars, cleanupUsers } from '../lib/data.js';
import { writeSummary } from '../lib/summary.js';
import { runProbe, probeLines } from '../lib/sync-probe.js';
import { groupIndex, spreadDelayMs } from '../lib/stage.js';
import { TOKEN_RENEWAL, current, renewDue } from '../lib/token.js';

const FLOW = 'sync';
const HOUR = 3600 * 1000;
const DAY = 24 * HOUR;
const LIVE_EVENTS = 3;
const SETTLE_MS = Number(__ENV.SUBSCRIBE_SETTLE_MS || 1000);
const GRACE_MS = 3000;

assertEnv();
export const options = syncOptions();

const latency = new Trend('sync_signal_latency', true);
const missing = new Counter('sync_missing');
const dup = new Counter('sync_dup');
const unexpected = new Counter('sync_unexpected');
const expectedSignals = new Counter('sync_signals_expected');
const receivedSignals = new Counter('sync_signals_received');
const writesOk = new Counter('sync_writes_ok');
const notSubscribed = new Counter('sync_not_subscribed');
// 결과를 모르는 쓰기 (응답 없음·5xx·대조 때까지 응답이 안 옴). 그 일정은 대조에서 뺀다
const writesUnknown = new Counter('sync_writes_unknown');
// 결과를 모르는 만들기가 있을 때, 기록에 없는 eventId의 신호 (서버 탓인지 알 수 없어 따로 센다)
const unattributed = new Counter('sync_signals_unattributed');

// sizes: { users, vus, probe } (profiles.flowSizes). combined(PR 4)가 다른 규모를 넘길 수 있다
export function prepare(sizes = flowSizes(FLOW)) {
  const users = prepareUsers(FLOW, sizes.users);
  const groups = [];
  for (let k = 0; k < sizes.vus; k += 1) groups.push(users.slice(k * SYNC_GROUP, (k + 1) * SYNC_GROUP));
  const calendars = prepareSharedCalendars(FLOW, groups);
  const data = { n: sizes.users, groups: groups.map((u, k) => ({ cal: calendars[k], u })) };
  if (sizes.probe) {
    const [owner, outsider] = users.slice(sizes.vus * SYNC_GROUP);
    const [probeCal] = prepareSharedCalendars(`${FLOW}`, [[owner]]);
    data.probe = { cal: probeCal, owner, outsider };
  }
  return data;
}

function iso(ms) {
  return new Date(ms).toISOString().replace(/\.\d{3}Z$/, 'Z');
}

// occurredAt은 나노초까지 올 수 있어 소수점 아래 3자리로 자른 뒤 읽는다
export function parseInstant(s) {
  return Date.parse(String(s).replace(/(\.\d{3})\d+/, '$1'));
}

// 급증 시나리오는 연결을 SPREAD_MS에 걸쳐 나눠 연다 (타이머로 미루면 iteration이 그만큼 기다린다)
export function run(data) {
  const delay = spreadDelayMs();
  if (delay > 0) setTimeout(() => runNow(data), delay);
  else runNow(data);
}

function runNow(data) {
  const s = syncSize();
  const k = groupIndex(data.groups.length);
  const { cal, u } = data.groups[k];
  const [a1, a2, b, c] = u;
  const topic = `/topic/calendars/${cal}`;
  const tags = { flow: FLOW };

  // 연결: 쓰는 사람 2 + 받는 사람 2 + (선택) B의 연결 더
  const members = [
    { user: a1, role: 'writer' },
    { user: a2, role: 'writer' },
    { user: b, role: 'listener' },
    { user: c, role: 'listener' },
  ];
  for (let i = 0; i < s.listenerConn; i += 1) members.push({ user: b, role: 'listener' });

  // valid: eventId → 이 캘린더의 EVENTS_CHANGED 신호 받은 시각들, paired: eventId → 지연을 기록한 수
  const conns = members.map((m) => ({ ...m, signals: [], subscribed: false, valid: {}, paired: {} }));
  const refetcher = conns[2];
  const writes = {}; // eventId → [쓰기 시작 시각] (성공한 쓰기만, 순서대로)
  const unknownIds = new Set(); // 결과를 모르는 쓰기가 있었던 eventId
  let unknownCreates = 0; // 결과를 모르는 만들기 (eventId를 모름)
  const inflight = new Set(); // 날아가는 쓰기 { id(만들기는 null) }
  const live = []; // { id, version, updates, busy }
  let reconciled = false;
  let pending = 0;
  let seq = 0;
  let stopped = false;
  let finished = false;
  let writeTimer = null;
  let tokenTimer = null;
  let formatChecked = false;

  // D5: 검증 지표는 먼저 add(0)
  [missing, dup, unexpected, notSubscribed, writesUnknown, unattributed].forEach((m) => m.add(0, tags));

  // 같은 일정의 신호는 커밋 순서로 온다고 보고 k번째 신호를 k번째 성공 쓰기와 짝짓는다
  //   한 일정에는 쓰기가 하나씩만 날아가서(busy) k번째 신호가 k번째 쓰기보다 먼저 시작될 수 없다
  const pair = (x, id) => {
    if (unknownIds.has(id)) return;
    const starts = writes[id];
    const got = x.valid[id];
    if (!starts || !got) return;
    let n = x.paired[id] || 0;
    for (; n < starts.length && n < got.length; n += 1) latency.add(got[n] - starts[n], { ...tags, role: x.role });
    x.paired[id] = n;
  };

  const recordWrite = (id, start) => {
    if (reconciled) return;
    const key = String(id);
    (writes[key] = writes[key] || []).push(start);
    writesOk.add(1, tags);
    conns.forEach((x) => pair(x, key));
  };

  // 응답이 없거나(0) 5xx면 서버에 반영됐는지 알 수 없다. 4xx는 반영 안 됨으로 본다
  const isUnknown = (res) => !res || res.status === 0 || res.status >= 500;
  const markUnknown = (id) => {
    if (reconciled) return;
    writesUnknown.add(1, tags);
    if (id === null || id === undefined) unknownCreates += 1;
    else unknownIds.add(String(id));
  };

  // 남은 타이머가 있으면 iteration이 끝나지 않으므로 닫을 때 모두 지운다
  const timers = [];
  const closeAll = () => {
    if (finished) return;
    finished = true;
    if (writeTimer) clearInterval(writeTimer);
    if (tokenTimer) clearInterval(tokenTimer);
    timers.forEach((t) => clearTimeout(t));
    conns.forEach((x) => x.stomp.close());
  };

  const reconcile = () => {
    // 대조 때까지 응답이 안 온 쓰기는 결과 모름으로 돌리고, 늦게 온 응답은 무시한다
    inflight.forEach((w) => markUnknown(w.id));
    reconciled = true;
    for (const x of conns) {
      const t = { ...tags, role: x.role };
      const byEvent = {};
      for (const sig of x.signals) {
        const id = String(sig.eventId);
        if (unknownIds.has(id)) continue;
        if (sig.type !== 'EVENTS_CHANGED' || sig.calendarId !== cal) {
          unexpected.add(1, t);
          continue;
        }
        if (!writes[id]) {
          if (unknownCreates > 0) unattributed.add(1, t);
          else unexpected.add(1, t);
          continue;
        }
        (byEvent[id] = byEvent[id] || []).push(sig.at);
      }
      for (const [id, starts] of Object.entries(writes)) {
        if (unknownIds.has(id)) continue;
        const got = byEvent[id] || [];
        expectedSignals.add(starts.length, t);
        receivedSignals.add(got.length, t);
        missing.add(Math.max(0, starts.length - got.length), t);
        dup.add(Math.max(0, got.length - starts.length), t);
      }
    }
    closeAll();
  };

  const finish = () => {
    stopped = true;
    if (writeTimer) clearInterval(writeTimer);
    // 날아가는 요청이 끝나기를 기다린 뒤 유예를 두고 대조한다
    const waitStart = Date.now();
    // 15초가 지나도 남은 쓰기는 대조 때 결과 모름으로 처리한다
    const wait = setInterval(() => {
      if (pending === 0 || Date.now() - waitStart > 15000) {
        clearInterval(wait);
        timers.push(setTimeout(reconcile, GRACE_MS));
      }
    }, 100);
  };

  // write: 날아가는 쓰기로 추적할 { id } (읽기는 생략). 요청이 실패(reject)해도 onDone({status:0})으로 자리를 푼다
  const call = (r, onDone, write) => {
    pending += 1;
    if (write) inflight.add(write);
    const done = (res) => {
      pending -= 1;
      if (write) inflight.delete(write);
      if (!reconciled) onDone(res);
    };
    sendAsync(r).then(done, () => done({ status: 0 }));
  };

  const drop = (e) => {
    const i = live.indexOf(e);
    if (i >= 0) live.splice(i, 1);
  };

  const tick = () => {
    if (stopped) return;
    const writer = seq % 2 === 0 ? a1 : a2;
    seq += 1;
    const idle = live.filter((e) => !e.busy);
    const toDelete = idle.find((e) => e.updates >= 1);
    const toUpdate = idle.find((e) => e.updates === 0);
    const start = Date.now();
    const at = Math.floor((start + DAY + (seq % 600) * 60000) / 60000) * 60000;
    const body = (title, version) => ({ categoryId: null, title, description: null, location: null, isAllDay: false,
      startAt: iso(at), endAt: iso(at + HOUR), timezone: 'UTC', ...(version !== undefined ? { version } : {}) });
    const title = `k6 ${SHORT} sync v${exec.vu.idInTest} s${seq}`;

    if (live.length < LIVE_EVENTS) {
      live.push({ id: null, busy: true, updates: 0 });
      const slot = live[live.length - 1];
      call(req('POST', '/events', { token: current(writer), kind: 'write', idem: true, name: 'POST /events', tags, body: { calendarId: cal, ...body(title) } }), (res) => {
        if (res.status === 201) {
          Object.assign(slot, { id: json(res, 'id'), version: json(res, 'version'), busy: false });
          recordWrite(slot.id, start);
        } else {
          if (isUnknown(res)) markUnknown(null);
          drop(slot);
        }
      }, { id: null });
    } else if (toDelete) {
      toDelete.busy = true;
      call(req('DELETE', `/events/${toDelete.id}`, { token: current(writer), kind: 'write', name: 'DELETE /events/{id}', tags, query: { version: toDelete.version } }), (res) => {
        if (res.status === 204) recordWrite(toDelete.id, start);
        else if (isUnknown(res)) markUnknown(toDelete.id);
        drop(toDelete);
      }, { id: toDelete.id });
    } else if (toUpdate) {
      toUpdate.busy = true;
      call(req('PATCH', `/events/${toUpdate.id}`, { token: current(writer), kind: 'write', idem: true, name: 'PATCH /events/{id}', tags, body: body(`${title} 수정`, toUpdate.version) }), (res) => {
        if (res.status === 200) {
          toUpdate.version = json(res, 'version');
          toUpdate.updates += 1;
          recordWrite(toUpdate.id, start);
          toUpdate.busy = false;
        } else {
          // version을 모르게 됐으니 돌림에서 뺀다 (남기면 옛 version으로 409만 반복한다)
          if (isUnknown(res)) markUnknown(toUpdate.id);
          drop(toUpdate);
        }
      }, { id: toUpdate.id });
    }
  };

  const startWrites = () => {
    if (writeTimer || finished) return;
    writeTimer = setInterval(tick, s.writeMs);
    timers.push(setTimeout(finish, s.holdSec * 1000));
  };

  // SUBSCRIBE는 서버가 비동기로 처리하고 RECEIPT도 보내지 않는다 → 모든 연결이 구독을 보낸 뒤 SETTLE_MS 기다렸다가 쓰기 시작
  // 연결이 10초 안에 다 안 되면 된 것만으로 시작한다 (그때도 SETTLE_MS 기다림. 안 된 연결은 sync_not_subscribed와 누락으로 잡힌다)
  const subscribed = () => {
    if (conns.every((y) => y.subscribed)) timers.push(setTimeout(startWrites, SETTLE_MS));
  };
  timers.push(setTimeout(() => {
    const notReady = conns.filter((y) => !y.subscribed).length;
    if (notReady) notSubscribed.add(notReady, tags);
    timers.push(setTimeout(startWrites, SETTLE_MS));
  }, 10000));

  for (const x of conns) {
    x.stomp = new StompConnection({
      token: current(x.user),
      role: x.role,
      tags,
      onConnected: () => {
        x.stomp.subscribe(topic);
        x.subscribed = true;
        subscribed();
      },
      onMessage: (f, at) => {
        let sig;
        try {
          sig = JSON.parse(f.body);
        } catch (e) {
          unexpected.add(1, { ...tags, role: x.role });
          return;
        }
        x.signals.push({ type: sig.type, calendarId: sig.calendarId, eventId: sig.eventId, at });
        if (!reconciled && sig.type === 'EVENTS_CHANGED' && sig.calendarId === cal && sig.eventId) {
          const id = String(sig.eventId);
          (x.valid[id] = x.valid[id] || []).push(at);
          pair(x, id);
        }
        // 프론트처럼 받는 사람 B의 첫 연결은 신호를 받으면 다시 불러온다 (삭제 뒤 404는 기대값)
        if (x === refetcher && sig.eventId) {
          call(req('GET', `/events/${sig.eventId}`, { token: current(x.user), name: 'GET /events/{id} (신호 뒤)', tags, expected: expect(404) }), (res) => {
            check(res, { '신호 뒤 다시 불러오기 200·404': (r) => r.status === 200 || r.status === 404 });
          });
        }
        if (!formatChecked) {
          formatChecked = true;
          check(sig, {
            '신호 본문 필드': (v) => ['type', 'calendarId', 'eventId', 'from', 'to', 'occurredAt'].every((key) => key in v),
            'occurredAt 읽힘': (v) => !Number.isNaN(parseInstant(v.occurredAt)),
          });
          if (exec.scenario.iterationInTest === 0) console.log(`[sync] occurredAt 예: ${sig.occurredAt}`);
        }
      },
    }).open();
  }

  // soak: 토큰을 비동기로 갱신한다 (연결은 CONNECT 때 토큰만 보고 그대로 유지, 쓰기·다시 불러오기는 새 토큰). 이 캘린더 사용자는 이 VU만 쓴다
  if (TOKEN_RENEWAL) tokenTimer = setInterval(() => renewDue(u, { own: true }), 10000);

  // 안전장치: 무슨 일이 있어도 iteration이 끝나게 한다
  timers.push(setTimeout(closeAll, (s.holdSec + 60) * 1000));
}

export function probe(data) {
  runProbe(data.probe);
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
export const handleSummary = (data) => writeSummary(data, [...syncLines(data), ...probeLines(data)]);

function v(data, key, stat) {
  const m = data.metrics[key];
  return m && m.values ? m.values[stat] : undefined;
}

// scope: combined에서는 chat과 STOMP 지표를 나누려고 '{flow:sync}'를 넘긴다
export function syncLines(data, scope = '') {
  const ms = (x) => (x === undefined ? '-' : `${x.toFixed(0)}ms`);
  const st = (name) => v(data, `${name}${scope}`, 'count') ?? 0;
  return [
    '',
    `STOMP 연결   열림 ${st('stomp_conn_opened')}, 닫힘 ${st('stomp_conn_closed')}, 오류 ${st('stomp_errors')}, 바이너리 프레임 ${st('stomp_binary_frames')}`,
    `신호         성공 쓰기 ${v(data, 'sync_writes_ok', 'count') ?? 0}, 기대 ${v(data, 'sync_signals_expected', 'count') ?? 0}, 받음 ${v(data, 'sync_signals_received', 'count') ?? 0}`,
    `             누락 ${v(data, 'sync_missing', 'count') ?? 0}, 중복 ${v(data, 'sync_dup', 'count') ?? 0}, 엉뚱한 신호 ${v(data, 'sync_unexpected', 'count') ?? 0}, 구독 못 한 연결 ${v(data, 'sync_not_subscribed', 'count') ?? 0}`,
    `             결과 모르는 쓰기 ${v(data, 'sync_writes_unknown', 'count') ?? 0} (대조에서 뺌), 출처 모를 신호 ${v(data, 'sync_signals_unattributed', 'count') ?? 0}`,
    `신호 지연    p95 ${ms(v(data, 'sync_signal_latency', 'p(95)'))} (쓴 사람 ${ms(v(data, 'sync_signal_latency{role:writer}', 'p(95)'))}, 받는 사람 ${ms(v(data, 'sync_signal_latency{role:listener}', 'p(95)'))}), p99 ${ms(v(data, 'sync_signal_latency', 'p(99)'))}`,
  ];
}
