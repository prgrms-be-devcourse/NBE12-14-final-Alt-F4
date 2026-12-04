// 직접 만든 지표. Counter는 검증 지점마다 먼저 add(0)을 해서 값이 0이어도 지표가 있게 한다 (D5)
import { Counter } from 'k6/metrics';

// 같은 일정 동시 수정에서 받은 409를 code별로 센다
export const eventConflict = new Counter('event_conflict');
// 동시 수정 5개 중 성공이 정확히 1개가 아닌 묶음 수 (기대 0)
export const concurrentUnexpected = new Counter('event_concurrent_unexpected');

export const cleanupDone = new Counter('cleanup_done');
export const cleanupFailed = new Counter('cleanup_failed');

export const CONFLICT_CODES = ['EVENT_VERSION_CONFLICT', 'CONCURRENT_UPDATE_CONFLICT', 'IDEMPOTENCY_REQUEST_IN_PROGRESS'];

export function touchEventCounters() {
  for (const code of [...CONFLICT_CODES, 'OTHER']) eventConflict.add(0, { code });
  concurrentUnexpected.add(0);
}

export function touchCleanupCounters() {
  cleanupDone.add(0);
  cleanupFailed.add(0);
}
