// chat smoke 전용 probe (D7: 부하 시나리오에는 넣지 않고 한 번만 확인한다)
//   별도 방(방장 owner, 나갈 참여자 leaver)과 참여하지 않은 사용자 outsider로
//   1) 참여하지 않은 사용자의 구독 → 0개  2) 재연결 뒤 이력 API로 놓친 메시지 채우기  3) 방을 나간 뒤 같은 연결로 0개
//   "0개"가 당연히 통과하지 않게, 같은 메시지를 방장 연결(과 나가기 전 leaver)이 받는지를 대조군으로 함께 본다
import { check } from 'k6';
import { SHORT } from '../config/env.js';
import { req, sendAsync, json } from './http.js';
import { StompConnection } from './stomp.js';

const SETTLE_MS = Number(__ENV.SUBSCRIBE_SETTLE_MS || 1000);
const DELIVER_MS = 2000;

const wait = (ms) => new Promise((resolve) => setTimeout(resolve, ms));

async function waitFor(cond, timeoutMs) {
  const start = Date.now();
  while (!cond() && Date.now() - start < timeoutMs) await wait(100);
  return cond();
}

// 연결을 들고 있는 VU라 sleep·동기 http 대신 setTimeout과 http.asyncRequest만 쓴다
export async function runChatProbe(p) {
  if (!p) return;
  const topic = `/topic/rooms/${p.code}`;
  const tags = { flow: 'chat', role: 'probe' };
  const httpTags = { flow: 'chat' };
  const log = (msg) => console.log(`[probe] ${msg}`);
  const recv = { owner: [], leaver: [], leaver2: [], outsider: [] };
  // 채팅 메시지의 clientMessageId만 (나가기 뒤 MEMBERS_CHANGED 등은 거른다)
  const chats = (key) => recv[key].filter((s) => s.type === 'CHAT_MESSAGE' && s.message).map((s) => s.message.clientMessageId);

  const open = (user, key) => {
    const c = new StompConnection({
      token: user.t, role: 'probe', tags,
      onConnected: () => c.subscribe(topic),
      onMessage: (f) => {
        try {
          recv[key].push(JSON.parse(f.body));
        } catch (e) {
          recv[key].push({});
        }
      },
    });
    return c.open();
  };

  const say = async (label) => {
    const cmid = crypto.randomUUID();
    const res = await sendAsync(req('POST', `/rooms/${p.code}/messages`, {
      token: p.owner.t, kind: 'write', name: 'POST /rooms/{id}/messages', tags: httpTags,
      body: { content: `k6 ${SHORT} probe ${label}`, clientMessageId: cmid },
    }));
    if (res.status !== 201) log(`${label} 보내기 ${res.status} ${json(res, 'code') || ''}`);
    return cmid;
  };

  const owner = open(p.owner, 'owner');
  const leaver = open(p.leaver, 'leaver');
  const outsider = open(p.outsider, 'outsider');
  let leaver2 = null;
  try {
    const allConnected = await waitFor(() => owner.connected && leaver.connected && outsider.connected, 10000);
    await wait(SETTLE_MS);

    // 1. 참여하지 않은 사용자의 구독: 서버가 조용히 버린다 (대조군: 방장·leaver는 받음)
    const m1 = await say('m1');
    await wait(DELIVER_MS);
    log(`m1: 방장 ${chats('owner').includes(m1) ? '받음' : '못 받음'}, 참여자 ${chats('leaver').includes(m1) ? '받음' : '못 받음'}, 참여 안 한 사용자 채팅 ${chats('outsider').length}개`);
    check(null, {
      'probe 세 연결 모두 연결됨': () => allConnected,
      'probe 방장·참여자는 받음 (대조군)': () => chats('owner').includes(m1) && chats('leaver').includes(m1),
      // 연결이 안 된 채 0개면 당연히 통과하므로 연결됨을 함께 본다
      'probe 참여하지 않은 사용자 구독 → 0개': () => outsider.connected && chats('outsider').length === 0,
    });

    // 2. 재연결 뒤 이력 채우기: 끊긴 동안 보낸 메시지가 이력 API에 모두 있는가
    leaver.close();
    const missed = [];
    for (const label of ['m2', 'm3', 'm4']) missed.push(await say(label));
    leaver2 = open(p.leaver, 'leaver2');
    const reconnected = await waitFor(() => leaver2.connected, 10000);
    const history = await sendAsync(req('GET', `/rooms/${p.code}/messages`, {
      token: p.leaver.t, name: 'GET /rooms/{id}/messages', tags: httpTags,
    }));
    // 오류면 배열이 아닌 ProblemDetail이 온다
    const list = json(history);
    const historyIds = Array.isArray(list) ? list.map((m) => m.clientMessageId) : [];
    const filled = missed.filter((id) => historyIds.includes(id)).length;
    log(`재연결 뒤 이력: ${history.status}, 메시지 ${historyIds.length}개 중 끊긴 동안 보낸 ${filled}/${missed.length}개 있음`);
    check(history, {
      'probe 다시 연결됨': () => reconnected,
      'probe 재연결 뒤 이력 200': (r) => r.status === 200,
      'probe 끊긴 동안 보낸 메시지가 이력에 모두 있음': () => filled === missed.length,
    });

    // 3. 방을 나간 뒤 같은 연결로 0개 (대조군: 나가기 전에는 새 연결로 받음, 나간 뒤에도 방장은 받음)
    await wait(SETTLE_MS);
    const m5 = await say('m5');
    await wait(DELIVER_MS);
    const left = await sendAsync(req('DELETE', `/rooms/${p.code}/members/me`, {
      token: p.leaver.t, kind: 'write', name: 'DELETE /rooms/{id}/members/me', tags: httpTags,
    }));
    const beforeLeave = chats('leaver2').length;
    await wait(SETTLE_MS);
    const m6 = await say('m6');
    await wait(DELIVER_MS);
    const afterLeave = chats('leaver2').slice(beforeLeave);
    log(`나가기 ${left.status}: 나가기 전 m5 ${chats('leaver2').includes(m5) ? '받음' : '못 받음'}, 나간 뒤 채팅 ${afterLeave.length}개, 방장 m6 ${chats('owner').includes(m6) ? '받음' : '못 받음'}`);
    check(left, {
      'probe 나가기 204': (r) => r.status === 204,
      'probe 나가기 전에는 받음 (대조군)': () => chats('leaver2').includes(m5),
      'probe 나간 뒤에도 방장은 받음 (대조군)': () => chats('owner').includes(m6),
      'probe 나간 뒤 같은 연결로 0개': () => afterLeave.length === 0,
      'probe 참여하지 않은 사용자 끝까지 0개': () => chats('outsider').length === 0,
    });
  } catch (e) {
    // 중간에 멈추면 남은 check가 기록되지 않아 rate==1이 그냥 통과한다 → 실패 check를 남긴다
    log(`중간에 멈춤: ${e}`);
    check(null, { 'probe 끝까지 실행': () => false });
  } finally {
    [owner, leaver, outsider, leaver2].forEach((c) => c && c.close());
  }
}

export function chatProbeLines(data) {
  const checks = data.metrics['checks{scenario:probe}'];
  if (!checks || !checks.values || (checks.values.passes ?? 0) + (checks.values.fails ?? 0) === 0) return [];
  return ['', `probe        check 통과 ${checks.values.passes}, 실패 ${checks.values.fails}`];
}
