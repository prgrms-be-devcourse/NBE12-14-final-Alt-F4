// 실행 환경 값. 비밀값(K6_USER_PASSWORD)은 환경변수로만 받는다
export const ENV = {
  baseUrl: __ENV.BASE_URL || 'http://localhost:18080',
  runId: __ENV.RUN_ID || '',
  testType: __ENV.TEST_TYPE || 'smoke',
  password: __ENV.K6_USER_PASSWORD || '',
  // 정리 전에 알림 아웃박스가 처리되기를 기다리는 시간 (워커 2초 주기)
  //   stress·spike·soak는 적체가 생길 수 있어 기본 30초
  drainSec: Number(__ENV.NOTIF_DRAIN_SEC || (['stress', 'spike', 'soak'].includes(__ENV.TEST_TYPE) ? 30 : 5)),
  thinkSec: Number(__ENV.THINK_SEC || 1),
};

export const SHORT = ENV.runId.slice(0, 8);

// 운영 주소 (_common.sh의 PROD_BASE_URL과 같게)와 운영 WebSocket이 허용하는 Origin (백엔드 application-prod.yaml)
export const PROD_BASE_URL = 'https://dev-api.livecalendar.cc';
export const PROD_FRONT_ORIGIN = 'https://dev.livecalendar.cc';
export const IS_PROD = ENV.baseUrl === PROD_BASE_URL;

// 운영에서 받는 __ENV 키. run.sh --prod(k6_run)가 남기는 것뿐이다
//   VUS·HOLD_SEC 같은 규모 값이나 K6_VUS·K6_NO_TEARDOWN 같은 k6 옵션이 있으면 멈춘다
const PROD_ENV_OK = /^(BASE_URL|RUN_ID|TEST_TYPE|FLOW|META_FILE|K6_USER_PASSWORD|K6_FEATURES|K6_AUTO_EXTENSION_RESOLUTION|K6_PROMETHEUS_RW_\w+|PATH|HOME|TMPDIR|USER|LOGNAME|LANG|LC_\w+|TERM|PWD|OLDPWD|SHLVL|_)$/;

// 운영 load 계획 (2026-12-07 확정 D1): 7개 흐름을 섞어 합계 48명, combined load 기본 시간(쓰기 구간 5분)
//   PROD_LOAD_PLAN=1 하나로 켠다 (run.sh --prod --flow combined --type load, 로컬 예행연습은 --prod-plan)
//   값은 여기 한 곳에만 둔다. profiles.combinedPlan이 이 값을 쓰고, 같이 온 규모·시간 덮어쓰기는 거부한다
//   event VU 1·chat 4명·시간은 combined load 기본값. 사용자 수가 바뀌면 cleanup.sh의 운영 정리 조건도 같이 바꾼다
export const PROD_LOAD_PLAN = Object.freeze({
  REST_VUS: '3',
  SYNC_VUS: '3',
  CHAT_VUS: '3',
  NOTIF_GROUPS: '1',
  NOTIF_ON_PER_GROUP: '10',
  NOTIF_OFF_PER_GROUP: '1',
});
export const PROD_LOAD_USERS = 48;
export const IS_PROD_LOAD_PLAN = __ENV.PROD_LOAD_PLAN === '1';

// 운영 한계 계획 (2026-12-07 팀 합의): 같은 계획(PROD_LOAD_PLAN=1)을 TEST_TYPE=stress로 돌린다
//   위 48명 규모를 단계마다 1배씩 더해 8단계(48 → 96 → … → 384명), 단계마다 60초. 단계 수·시간은 여기 고정
//   준비하는 사용자는 마지막 단계 기준이라 PROD_STRESS_USERS명 (sync·chat은 단계마다 새 캘린더·방, 알림은 같은 사용자가 연결을 더 연다)
//   사용자 수가 바뀌면 cleanup.sh의 운영 정리 조건도 같이 바꾼다
export const PROD_STRESS = Object.freeze({ stages: 8, stageSec: 60 });
export const PROD_STRESS_USERS = 279;
export const PROD_PLAN_TYPES = ['load', 'stress'];

// combined.js가 진입 스크립트인지 (scenarios/_combined-entry.js가 맨 먼저 표시한다)
//   흐름 모듈은 import될 때 assertEnv()를 부르므로, 부른 쪽이 아니라 진입 스크립트로 판단한다
let combinedEntry = false;
export function markCombinedEntry() {
  combinedEntry = true;
}

// 부하 대상은 로컬 격리 백엔드(18080)만 (D1). 평소 개발 백엔드(8080)도 막는다
//   예외 1: 운영 smoke. run.sh --prod로, TEST_TYPE=smoke가 명시돼 있어야 한다 (기본값 smoke로는 받지 않는다)
//   예외 2: 운영 계획. 진입 스크립트가 combined.js이고 TEST_TYPE=load·stress + PROD_LOAD_PLAN=1일 때만 받는다
//     단독 흐름 스크립트는 combined 표시가 없어서 k6를 직접 돌려도 운영 load가 막힌다
export function assertEnv({ needRunId = true } = {}) {
  const isCombined = combinedEntry;
  const local = /^http:\/\/(localhost|127\.0\.0\.1):18080$/.test(ENV.baseUrl);
  const prodSmoke = IS_PROD && __ENV.TEST_TYPE === 'smoke';
  const prodLoadOk = isCombined && IS_PROD && PROD_PLAN_TYPES.includes(__ENV.TEST_TYPE) && IS_PROD_LOAD_PLAN;
  if (!local && !prodSmoke && !prodLoadOk) {
    throw new Error(`BASE_URL은 http://localhost:18080, http://127.0.0.1:18080, 운영 smoke(${PROD_BASE_URL}, TEST_TYPE=smoke) 또는 운영 계획(combined, TEST_TYPE=load·stress, PROD_LOAD_PLAN=1)만 허용합니다: ${ENV.baseUrl} (${__ENV.TEST_TYPE || 'TEST_TYPE 없음'})`);
  }
  if (__ENV.PROD_LOAD_PLAN !== undefined && !isCombined) {
    throw new Error('PROD_LOAD_PLAN은 combined에서만 씁니다 (run.sh --prod --flow combined --type load·stress 또는 --prod-plan)');
  }
  if (IS_PROD) {
    const bad = Object.keys(__ENV).filter((k) => !PROD_ENV_OK.test(k) && !(prodLoadOk && k === 'PROD_LOAD_PLAN'));
    if (bad.length) throw new Error(`운영에서는 이 값을 쓸 수 없습니다 (규모·정리를 바꾸지 않게): ${bad.join(', ')}. run.sh --prod로, 남아 있으면 새 터미널에서 실행하세요 (readonly·함수 export는 지우지 못한다)`);
  }
  if (!ENV.password) throw new Error('K6_USER_PASSWORD 환경변수가 필요합니다');
  if (needRunId && !/^[0-9a-f-]{36}$/.test(ENV.runId)) {
    throw new Error('RUN_ID가 없습니다. scripts/run.sh로 실행하세요');
  }
}
