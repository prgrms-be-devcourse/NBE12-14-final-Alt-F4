"use client";

import { addDays, format, isSameDay, isSameMonth } from "date-fns";
import { ko } from "date-fns/locale";
import { useLayoutEffect, useMemo, useRef, useState, type CSSProperties, type TouchEvent, type WheelEvent } from "react";
import { flushSync } from "react-dom";
import { colorOf, inkOf, tintOf } from "@/features/calendar/color";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { useFloatingTooltip, type FloatingTooltip } from "@/shared/ui/useFloatingTooltip";
import { compareEvents, eventDays, occurrenceKey } from "../lib/eventDays";
import { layoutWeeks, spansDays, visiblePieces } from "../lib/monthLanes";
import { hourText, timeRangeLabel } from "../lib/timeText";
import { monthGrid, WEEKDAYS } from "../lib/monthGrid";
import { useEventsInRange, usePrefetchEventRanges } from "../hooks";
import type { EventItem } from "../types";
import { DayEventsDialog } from "./DayEventsDialog";
import { useSlideOnChange } from "./useSlideOnChange";

// 한 칸에 들어가는 줄 수는 칸 높이로 계산한다 (화면이 낮으면 줄이고 높으면 늘린다)
// 아래 값은 칸·막대 층의 클래스와 맞춘다: 위 여백 pt-1.5(6) + 날짜 h-[26px] + 아래 여백 pb-1(4) + 아래 테두리(1)
const CELL_CHROME = 37;
// 한 줄 = 칩 h-[22px] + 간격 gap-[3px]. "+N개 더"(leading-5, 20px)도 한 줄에 들어간다
const LINE_HEIGHT = 25;
// 재기 전의 기본값 (4개까지는 모두, 넘치면 칩 3개 + "+N개 더")
const DEFAULT_LINES = 4;

// 휠로 달 넘기기 (구글 캘린더처럼): 휠 한 칸(세로 이동의 첫 이벤트)에 바로 한 달 넘긴다
// 넘긴 뒤에는 휠이 WHEEL_GAP_MS 동안 멈출 때까지(손을 뗄 때까지) 더 넘기지 않는다 (트랙패드는 한 번 쓸어도 관성으로 이벤트가 계속 온다)
// 넘긴 직후 WHEEL_MIN_LOCK_MS는 무조건 쉰다: 달을 다시 그리는 동안 이벤트가 늦게 와서 손을 뗀 것처럼 보이는 것을 막는다
const WHEEL_GAP_MS = 150;
const WHEEL_MIN_LOCK_MS = 250;
// 터치로 옆으로 쓸어 달 넘기기 (모바일): 손을 뗐을 때 옆으로 SWIPE_MIN_PX 넘게, 위아래보다 더 많이 움직였으면 넘긴다
const SWIPE_MIN_PX = 50;

function linesThatFit(cellHeight: number): number {
  return Math.max(1, Math.floor((cellHeight - CELL_CHROME) / LINE_HEIGHT));
}

type Props = {
  date: Date;
  today: Date;
  colorByCalendar: ReadonlyMap<string, string | null>;
  hiddenCalendarIds: ReadonlySet<string>;
  onDayClick: (day: Date) => void;
  onEventClick: (event: EventItem) => void;
  onStep: (direction: -1 | 1) => void; // 휠·옆으로 쓸기로 이전 달·다음 달
};

// 일요일 빨강, 토요일 파랑
function weekdayColor(day: Date): string | null {
  if (day.getDay() === 0) return "text-red-500";
  if (day.getDay() === 6) return "text-blue-500";
  return null;
}

