import { addDays, addMonths, addWeeks, addYears, endOfWeek, format, isSameMonth, isSameYear, startOfMonth, startOfWeek } from "date-fns";
import { ko } from "date-fns/locale";
import { clampEventDate } from "@/shared/lib/date";
import type { CalendarView } from "../types";

// 보기별 규칙: 제목, ‹ › 이동, 주 날짜. 주는 일요일 시작 (월 보기·미니 달력과 같음)
export const VIEWS: readonly CalendarView[] = ["day", "week", "month", "year", "agenda"];
export const VIEW_LABELS: Record<CalendarView, string> = { day: "일", week: "주", month: "월", year: "연도", agenda: "일정" };
export const VIEW_KEYS: Record<CalendarView, string> = { day: "D", week: "W", month: "M", year: "Y", agenda: "A" };

export function toView(value: string | null): CalendarView {
  return VIEWS.includes(value as CalendarView) ? (value as CalendarView) : "month";
}

export function weekDays(date: Date): Date[] {
  const start = startOfWeek(date, { weekStartsOn: 0 });
  return Array.from({ length: 7 }, (_, index) => addDays(start, index));
}

// 일정 보기: 고른 날짜부터 끝없이 아래로 이어 받는다 (90일씩)
export const AGENDA_PAGE_DAYS = 90; // 백엔드 조회 기간 최대 93일
export const AGENDA_AUTO_DAYS = 360; // 화면이 안 차도 알아서 채우는 범위 (90일 × 4)

const yearMonth = (date: Date) => format(date, "yyyy년 M월");

function spanTitle(start: Date, end: Date): string {
  if (isSameMonth(start, end)) return yearMonth(start);
  if (isSameYear(start, end)) return `${yearMonth(start)} – ${format(end, "M월")}`;
  return `${yearMonth(start)} – ${yearMonth(end)}`;
}

export function viewTitle(view: CalendarView, date: Date): string {
  switch (view) {
    case "day":
      return format(date, "yyyy년 M월 d일 (EEE)", { locale: ko });
    case "week":
      return spanTitle(startOfWeek(date, { weekStartsOn: 0 }), endOfWeek(date, { weekStartsOn: 0 }));
    case "month":
      return yearMonth(date);
    case "year":
      return format(date, "yyyy");
    case "agenda":
      return yearMonth(date);
  }
}

export type VisibleDays = { first: Date; last: Date };

// 일정 보기 제목: 화면에 보이는 첫 줄·끝 줄이 걸친 달 (예: 2027년 1월 – 2028년 4월). 보이는 줄이 없으면 시작 날짜의 달 (구글 캘린더 방식)
export function agendaTitle(start: Date, visible: VisibleDays | null): string {
  return visible ? spanTitle(visible.first, visible.last) : yearMonth(start);
}

// 제목이 바뀌는지 (첫 줄·끝 줄의 달이 같으면 그대로): 스크롤할 때마다 화면 전체를 다시 그리지 않게 한다
export function sameVisibleMonths(a: VisibleDays | null, b: VisibleDays | null): boolean {
  if (a === null || b === null) return a === b;
  return isSameMonth(a.first, b.first) && isSameMonth(a.last, b.last);
}

// ‹ › 한 번의 이동. 월 보기는 그달 1일로 맞춘다 (1/31 → 2/28 → 3/28로 밀리지 않게). 일정 보기는 일 보기처럼 하루씩
// 1900-01-01 ~ 2200-12-31 밖으로는 나가지 않는다 (백엔드가 그 밖의 조회를 400으로 막는다)
export function stepDate(view: CalendarView, date: Date, amount: 1 | -1): Date {
  return clampEventDate(step(view, date, amount));
}

function step(view: CalendarView, date: Date, amount: 1 | -1): Date {
  switch (view) {
    case "day":
    case "agenda":
      return addDays(date, amount);
    case "week":
      return addWeeks(date, amount);
    case "month":
      return startOfMonth(addMonths(date, amount));
    case "year":
      return addYears(date, amount);
  }
}
