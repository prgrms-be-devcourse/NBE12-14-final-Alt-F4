import { TZDate } from "@date-fns/tz";
import { crossesMidnight } from "./format";
import type { RoomSummary } from "./types";

type RoomRange = Pick<RoomSummary, "startDate" | "endDate" | "dailyStartTime" | "dailyEndTime" | "timezone">;

const DAY_MS = 86_400_000;
// 조회 API는 최대 93일이라 긴 기간은 나눠 부른다
export const MAX_RANGE_DAYS = 90;

// 방 시간대의 날짜 + 시각을 순간으로
function at(date: string, time: string, timeZone: string, addDays = 0): Date {
  const [year, month, day] = date.split("-").map(Number);
  const [hour, minute] = time.split(":").map(Number);
  return new Date(new TZDate(year, month - 1, day + addDays, hour, minute, timeZone).getTime());
}

// 조율 기간 [시작, 끝) 순간 (서버 SchedulingRoom.period()와 같다)
// 시작: 시작 날짜 0시 / 끝: max(끝 날짜 다음 날 0시, 끝 날짜의 매일 범위 끝). 자정을 넘는 범위(22:00~02:00)는 다음 날 새벽까지
// 끝 없는 방은 end가 null
export type RoomPeriod = { start: Date; end: Date | null };

export function roomPeriod(room: RoomRange): RoomPeriod {
  const start = at(room.startDate, "00:00", room.timezone);
  if (room.endDate === null) return { start, end: null };
  const dayAfter = at(room.endDate, "00:00", room.timezone, 1);
  const lastWindowEnd = at(room.endDate, room.dailyEndTime, room.timezone, crossesMidnight(room) ? 1 : 0);
  return { start, end: new Date(Math.max(dayAfter.getTime(), lastWindowEnd.getTime())) };
}

// 매일 범위가 시작하는 시각을 내 시간대의 벽시계 분으로 (처음 스크롤 위치). 첫날 기준
export function dailyStartWallMinute(room: RoomRange): number {
  const start = at(room.startDate, room.dailyStartTime, room.timezone);
  return start.getHours() * 60 + start.getMinutes();
}

// 조율 기간 전체를 한꺼번에 불러오는 곳(일정 고르기·내 공유 관리)이 실제로 부를 구간
// 끝 있는 방은 조율 기간 전체. 끝 없는 방은 max(시작, 오늘 0시)부터 90일 × steps ("더 보기"마다 steps + 1)
export function loadedPeriod(period: RoomPeriod, today: Date, steps: number): { start: Date; end: Date } {
  if (period.end) return { start: period.start, end: period.end };
  const start = new Date(Math.max(period.start.getTime(), today.getTime()));
  return { start, end: new Date(start.getTime() + steps * MAX_RANGE_DAYS * DAY_MS) };
}

// [start, end)를 90일 이하 구간으로 나눈다
export function splitRange(start: Date, end: Date): Array<{ from: Date; to: Date }> {
  const parts: Array<{ from: Date; to: Date }> = [];
  for (let from = start.getTime(); from < end.getTime(); from += MAX_RANGE_DAYS * DAY_MS) {
    parts.push({ from: new Date(from), to: new Date(Math.min(from + MAX_RANGE_DAYS * DAY_MS, end.getTime())) });
  }
  return parts;
}