// 월간 보기: 6주 격자에 일정을 보여 준다 (여러 날 일정은 이어진 막대 하나. 칸에 들어가는 만큼, 넘치면 그날 마지막 줄을 +N개로 → 그날 목록 창)
export function MonthView({ date, today, colorByCalendar, hiddenCalendarIds, onDayClick, onEventClick, onStep }: Props) {
  // 같은 달이면 격자를 다시 만들지 않는다 (아래 날짜별 일정 계산이 매번 다시 돌지 않게)
  const year = date.getFullYear();
  const month = date.getMonth();
  const { days, from, to } = useMemo(() => monthGrid(new Date(year, month, 1)), [year, month]);
  const events = useEventsInRange(from, to);
  const [moreDay, setMoreDay] = useState<Date | null>(null);
  const gridRef = useRef<HTMLDivElement>(null);
  const [lines, setLines] = useState(DEFAULT_LINES);
  // 일정에 마우스를 올리면 뜨는 말풍선 (날짜 칸이 넘친 일정을 잘라내서 화면 기준으로 띄운다)
  const { tooltip, bubble } = useFloatingTooltip();
  const wheel = useRef({ locked: false, last: 0, lockedAt: 0 });
  const swipeStart = useRef<{ x: number; y: number } | null>(null);

  function handleWheel(event: WheelEvent<HTMLDivElement>) {
    // 확대(Ctrl·트랙패드 집기)·가로 이동·안쪽 창("+N개 더" 목록) 위의 휠은 그대로 둔다
    if (event.ctrlKey || Math.abs(event.deltaX) > Math.abs(event.deltaY)) return;
    if (event.target instanceof Element && event.target.closest("dialog")) return;
    const state = wheel.current;
    const gap = event.timeStamp - state.last;
    state.last = event.timeStamp;
    if (state.locked) {
      if (gap < WHEEL_GAP_MS || event.timeStamp - state.lockedAt < WHEEL_MIN_LOCK_MS) return;
      state.locked = false;
    }
    if (event.deltaY === 0) return;
    onStep(event.deltaY > 0 ? 1 : -1);
    state.locked = true;
    state.lockedAt = event.timeStamp;
  }

  // 손가락 하나로 시작한 터치만 잰다 (두 손가락 확대·안쪽 창 위의 터치는 그대로 둔다)
  function handleTouchStart(event: TouchEvent<HTMLDivElement>) {
    const inDialog = event.target instanceof Element && event.target.closest("dialog");
    const touch = event.touches[0];
    swipeStart.current = event.touches.length === 1 && !inDialog ? { x: touch.clientX, y: touch.clientY } : null;
  }

  function handleTouchEnd(event: TouchEvent<HTMLDivElement>) {
    const start = swipeStart.current;
    swipeStart.current = null;
    if (!start) return;
    const touch = event.changedTouches[0];
    const dx = touch.clientX - start.x;
    const dy = touch.clientY - start.y;
    if (Math.abs(dx) < SWIPE_MIN_PX || Math.abs(dx) <= Math.abs(dy)) return;
    onStep(dx < 0 ? 1 : -1); // 왼쪽으로 쓸면 다음 달
  }

  // 6주 칸은 높이가 모두 같아서 첫 주(= 칸 높이)만 잰다. ResizeObserver 콜백은 화면에 그리기 전에 불리지만,
  // 그 안의 setState는 보통 그린 뒤에 반영되므로 flushSync로 바로 반영한다 (기본값 화면이 한 번 보이는 깜빡임 방지)
  useLayoutEffect(() => {
    const grid = gridRef.current;
    if (!grid) return;
    const observer = new ResizeObserver(() => {
      const cell = grid.firstElementChild;
      if (cell instanceof HTMLElement) flushSync(() => setLines(linesThatFit(cell.getBoundingClientRect().height)));
    });
    observer.observe(grid);
    return () => observer.disconnect();
  }, []);

  // 달을 넘기면 날짜 칸(위에서 높이를 재는 gridRef)이 넘긴 쪽에서 밀려 들어온다 (요일 머리는 그대로). 앞뒤 달은 미리 받아 넘기자마자 일정이 보이게 한다
  const slideTargets = useMemo(() => [gridRef], []);
  useSlideOnChange(true, from.getTime(), days.length, slideTargets);
  const neighbors = useMemo(() => [monthGrid(new Date(year, month - 1, 1)), monthGrid(new Date(year, month + 1, 1))], [year, month]);
  usePrefetchEventRanges(neighbors, events.isSuccess && !events.isPlaceholderData);

  // 주마다 줄 배치(이어진 막대)와 날짜별 일정("+N개 더" 창)을 한 번에 만든다 (칸마다 전체 일정을 다시 거르지 않게)
  // 사이드바에서 끈 캘린더는 화면에서만 뺀다 (다시 켜도 새로 조회하지 않는다)
  const { weeks, byDay } = useMemo(() => {
    const map = new Map<string, EventItem[]>();
    const sorted = (events.data ?? []).filter((event) => !hiddenCalendarIds.has(event.calendarId)).sort(compareEvents);
    const items = sorted.map((event) => ({ item: event, ...eventDays(event) }));
    for (const { item, first, last } of items) {
      for (let day = first < from ? from : first; day <= last && day < to; day = addDays(day, 1)) {
        const key = day.toDateString();
        map.set(key, [...(map.get(key) ?? []), item]);
      }
    }
    const weekStarts = Array.from({ length: 6 }, (_, index) => days[index * 7]);
    return { weeks: layoutWeeks(weekStarts, items), byDay: map };
  }, [events.data, hiddenCalendarIds, from, to, days]);

  return (
    <div
      onWheel={handleWheel}
      onTouchStart={handleTouchStart}
      onTouchEnd={handleTouchEnd}
      onTouchCancel={() => (swipeStart.current = null)}
      className="relative flex min-h-0 flex-1 flex-col"
    >
      {/* 불러오는 동안 위쪽에 가는 진행 막대 (이전 달 화면은 그대로 둔다) */}
      {events.isError && (
        <div role="alert" className="flex items-center gap-3 border-b border-red-200 bg-red-50 px-4 py-2 text-sm text-red-700">
          <span>{errorMessage(events.error)}</span>
          <Button variant="secondary" onClick={() => void events.refetch()} className="py-1">
            다시 시도
          </Button>
        </div>
      )}
      <div className="grid grid-cols-7 px-2 text-center text-xs font-medium text-muted">
        {WEEKDAYS.map((weekday, index) => (
          <div key={weekday} className={cn("py-2", index === 0 && "text-red-500", index === 6 && "text-blue-500")}>
            {weekday}
          </div>
        ))}
      </div>
      {/* 6주를 칸 높이에 맞춰 나눈다 (줄 수가 늘어도 아래 주가 잘리지 않게, 칸에 들어가는 줄 수만큼만 그린다) */}
      {/* 주마다: 날짜 칸(누르면 새 일정)을 깔고, 그 위에 일정 막대 층을 겹친다. 여러 날 일정은 막대 하나로 이어진다 */}
      <div ref={gridRef} className="grid min-h-0 flex-1 grid-rows-6 border-t border-line px-2 pb-2">
        {weeks.map((week) => {
          const { pieces, hidden, moreRow } = visiblePieces(week, lines);
          const weekDays = Array.from({ length: 7 }, (_, index) => addDays(week.start, index));
          return (
            <div key={week.start.toISOString()} className="relative grid min-h-0 grid-cols-7">
              {weekDays.map((day) => {
                const inMonth = isSameMonth(day, date);
                const isToday = isSameDay(day, today);
                return (
                  <div
                    key={day.toISOString()}
                    onClick={() => onDayClick(day)}
                    className="flex min-h-0 min-w-0 cursor-pointer flex-col overflow-hidden border-b border-r border-line pb-1 pt-1.5 hover:bg-brand-soft/30"
                  >
                    {/* 날짜 숫자는 버튼: 키보드로도 그날 새 일정을 연다 */}
                    <button
                      type="button"
                      onClick={(clickEvent) => {
                        clickEvent.stopPropagation();
                        onDayClick(day);
                      }}
                      aria-label={`${format(day, "M월 d일", { locale: ko })} 일정 만들기`}
                      className={cn(
                        "mx-2 flex h-[26px] w-[26px] shrink-0 items-center justify-center self-start rounded-full text-[12.5px] font-medium focus-visible:outline-2 focus-visible:outline-brand",
                        isToday ? "bg-brand font-semibold text-white" : cn("hover:bg-zinc-100", inMonth ? (weekdayColor(day) ?? "text-foreground") : "text-zinc-400"),
                      )}
                    >
                      {format(day, "d")}
                    </button>
                  </div>
                );
              })}
              {/* 막대 층: 날짜 숫자 아래(위 여백 6 + 숫자 26 + 간격 3)부터 한 줄 22px, 줄 사이 3px. 빈 곳은 아래 날짜 칸이 눌린다 */}
              <div className="pointer-events-none absolute inset-x-0 top-[35px] grid auto-rows-[22px] grid-cols-7 gap-y-[3px]">
                {pieces.map((piece) => (
                  <EventChip
                    key={`${occurrenceKey(piece.item)}:${piece.start}`}
                    event={piece.item}
                    color={colorOf(colorByCalendar.get(piece.item.calendarId))}
                    bar={piece.item.isAllDay || spansDays(piece)}
                    showTime={!piece.item.isAllDay && isSameDay(piece.first, addDays(week.start, piece.start))}
                    joinLeft={piece.joinLeft}
                    joinRight={piece.joinRight}
                    style={{ gridColumn: `${piece.start + 1} / ${piece.end + 2}`, gridRow: piece.lane + 1 }}
                    onClick={() => onEventClick(piece.item)}
                    tooltip={tooltip}
                  />
                ))}
                {hidden.map((count, column) =>
                  count > 0 ? (
                    <button
                      key={`more-${column}`}
                      type="button"
                      onClick={() => setMoreDay(weekDays[column])}
                      style={{ gridColumn: column + 1, gridRow: moreRow[column] + 1 }}
                      className="pointer-events-auto mx-1 self-start justify-self-start rounded-md px-1.5 text-xs font-semibold leading-5 text-zinc-600 hover:bg-zinc-100"
                    >
                      {/* 좁은 화면에서는 "+N"만 (칸이 좁아 "개 더"가 다음 줄로 넘어간다) */}
                      +{count}
                      <span className="max-md:sr-only">개 더</span>
                    </button>
                  ) : null,
                )}
              </div>
            </div>
          );
        })}
      </div>
      {bubble}
      {moreDay && (
        <DayEventsDialog
          day={moreDay}
          events={byDay.get(moreDay.toDateString()) ?? []}
          colorByCalendar={colorByCalendar}
          onSelect={(event) => {
            setMoreDay(null);
            onEventClick(event);
          }}
          onClose={() => setMoreDay(null)}
        />
      )}
    </div>
  );
}

