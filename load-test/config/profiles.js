// 부하 유형별 규모·기준값 (D5, 8절). smoke·load 결과를 보고 조정하고, 바꾸면 이유를 README에 남긴다
import { ENV } from './env.js';

// REST 흐름 규모. -e VUS=… -e DURATION=…로 덮어쓴다
const REST = {
  smoke: { vus: 2, duration: '1m' },
  load: { vus: 20, ramp: '30s', duration: '5m' },
};

export function restSize(type = ENV.testType, overrides = __ENV) {
  const base = REST[type];
  if (!base) throw new Error(`REST 흐름에 없는 부하 유형: ${type} (smoke·load)`);
  return {
    ...base,
    vus: Number(overrides.VUS || base.vus),
    duration: overrides.DURATION || base.duration,
  };
}

// 캘린더 동기화 규모. VU 하나가 캘린더 하나(쓰는 사용자 2 + 받는 사용자 2)를 맡는다
//   holdSec: 쓰기를 하는 시간, writeMs: VU마다 쓰기 간격, listenerConn: 받는 사용자 B의 연결을 더 여는 수
//   -e VUS=… HOLD_SEC=… WRITE_MS=… LISTENER_CONN_PER_VU=…로 덮어쓴다
const SYNC = {
  smoke: { vus: 1, holdSec: 30, writeMs: 2000, listenerConn: 0, probe: true },
  load: { vus: 30, holdSec: 300, writeMs: 3000, listenerConn: 0, probe: false },
};

export function syncSize(type = ENV.testType, overrides = __ENV) {
  const base = SYNC[type];
  if (!base) throw new Error(`sync 흐름에 없는 부하 유형: ${type} (smoke·load)`);
  return {
    ...base,
    vus: Number(overrides.VUS || base.vus),
    holdSec: Number(overrides.HOLD_SEC || base.holdSec),
    writeMs: Number(overrides.WRITE_MS || base.writeMs),
    listenerConn: Number(overrides.LISTENER_CONN_PER_VU || base.listenerConn),
  };
}

// 조율방 채팅 규모. VU 하나가 방 하나(참여자 members명, 모두 STOMP 연결)를 맡는다
//   holdSec: 보내는 시간, msgMs: 방마다 보내기 간격(참여자가 돌아가며 보냄)
//   -e VUS=… MEMBERS=… HOLD_SEC=… MSG_MS=…로 덮어쓴다
const CHAT = {
  smoke: { vus: 1, members: 3, holdSec: 30, msgMs: 1000, probe: true },
  load: { vus: 20, members: 4, holdSec: 300, msgMs: 1000, probe: false },
};

export function chatSize(type = ENV.testType, overrides = __ENV) {
  const base = CHAT[type];
  if (!base) throw new Error(`chat 흐름에 없는 부하 유형: ${type} (smoke·load)`);
  return {
    ...base,
    vus: Number(overrides.VUS || base.vus),
    members: Number(overrides.MEMBERS || base.members),
    holdSec: Number(overrides.HOLD_SEC || base.holdSec),
    msgMs: Number(overrides.MSG_MS || base.msgMs),
  };
}

// chat probe에 쓰는 사용자: 방장, 나갈 참여자, 관계 없는 사용자
export const CHAT_PROBE_USERS = 3;

// 알림 SSE 규모. 그룹마다 캘린더 하나: 쓰는 사용자 W(OWNER), 알림 켠 사용자 on명, 끈 사용자 off명
//   받는 VU는 사용자마다 SSE 하나를 준비(warmupSec) + 쓰기(holdSec) + 드레인(drainSec) 동안 연다
//   쓰는 VU는 warmupSec 뒤 그룹마다 writeEverySec초에 한 번 일정 하나를 만들기·수정·삭제한다 (쓰기 3건)
//   self: W 본인의 SSE를 하나 더 열어 0개인지 본다 (smoke만), probe: 켜고 끄기 확인 (smoke만)
//   -e NOTIF_GROUPS=… NOTIF_ON_PER_GROUP=… NOTIF_OFF_PER_GROUP=… NOTIF_WARMUP_SEC=… NOTIF_HOLD_SEC=… NOTIF_WRITE_EVERY_SEC=… NOTIF_RECV_DRAIN_SEC=…로 덮어쓴다
//   (combined에서 sync·chat의 HOLD_SEC 등과 섞이지 않게 접두어를 붙인다)
const NOTIF = {
  smoke: { groups: 1, on: 2, off: 1, warmupSec: 10, holdSec: 30, writeEverySec: 3, drainSec: 10, self: true, probe: true },
  load: { groups: 5, on: 20, off: 2, warmupSec: 15, holdSec: 300, writeEverySec: 3, drainSec: 10, self: false, probe: false },
};
// 알림 지연 기준값은 모든 흐름의 일정 쓰기가 초당 이 값 이하일 때만 건다 (D5: 아웃박스 워커가 한 줄로 처리)
export const NOTIF_LATENCY_MAX_WRITES_PER_SEC = 20;
export const NOTIF_PROBE_USERS = 2;

