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

// 흐름별 사용자 수. teardown과 cleanup.js가 같은 함수로 이메일 목록을 다시 만든다
//   event: 두 명씩 캘린더 하나를 함께 쓰고(OWNER·EDITOR), 관계 없는 사용자 1명을 더 둔다 (403 확인)
export const FLOW_CODE = { auth: 'au', calendar: 'ca', event: 'ev', share: 'sh' };

export function userCount(flow, type, overrides) {
  const { vus } = restSize(type, overrides);
  const n = Math.max(2, vus);
  if (flow === 'event') return n + (n % 2) + 1;
  return n;
}

// prepare(sizes)에 넘기는 규모. combined(PR 4)가 흐름마다 다른 값을 넘길 수 있게 한다
export function flowSizes(flow, type = ENV.testType, overrides = __ENV) {
  return { users: userCount(flow, type, overrides) };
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

// 항상 통과하는 기준값: 태그로 거른 하위 지표를 요약(handleSummary)에 나오게 하려고 둔다
const ALWAYS = { http_req_duration: ['max>=0'], http_req_failed: ['rate>=0'] };

function summaryOnly(metric, tagSets) {
  const out = {};
  for (const tags of tagSets) out[`${metric}{${tags}}`] = ALWAYS[metric] || ['count>=0'];
  return out;
}

export function restOptions(flow) {
  const type = ENV.testType;
  return {
    scenarios: { [flow]: restScenario(flow, type) },
    tags: { test_type: type },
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
      ...summaryOnly('http_req_duration', ['kind:auth', 'kind:setup', 'kind:probe']),
      ...summaryOnly('http_req_failed', ['kind:auth', 'kind:setup', 'kind:probe']),
      ...summaryOnly('event_conflict', [
        'code:EVENT_VERSION_CONFLICT',
        'code:CONCURRENT_UPDATE_CONFLICT',
        'code:IDEMPOTENCY_REQUEST_IN_PROGRESS',
        'code:OTHER',
      ]),
      checks: ['rate>=0'],
      // 정리하지 못한 사용자가 있으면 실패로 끝낸다 (run.sh가 cleanup.sh를 안내)
      cleanup_failed: ['count==0'],
    },
  };
}