type ChipProps = {
  event: EventItem;
  color: string;
  bar: boolean; // 종일·여러 날 일정
  showTime: boolean;
  joinLeft: boolean;
  joinRight: boolean;
  style: CSSProperties; // 막대 층에서의 자리 (grid-column·grid-row)
  onClick: () => void;
  tooltip: FloatingTooltip;
};

// 종일·여러 날 일정: 캘린더 색을 옅게 깐 막대 (이어지는 쪽 모서리는 편다) / 하루 안의 시간 일정: 색 점 + 시작 시각 + 제목
function EventChip({ event, color, bar, showTime, joinLeft, joinRight, style, onClick, tooltip }: ChipProps) {
  const time = showTime ? hourText(new Date(event.startAt)) : null;
  // 말풍선: 잘린 제목 전체 (시간 일정은 시각 범위도)
  const tipText = event.isAllDay ? event.title : `${timeRangeLabel(new Date(event.startAt), new Date(event.endAt))} ${event.title}`;
  return (
    <button
      type="button"
      onPointerEnter={(pointer) => {
        if (pointer.pointerType === "mouse") tooltip.show(pointer.currentTarget, tipText);
      }}
      onPointerLeave={tooltip.hide}
      onClick={(clickEvent) => {
        // 날짜 칸의 "새 일정"으로 번지지 않게 한다
        clickEvent.stopPropagation();
        onClick();
      }}
      className={cn(
        // 좁은 화면(md 미만): 칸이 50px 남짓이라 여백·글자를 줄인다
        "pointer-events-auto flex h-[22px] min-w-0 items-center gap-1.5 overflow-hidden text-left text-xs focus-visible:outline-2 focus-visible:outline-brand max-md:gap-1 max-md:text-[11px]",
        bar
          ? cn("px-2 font-semibold hover:brightness-95 max-md:px-1", joinLeft ? "ml-0 rounded-l-none" : "ml-1 rounded-l-md", joinRight ? "mr-0 rounded-r-none" : "mr-1 rounded-r-md")
          : "mx-1 rounded-md px-1.5 hover:bg-zinc-100 max-md:mx-0.5 max-md:px-1",
      )}
      style={bar ? { ...style, backgroundColor: tintOf(color), color: inkOf(color) } : style}
    >
      {!bar && <span className="h-[7px] w-[7px] shrink-0 rounded-full" style={{ backgroundColor: color }} />}
      {/* 좁은 화면에서는 시각을 숨기고 제목을 보인다 (시각만 남고 제목이 잘려 안 보이지 않게) */}
      {time && <span className={cn("shrink-0 max-md:hidden", bar ? "font-medium" : "text-muted")}>{time}</span>}
      <span className={cn("truncate", !bar && "font-medium text-foreground")}>{event.title}</span>
    </button>
  );
}
