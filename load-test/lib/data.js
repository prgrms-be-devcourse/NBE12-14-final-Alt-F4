// 흐름별 준비·정리. 사용자 이름·캘린더 이름에 실행 ID를 넣어 실행끼리 섞이지 않게 한다
import { sleep } from 'k6';
import { ENV, SHORT } from '../config/env.js';
import { FLOW_CODE } from '../config/profiles.js';
import { batch, req, json, expect } from './http.js';
import { signupReq, loginReq, withdrawReq } from './auth.js';
import { cleanupDone, cleanupFailed, touchCleanupCounters } from './metrics.js';
import { TOKEN_RENEWAL, tokenFields } from './token.js';

const CHUNK = 20;

export function identity(short, flow, n) {
  const code = FLOW_CODE[flow];
  return { email: `k6-${short}-${code}${n}@loadtest.example`, nickname: `k6${short}${code}${n}` };
}

export function emails(short, flow, count) {
  return Array.from({ length: count }, (_, i) => identity(short, flow, i).email);
}

function chunks(arr, size) {
  const out = [];
  for (let i = 0; i < arr.length; i += size) out.push(arr.slice(i, i + size));
  return out;
}

function mustAll(responses, status, what) {
  responses.forEach((r, i) => {
    if (r.status !== status) {
      throw new Error(`${what} 실패 (${i}번째): ${r.status} ${json(r, 'code') || ''} ${String(r.body || '').slice(0, 200)}`);
    }
  });
}

// 가입 → 로그인 → 그룹 만들기. 새 회원은 그룹이 없어서 초대 수락·방 만들기 전에 만들어야 한다
// 반환: [{ t: 액세스 토큰, g: 그룹 id }] (setup 데이터는 VU마다 복사되므로 짧게)
//   soak는 토큰 갱신용으로 이메일·리프레시·발급 시각을 더 담는다 (lib/token.js)
export function prepareUsers(flow, count) {
  const tags = { flow };
  const users = [];
  for (const part of chunks(Array.from({ length: count }, (_, i) => i), CHUNK)) {
    const ids = part.map((n) => identity(SHORT, flow, n));
    mustAll(batch(ids.map((u) => signupReq(u, tags))), 201, '가입');
    const logins = batch(ids.map((u) => loginReq(u.email, { tags })));
    mustAll(logins, 200, '로그인');
    const tokens = logins.map((r) => json(r, 'accessToken'));
    const groups = batch(tokens.map((t) => req('POST', '/groups', {
      token: t, body: { name: `k6 ${flow}` }, kind: 'setup', idem: true, tags,
    })));
    mustAll(groups, 201, '그룹 만들기');
    groups.forEach((r, i) => users.push({
      t: tokens[i], g: json(r, 'id'), ...(TOKEN_RENEWAL ? tokenFields(ids[i].email, logins[i]) : {}),
    }));
  }
  return users;
}

// OWNER가 캘린더를 만들고 초대 링크 하나를 만들어 나머지가 EDITOR로 수락한다 (새 링크는 이전 링크를 폐기하므로 캘린더마다 한 번)
// groups: [[owner, editor, editor, ...], ...] → [캘린더 id]
export function prepareSharedCalendars(flow, groups) {
  const tags = { flow };
  const ids = [];
  for (const part of chunks(groups, CHUNK)) {
    const created = batch(part.map(([owner], i) => req('POST', '/calendars', {
      token: owner.t, body: { name: `k6 ${SHORT} ${flow} ${ids.length + i}`, timezone: 'UTC', groupId: owner.g },
      kind: 'setup', idem: true, tags, name: 'POST /calendars',
    })));
    mustAll(created, 201, '캘린더 만들기');
    const calIds = created.map((r) => json(r, 'id'));
    const links = batch(part.map(([owner], i) => req('POST', `/calendars/${calIds[i]}/invite-links`, {
      token: owner.t, body: { role: 'EDITOR' }, kind: 'setup', tags, name: 'POST /calendars/{id}/invite-links',
    })));
    mustAll(links, 201, '초대 링크 만들기');
    const accepts = [];
    part.forEach(([, ...editors], i) => editors.forEach((editor) => accepts.push(
      req('POST', `/calendar-invite-links/${json(links[i], 'token')}/accept`, {
        token: editor.t, body: { groupId: editor.g }, kind: 'setup', tags, name: 'POST /calendar-invite-links/{token}/accept',
      }),
    )));
    for (const c of chunks(accepts, CHUNK)) mustAll(batch(c), 200, '초대 수락');
    ids.push(...calIds);
  }
  return ids;
}

