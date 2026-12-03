import { Client, TickerStrategy, type IMessage, type StompSubscription } from "@stomp/stompjs";
import { hashKey, type Query, type QueryClient } from "@tanstack/react-query";
import { addDays } from "date-fns";
import { calendarQueryKeys, displayMutationKey } from "@/features/calendar/hooks";
import type { CalendarGroup } from "@/features/calendar/types";
import type { RoomSignal } from "@/features/room/types";
import { eventQueryKeys } from "@/features/event/hooks";
import { AGENDA_PAGE_DAYS } from "@/features/event/lib/viewRange";
import { refreshSession, session } from "@/shared/api/session";
import { API_URL } from "@/shared/config/env";

// 실시간 동기화 (백엔드 STOMP /ws). 신호에는 내용이 없다: 받으면 바뀐 것만 조회 API로 다시 불러온다
// - /user/queue/display: 내 화면 설정(표시·숨김·내 색·그룹·알림·새 캘린더)이 바뀌었다. 내 연결에만 온다
//   탈퇴하면 같은 주소로 ACCOUNT_CLOSED가 와서 로그아웃한다
// - /topic/calendars/{id}: 그 캘린더의 일정·캘린더·카테고리가 바뀌었다. 그 캘린더를 이용하는 모두에게 온다
// 구독할 캘린더는 그룹 목록(GET /groups)을 따른다. 목록이 바뀌면 구독도 늘리고 줄인다
// (캘린더 만들기·구독 해지·조율방 만들기는 목록을 다시 불러오므로 따로 구독하지 않아도 된다)
// - /topic/rooms/{방 코드}: 방 화면이 열려 있는 동안만 구독한다(watchRoom). 채팅은 내용이 같이 오고, 나머지 방 신호는 다시 조회하라는 뜻

type CalendarSignal = {
  type: "EVENTS_CHANGED" | "CALENDAR_UPDATED" | "CALENDAR_DELETED" | "CATEGORIES_CHANGED";
  calendarId: number;
  eventId: number | null;
  from: string | null; // 바뀐 기간 (ISO). null이면 전체 (반복 일정 등)
  to: string | null;
};

type DisplaySignal = { type: "DISPLAY_CHANGED" | "ACCOUNT_CLOSED"; occurredAt: string };

const WS_URL = `${API_URL.replace(/^http/, "ws")}/ws`;
const DISPLAY_QUEUE = "/user/queue/display";
const calendarTopic = (calendarId: number) => `/topic/calendars/${calendarId}`;
const roomTopic = (roomId: string) => `/topic/rooms/${roomId}`;
const GROUPS_HASH = hashKey(calendarQueryKeys.groups);

// 다시 불러올 것을 모아 두었다가 한 번에 부른다 (여러 사람이 동시에 몰아서 부르지 않게 조금씩 흩뜨린다)
const MIN_DELAY_MS = 200;
const JITTER_MS = 800;
// 연결을 거절당해 토큰을 갱신한 뒤 이 시간 안에 또 거절당하면 토큰 문제가 아니므로 갱신하지 않는다 (Refresh 토큰을 계속 바꾸지 않게)
const REFRESH_COOLDOWN_MS = 60_000;

type Pending = { groups: boolean; calendarDetail: boolean; allEvents: boolean; ranges: Array<[number, number]> };
const emptyPending = (): Pending => ({ groups: false, calendarDetail: false, allEvents: false, ranges: [] });

// 방 화면이 보고 있는 방 → 그 방 신호를 받을 함수들. 연결과 상관없이 등록해 두면 연결될 때(다시 연결 포함) 구독한다
type RoomSignalHandler = (signal: RoomSignal) => void;
const roomWatchers = new Map<string, Set<RoomSignalHandler>>();
let syncRooms: (() => void) | null = null;

// 방 화면이 열릴 때 부르고, 돌려받은 함수를 닫힐 때 부른다 (같은 방을 여러 곳에서 봐도 구독은 하나)
export function watchRoom(roomId: string, handler: RoomSignalHandler): () => void {
  const handlers = roomWatchers.get(roomId) ?? new Set<RoomSignalHandler>();
  handlers.add(handler);
  roomWatchers.set(roomId, handlers);
  syncRooms?.();
  return () => {
    handlers.delete(handler);
    if (handlers.size === 0) roomWatchers.delete(roomId);
    syncRooms?.();
  };
}

