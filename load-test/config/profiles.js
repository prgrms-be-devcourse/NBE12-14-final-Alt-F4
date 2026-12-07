// 부하 유형별 규모·기준값 (D5, 8절). smoke·load 결과를 보고 조정하고, 바꾸면 이유를 README에 남긴다
import { ENV, PROD_LOAD_PLAN, PROD_LOAD_USERS, IS_PROD_LOAD_PLAN, PROD_STRESS, PROD_STRESS_USERS, PROD_PLAN_TYPES } from './env.js';

export const TYPES = ['smoke', 'load', 'stress', 'spike', 'soak'];

// soak: load 규모로 오래 돌린다 (combined만, run.sh가 막음). 시간은 SOAK_SEC(기본 2700 = 45분)
//   30분 경계(액세스 토큰 만료, SSE 30분 타임아웃)를 지나도록 길게 둔다. 토큰 갱신은 lib/token.js
export function soakSec(env = __ENV) {
  return Number(env.SOAK_SEC || 2700);
}

// stress·spike의 시간 계획 (규모는 load와 같고, 시간과 단계만 여기서 정한다)
//   stress: 단계 3개(1배 → 2배 → 3배), 단계마다 STAGE_SEC초(기본 120). 연결은 모두 마지막 단계 끝까지 유지한다
//     운영 한계 계획은 단계 8개(1배 → … → 8배), 단계마다 60초
//   spike: load 규모로 atSec초 돈 뒤 연결을 spreadSec초에 걸쳐 factor배로 늘려 SPIKE_SEC초(기본 120) 유지하고, 닫은 뒤 120초 더 본다
//   -e STAGE_SEC=… SPIKE_SEC=…로 덮어쓴다 (모든 흐름 공통이라 접두어가 없다)
export function timeline(type = ENV.testType, env = __ENV) {
  if (type === 'stress') {
    // 운영 한계 계획(PROD_LOAD_PLAN=1 + stress)은 단계 수·시간이 env.js PROD_STRESS로 고정 (STAGE_SEC는 거부됨)
    const stages = IS_PROD_LOAD_PLAN ? PROD_STRESS.stages : 3;
    const stageSec = IS_PROD_LOAD_PLAN ? PROD_STRESS.stageSec : Number(env.STAGE_SEC || 120);
    return { stages, stageSec, holdSec: stages * stageSec };
  }
  if (type === 'spike') {
    const spikeSec = Number(env.SPIKE_SEC || 120);
    return { stages: 1, atSec: 120, spikeSec, spreadSec: 10, factor: 3, holdSec: 120 + spikeSec + 120 };
  }
  if (!TYPES.includes(type)) throw new Error(`없는 부하 유형: ${type} (${TYPES.join('·')})`);
  return null;
}

// stress·spike는 시간을 STAGE_SEC·SPIKE_SEC로 정한다. 유지 시간 덮어쓰기를 받으면 단계 유지 시간이 어긋나서(음수 등) 멈춘다
//   options를 만들 때(init의 __ENV는 run.sh가 넘긴 값만 있다) 부른다. 실행 중에는 단계 시나리오 env의 HOLD_SEC를 읽는다
function rejectTimeOverrides(type, env, names) {
  if (!timeline(type, env)) return;
  const bad = names.filter((k) => env[k] !== undefined);
  if (bad.length) throw new Error(`${type}에서는 ${bad.join(', ')} 대신 STAGE_SEC·SPIKE_SEC로 시간을 정합니다`);
}

function baseOf(table, type, flow) {
  timeline(type);
  const base = table[type === 'stress' || type === 'spike' || type === 'soak' ? 'load' : type];
  if (!base) throw new Error(`${flow} 흐름에 없는 부하 유형: ${type}`);
  return base;
}

// probe를 끈다 (combined는 probe를 돌리지 않는다, D7)
const noProbe = (overrides) => overrides.PROBE === '0';

// REST 흐름 규모. -e VUS=… -e DURATION=…로 덮어쓴다
//   stress: VU를 단계마다 1배 → 2배 → 3배로 늘린다 (fixed면 그대로. combined의 event는 쓰기를 늘리지 않으려고 fixed)
//   spike: load 규모 그대로 (급증은 연결 흐름만)
const REST = {
  smoke: { vus: 2, duration: '1m' },
  load: { vus: 20, ramp: '30s', duration: '5m' },
};

export function restSize(type = ENV.testType, overrides = __ENV) {
  const base = baseOf(REST, type, 'REST');
  const tl = timeline(type, overrides);
  const vus = Number(overrides.VUS || base.vus);
  const fixed = overrides.STAGE_FIXED === '1';
  return {
    ...base,
    vus,
    fixed,
    duration: tl ? `${tl.holdSec}s` : overrides.DURATION || base.duration,
    peak: tl && tl.stages > 1 && !fixed ? vus * tl.stages : vus,
  };
}

