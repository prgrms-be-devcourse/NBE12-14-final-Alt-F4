import { format, isValid, parse, startOfDay } from "date-fns";

// 보는 사람(브라우저) 시간대 이름. 예: "Asia/Seoul"
export function browserTimeZone(): string {
  return Intl.DateTimeFormat().resolvedOptions().timeZone;
}

// 일정을 만들고 볼 수 있는 날짜 범위 (yyyy-MM-dd). 백엔드 EventTimeBounds와 같다 (넘으면 400)
export const MIN_EVENT_DATE = "1900-01-01";
export const MAX_EVENT_DATE = "2200-12-31";

// yyyy-MM-dd 글자끼리 비교한다. 연도가 4자리일 때만 글자 순서 = 날짜 순서라 4자리만 받는다 (20000-01-01이 범위 안으로 읽히지 않게)
export function inEventDateRange(value: string): boolean {
  return /^\d{4}-\d{2}-\d{2}$/.test(value) && value >= MIN_EVENT_DATE && value <= MAX_EVENT_DATE;
}

// 범위 밖 날짜를 가장 가까운 끝 날짜(브라우저 시간대 자정)로 옮긴다
// 날짜끼리 비교한다 (글자로 비교하면 5자리 연도가 범위 안으로 읽힌다)
export function clampEventDate(date: Date): Date {
  const min = parse(MIN_EVENT_DATE, "yyyy-MM-dd", date);
  const max = parse(MAX_EVENT_DATE, "yyyy-MM-dd", date);
  if (startOfDay(date) < min) return min;
  if (startOfDay(date) > max) return max;
  return date;
}

// URL의 날짜(yyyy-MM-dd) ↔ Date(브라우저 시간대 자정). 읽을 수 없거나 범위 밖이면 fallback(오늘)
export function parseDateParam(value: string | null, fallback: Date): Date {
  if (!value) return fallback;
  const date = parse(value, "yyyy-MM-dd", fallback);
  return isValid(date) && inEventDateRange(formatDateParam(date)) ? date : fallback;
}

export function formatDateParam(date: Date): string {
  return format(date, "yyyy-MM-dd");
}

// 시간대 이름을 브라우저 기준으로 정규화한다 (예: Asia/Kolkata ↔ Asia/Calcutta). 모르는 이름이면 그대로
export function normalizeTimeZone(zone: string): string {
  try {
    return new Intl.DateTimeFormat("en", { timeZone: zone }).resolvedOptions().timeZone;
  } catch {
    return zone;
  }
}

export function sameTimeZone(a: string, b: string): boolean {
  return a === b || normalizeTimeZone(a) === normalizeTimeZone(b);
}

// 고정 시차(+09:00, GMT+9, UTC+9, Etc/GMT-9)인지. UTC 자체는 아니다
// 백엔드는 반복하는 시간 일정에 고정 시차를 받지 않는다 (지역 이름과 UTC만)
export function isFixedOffset(zone: string): boolean {
  const name = zone.trim().toUpperCase();
  if (name === "UTC" || name === "GMT" || name === "Z" || name === "ETC/UTC" || name === "ETC/GMT") return false;
  return /^[+-]\d/.test(name) || /^(UTC|GMT|UT)[+-]\d/.test(name) || /^ETC\/GMT[+-]\d/.test(name);
}
