// chat 흐름 (PR 2b): 조율방 채팅 STOMP 메시지의 지연·누락·중복
//   VU 하나가 방 하나를 통째로 맡는다: 참여자 모두 STOMP로 /topic/rooms/{방 코드}를 구독하고, 돌아가며 메시지를 보낸다
//   메시지는 HTTP 응답보다 먼저 올 수 있어서(커밋 뒤 요청 스레드에서 보냄), 받은 메시지를 쌓아 두고 마감 뒤에 clientMessageId로 한 번에 대조한다
//   지연은 시간축으로 보려고 받는 순간 기록한다 (연결마다 처음 받은 것만)
//   같은 방의 채팅은 서버가 방 줄을 잠가 하나씩 처리한다 → 처리량은 방 수(VU)로 늘린다
import { check } from 'k6';
import exec from 'k6/execution';
import { Counter, Trend } from 'k6/metrics';
import { ENV, SHORT, assertEnv } from '../config/env.js';
import { chatOptions, chatSize, flowSizes } from '../config/profiles.js';
import { req, sendAsync } from '../lib/http.js';
import { StompConnection } from '../lib/stomp.js';
import { emails, prepareUsers, prepareRooms, withTags, cleanupUsers } from '../lib/data.js';
import { writeSummary } from '../lib/summary.js';
import { runChatProbe, chatProbeLines } from '../lib/chat-probe.js';
import { groupIndex, spreadDelayMs } from '../lib/stage.js';
import { TOKEN_RENEWAL, current, renewDue } from '../lib/token.js';

const FLOW = 'chat';
const SETTLE_MS = Number(__ENV.SUBSCRIBE_SETTLE_MS || 1000);
const GRACE_MS = 3000;

assertEnv();
export const options = chatOptions();

const latency = new Trend('chat_delivery_latency', true);
const missing = new Counter('chat_missing');
const dup = new Counter('chat_dup');
// 이 VU가 보내지 않은(또는 실패한) clientMessageId, 다른 방의 메시지
const unexpected = new Counter('chat_unexpected');
// 보낸 내용·보낸 사람 태그가 받은 것과 다름
const corrupt = new Counter('chat_corrupt');
const expectedMsgs = new Counter('chat_messages_expected');
const receivedMsgs = new Counter('chat_messages_received');
const sendsOk = new Counter('chat_sends_ok');
// 결과를 모르는 보내기 (응답 없음·5xx·대조 때까지 응답이 안 옴). 그 메시지는 대조에서 뺀다
const sendsUnknown = new Counter('chat_sends_unknown');
const notSubscribed = new Counter('chat_not_subscribed');
// CHAT_MESSAGE가 아닌 방 신호 (참여가 setup에서 끝나서 부하 중에는 기대 0. 기준값은 없음)
const otherSignals = new Counter('chat_other_signals');

// sizes: { users, vus, members, probe } (profiles.flowSizes). combined(PR 4)가 다른 규모를 넘길 수 있다
export function prepare(sizes = flowSizes(FLOW)) {
  const users = withTags(FLOW, prepareUsers(FLOW, sizes.users));
  const groups = [];
  for (let k = 0; k < sizes.vus; k += 1) groups.push(users.slice(k * sizes.members, (k + 1) * sizes.members));
  const codes = prepareRooms(FLOW, groups);
  const data = { n: sizes.users, rooms: groups.map((u, k) => ({ code: codes[k], u })) };
  if (sizes.probe) {
    const [owner, leaver, outsider] = users.slice(sizes.vus * sizes.members);
    const [probeCode] = prepareRooms(FLOW, [[owner, leaver]]);
    data.probe = { code: probeCode, owner, leaver, outsider };
  }
  return data;
}

export function run(data) {
  const delay = spreadDelayMs();
  if (delay > 0) setTimeout(() => runNow(data), delay);
  else runNow(data);
}