// 연결을 시작하고, 끝낼 함수를 돌려준다 (로그인한 동안만 부른다)
export function startRealtimeSync(queryClient: QueryClient): () => void {
  const calendarSubscriptions = new Map<number, StompSubscription>();
  const roomSubscriptions = new Map<string, StompSubscription>();
  let pending = emptyPending();
  let timer: ReturnType<typeof setTimeout> | null = null;
  let needsRefresh = false;
  let connectedThisAttempt = false; // 이번 연결 시도가 CONNECTED까지 갔는지 (거절인지, 연결 뒤 끊김인지 가른다)
  let lastRefreshAt = 0;
  let stopped = false;

  function flush() {
    timer = null;
    const { groups, calendarDetail, allEvents, ranges } = pending;
    pending = emptyPending();
    if (calendarDetail) void queryClient.invalidateQueries({ queryKey: ["calendar", "detail"] });
    // 내 화면 설정을 바꾸는 중이면 그룹·일정은 다시 부르지 않는다: 중간 응답이 누른 값을 덮어 깜빡인다
    // (마지막 요청이 끝나면 그 요청이 그룹·일정을 다시 부른다)
    if (queryClient.isMutating({ mutationKey: displayMutationKey }) > 0) return;
    if (groups) void queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups });
    if (allEvents) void queryClient.invalidateQueries({ queryKey: eventQueryKeys.all });
    else if (ranges.length > 0) void queryClient.invalidateQueries({ queryKey: eventQueryKeys.all, predicate: (query) => touches(query, ranges) });
  }

  function schedule() {
    // 끝낸 뒤(로그아웃) 늦게 도착한 신호는 무시한다
    if (stopped) return;
    timer ??= setTimeout(flush, MIN_DELAY_MS + Math.random() * JITTER_MS);
  }

  // 그룹 목록의 캘린더와 구독을 맞춘다. 새로 구독한 캘린더가 있으면 true
  function syncCalendarSubscriptions(): boolean {
    if (!client.connected) return false;
    const groups = queryClient.getQueryData<CalendarGroup[]>(calendarQueryKeys.groups);
    if (!groups) return false;
    const wanted = new Set(groups.flatMap((group) => group.calendars.map((calendar) => calendar.id)));
    for (const [calendarId, subscription] of calendarSubscriptions) {
      if (!wanted.has(calendarId)) {
        subscription.unsubscribe();
        calendarSubscriptions.delete(calendarId);
      }
    }
    let added = false;
    for (const calendarId of wanted) {
      if (!calendarSubscriptions.has(calendarId)) {
        calendarSubscriptions.set(calendarId, client.subscribe(calendarTopic(calendarId), handleCalendarSignal));
        added = true;
      }
    }
    return added;
  }

  // 보고 있는 방과 방 주소 구독을 맞춘다
  // afterReconnect: 끊긴 동안(또는 연결 전) 온 채팅·변경은 다시 오지 않아서, 새로 구독한 방의 데이터를 다시 부른다
  function syncRoomSubscriptions(afterReconnect = false) {
    if (!client.connected) return;
    for (const [roomId, subscription] of roomSubscriptions) {
      if (!roomWatchers.has(roomId)) {
        subscription.unsubscribe();
        roomSubscriptions.delete(roomId);
      }
    }
    for (const roomId of roomWatchers.keys()) {
      if (roomSubscriptions.has(roomId)) continue;
      roomSubscriptions.set(
        roomId,
        client.subscribe(roomTopic(roomId), (message) => {
          const signal = parse<RoomSignal>(message);
          if (signal) roomWatchers.get(roomId)?.forEach((handler) => handler(signal));
        }),
      );
      if (afterReconnect) void queryClient.invalidateQueries({ predicate: (query) => isRoomQuery(query, roomId) });
    }
  }

  function handleCalendarSignal(message: IMessage) {
    const signal = parse<CalendarSignal>(message);
    if (!signal) return;
    switch (signal.type) {
      case "EVENTS_CHANGED": {
        const from = toTime(signal.from);
        const to = toTime(signal.to);
        if (from !== null && to !== null) pending.ranges.push([from, to]);
        else pending.allEvents = true;
        break;
      }
      case "CALENDAR_DELETED":
        // 지운 캘린더는 다시 구독하지 않는다 (목록을 다시 불러오면 빠진다)
        calendarSubscriptions.get(signal.calendarId)?.unsubscribe();
        calendarSubscriptions.delete(signal.calendarId);
        pending.groups = pending.calendarDetail = pending.allEvents = true;
        break;
      case "CALENDAR_UPDATED":
        pending.groups = pending.calendarDetail = pending.allEvents = true;
        break;
      case "CATEGORIES_CHANGED":
        pending.groups = pending.allEvents = true;
        break;
      default:
        return;
    }
    schedule();
  }

  // 숨김·내 색·그룹·새 캘린더: 목록·캘린더 상세(설정 화면의 그룹)·일정을 다시 불러온다 (구독은 목록이 바뀌면 아래에서 맞춘다)
  // ACCOUNT_CLOSED: 다른 기기에서 탈퇴했다. 남은 Access Token은 서버가 이미 거절하므로 다시 부르지 않고 로그아웃한다
  // (돌아갈 주소를 남기지 않게 사용자가 한 로그아웃과 같게 처리한다)
  function handleDisplaySignal(message: IMessage) {
    if (parse<DisplaySignal>(message)?.type === "ACCOUNT_CLOSED") {
      session.signOut(true);
      return;
    }
    pending.groups = pending.calendarDetail = pending.allEvents = true;
    // 다른 탭에서 방을 나가면 이 탭도 접근 권한을 다시 확인한다.
    // 나간 방의 브로커 신호는 서버가 차단하므로 개인 표시 신호로 조회한다.
    void queryClient.invalidateQueries({ queryKey: ["room", "list"] });
    for (const roomId of roomWatchers.keys()) {
      void queryClient.invalidateQueries({ queryKey: ["room", "detail", roomId] });
    }
    schedule();
  }

  const client = new Client({
    brokerURL: WS_URL,
    // 끊기면 3~6초마다 다시 연결한다. 사람마다 간격을 달리해 서버가 다시 뜰 때 모두가 한꺼번에 붙지 않게 한다
    reconnectDelay: 3_000 + Math.random() * 3_000,
    heartbeatIncoming: 10_000,
    heartbeatOutgoing: 10_000,
    // 하트비트를 Web Worker 타이머로 보낸다: 가려진 탭은 브라우저가 보통 타이머를 1분에 한 번으로 늦춰서,
    // 서버가 30초(10초 × 3) 동안 하트비트를 못 받아 연결을 닫는다 (그때마다 다시 연결·다시 조회가 반복된다)
    heartbeatStrategy: TickerStrategy.Worker,
    // 연결(재연결)할 때마다 그때의 토큰을 붙인다
    // 토큰은 서버가 연결을 거절했을 때만 갱신한다: 미리 갱신하면 서버가 꺼진 동안 갱신이 실패해 가만히 있던 화면이 "연결할 수 없어요"로 바뀐다
    // 갱신이 실패해 토큰이 없으면 연결하지 않는다 (로그아웃되어 RealtimeSync가 곧 사라진다)
    beforeConnect: async () => {
      connectedThisAttempt = false;
      if (needsRefresh) {
        needsRefresh = false;
        lastRefreshAt = Date.now();
        await refreshSession();
      }
      const token = session.getAccessToken();
      if (!token) {
        await client.deactivate();
        return;
      }
      client.connectHeaders = { Authorization: `Bearer ${token}` };
    },
    onConnect: () => {
      connectedThisAttempt = true;
      // 끊기면 서버 구독도 사라지므로 처음부터 다시 구독한다
      calendarSubscriptions.clear();
      roomSubscriptions.clear();
      client.subscribe(DISPLAY_QUEUE, handleDisplaySignal);
      syncCalendarSubscriptions();
      syncRoomSubscriptions(true);
      // 구독하기 전(또는 끊긴 동안)의 변경은 신호로 오지 않아서 한 번 다시 불러온다
      pending.groups = pending.allEvents = true;
      schedule();
    },
    // 서버가 연결 요청(CONNECT)을 거절했다 (토큰 만료 등): 다음 연결 전에 토큰을 갱신한다
    // 연결된 뒤에 온 ERROR(하트비트가 끊겨 서버가 닫음 "Session closed." 등)는 토큰 문제가 아니라 다시 연결만 한다
    onStompError: () => {
      if (connectedThisAttempt) return;
      if (Date.now() - lastRefreshAt > REFRESH_COOLDOWN_MS) needsRefresh = true;
    },
  });

  // 그룹 목록을 새로 받으면 구독을 맞춘다. 새 캘린더를 구독했으면 그 사이의 일정 변경을 놓쳤을 수 있어 일정도 다시 부른다
  const stopWatchingGroups = queryClient.getQueryCache().subscribe((event) => {
    if (event.type !== "updated" || event.action.type !== "success" || event.query.queryHash !== GROUPS_HASH) return;
    if (syncCalendarSubscriptions()) {
      pending.allEvents = true;
      schedule();
    }
  });

  syncRooms = () => syncRoomSubscriptions();
  client.activate();

  return () => {
    stopped = true;
    syncRooms = null;
    stopWatchingGroups();
    if (timer) clearTimeout(timer);
    void client.deactivate();
  };
}