// 캘린더 동기화 규모. VU 하나가 캘린더 하나(쓰는 사용자 2 + 받는 사용자 2)를 맡는다
//   holdSec: 쓰기를 하는 시간, writeMs: VU마다 쓰기 간격, listenerConn: 받는 사용자 B의 연결을 더 여는 수
//   groups: 준비할 캘린더 수 (stress는 단계마다 새 캘린더, spike는 급증분만큼 더)
//   -e VUS=… HOLD_SEC=… WRITE_MS=… LISTENER_CONN_PER_VU=…로 덮어쓴다
//   stress·spike는 HOLD_SEC를 받지 않고(STAGE_SEC·SPIKE_SEC로 정함) 단계 시나리오가 env HOLD_SEC로 자기 유지 시간을 넘긴다
const SYNC = {
  smoke: { vus: 1, holdSec: 30, writeMs: 2000, listenerConn: 0, probe: true },
  load: { vus: 30, holdSec: 300, writeMs: 3000, listenerConn: 0, probe: false },
};

export function syncSize(type = ENV.testType, overrides = __ENV) {
  const base = baseOf(SYNC, type, 'sync');
  const tl = timeline(type, overrides);
  const s = {
    ...base,
    vus: Number(overrides.VUS || base.vus),
    // 단계·급증 시나리오는 env HOLD_SEC로 자기 유지 시간을 받는다
    holdSec: Number(overrides.HOLD_SEC || (tl ? tl.holdSec : base.holdSec)),
    writeMs: Number(overrides.WRITE_MS || base.writeMs),
    listenerConn: Number(overrides.LISTENER_CONN_PER_VU || base.listenerConn),
    probe: base.probe && !noProbe(overrides),
    spike: true,
  };
  s.groups = tl ? s.vus * (tl.stages > 1 ? tl.stages : tl.factor) : s.vus;
  // 가장 많을 때의 일정 쓰기 (초당)
  s.writesPerSec = (s.groups * 1000) / s.writeMs;
  return s;
}

// 조율방 채팅 규모. VU 하나가 방 하나(참여자 members명, 모두 STOMP 연결)를 맡는다
//   holdSec: 보내는 시간, msgMs: 방마다 보내기 간격(참여자가 돌아가며 보냄), groups: 준비할 방 수
//   -e VUS=… MEMBERS=… HOLD_SEC=… MSG_MS=…로 덮어쓴다
//   spike에서는 늘리지 않는다 (급증은 sync·SSE)
const CHAT = {
  smoke: { vus: 1, members: 3, holdSec: 30, msgMs: 1000, probe: true },
  load: { vus: 20, members: 4, holdSec: 300, msgMs: 1000, probe: false },
};

export function chatSize(type = ENV.testType, overrides = __ENV) {
  const base = baseOf(CHAT, type, 'chat');
  const tl = timeline(type, overrides);
  const s = {
    ...base,
    vus: Number(overrides.VUS || base.vus),
    members: Number(overrides.MEMBERS || base.members),
    holdSec: Number(overrides.HOLD_SEC || (tl ? tl.holdSec : base.holdSec)),
    msgMs: Number(overrides.MSG_MS || base.msgMs),
    probe: base.probe && !noProbe(overrides),
    spike: false,
  };
  s.groups = tl && tl.stages > 1 ? s.vus * tl.stages : s.vus;
  return s;
}

// chat probe에 쓰는 사용자: 방장, 나갈 참여자, 관계 없는 사용자
export const CHAT_PROBE_USERS = 3;

// 알림 SSE 규모. 그룹마다 캘린더 하나: 쓰는 사용자 W(OWNER), 알림 켠 사용자 on명, 끈 사용자 off명
//   받는 VU는 사용자마다 SSE 하나를 준비(warmupSec) + 쓰기(holdSec) + 드레인(drainSec) 동안 연다
//   쓰는 VU는 warmupSec 뒤 그룹마다 writeEverySec초에 한 번 일정 하나를 만들기·수정·삭제한다 (쓰기 3건)
//   self: W 본인의 SSE를 하나 더 열어 0개인지 본다 (smoke만), probe: 켜고 끄기 확인 (smoke만)
//   stress·spike의 SSE 추가 연결은 같은 사용자가 연결을 더 연다 (서버는 사용자마다 연결 여러 개를 받는다)
//   -e NOTIF_GROUPS=… NOTIF_ON_PER_GROUP=… NOTIF_OFF_PER_GROUP=… NOTIF_WARMUP_SEC=… NOTIF_HOLD_SEC=… NOTIF_WRITE_EVERY_SEC=… NOTIF_RECV_DRAIN_SEC=…로 덮어쓴다
//   (combined에서 sync·chat의 HOLD_SEC 등과 섞이지 않게 접두어를 붙인다)
const NOTIF = {
  smoke: { groups: 1, on: 2, off: 1, warmupSec: 10, holdSec: 30, writeEverySec: 3, drainSec: 10, self: true, probe: true },
  load: { groups: 5, on: 20, off: 2, warmupSec: 15, holdSec: 300, writeEverySec: 3, drainSec: 10, self: false, probe: false },
};
// 알림 지연 기준값은 모든 흐름의 일정 쓰기가 초당 이 값 이하일 때만 건다 (D5: 아웃박스 워커가 한 줄로 처리)
//   처음 20건이었으나 combined load(약 18.6건/초)에서 지연이 계속 늘어(앞 절반 p95 6.6초 → 뒤 절반 13.9초)
//   이 환경의 처리량을 약 15건/초로 보고 12건으로 낮췄다 (2026-12-04, README "PR 4 결과")
export const NOTIF_LATENCY_MAX_WRITES_PER_SEC = 12;
export const NOTIF_PROBE_USERS = 2;

