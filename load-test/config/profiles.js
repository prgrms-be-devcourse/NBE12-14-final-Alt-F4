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

// 흐름별 사용자 수. teardown과 cleanup.js가 같은 함수로 이메일 목록을 다시 만든다
//   event: 두 명씩 캘린더 하나를 함께 쓰고(OWNER·EDITOR), 관계 없는 사용자 1명을 더 둔다 (403 확인)
//   sync: VU마다 4명, probe가 있으면 2명(probe 캘린더 OWNER, 관계 없는 사용자)을 더 둔다
//   chat: VU마다 members명, probe가 있으면 3명을 더 둔다
export const FLOW_CODE = { auth: 'au', calendar: 'ca', event: 'ev', share: 'sh', sync: 'sy', chat: 'ch' };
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
      ...summaryOnly('http_req_duration', ['kind:auth', 'kind:setup', 'kind:probe'], ['max>=0']),
      ...summaryOnly('http_req_failed', ['kind:auth', 'kind:setup', 'kind:probe'], ['rate>=0']),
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