function runNow(data) {
  const s = chatSize();
  const { code, u } = data.rooms[groupIndex(data.rooms.length)];
  const topic = `/topic/rooms/${code}`;
  const tags = { flow: FLOW };
  const vu = exec.vu.idInTest;

  const conns = u.map((user) => ({ user, msgs: [], subscribed: false, seen: new Set() }));
  // clientMessageId → { sendMs, content, tag, state: inflight|ok|unknown|failed }
  // 같은 clientMessageId로 다시 보내면 서버는 저장된 메시지만 돌려주고 신호를 다시 보내지 않는다 → 다시 보내지 않는다 (누락으로 잘못 셈)
  const sends = {};
  let reconciled = false;
  let pending = 0;
  let seq = 0;
  let stopped = false;
  let finished = false;
  let sendTimer = null;
  let tokenTimer = null;

  // D5: 검증 지표는 먼저 add(0)
  [missing, dup, unexpected, corrupt, sendsUnknown, notSubscribed, otherSignals].forEach((m) => m.add(0, tags));

  const timers = [];
  const closeAll = () => {
    if (finished) return;
    finished = true;
    if (sendTimer) clearInterval(sendTimer);
    if (tokenTimer) clearInterval(tokenTimer);
    timers.forEach((t) => clearTimeout(t));
    conns.forEach((x) => x.stomp.close());
  };

  const reconcile = () => {
    // 대조 때까지 응답이 안 온 보내기는 결과 모름으로 돌리고, 늦게 온 응답은 무시한다
    for (const m of Object.values(sends)) {
      if (m.state === 'inflight') {
        m.state = 'unknown';
        sendsUnknown.add(1, tags);
      }
    }
    reconciled = true;
    const okIds = Object.keys(sends).filter((id) => sends[id].state === 'ok');
    for (const x of conns) {
      const byId = {};
      for (const got of x.msgs) {
        const sent = sends[got.cmid];
        if (got.roomId !== code || !sent || sent.state === 'failed') {
          unexpected.add(1, tags);
          continue;
        }
        if (sent.state === 'unknown') continue;
        (byId[got.cmid] = byId[got.cmid] || []).push(got);
      }
      for (const id of okIds) {
        const sent = sends[id];
        const got = byId[id] || [];
        const t = { ...tags, role: sent.tag === x.user.tag ? 'sender' : 'receiver' };
        expectedMsgs.add(1, t);
        receivedMsgs.add(got.length, t);
        if (!got.length) {
          missing.add(1, t);
          continue;
        }
        dup.add(got.length - 1, t);
        // 중복으로 받은 것까지 모두 비교한다
        corrupt.add(got.filter((g) => g.content !== sent.content || g.senderTag !== sent.tag).length, t);
      }
    }
    closeAll();
  };

  const finish = () => {
    stopped = true;
    if (sendTimer) clearInterval(sendTimer);
    const waitStart = Date.now();
    // 날아가는 요청이 끝나기를(최대 15초) 기다린 뒤 유예를 두고 대조한다
    const wait = setInterval(() => {
      if (pending === 0 || Date.now() - waitStart > 15000) {
        clearInterval(wait);
        timers.push(setTimeout(reconcile, GRACE_MS));
      }
    }, 100);
  };

  const tick = () => {
    if (stopped) return;
    const sender = u[seq % u.length];
    seq += 1;
    const cmid = crypto.randomUUID();
    const sendMs = Date.now();
    const content = `${ENV.runId}|${vu}|${seq}|${sendMs}`;
    // 메시지가 응답보다 먼저 올 수 있어서 보내기 전에 기록한다
    // later: 응답 전에 받은 메시지의 지연 (201이 오면 기록, 결과를 모르거나 실패면 버린다)
    const m = { sendMs, content, tag: sender.tag, state: 'inflight', later: [] };
    sends[cmid] = m;
    pending += 1;
    const done = (res) => {
      pending -= 1;
      if (reconciled) return;
      if (res.status === 201) {
        m.state = 'ok';
        sendsOk.add(1, tags);
        m.later.forEach(([ms, t]) => latency.add(ms, t));
      } else if (!res.status || res.status >= 500) {
        // 응답이 없거나 5xx면 저장됐는지 알 수 없다. 4xx는 저장 안 됨으로 본다
        m.state = 'unknown';
        sendsUnknown.add(1, tags);
      } else {
        m.state = 'failed';
      }
    };
    sendAsync(req('POST', `/rooms/${code}/messages`, {
      token: current(sender), kind: 'write', name: 'POST /rooms/{id}/messages', tags, body: { content, clientMessageId: cmid },
    })).then(done, () => done({ status: 0 }));
  };

  const startSends = () => {
    if (sendTimer || finished) return;
    sendTimer = setInterval(tick, s.msgMs);
    timers.push(setTimeout(finish, s.holdSec * 1000));
  };

  // SUBSCRIBE는 서버가 비동기로 처리하고 RECEIPT도 보내지 않는다 → 모든 연결이 구독을 보낸 뒤 SETTLE_MS 기다렸다가 보내기 시작
  // 10초 안에 다 안 되면 된 것만으로 시작한다 (안 된 연결은 chat_not_subscribed와 누락으로 잡힌다)
  const subscribed = () => {
    if (conns.every((y) => y.subscribed)) timers.push(setTimeout(startSends, SETTLE_MS));
  };
  timers.push(setTimeout(() => {
    const notReady = conns.filter((y) => !y.subscribed).length;
    if (notReady) notSubscribed.add(notReady, tags);
    timers.push(setTimeout(startSends, SETTLE_MS));
  }, 10000));

  let formatChecked = false;
  for (const x of conns) {
    x.stomp = new StompConnection({
      token: current(x.user),
      role: 'member',
      tags,
      onConnected: () => {
        x.stomp.subscribe(topic);
        x.subscribed = true;
        subscribed();
      },
      onMessage: (f, at) => {
        let sig;
        try {
          sig = JSON.parse(f.body);
        } catch (e) {
          unexpected.add(1, tags);
          return;
        }
        if (sig.type !== 'CHAT_MESSAGE' || !sig.message) {
          otherSignals.add(1, tags);
          return;
        }
        const msg = sig.message;
        x.msgs.push({ cmid: msg.clientMessageId, roomId: sig.roomId, content: msg.content, senderTag: msg.senderTag, at });
        const sent = sends[msg.clientMessageId];
        if (!reconciled && sig.roomId === code && sent && !x.seen.has(msg.clientMessageId)) {
          x.seen.add(msg.clientMessageId);
          const sample = [at - sent.sendMs, { ...tags, role: sent.tag === x.user.tag ? 'sender' : 'receiver' }];
          if (sent.state === 'ok') latency.add(...sample);
          else if (sent.state === 'inflight') sent.later.push(sample);
        }
        if (!formatChecked) {
          formatChecked = true;
          check(sig, {
            '채팅 신호 본문 필드': (v) => ['type', 'roomId', 'message', 'occurredAt'].every((key) => key in v),
            '채팅 메시지 필드': (v) => ['id', 'senderTag', 'nickname', 'content', 'clientMessageId', 'createdAt'].every((key) => key in v.message),
          });
        }
      },
    }).open();
  }

  // soak: 토큰을 비동기로 갱신한다 (받기는 STOMP 연결 그대로, 보내기는 REST라 새 토큰). 이 방 참여자는 이 VU만 쓴다
  if (TOKEN_RENEWAL) tokenTimer = setInterval(() => renewDue(u, { own: true }), 10000);

  // 안전장치: 무슨 일이 있어도 iteration이 끝나게 한다
  timers.push(setTimeout(closeAll, (s.holdSec + 60) * 1000));
}