export function notifSize(type = ENV.testType, overrides = __ENV) {
  const base = baseOf(NOTIF, type, 'notification');
  const tl = timeline(type, overrides);
  const s = {
    ...base,
    groups: Number(overrides.NOTIF_GROUPS || base.groups),
    on: Number(overrides.NOTIF_ON_PER_GROUP || base.on),
    off: Number(overrides.NOTIF_OFF_PER_GROUP ?? base.off),
    warmupSec: Number(overrides.NOTIF_WARMUP_SEC || base.warmupSec),
    // soak는 SOAK_SEC로 (combined가 정한 NOTIF_HOLD_SEC는 받는 VU의 __ENV에 없다)
    holdSec: tl ? tl.holdSec : type === 'soak' ? soakSec(overrides) : Number(overrides.NOTIF_HOLD_SEC || base.holdSec),
    writeEverySec: Number(overrides.NOTIF_WRITE_EVERY_SEC || base.writeEverySec),
    // stress·soak는 적체가 생길 수 있어 수신 드레인을 30초로 늘린다 (6절)
    drainSec: Number(overrides.NOTIF_RECV_DRAIN_SEC || (type === 'stress' || type === 'soak' ? 30 : base.drainSec)),
    probe: base.probe && !noProbe(overrides),
  };
  // 그룹마다 writeEverySec초에 쓰기 3건
  s.writesPerSec = (s.groups * 3) / s.writeEverySec;
  s.receivers = s.groups * (s.on + s.off) + (s.self ? s.groups : 0);
  return s;
}

// event 흐름의 일정 쓰기 (초당): 반복마다 성공 쓰기 4건(만들기·수정·동시 수정 1·삭제), 반복 사이 THINK_SEC + 요청 시간 약 0.1초
export function eventWritesPerSec(vus) {
  return (vus * 4) / (ENV.thinkSec + 0.1);
}

// 흐름별 사용자 수. teardown과 cleanup.js가 같은 함수로 이메일 목록을 다시 만든다
//   event: 두 명씩 캘린더 하나를 함께 쓰고(OWNER·EDITOR), 관계 없는 사용자 1명을 더 둔다 (403 확인)
//   sync: 캘린더마다 4명, probe가 있으면 2명(probe 캘린더 OWNER, 관계 없는 사용자)을 더 둔다
//   chat: 방마다 members명, probe가 있으면 3명을 더 둔다
//   notification: 그룹마다 1 + on + off명, probe가 있으면 2명을 더 둔다
export const FLOW_CODE = { auth: 'au', calendar: 'ca', event: 'ev', share: 'sh', sync: 'sy', chat: 'ch', notification: 'no' };
export const REST_FLOWS = ['auth', 'calendar', 'event', 'share'];
export const SYNC_GROUP = 4;

export function userCount(flow, type, overrides) {
  if (flow === 'sync') {
    const s = syncSize(type, overrides);
    return s.groups * SYNC_GROUP + (s.probe ? 2 : 0);
  }
  if (flow === 'chat') {
    const s = chatSize(type, overrides);
    return s.groups * s.members + (s.probe ? CHAT_PROBE_USERS : 0);
  }
  if (flow === 'notification') {
    const s = notifSize(type, overrides);
    return s.groups * (1 + s.on + s.off) + (s.probe ? NOTIF_PROBE_USERS : 0);
  }
  const n = Math.max(2, restSize(type, overrides).peak);
  if (flow === 'event') return n + (n % 2) + 1;
  return n;
}

// prepare(sizes)에 넘기는 규모. sync·chat의 vus는 준비할 캘린더·방 수 (stress·spike의 단계분 포함)
export function flowSizes(flow, type = ENV.testType, overrides = __ENV) {
  const sizes = { users: userCount(flow, type, overrides) };
  if (flow === 'sync') {
    const s = syncSize(type, overrides);
    Object.assign(sizes, { vus: s.groups, probe: s.probe });
  }
  if (flow === 'chat') {
    const s = chatSize(type, overrides);
    Object.assign(sizes, { vus: s.groups, members: s.members, probe: s.probe });
  }
  if (flow === 'notification') {
    const s = notifSize(type, overrides);
    Object.assign(sizes, { groups: s.groups, on: s.on, off: s.off, self: s.self, probe: s.probe });
  }
  return sizes;
}