export function notifSize(type = ENV.testType, overrides = __ENV) {
  const base = NOTIF[type];
  if (!base) throw new Error(`notification 흐름에 없는 부하 유형: ${type} (smoke·load)`);
  const s = {
    ...base,
    groups: Number(overrides.NOTIF_GROUPS || base.groups),
    on: Number(overrides.NOTIF_ON_PER_GROUP || base.on),
    off: Number(overrides.NOTIF_OFF_PER_GROUP ?? base.off),
    warmupSec: Number(overrides.NOTIF_WARMUP_SEC || base.warmupSec),
    holdSec: Number(overrides.NOTIF_HOLD_SEC || base.holdSec),
    writeEverySec: Number(overrides.NOTIF_WRITE_EVERY_SEC || base.writeEverySec),
    drainSec: Number(overrides.NOTIF_RECV_DRAIN_SEC || base.drainSec),
  };
  // 그룹마다 writeEverySec초에 쓰기 3건
  s.writesPerSec = (s.groups * 3) / s.writeEverySec;
  s.receivers = s.groups * (s.on + s.off) + (s.self ? s.groups : 0);
  return s;
}

// 흐름별 사용자 수. teardown과 cleanup.js가 같은 함수로 이메일 목록을 다시 만든다
//   event: 두 명씩 캘린더 하나를 함께 쓰고(OWNER·EDITOR), 관계 없는 사용자 1명을 더 둔다 (403 확인)
//   sync: VU마다 4명, probe가 있으면 2명(probe 캘린더 OWNER, 관계 없는 사용자)을 더 둔다
//   chat: VU마다 members명, probe가 있으면 3명을 더 둔다
//   notification: 그룹마다 1 + on + off명, probe가 있으면 2명을 더 둔다
export const FLOW_CODE = { auth: 'au', calendar: 'ca', event: 'ev', share: 'sh', sync: 'sy', chat: 'ch', notification: 'no' };
export const SYNC_GROUP = 4;

export function userCount(flow, type, overrides) {
  if (flow === 'sync') {
    const s = syncSize(type, overrides);
    return s.vus * SYNC_GROUP + (s.probe ? 2 : 0);
  }
  if (flow === 'chat') {
    const s = chatSize(type, overrides);
    return s.vus * s.members + (s.probe ? CHAT_PROBE_USERS : 0);
  }
  if (flow === 'notification') {
    const s = notifSize(type, overrides);
    return s.groups * (1 + s.on + s.off) + (s.probe ? NOTIF_PROBE_USERS : 0);
  }
  const { vus } = restSize(type, overrides);
  const n = Math.max(2, vus);
  if (flow === 'event') return n + (n % 2) + 1;
  return n;
}

// prepare(sizes)에 넘기는 규모. combined(PR 4)가 흐름마다 다른 값을 넘길 수 있게 한다
export function flowSizes(flow, type = ENV.testType, overrides = __ENV) {
  const sizes = { users: userCount(flow, type, overrides) };
  if (flow === 'sync') {
    const s = syncSize(type, overrides);
    Object.assign(sizes, { vus: s.vus, probe: s.probe });
  }
  if (flow === 'chat') {
    const s = chatSize(type, overrides);
    Object.assign(sizes, { vus: s.vus, members: s.members, probe: s.probe });
  }
  if (flow === 'notification') {
    const s = notifSize(type, overrides);
    Object.assign(sizes, { groups: s.groups, on: s.on, off: s.off, self: s.self, probe: s.probe });
  }
  return sizes;
}

