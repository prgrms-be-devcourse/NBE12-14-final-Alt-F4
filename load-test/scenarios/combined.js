// combined 흐름 (PR 4): REST·sync·chat·notification을 한 번에 돌려 서로 영향을 본다
//   setup은 흐름마다 prepare를 불러 { auth, calendar, event, share, sync, chat, notification }을 돌려주고,
//   시나리오는 흐름 실행 함수를 감싼 함수(authRun·syncRun·notifReceive 등)로 잇는다
//   규모·덮어쓰기·사용자 수는 profiles.combinedPlan 하나로 정한다 (run.sh가 meta에 적는 사용자 수도 같은 계획)
//   probe는 돌리지 않는다 (D7: smoke 단독 흐름에서 한 번만)
// 맨 먼저: combined가 진입 스크립트라고 표시한다 (아래 흐름 모듈의 assertEnv보다 먼저 돌아야 한다)
import './_combined-entry.js';
import { ENV, SHORT, IS_PROD, IS_PROD_LOAD_PLAN, PROD_STRESS, PROD_LOAD_USERS, assertEnv } from '../config/env.js';
import { combinedPlan, combinedOptions, notifSize, NOTIF_LATENCY_MAX_WRITES_PER_SEC } from '../config/profiles.js';
import { emails, cleanupUsers } from '../lib/data.js';
import { writeSummary, conflictLines } from '../lib/summary.js';
import { TOKEN_RENEWAL, tokenLines } from '../lib/token.js';
import * as auth from './auth.js';
import * as calendar from './calendar.js';
import * as event from './event.js';
import * as share from './share.js';
import * as sync from './sync.js';
import * as chat from './chat.js';
import * as notification from './notification.js';

const MODULES = { auth, calendar, event, share, sync, chat, notification };

// combined만 운영 계획(PROD_LOAD_PLAN=1, TEST_TYPE=load·stress)을 받는다 (env.js assertEnv, _combined-entry.js)
assertEnv();
// 운영에서 combined는 운영 load 계획일 때만 (run.sh --prod --flow combined --type load)
if (IS_PROD && !IS_PROD_LOAD_PLAN) throw new Error('운영에서 combined는 운영 load 계획(PROD_LOAD_PLAN=1)으로만 돌립니다');
const plan = combinedPlan();
export const options = combinedOptions(plan);

function allEmails(counts) {
  return Object.entries(counts).flatMap(([flow, n]) => emails(SHORT, flow, n));
}

export function setup() {
  const data = {};
  try {
    for (const flow of plan.flows) {
      data[flow] = MODULES[flow].prepare(plan.sizes[flow]);
      console.log(`[combined] ${flow} 준비 끝 (사용자 ${plan.sizes[flow].users}명)`);
    }
  } catch (e) {
    // 앞 흐름에서 이미 만든 사용자까지 모두 정리한다 (아직 쓰기 전이라 드레인은 기다리지 않는다)
    cleanupUsers(allEmails(plan.users), { drain: false });
    throw e;
  }
  return data;
}

export const authRun = (data) => auth.run(data.auth);
export const calendarRun = (data) => calendar.run(data.calendar);
export const eventRun = (data) => event.run(data.event);
export const shareRun = (data) => share.run(data.share);
// 연결 흐름의 실행 함수는 Promise·타이머를 쓰므로 반환값을 그대로 돌려준다
export const syncRun = (data) => sync.run(data.sync);
export const chatRun = (data) => chat.run(data.chat);
export const notifReceive = (data) => notification.receive(data.notification);
export const notifWrite = (data) => notification.write(data.notification);

// 모든 흐름 사용자를 합쳐 한 번에 정리한다 (알림 드레인도 한 번)
export function teardown(data) {
  const counts = {};
  for (const flow of plan.flows) if (data[flow]) counts[flow] = data[flow].n;
  cleanupUsers(allEmails(counts));
}

export function handleSummary(data) {
  const has = (flow) => plan.flows.includes(flow);
  const latencyOn = plan.writesPerSec <= NOTIF_LATENCY_MAX_WRITES_PER_SEC;
  const lines = [
    '',
    `흐름         ${plan.flows.join(', ')}`,
    ...(plan.prodLoad && ENV.testType !== 'stress' ? ['계획         운영 load 계획 (PROD_LOAD_PLAN=1): 한계 단계 지연 기준값, 자동 중단 켜짐'] : []),
    ...(plan.prodLoad && ENV.testType === 'stress'
      ? [`계획         운영 한계 계획 (PROD_LOAD_PLAN=1, stress): ${PROD_STRESS.stages}단계 × ${PROD_STRESS.stageSec}초 (${PROD_LOAD_USERS}명 → ${PROD_LOAD_USERS * PROD_STRESS.stages}명), 실패율·STOMP 오류·지연 한계를 넘으면 자동 중단`]
      : []),
    `일정 쓰기    계획 약 ${plan.writesPerSec.toFixed(1)}건/초 (모든 흐름 합, 가장 많을 때) → 알림 지연 기준값 ${latencyOn ? '걸림' : `빠짐 (${NOTIF_LATENCY_MAX_WRITES_PER_SEC}건/초 초과, phase로 적체를 봄)`}`,
  ];
  if (has('event')) lines.push(...conflictLines(data));
  if (has('sync')) lines.push(...sync.syncLines(data, '{flow:sync}'));
  if (has('chat')) lines.push(...chat.chatLines(data, '{flow:chat}'));
  if (has('notification')) lines.push(...notification.notifLines(data, notifSize(ENV.testType, plan.overrides.notification)));
  if (TOKEN_RENEWAL) lines.push(...tokenLines(data));
  return writeSummary(data, lines);
}