// ── combined (PR 4) ──
//   REST VU는 흐름마다 아래 표, sync·chat·notification은 각 흐름 표를 그대로 쓰고 probe는 뺀다
//   일정 쓰기를 알림 지연 기준값 한도(초당 12건) 안에 두려고 event는 VU 1(stress에서도 늘리지 않음),
//   sync는 캘린더마다 9초에 한 번 쓴다 (sync 약 3.3 + 알림 5 + event 약 3.6 = 약 12건/초)
//   덮어쓰기는 흐름 접두어로: REST_VUS·REST_DURATION(auth·calendar·share), EVENT_VUS,
//   SYNC_VUS·SYNC_HOLD_SEC·SYNC_WRITE_MS·SYNC_LISTENER_CONN_PER_VU, CHAT_VUS·CHAT_MEMBERS·CHAT_HOLD_SEC·CHAT_MSG_MS, NOTIF_*
//   ONLY=sync,chat처럼 일부 흐름만 돌릴 수 있다
const COMBINED_REST = {
  smoke: { auth: 1, calendar: 1, event: 1, share: 1 },
  load: { auth: 5, calendar: 5, event: 1, share: 5 },
};
const PREFIX = {
  rest: { VUS: 'REST_VUS', DURATION: 'REST_DURATION' },
  event: { VUS: 'EVENT_VUS', DURATION: 'REST_DURATION' },
  sync: { VUS: 'SYNC_VUS', HOLD_SEC: 'SYNC_HOLD_SEC', WRITE_MS: 'SYNC_WRITE_MS', LISTENER_CONN_PER_VU: 'SYNC_LISTENER_CONN_PER_VU' },
  chat: { VUS: 'CHAT_VUS', MEMBERS: 'CHAT_MEMBERS', HOLD_SEC: 'CHAT_HOLD_SEC', MSG_MS: 'CHAT_MSG_MS' },
  notification: {},
};
const UNPREFIXED = ['VUS', 'DURATION', 'HOLD_SEC', 'WRITE_MS', 'LISTENER_CONN_PER_VU', 'MEMBERS', 'MSG_MS'];

function combinedOverrides(flow, type, env) {
  const o = { ...env, PROBE: '0' };
  UNPREFIXED.forEach((k) => delete o[k]);
  const map = PREFIX[flow] || (flow === 'event' ? PREFIX.event : PREFIX.rest);
  for (const [key, name] of Object.entries(map)) if (env[name] !== undefined) o[key] = env[name];
  if (REST_FLOWS.includes(flow)) {
    if (o.VUS === undefined) o.VUS = String(COMBINED_REST[type === 'smoke' ? 'smoke' : 'load'][flow]);
    if (flow === 'event') o.STAGE_FIXED = '1';
  }
  if (flow === 'sync' && o.WRITE_MS === undefined) o.WRITE_MS = '9000';
  // soak: 모든 흐름의 시간을 SOAK_SEC 하나로 (REST는 ramp 30초가 앞뒤로 붙는다)
  if (type === 'soak') {
    const sec = String(soakSec(env));
    if (REST_FLOWS.includes(flow)) o.DURATION = `${sec}s`;
    if (flow === 'sync' || flow === 'chat') o.HOLD_SEC = sec;
    if (flow === 'notification') o.NOTIF_HOLD_SEC = sec;
  }
  return o;
}

// combined 계획: 돌릴 흐름, 흐름별 덮어쓰기·규모·사용자 수, 모든 흐름의 일정 쓰기 합
//   combined setup·options·user-counts(meta → cleanup.sh)가 같이 쓴다
// 운영 load 계획(PROD_LOAD_PLAN=1)과 같이 올 수 없는 규모·시간 덮어쓰기 (계획 값이 바뀌지 않게)
const PLAN_CONFLICT = /^(REST_|EVENT_|SYNC_|CHAT_|NOTIF_|ONLY$|SOAK_SEC$|STAGE_SEC$|SPIKE_SEC$|STAGE_START_SEC$|STAGE_FIXED$|THINK_SEC$|PROBE$)/;

export function combinedPlan(type = ENV.testType, env = __ENV) {
  // 운영 load 계획: env.js의 상수 계획만 쓴다. 다른 덮어쓰기가 같이 오면 거부한다 (키가 빠지거나 값이 달라질 수 없게)
  const prodLoad = env.PROD_LOAD_PLAN !== undefined;
  if (prodLoad) {
    if (env.PROD_LOAD_PLAN !== '1') throw new Error(`PROD_LOAD_PLAN은 1만 받습니다: ${env.PROD_LOAD_PLAN}`);
    if (!PROD_PLAN_TYPES.includes(type)) throw new Error(`PROD_LOAD_PLAN은 load·stress에서만 씁니다: ${type}`);
    const conflict = Object.keys(env).filter((k) => PLAN_CONFLICT.test(k) || UNPREFIXED.includes(k));
    if (conflict.length) throw new Error(`PROD_LOAD_PLAN과 같이 쓸 수 없는 덮어쓰기: ${conflict.join(', ')}`);
    env = { ...env, ...PROD_LOAD_PLAN };
  }
  const bad = UNPREFIXED.filter((k) => env[k] !== undefined);
  if (bad.length) throw new Error(`combined에는 흐름 접두어를 붙인 덮어쓰기를 씁니다 (예: SYNC_VUS): ${bad.join(', ')}`);
  const all = Object.keys(FLOW_CODE);
  const timeNames = ['REST_DURATION', 'SYNC_HOLD_SEC', 'CHAT_HOLD_SEC', 'NOTIF_HOLD_SEC'];
  rejectTimeOverrides(type, env, timeNames);
  if (type === 'soak') {
    const given = timeNames.filter((k) => env[k] !== undefined);
    if (given.length) throw new Error(`soak에서는 ${given.join(', ')} 대신 SOAK_SEC로 시간을 정합니다`);
  }
  const flows = env.ONLY ? [...new Set(env.ONLY.split(',').map((f) => f.trim()))] : all;
  flows.forEach((f) => { if (!all.includes(f)) throw new Error(`ONLY에 없는 흐름: ${f}`); });
  const plan = { flows, overrides: {}, sizes: {}, users: {}, writesPerSec: 0, prodLoad };
  for (const flow of all) {
    const o = combinedOverrides(flow, type, env);
    plan.overrides[flow] = o;
    if (!flows.includes(flow)) {
      plan.users[flow] = 0;
      continue;
    }
    plan.sizes[flow] = flowSizes(flow, type, o);
    plan.users[flow] = plan.sizes[flow].users;
    if (flow === 'sync') plan.writesPerSec += syncSize(type, o).writesPerSec;
    if (flow === 'notification') plan.writesPerSec += notifSize(type, o).writesPerSec;
    if (flow === 'event') plan.writesPerSec += eventWritesPerSec(restSize(type, o).peak);
  }
  if (prodLoad) {
    const total = Object.values(plan.users).reduce((a, b) => a + b, 0);
    const want = type === 'stress' ? PROD_STRESS_USERS : PROD_LOAD_USERS;
    if (total !== want) throw new Error(`운영 ${type} 계획 사용자 수가 ${want}명이 아닙니다: ${total}명 (profiles.js 기본값이 바뀌었는지 확인)`);
  }
  return plan;
}