function restScenario(flow, type) {
  const s = restSize(type);
  const scenario =
    type === 'load'
      ? {
          executor: 'ramping-vus',
          startVUs: 0,
          stages: [
            { duration: s.ramp, target: s.vus },
            { duration: s.duration, target: s.vus },
            { duration: s.ramp, target: 0 },
          ],
          gracefulRampDown: '30s',
        }
      : { executor: 'constant-vus', vus: s.vus, duration: s.duration };
  return { ...scenario, exec: 'default', tags: { flow } };
}

// 연결을 들고 있는 VU: iteration 1번 안에서 시간 루프를 돈다 (6절 규칙)
function connScenarios(flow, s) {
  const scenarios = {
    [flow]: {
      executor: 'per-vu-iterations',
      vus: s.vus,
      iterations: 1,
      maxDuration: `${s.holdSec + 120}s`,
      gracefulStop: '60s',
      exec: 'default',
      tags: { flow },
    },
  };
  if (s.probe) {
    scenarios.probe = {
      executor: 'per-vu-iterations',
      vus: 1,
      iterations: 1,
      maxDuration: '3m',
      gracefulStop: '30s',
      exec: 'probe',
      tags: { flow },
    };
  }
  return scenarios;
}

// 항상 통과하는 기준값: 태그로 거른 하위 지표를 요약(handleSummary)에 나오게 하려고 둔다
function summaryOnly(metric, tagSets, expr = ['count>=0']) {
  const out = {};
  for (const tags of tagSets) out[`${metric}{${tags}}`] = expr;
  return out;
}

function baseOptions(scenarios) {
  return {
    scenarios,
    tags: { test_type: ENV.testType },
    // url은 빼서 Prometheus 라벨 폭증을 막는다 (요청마다 name 태그로 경로를 묶음)
    systemTags: ['name', 'method', 'status', 'expected_response', 'error_code', 'scenario', 'group', 'check'],
    setupTimeout: '10m',
    teardownTimeout: '10m',
    batch: 50,
    batchPerHost: 20,
    summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
    thresholds: {
      // D5: 양수 태그로 거른 값에만 건다
      'http_req_failed{kind:read}': ['rate<0.01'],
      'http_req_failed{kind:write}': ['rate<0.01'],
      'http_req_duration{kind:read}': ['p(95)<500'],
      'http_req_duration{kind:write}': ['p(95)<800'],
      ...summaryOnly('http_req_duration', ['kind:auth', 'kind:setup', 'kind:probe', 'kind:verify'], ['max>=0']),
      ...summaryOnly('http_req_failed', ['kind:auth', 'kind:setup', 'kind:probe', 'kind:verify'], ['rate>=0']),
      checks: ['rate>=0'],
      // 정리하지 못한 사용자가 있으면 실패로 끝낸다 (run.sh가 cleanup.sh를 안내)
      cleanup_failed: ['count==0'],
    },
  };
}

export function restOptions(flow) {
  const options = baseOptions({ [flow]: restScenario(flow, ENV.testType) });
  Object.assign(options.thresholds, summaryOnly('event_conflict', [
    'code:EVENT_VERSION_CONFLICT',
    'code:CONCURRENT_UPDATE_CONFLICT',
    'code:IDEMPOTENCY_REQUEST_IN_PROGRESS',
    'code:OTHER',
  ]));
  return options;
}

export function syncOptions() {
  const options = baseOptions(connScenarios('sync', syncSize(ENV.testType)));
  Object.assign(options.thresholds, {
    // D5: 동기화 신호 지연 p95 < 1초, 누락·중복·엉뚱한 신호 0
    sync_signal_latency: ['p(95)<1000'],
    sync_missing: ['count==0'],
    sync_dup: ['count==0'],
    sync_unexpected: ['count==0'],
    stomp_errors: ['count==0'],
    ...summaryOnly('sync_signal_latency', ['role:writer', 'role:listener'], ['max>=0']),
    // probe check는 하나라도 실패하면 실패 (probe가 없는 load에서는 표본이 없어 판정하지 않는다)
    'checks{scenario:probe}': ['rate==1'],
  });
  return options;
}

