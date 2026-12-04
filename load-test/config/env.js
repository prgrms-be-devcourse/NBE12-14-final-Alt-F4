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

// 부하 대상은 로컬 격리 백엔드(18080)만 (D1). 평소 개발 백엔드(8080)도 막는다
//   예외: 운영은 run.sh --prod로 smoke만. TEST_TYPE=smoke가 명시돼 있어야 한다 (기본값 smoke로는 받지 않는다)
export function assertEnv({ needRunId = true } = {}) {
  const local = /^http:\/\/(localhost|127\.0\.0\.1):18080$/.test(ENV.baseUrl);
  const prod = IS_PROD && __ENV.TEST_TYPE === 'smoke';
  if (!local && !prod) {
    throw new Error(`BASE_URL은 http://localhost:18080, http://127.0.0.1:18080 또는 운영 smoke(${PROD_BASE_URL}, TEST_TYPE=smoke)만 허용합니다: ${ENV.baseUrl} (${__ENV.TEST_TYPE || 'TEST_TYPE 없음'})`);
  }
  if (prod) {
    const bad = Object.keys(__ENV).filter((k) => !PROD_ENV_OK.test(k));
    if (bad.length) throw new Error(`운영 smoke에서는 이 값을 쓸 수 없습니다 (규모·정리를 바꾸지 않게): ${bad.join(', ')}. run.sh --prod로, 남아 있으면 새 터미널에서 실행하세요 (readonly·함수 export는 지우지 못한다)`);
  }
  if (!ENV.password) throw new Error('K6_USER_PASSWORD 환경변수가 필요합니다');
  if (needRunId && !/^[0-9a-f-]{36}$/.test(ENV.runId)) {
    throw new Error('RUN_ID가 없습니다. scripts/run.sh로 실행하세요');
  }
}