// 방장이 조율방을 만들고 초대 링크 하나를 발급해 나머지가 수락한다 (다시 발급하면 이전 링크가 폐기되므로 방마다 한 번)
// groups: [[owner, member, member, ...], ...] → [방 코드]
export function prepareRooms(flow, groups) {
  const tags = { flow };
  const today = new Date().toISOString().slice(0, 10);
  const codes = [];
  for (const part of chunks(groups, CHUNK)) {
    const created = batch(part.map(([owner], i) => req('POST', '/rooms', {
      token: owner.t, kind: 'setup', idem: true, tags, name: 'POST /rooms',
      body: { name: `k6 ${SHORT} ${flow} ${codes.length + i}`, startDate: today, dailyStartTime: '09:00',
        dailyEndTime: '18:00', timezone: 'UTC', groupId: owner.g },
    })));
    mustAll(created, 201, '방 만들기');
    const roomCodes = created.map((r) => json(r, 'id'));
    const links = batch(part.map(([owner], i) => req('POST', `/rooms/${roomCodes[i]}/invite-links`, {
      token: owner.t, kind: 'setup', tags, name: 'POST /rooms/{id}/invite-links',
    })));
    mustAll(links, 201, '방 초대 링크 만들기');
    const accepts = [];
    part.forEach(([, ...members], i) => members.forEach((m) => accepts.push(
      req('POST', `/invite-links/${json(links[i], 'token')}/accept`, {
        token: m.t, body: { groupId: m.g }, kind: 'setup', tags, name: 'POST /invite-links/{token}/accept',
      }),
    )));
    for (const c of chunks(accepts, CHUNK)) mustAll(batch(c), 200, '방 초대 수락');
    codes.push(...roomCodes);
  }
  return codes;
}

// 사용자마다 GET /users/me의 tag를 붙인다 (채팅 senderTag와 비교)
export function withTags(flow, users) {
  for (const part of chunks(users, CHUNK)) {
    const res = batch(part.map((u) => req('GET', '/users/me', { token: u.t, kind: 'setup', tags: { flow }, name: 'GET /users/me' })));
    mustAll(res, 200, '내 정보');
    res.forEach((r, i) => { part[i].tag = json(r, 'tag'); });
  }
  return users;
}

// 사용자마다 다시 로그인해서 판정한다: 401이면 이미 정리됨, 성공하면 탈퇴(204). 409면 최대 3번 다시
export function cleanupUsers(emailList, { drain = true } = {}) {
  touchCleanupCounters();
  if (drain && ENV.drainSec > 0) sleep(ENV.drainSec);
  const tags = { flow: 'cleanup' };
  const result = { done: 0, already: 0, failed: [] };
  for (const part of chunks(emailList, 5)) {
    const logins = batch(part.map((e) => loginReq(e, { tags, expected: expect(401) })));
    let pending = [];
    logins.forEach((r, i) => {
      if (r.status === 401) result.already += 1;
      else if (r.status === 200) pending.push({ email: part[i], t: json(r, 'accessToken') });
      else result.failed.push(`${part[i]} 로그인 ${r.status}`);
    });
    for (let attempt = 1; attempt <= 3 && pending.length; attempt += 1) {
      const res = batch(pending.map((u) => withdrawReq(u.t, tags)));
      const retry = [];
      res.forEach((r, i) => {
        if (r.status === 204) result.done += 1;
        else if (r.status === 409 && attempt < 3) retry.push(pending[i]);
        else result.failed.push(`${pending[i].email} 탈퇴 ${r.status} ${json(r, 'code') || ''}`);
      });
      pending = retry;
      if (pending.length) sleep(0.5 * attempt);
    }
  }
  cleanupDone.add(result.done + result.already);
  cleanupFailed.add(result.failed.length);
  console.log(`[정리] 탈퇴 ${result.done}, 이미 정리됨 ${result.already}, 실패 ${result.failed.length}`);
  result.failed.forEach((f) => console.warn(`[정리 실패] ${f}`));
  return result;
}