// probe는 async라 Promise를 돌려줘야 k6가 끝까지 기다린다
export function probe(data) {
  return runChatProbe(data.probe);
}

export function cleanup(data) {
  cleanupUsers(emails(SHORT, FLOW, data.n));
}

export function setup() {
  try {
    return prepare();
  } catch (e) {
    cleanupUsers(emails(SHORT, FLOW, flowSizes(FLOW).users), { drain: false });
    throw e;
  }
}
export default run;
export const teardown = cleanup;
export const handleSummary = (data) => writeSummary(data, [...chatLines(data), ...chatProbeLines(data)]);

function v(data, key, stat) {
  const m = data.metrics[key];
  return m && m.values ? m.values[stat] : undefined;
}

// scope: combined에서는 sync와 STOMP 지표를 나누려고 '{flow:chat}'을 넘긴다
export function chatLines(data, scope = '') {
  const ms = (x) => (x === undefined ? '-' : `${x.toFixed(0)}ms`);
  const c = (key) => v(data, key, 'count') ?? 0;
  const st = (name) => c(`${name}${scope}`);
  return [
    '',
    `STOMP 연결   열림 ${st('stomp_conn_opened')}, 닫힘 ${st('stomp_conn_closed')}, 오류 ${st('stomp_errors')}, 바이너리 프레임 ${st('stomp_binary_frames')}`,
    `채팅         성공 보내기 ${c('chat_sends_ok')}, 기대 ${c('chat_messages_expected')}, 받음 ${c('chat_messages_received')}`,
    `             누락 ${c('chat_missing')}, 중복 ${c('chat_dup')}, 엉뚱한 메시지 ${c('chat_unexpected')}, 내용·보낸 사람 불일치 ${c('chat_corrupt')}, 구독 못 한 연결 ${c('chat_not_subscribed')}`,
    `             결과 모르는 보내기 ${c('chat_sends_unknown')} (대조에서 뺌), 채팅이 아닌 방 신호 ${c('chat_other_signals')}`,
    `전달 지연    p95 ${ms(v(data, 'chat_delivery_latency', 'p(95)'))} (보낸 사람 ${ms(v(data, 'chat_delivery_latency{role:sender}', 'p(95)'))}, 받는 사람 ${ms(v(data, 'chat_delivery_latency{role:receiver}', 'p(95)'))}), p99 ${ms(v(data, 'chat_delivery_latency', 'p(99)'))}`,
  ];
}