// ── 시나리오 ──
function restScenario(flow, type, s, exec = 'default') {
  const tl = timeline(type);
  let scenario;
  if (tl && tl.stages > 1 && !s.fixed) {
    // 단계마다 30초에 걸쳐 늘리고 나머지 시간은 유지한다 (단계 경계는 stageSec에 맞춤)
    const stages = [];
    for (let k = 1; k <= tl.stages; k += 1) {
      stages.push({ duration: '30s', target: s.vus * k }, { duration: `${tl.stageSec - 30}s`, target: s.vus * k });
    }
    stages.push({ duration: '30s', target: 0 });
    scenario = { executor: 'ramping-vus', startVUs: 0, stages, gracefulRampDown: '30s' };
  } else if (type === 'load' || type === 'soak') {
    scenario = {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: s.ramp, target: s.vus },
        { duration: s.duration, target: s.vus },
        { duration: s.ramp, target: 0 },
      ],
      gracefulRampDown: '30s',
    };
  } else {
    scenario = { executor: 'constant-vus', vus: s.vus, duration: s.duration };
  }
  return { ...scenario, exec, tags: { flow } };
}

// 연결을 들고 있는 VU: iteration 1번 안에서 시간 루프를 돈다 (6절 규칙)
//   단계·급증은 시나리오를 따로 두고, 시나리오 env로 유지 시간(HOLD_SEC)·그룹 시작 번호(GROUP_OFFSET)·연결 분산(SPREAD_MS)을 넘긴다
//   실행 함수는 지금처럼 __ENV에서 읽는다 (combined의 흐름별 값도 env로 넣는다)
function connScenarios(flow, s, type, { exec = 'default', name = flow, env = {} } = {}) {
  const tl = timeline(type);
  const one = (vus, startSec, holdSec, offset, spreadMs) => ({
    executor: 'per-vu-iterations',
    vus,
    iterations: 1,
    startTime: `${startSec}s`,
    maxDuration: `${holdSec + Math.ceil(spreadMs / 1000) + 120}s`,
    gracefulStop: '60s',
    exec,
    tags: { flow },
    env: { ...env, VUS: String(vus), HOLD_SEC: String(holdSec), GROUP_OFFSET: String(offset), SPREAD_MS: String(spreadMs) },
  });
  const scenarios = { [name]: one(s.vus, 0, s.holdSec, 0, 0) };
  if (tl && tl.stages > 1) {
    // 단계마다 새 캘린더·방(GROUP_OFFSET)으로 연결을 더 열고, 모두 같은 때 끝나게 유지 시간을 줄인다
    for (let k = 1; k < tl.stages; k += 1) {
      scenarios[`${name}_s${k + 1}`] = one(s.vus, k * tl.stageSec, s.holdSec - k * tl.stageSec, k * s.vus, 0);
    }
  }
  if (tl && tl.factor && s.spike) {
    scenarios[`${name}_spike`] = one(s.vus * (tl.factor - 1), tl.atSec, tl.spikeSec, s.vus, tl.spreadSec * 1000);
  }
  if (s.probe) {
    scenarios.probe = {
      executor: 'per-vu-iterations',
      vus: 1,
      iterations: 1,
      maxDuration: '3m',
      gracefulStop: '30s',
      exec: 'probe',
      tags: { flow },
    };
  }
  return scenarios;
}