export function chatOptions() {
  const options = baseOptions(connScenarios('chat', chatSize(ENV.testType)));
  Object.assign(options.thresholds, {
    // D5: 채팅 전달 지연 p95 < 1초, 누락·중복·엉뚱한 메시지·내용 불일치 0
    chat_delivery_latency: ['p(95)<1000'],
    chat_missing: ['count==0'],
    chat_dup: ['count==0'],
    chat_unexpected: ['count==0'],
    chat_corrupt: ['count==0'],
    stomp_errors: ['count==0'],
    ...summaryOnly('chat_delivery_latency', ['role:sender', 'role:receiver'], ['max>=0']),
    'checks{scenario:probe}': ['rate==1'],
  });
  return options;
}

// 받는 VU(SSE, iteration 1번), 쓰는 VU(일정한 속도, warmupSec 뒤 시작), probe(smoke만)
function notifScenarios(s) {
  const recvSec = s.warmupSec + s.holdSec + s.drainSec;
  const scenarios = {
    receive: {
      executor: 'per-vu-iterations',
      vus: s.receivers,
      iterations: 1,
      // SSE를 닫은 뒤 알림 목록을 모아 대조하는 시간까지 더한다
      maxDuration: `${recvSec + 120}s`,
      gracefulStop: '60s',
      exec: 'receive',
      tags: { flow: 'notification' },
    },
    write: {
      executor: 'constant-arrival-rate',
      rate: s.groups,
      timeUnit: `${s.writeEverySec}s`,
      duration: `${s.holdSec}s`,
      startTime: `${s.warmupSec}s`,
      preAllocatedVUs: s.groups * 2,
      maxVUs: s.groups * 4,
      gracefulStop: '30s',
      exec: 'write',
      tags: { flow: 'notification' },
    },
  };
  if (s.probe) {
    scenarios.probe = {
      executor: 'per-vu-iterations',
      vus: 1,
      iterations: 1,
      maxDuration: '3m',
      gracefulStop: '30s',
      exec: 'probe',
      tags: { flow: 'notification' },
    };
  }
  return scenarios;
}

// totalWritesPerSec: 모든 흐름의 일정 쓰기 합 (combined가 넘긴다). 혼자 돌면 이 흐름의 값
export function notifOptions(totalWritesPerSec) {
  const s = notifSize(ENV.testType);
  const total = totalWritesPerSec ?? s.writesPerSec;
  const options = baseOptions(notifScenarios(s));
  Object.assign(options.thresholds, {
    // D5: 알림 누락·중복·끈 사용자(본인) 수신·SSE 오류 0
    notif_missing: ['count==0'],
    notif_dup: ['count==0'],
    notif_unexpected: ['count==0'],
    sse_errors: ['count==0'],
    // 알림이 하나도 대조되지 않거나(아웃박스 멈춤), 닫을 때까지 전달되지 않은 것이 있거나, 대조를 못 했으면 실패
    notif_expected: ['count>0'],
    notif_pending_at_close: ['count==0'],
    notif_verify_failed: ['count==0'],
    notif_unparsed: ['count==0'],
    'http_req_failed{kind:verify}': ['rate==0'],
    ...summaryOnly('notif_latency', ['type:EVENT_CREATED', 'type:EVENT_UPDATED', 'phase:early', 'phase:late'], ['max>=0']),
    ...summaryOnly('notif_unexpected', ['reason:disabled', 'reason:self', 'reason:other_run']),
    ...summaryOnly('sse_errors', ['reason:connect', 'reason:stream', 'reason:late_connect', 'reason:early_close']),
    'checks{scenario:probe}': ['rate==1'],
  });
  // 알림 지연 p95 < 3초는 쓰기가 적은 프로필에서만 (적체가 지연을 지배하면 판정하지 않고 phase로 본다)
  if (total <= NOTIF_LATENCY_MAX_WRITES_PER_SEC) options.thresholds.notif_latency = ['p(95)<3000'];
  else options.thresholds.notif_latency = ['max>=0'];
  return options;
}
