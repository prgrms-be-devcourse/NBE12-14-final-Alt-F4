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

// 부하 대상은 로컬 격리 백엔드(18080)만 (D1). 평소 개발 백엔드(8080)도 막는다
export function assertEnv({ needRunId = true } = {}) {
  if (!/^http:\/\/(localhost|127\.0\.0\.1):18080$/.test(ENV.baseUrl)) {
    throw new Error(`BASE_URL은 http://localhost:18080 또는 http://127.0.0.1:18080만 허용합니다: ${ENV.baseUrl}`);
  }
  if (!ENV.password) throw new Error('K6_USER_PASSWORD 환경변수가 필요합니다');
  if (needRunId && !/^[0-9a-f-]{36}$/.test(ENV.runId)) {
    throw new Error('RUN_ID가 없습니다. scripts/run.sh로 실행하세요');
  }
}
