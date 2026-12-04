// run.sh가 k6 시작 전에 흐름별 사용자 수를 meta 파일에 적으려고 부른다 (요청을 보내지 않는다)
//   나중에 profiles.js 기본값을 바꿔도 cleanup.sh가 옛 실행의 사용자를 모두 찾게 한다
//   combined는 combined setup과 같은 계획(combinedPlan: 흐름 접두어 덮어쓰기, 단계·급증분, ONLY)으로 센다
import { userCount, combinedPlan } from './profiles.js';

export const options = { vus: 1, iterations: 1 };

export default function () {
  const type = __ENV.TEST_TYPE;
  const counts = __ENV.FLOW === 'combined'
    ? combinedPlan(type, __ENV).users
    : { [__ENV.FLOW]: userCount(__ENV.FLOW, type, __ENV) };
  console.log(`USER_COUNTS ${JSON.stringify(counts)}`);
}
