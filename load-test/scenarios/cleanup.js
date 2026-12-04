// 수동 정리: scripts/cleanup.sh {실행 ID}가 meta 파일을 넘겨 돌린다. teardown과 같은 판정(다시 로그인 → 401이면 정리됨, 아니면 탈퇴)
import { assertEnv } from '../config/env.js';
import { userCount, FLOW_CODE } from '../config/profiles.js';
import { emails, cleanupUsers } from '../lib/data.js';

assertEnv({ needRunId: false });
const meta = JSON.parse(open(__ENV.META_FILE));
const flows = meta.flow === 'combined' ? Object.keys(FLOW_CODE) : [meta.flow];

export const options = {
  vus: 1,
  iterations: 1,
  batch: 50,
  batchPerHost: 20,
  systemTags: ['name', 'method', 'status', 'expected_response', 'error_code', 'scenario', 'group', 'check'],
};

export default function () {
  const list = [];
  for (const flow of flows) {
    // run.sh가 적어 둔 사용자 수를 쓴다. 옛 meta(userCounts 없음)만 지금 profiles.js로 다시 계산한다
    const count = meta.userCounts && meta.userCounts[flow] !== undefined
      ? meta.userCounts[flow]
      : userCount(flow, meta.type, meta.overrides || {});
    list.push(...emails(meta.short, flow, count));
  }
  console.log(`[정리] 실행 ${meta.runId}: 흐름 ${flows.join(',')}, 사용자 ${list.length}명`);
  const result = cleanupUsers(list, { drain: false });
  if (result.failed.length) throw new Error(`정리 실패 ${result.failed.length}건`);
}