// 일정 조회 중 다시 불러올 것: 기간 조회(["event","range",from,to])는 바뀐 기간과 겹칠 때만, 나머지(상세·숨긴 목록·휴지통·조율방 일정 고르기)는 모두
// 일정 보기(["event","agenda",시작])는 받아 둔 범위와 겹칠 때만. 다음 기간을 받는 중이면 그 기간(90일)까지 본다
function touches(query: Query, ranges: Array<[number, number]>): boolean {
  const [, kind, fromIso, toIso] = query.queryKey;
  if (kind === "agenda") {
    const loaded = agendaLoadedRange(query.state.data);
    if (!loaded) return true;
    const [from, loadedEnd] = loaded;
    // 다음 기간을 받는 중일 때만 넓힌다 (전체 다시 받기 중에는 받아 둔 범위만 본다)
    const fetchingNext = query.state.fetchStatus !== "idle" && query.state.fetchMeta?.fetchMore?.direction === "forward";
    const to = fetchingNext ? addDays(loadedEnd, AGENDA_PAGE_DAYS).getTime() : loadedEnd;
    return ranges.some(([start, end]) => start <= to && from <= end);
  }
  if (kind !== "range" || typeof fromIso !== "string" || typeof toIso !== "string") return true;
  const from = Date.parse(fromIso);
  const to = Date.parse(toIso);
  return ranges.some(([start, end]) => start <= to && from <= end);
}

