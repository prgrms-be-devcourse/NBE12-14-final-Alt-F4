// run.sh가 k6 시작 전에 흐름별 사용자 수를 meta 파일에 적으려고 부른다 (요청을 보내지 않는다)
//   나중에 profiles.js 기본값을 바꿔도 cleanup.sh가 옛 실행의 사용자를 모두 찾게 한다
import { userCount, FLOW_CODE } from './profiles.js';

export const options = { vus: 1, iterations: 1 };

export default function () {
  const type = __ENV.TEST_TYPE;
  const flows = __ENV.FLOW === 'combined' ? Object.keys(FLOW_CODE) : [__ENV.FLOW];
  const counts = {};
  for (const flow of flows) counts[flow] = userCount(flow, type, __ENV);
  console.log(`USER_COUNTS ${JSON.stringify(counts)}`);
}