// 받는 VU(SSE, iteration 1번), 쓰는 VU(일정한 속도, warmupSec 뒤 시작), probe(smoke만)
//   받는 VU의 시간은 시험 시작(쓰기 시작 = warmupSec) 기준이다. 단계·급증 시나리오는 env로
//   STAGE_START_SEC(시나리오 시작), NOTIF_CONNECT_BY_SEC(이때까지 연결돼야 함), NOTIF_CLOSE_SEC(닫는 때)를 넘긴다
function notifScenarios(s, type, { prefix = '', receiveExec = 'receive', writeExec = 'write' } = {}) {
  const tl = timeline(type);
  const closeSec = s.warmupSec + s.holdSec + s.drainSec;
  const recv = (vus, startSec, connectBySec, endSec, spreadMs) => ({
    executor: 'per-vu-iterations',
    vus,
    iterations: 1,
    startTime: `${startSec}s`,
    // SSE를 닫은 뒤 알림 목록을 모아 대조하는 시간까지 더한다 (soak는 닫는 때를 엇갈리고 알림이 많아 5분)
    maxDuration: `${endSec - startSec + (type === 'soak' ? 300 : 120)}s`,
    gracefulStop: '60s',
    exec: receiveExec,
    tags: { flow: 'notification' },
    env: {
      VUS: String(vus),
      STAGE_START_SEC: String(startSec),
      NOTIF_CONNECT_BY_SEC: String(connectBySec),
      NOTIF_CLOSE_SEC: String(endSec),
      SPREAD_MS: String(spreadMs),
    },
  });
  const scenarios = {
    [`${prefix}receive`]: recv(s.receivers, 0, s.warmupSec, closeSec, 0),
    [`${prefix}write`]: {
      executor: 'constant-arrival-rate',
      rate: s.groups,
      timeUnit: `${s.writeEverySec}s`,
      duration: `${s.holdSec}s`,
      startTime: `${s.warmupSec}s`,
      preAllocatedVUs: s.groups * 2,
      maxVUs: s.groups * 4,
      gracefulStop: '30s',
      exec: writeExec,
      tags: { flow: 'notification' },
    },
  };
  if (tl && tl.stages > 1) {
    // 같은 사용자가 연결을 하나씩 더 연다. 연결되기 전 알림은 대조하지 않으므로 연결 여유 20초
    for (let k = 1; k < tl.stages; k += 1) {
      // 닫는 때를 단계마다 5초씩 엇갈려 대조용 알림 목록 조회가 한꺼번에 몰리지 않게 한다
      const start = s.warmupSec + k * tl.stageSec;
      scenarios[`${prefix}receive_s${k + 1}`] = recv(s.receivers, start, start + 20, closeSec + 5 * k, 0);
    }
  }
  if (tl && tl.factor) {
    const start = s.warmupSec + tl.atSec;
    scenarios[`${prefix}receive_spike`] = recv(s.receivers * (tl.factor - 1), start, start + tl.spreadSec + 10,
      start + tl.spreadSec + tl.spikeSec, tl.spreadSec * 1000);
  }
  if (s.probe) {
    scenarios.probe = {
      executor: 'per-vu-iterations',
      vus: 1,
      iterations: 1,
      maxDuration: '3m',
      gracefulStop: '30s',
      exec: 'probe',
      tags: { flow: 'notification' },
    };
  }
  return scenarios;
}

// ── 기준값 ──
// 항상 통과하는 기준값: 태그로 거른 하위 지표를 요약(handleSummary)에 나오게 하려고 둔다
function summaryOnly(metric, tagSets, expr = ['count>=0']) {
  const out = {};
  for (const tags of tagSets) out[`${metric}{${tags}}`] = expr;
  return out;
}

// D5 지연 기준값 p95 (ms). 유형마다 목적이 달라 두 단계로 둔다 (2026-12-04 조정, README "기준값 (D5)")
//   smoke·load: 회귀를 잡는다. 조용한 Mac에서 잰 load p95 최대(read 28, write 61, sync·chat 147)의 read 약 7배, write 약 5배, sync·chat 약 3.4배
//   stress·spike: 한계를 본다. 사용자가 느끼는 한계(조회 0.5초, 쓰기 0.8초, 실시간 1초)
//   알림 지연(3초)은 아웃박스 워커 주기(2초 쉼)가 바닥이라 두 단계로 나누지 않는다 (notifThresholds)
export const LATENCY_LIMITS = {
  regression: { read: 200, write: 300, sync: 500, chat: 500 },
  limit: { read: 500, write: 800, sync: 1000, chat: 1000 },
};

// stress·spike가 아닌 유형은 모두 회귀 단계로 간다 (soak 포함). 새 유형이 한계를 보는 것이면 여기에 추가한다
//   운영 load 계획(PROD_LOAD_PLAN=1)도 한계 단계: 회귀 단계는 로컬 Mac 기준이라 운영에서는 인터넷 왕복만으로 넘는다
export function latencyLimits(type = ENV.testType) {
  return type === 'stress' || type === 'spike' || IS_PROD_LOAD_PLAN ? LATENCY_LIMITS.limit : LATENCY_LIMITS.regression;
}

function baseOptions(scenarios) {
  const lim = latencyLimits();
  return {
    scenarios,
    tags: { test_type: ENV.testType },
    // url은 빼서 Prometheus 라벨 폭증을 막는다 (요청마다 name 태그로 경로를 묶음)
    systemTags: ['name', 'method', 'status', 'expected_response', 'error_code', 'scenario', 'group', 'check'],
    setupTimeout: '10m',
    // soak는 켠 사용자마다 알림이 수천 개라 탈퇴(연쇄 삭제)가 무겁다
    teardownTimeout: ENV.testType === 'soak' ? '20m' : '10m',
    batch: 50,
    batchPerHost: 20,
    summaryTrendStats: ['avg', 'min', 'med', 'p(90)', 'p(95)', 'p(99)', 'max', 'count'],
    thresholds: {
      // D5: 양수 태그로 거른 값에만 건다
      'http_req_failed{kind:read}': ['rate<0.01'],
      'http_req_failed{kind:write}': ['rate<0.01'],
      'http_req_duration{kind:read}': [`p(95)<${lim.read}`],
      'http_req_duration{kind:write}': [`p(95)<${lim.write}`],
      ...summaryOnly('http_req_duration', ['kind:auth', 'kind:setup', 'kind:probe', 'kind:verify', 'kind:token'], ['max>=0']),
      ...summaryOnly('http_req_failed', ['kind:auth', 'kind:setup', 'kind:probe', 'kind:verify', 'kind:token'], ['rate>=0']),
      checks: ['rate>=0'],
      // 정리하지 못한 사용자가 있으면 실패로 끝낸다 (run.sh가 cleanup.sh를 안내)
      cleanup_failed: ['count==0'],
    },
  };
}

