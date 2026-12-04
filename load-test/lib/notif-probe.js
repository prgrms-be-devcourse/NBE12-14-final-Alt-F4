// notification smoke 전용 확인 (REST 단일 VU, 연결을 들고 있지 않아 동기 http·sleep을 쓴다)
//   A가 캘린더 둘(cal1·cal2)의 OWNER, C는 둘 다 EDITOR(알림 켬)
//   1) A가 cal1에 쓰면 C에게 알림이 온다  2) C가 cal1만 끈다  3) A가 cal1·cal2에 쓴다
//   4) cal2 알림이 올 때까지 기다린 뒤 cal1 새 알림 0개 (워커가 아웃박스를 id 순서로 하나씩 처리하므로 cal2가 왔으면 cal1도 처리가 끝났다)
import { check, sleep } from 'k6';
import { ENV, SHORT } from '../config/env.js';
import { api, json } from './http.js';

const WAIT_MS = 30000;
const tags = { flow: 'notification' };

function write(token, cal, label) {
  const at = Math.floor((Date.now() + 2 * 86400000) / 60000) * 60000;
  const res = api('POST', '/events', {
    token, kind: 'write', idem: true, name: 'POST /events', tags,
    body: { calendarId: cal, title: `k6 ${SHORT} notif-probe ${label} ${ENV.runId}|0|${Date.now()}`, isAllDay: false,
      startAt: new Date(at).toISOString(), endAt: new Date(at + 3600000).toISOString(), timezone: 'UTC' },
  });
  // 쓰기가 실패하면 null → 그 일정에 기대는 check가 실패한다 ("0개"가 그냥 통과하지 않게)
  if (res.status !== 201) {
    console.warn(`[probe] ${label} 쓰기 ${res.status}`);
    return null;
  }
  return String(json(res, 'id'));
}

function notifiedEventIds(token) {
  const res = api('GET', '/notifications', { token, query: { size: 200 }, name: 'GET /notifications', tags });
  return ((json(res) || {}).content || []).map((n) => String(n.eventId));
}

function waitFor(token, eventId) {
  if (eventId === null) return null;
  const start = Date.now();
  while (Date.now() - start < WAIT_MS) {
    if (notifiedEventIds(token).includes(eventId)) return Date.now() - start;
    sleep(0.5);
  }
  return null;
}

export function runNotifProbe(p) {
  if (!p) return;
  const log = (msg) => console.log(`[probe] ${msg}`);

  const e1 = write(p.a, p.cal1, 'p1');
  const took1 = waitFor(p.c, e1);
  log(`켬: cal1 알림 ${took1 === null ? '안 옴' : `${took1}ms 뒤 도착`}`);
  check(null, { 'probe p1 쓰기 201': () => e1 !== null, 'probe 알림 켬 → 도착': () => took1 !== null });

  const off = api('PATCH', `/calendars/${p.cal1}/notification`, {
    token: p.c, body: { notificationEnabled: false }, kind: 'write', name: 'PATCH /calendars/{id}/notification', tags,
  });
  check(off, { 'probe 알림 끄기 204': (r) => r.status === 204 });

  const e2 = write(p.a, p.cal1, 'p2');
  const e3 = write(p.a, p.cal2, 'p3');
  const took3 = waitFor(p.c, e3);
  const ids = notifiedEventIds(p.c);
  log(`끈 뒤: cal2 알림 ${took3 === null ? '안 옴' : `${took3}ms 뒤 도착`}, cal1 새 알림 ${ids.includes(e2) ? '옴' : '안 옴'}`);
  check(null, {
    'probe p2·p3 쓰기 201': () => e2 !== null && e3 !== null,
    'probe 다른 캘린더는 그대로 받음 (대조군)': () => took3 !== null,
    'probe 끈 캘린더 새 알림 0개': () => e2 !== null && !ids.includes(e2),
  });
}
