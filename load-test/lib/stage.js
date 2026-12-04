// stress·spike 단계 시나리오에서 쓰는 값 (profiles.js의 connScenarios·notifScenarios가 시나리오 env로 넣는다)
import exec from 'k6/execution';

// 이 VU가 맡을 그룹(캘린더·방) 번호: 단계마다 GROUP_OFFSET부터 새 그룹을 쓴다
//   iteration 1번짜리 실행기라 시나리오 안의 iterationInTest가 곧 VU 순번이다
export function groupIndex(len) {
  return (Number(__ENV.GROUP_OFFSET || 0) + exec.scenario.iterationInTest) % len;
}

// 급증: 시나리오의 VU들이 연결을 SPREAD_MS에 걸쳐 나눠 연다 (한꺼번에 열지 않게)
export function spreadDelayMs() {
  const spread = Number(__ENV.SPREAD_MS || 0);
  if (!spread) return 0;
  const vus = Number(__ENV.VUS || 1);
  return Math.floor(((exec.scenario.iterationInTest % vus) * spread) / vus);
}