function restThresholds() {
  return summaryOnly('event_conflict', [
    'code:EVENT_VERSION_CONFLICT',
    'code:CONCURRENT_UPDATE_CONFLICT',
    'code:IDEMPOTENCY_REQUEST_IN_PROGRESS',
    'code:OTHER',
  ]);
}

function syncThresholds() {
  return {
    // D5: 동기화 신호 지연 p95 (latencyLimits), 누락·중복·엉뚱한 신호 0
    sync_signal_latency: [`p(95)<${latencyLimits().sync}`],
    sync_missing: ['count==0'],
    sync_dup: ['count==0'],
    sync_unexpected: ['count==0'],
    stomp_errors: ['count==0'],
    ...summaryOnly('sync_signal_latency', ['role:writer', 'role:listener'], ['max>=0']),
    // probe check는 하나라도 실패하면 실패 (probe가 없는 load에서는 표본이 없어 판정하지 않는다)
    'checks{scenario:probe}': ['rate==1'],
  };
}

function chatThresholds() {
  return {
    // D5: 채팅 전달 지연 p95 (latencyLimits), 누락·중복·엉뚱한 메시지·내용 불일치 0
    chat_delivery_latency: [`p(95)<${latencyLimits().chat}`],
    chat_missing: ['count==0'],
    chat_dup: ['count==0'],
    chat_unexpected: ['count==0'],
    chat_corrupt: ['count==0'],
    stomp_errors: ['count==0'],
    ...summaryOnly('chat_delivery_latency', ['role:sender', 'role:receiver'], ['max>=0']),
    'checks{scenario:probe}': ['rate==1'],
  };
}

// totalWritesPerSec: 모든 흐름의 일정 쓰기 합
function notifThresholds(totalWritesPerSec) {
  return {
    // D5: 알림 누락·중복·끈 사용자(본인) 수신·SSE 오류 0
    notif_missing: ['count==0'],
    notif_dup: ['count==0'],
    notif_unexpected: ['count==0'],
    sse_errors: ['count==0'],
    // 알림이 하나도 대조되지 않거나(아웃박스 멈춤), 닫을 때까지 전달되지 않은 것이 있거나, 대조를 못 했으면 실패
    notif_expected: ['count>0'],
    notif_pending_at_close: ['count==0'],
    notif_verify_failed: ['count==0'],
    notif_unparsed: ['count==0'],
    'http_req_failed{kind:verify}': ['rate==0'],
    ...summaryOnly('notif_latency', ['type:EVENT_CREATED', 'type:EVENT_UPDATED', 'phase:early', 'phase:late'], ['max>=0']),
    ...summaryOnly('notif_unexpected', ['reason:disabled', 'reason:self', 'reason:other_run']),
    ...summaryOnly('sse_errors', ['reason:connect', 'reason:stream', 'reason:late_connect', 'reason:early_close', 'reason:reconnect']),
    ...summaryOnly('sse_reconnects', ['reason:server_timeout', 'reason:client']),
    'checks{scenario:probe}': ['rate==1'],
    // 알림 지연 p95 < 3초는 쓰기가 적은 프로필에서만 (적체가 지연을 지배하면 판정하지 않고 phase로 본다)
    notif_latency: totalWritesPerSec <= NOTIF_LATENCY_MAX_WRITES_PER_SEC ? ['p(95)<3000'] : ['max>=0'],
  };
}

export function restOptions(flow) {
  rejectTimeOverrides(ENV.testType, __ENV, ['DURATION']);
  const options = baseOptions({ [flow]: restScenario(flow, ENV.testType, restSize(ENV.testType)) });
  Object.assign(options.thresholds, restThresholds());
  return options;
}

export function syncOptions() {
  rejectTimeOverrides(ENV.testType, __ENV, ['HOLD_SEC']);
  const options = baseOptions(connScenarios('sync', syncSize(ENV.testType), ENV.testType));
  Object.assign(options.thresholds, syncThresholds());
  return options;
}

export function chatOptions() {
  rejectTimeOverrides(ENV.testType, __ENV, ['HOLD_SEC']);
  const options = baseOptions(connScenarios('chat', chatSize(ENV.testType), ENV.testType));
  Object.assign(options.thresholds, chatThresholds());
  return options;
}

export function notifOptions() {
  rejectTimeOverrides(ENV.testType, __ENV, ['NOTIF_HOLD_SEC']);
  const s = notifSize(ENV.testType);
  const options = baseOptions(notifScenarios(s, ENV.testType));
  Object.assign(options.thresholds, notifThresholds(s.writesPerSec));
  return options;
}