// 일정 보기 무한 쿼리 데이터({ pages: { to }[], pageParams: string[] })에서 받아 둔 [시작, 끝]. 모양이 다르면 null
function agendaLoadedRange(data: unknown): [number, number] | null {
  if (typeof data !== "object" || data === null) return null;
  const { pages, pageParams } = data as { pages?: unknown; pageParams?: unknown };
  if (!Array.isArray(pages) || !Array.isArray(pageParams) || pages.length === 0) return null;
  const last: unknown = pages[pages.length - 1];
  const first: unknown = pageParams[0];
  if (typeof first !== "string" || typeof last !== "object" || last === null) return null;
  const lastTo = (last as { to?: unknown }).to;
  if (typeof lastTo !== "string") return null;
  const from = Date.parse(first);
  const end = Date.parse(lastTo);
  return Number.isNaN(from) || Number.isNaN(end) ? null : [from, end];
}

// 이 방의 쿼리 (["room", 종류, 방 코드, ...])
function isRoomQuery(query: Query, roomId: string): boolean {
  const [scope, , id] = query.queryKey;
  return scope === "room" && id === roomId;
}

function parse<T>(message: IMessage): T | null {
  try {
    return JSON.parse(message.body) as T;
  } catch {
    return null;
  }
}

function toTime(iso: string | null): number | null {
  if (!iso) return null;
  const time = Date.parse(iso);
  return Number.isNaN(time) ? null : time;
}