// combined: 흐름별 시나리오를 이름을 바꿔 합치고, 기준값도 합친다 (probe 없음, D7)
export function combinedOptions(plan = combinedPlan()) {
  const type = ENV.testType;
  const o = plan.overrides;
  const pick = (src, keys) => Object.fromEntries(keys.filter((k) => src[k] !== undefined).map((k) => [k, src[k]]));
  const scenarios = {};
  const thresholds = {};
  for (const flow of plan.flows) {
    if (REST_FLOWS.includes(flow)) {
      scenarios[flow] = restScenario(flow, type, restSize(type, o[flow]), `${flow}Run`);
      Object.assign(thresholds, restThresholds());
    } else if (flow === 'sync') {
      Object.assign(scenarios, connScenarios('sync', syncSize(type, o.sync), type,
        { exec: 'syncRun', env: pick(o.sync, ['WRITE_MS', 'LISTENER_CONN_PER_VU', 'PROBE']) }));
      Object.assign(thresholds, syncThresholds());
    } else if (flow === 'chat') {
      Object.assign(scenarios, connScenarios('chat', chatSize(type, o.chat), type,
        { exec: 'chatRun', env: pick(o.chat, ['MEMBERS', 'MSG_MS', 'PROBE']) }));
      Object.assign(thresholds, chatThresholds());
    } else if (flow === 'notification') {
      Object.assign(scenarios, notifScenarios(notifSize(type, o.notification), type,
        { prefix: 'notif_', receiveExec: 'notifReceive', writeExec: 'notifWrite' }));
      Object.assign(thresholds, notifThresholds(plan.writesPerSec));
    }
  }
  // 요약에서 sync·chat의 STOMP 연결을 나눠 보이려고 흐름별 하위 지표를 만든다
  for (const metric of ['stomp_conn_opened', 'stomp_conn_closed', 'stomp_errors', 'stomp_binary_frames']) {
    Object.assign(thresholds, summaryOnly(metric, ['flow:sync', 'flow:chat']));
  }
  // soak: 토큰 재발급·다시 로그인 실패 0 (lib/token.js)
  if (type === 'soak') {
    thresholds.token_refresh_failed = ['count==0'];
    Object.assign(thresholds, summaryOnly('token_renewed', ['how:refresh', 'how:login']));
  }
  const options = baseOptions(scenarios);
  Object.assign(options.thresholds, thresholds);
  if (plan.prodLoad) addProdLoadAbort(options.thresholds, type, plan.flows);
  return options;
}

// 운영 load 계획의 자동 중단 (2026-12-07 확정 D5). 기존 기준값은 그대로 두고 같은 지표 배열에 추가한다
//   k6: delayAbortEval은 첫 판정만 미룬다. 그 뒤로는 약 2초마다 시작부터 누적한 값으로 판정하고, 한 번만 넘어도 멈춘다
//   - 조회·쓰기 실패율: 누적 5% 이상 (rate<0.05가 깨지면). 첫 판정은 k6 시작(준비 setup 포함)부터 60초
//     (REST ramp 0→3 VU 동안 표본이 적어 몇 건으로 멈추지 않게. 로컬 예행연습에서 준비는 약 3초)
//   - STOMP 연결 오류: 10건 이상 (sync·chat 연결 24개 중). 끊기는 즉시 센다
//   - SSE 오류는 넣지 않는다: 연결이 끝날 때 한꺼번에 더해져 중간에 멈출 수 없다 (실행 전 notification smoke로 확인)
//   멈춰도 run.sh가 cleanup.sh를 안내한다 (teardown이 돌았으면 이미 정리됨으로 건너뛴다)
export const PROD_LOAD_ABORT = { failRate: 0.05, stompErrors: 10, delay: '60s' };

//   운영 한계 계획(stress)은 지연도 한계 단계(LATENCY_LIMITS.limit)를 넘으면 멈춘다. 누적 p95라 늦게 반응하지만
//   단계마다 요청이 늘어 마지막 단계 몫이 커서 넘은 단계 안에서 멈춘다. 멈춘 시각으로 몇 단계에서 넘었는지 본다
function addProdLoadAbort(thresholds, type, flows) {
  const abort = (threshold) => ({ threshold, abortOnFail: true, delayAbortEval: PROD_LOAD_ABORT.delay });
  const add = (key, threshold) => { thresholds[key] = [...(thresholds[key] || []), abort(threshold)]; };
  for (const key of ['http_req_failed{kind:read}', 'http_req_failed{kind:write}']) add(key, `rate<${PROD_LOAD_ABORT.failRate}`);
  add('stomp_errors', `count<${PROD_LOAD_ABORT.stompErrors}`);
  if (type !== 'stress') return;
  const lim = LATENCY_LIMITS.limit;
  add('http_req_duration{kind:read}', `p(95)<${lim.read}`);
  add('http_req_duration{kind:write}', `p(95)<${lim.write}`);
  if (flows.includes('sync')) add('sync_signal_latency', `p(95)<${lim.sync}`);
  if (flows.includes('chat')) add('chat_delivery_latency', `p(95)<${lim.chat}`);
}
