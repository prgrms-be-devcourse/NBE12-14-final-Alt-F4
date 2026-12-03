"use client";

import { addDays, addHours, format, isSameDay, max as maxDate, min as minDate, startOfDay } from "date-fns";
import { useMemo, useState } from "react";
import { colorOf, inkOf, tintOf } from "@/features/calendar/color";
import { errorMessage } from "@/shared/api/errors";
import { useFloatingTooltip } from "@/shared/ui/useFloatingTooltip";
import { Button } from "@/shared/ui/Button";
import { useEventsInRange, usePrefetchEventRanges } from "../hooks";
import { compareEvents, eventDays, occurrenceKey } from "../lib/eventDays";
import { layoutAllDay, layoutDay, type Bar, type Segment } from "../lib/layoutDay";
import { timeRangeLabel } from "../lib/timeText";
import type { CalendarView, EventItem } from "../types";
import { DayEventsDialog } from "./DayEventsDialog";
import { HOUR_HEIGHT, LANE_HEIGHT, MIN_BLOCK_HEIGHT, TimeGrid, wallMinutes } from "./TimeGrid";

export type CreateRequest = { day: Date; start?: string; end?: string; allDay?: boolean };

type Props = {
  view: CalendarView; // "week" | "day"
  days: Date[]; // 보여 줄 날 (0시)
  now: Date;
  colorByCalendar: ReadonlyMap<number, string | null>;
  hiddenCalendarIds: ReadonlySet<number>;
  onCreate: (request: CreateRequest) => void;
  onEventClick: (event: EventItem) => void;
  onDayClick: (day: Date) => void; // 날짜 숫자 → 그날 일 보기
};

// 하루 이상인 시간 일정은 종일 줄로 (시작 + 하루 ≤ 끝, 벽시계 하루)
const isLong = (event: EventItem) => event.isAllDay || addDays(new Date(event.startAt), 1) <= new Date(event.endAt);

// 메인 달력의 주·일 보기: 내 일정을 조회해 격자 뼈대(TimeGrid)에 그린다
// key로 다시 마운트하지 않는다: 주를 넘길 때 같은 쿼리 옵저버가 이전 일정을 유지해 깜빡이지 않는다
export function TimeGridView({ view, days, now, colorByCalendar, hiddenCalendarIds, onCreate, onEventClick, onDayClick }: Props) {
  const first = days[0];
  const end = addDays(days[days.length - 1], 1);
  const events = useEventsInRange(first, end);
  const [moreDay, setMoreDay] = useState<number | null>(null);
  // 종일 막대에 마우스를 올리면 뜨는 말풍선 (막대가 잘린 제목 전체. 종일 칸 밖으로 띄워야 해서 화면 기준)
  const { tooltip, bubble } = useFloatingTooltip();
  const dayCount = days.length;
  const firstKey = first.getTime();
  const endKey = end.getTime();
  // 앞뒤 주(일)를 미리 받아 넘기자마자 일정이 보이게 한다
  const neighbors = useMemo(
    () => [-dayCount, dayCount].map((offset) => ({ from: addDays(new Date(firstKey), offset), to: addDays(new Date(endKey), offset) })),
    [firstKey, endKey, dayCount],
  );
  usePrefetchEventRanges(neighbors, events.isSuccess && !events.isPlaceholderData);

  const { allDay, timedByDay } = useMemo(() => {
    const visible = (events.data ?? []).filter((event) => !hiddenCalendarIds.has(event.calendarId)).sort(compareEvents);
    const range = { start: new Date(firstKey), end: new Date(endKey) };
    const bars: Bar<EventItem>[] = [];
    const timed: Segment<EventItem>[][] = Array.from({ length: dayCount }, () => []);
    for (const event of visible) {
      if (isLong(event)) {
        const span = eventDays(event);
        const firstIndex = Math.round((startOfDay(maxDate([span.first, range.start])).getTime() - range.start.getTime()) / 86_400_000);
        const lastIndex = Math.round((startOfDay(minDate([span.last, addDays(range.end, -1)])).getTime() - range.start.getTime()) / 86_400_000);
        if (lastIndex >= 0 && firstIndex < dayCount && firstIndex <= lastIndex) {
          bars.push({ item: event, key: occurrenceKey(event), first: Math.max(firstIndex, 0), last: Math.min(lastIndex, dayCount - 1) });
        }
        continue;
      }
      const start = new Date(event.startAt);
      const finish = new Date(event.endAt);
      for (let index = 0; index < dayCount; index += 1) {
        const dayStart = addDays(range.start, index);
        const next = addDays(dayStart, 1);
        const segmentStart = maxDate([start, dayStart]);
        const segmentEnd = minDate([finish, next]);
        if (segmentStart >= segmentEnd) continue;
        const startMinute = segmentStart.getTime() === dayStart.getTime() ? 0 : wallMinutes(segmentStart);
        const endMinute = segmentEnd >= next ? 1440 : Math.max(wallMinutes(segmentEnd), startMinute);
        timed[index].push({ item: event, key: occurrenceKey(event), start: startMinute, end: endMinute });
      }
    }
    return { allDay: layoutAllDay(bars, dayCount), timedByDay: timed.map((segments) => layoutDay(segments)) };
  }, [events.data, hiddenCalendarIds, firstKey, endKey, dayCount]);

  function handleColumnClick(day: Date, minute: number) {
    // 서머타임으로 없는 시각은 브라우저가 앞으로 민다 (예: 뉴욕 3월 02:30 → 03:30)
    const start = new Date(day.getFullYear(), day.getMonth(), day.getDate(), Math.floor(minute / 60), minute % 60);
    const endTime = addHours(start, 1);
    onCreate({
      day,
      start: format(start, "HH:mm"),
      end: isSameDay(endTime, start) ? format(endTime, "HH:mm") : "23:59",
    });
  }

  return (
    <div className="relative flex min-h-0 flex-1 flex-col">
      {events.isError && (
        <div role="alert" className="flex items-center gap-3 border-b border-red-200 bg-red-50 px-4 py-2 text-sm text-red-700">
          <span>{errorMessage(events.error)}</span>
          <Button variant="secondary" onClick={() => void events.refetch()} className="py-1">
            다시 시도
          </Button>
        </div>
      )}

      <TimeGrid
        days={days}
        now={now}
        scrollKey={view}
        onDayClick={onDayClick}
        slideOnChange
        allDayLanes={allDay.lanes}
        allDayHasMore={allDay.hiddenPerDay.some(Boolean)}
        onAllDayClick={(day) => onCreate({ day, allDay: true })}
        renderAllDayCell={(index) =>
          allDay.hiddenPerDay[index] > 0 && (
            <button
              type="button"
              onClick={(clickEvent) => {
                clickEvent.stopPropagation();
                setMoreDay(index);
              }}
              className="absolute bottom-0.5 left-1 rounded-md px-1.5 text-[11px] font-semibold text-zinc-600 hover:bg-zinc-100"
            >
              +{allDay.hiddenPerDay[index]}개
            </button>
          )
        }
        renderAllDay={() =>
          allDay.bars
            .filter((bar) => !bar.hidden)
            .map((bar) => {
              const color = colorOf(colorByCalendar.get(bar.item.calendarId));
              return (
                <button
                  key={bar.key}
                  type="button"
                  onPointerEnter={(pointer) => {
                    if (pointer.pointerType === "mouse") tooltip.show(pointer.currentTarget, bar.item.title);
                  }}
                  onPointerLeave={tooltip.hide}
                  onClick={() => onEventClick(bar.item)}
                  className="absolute truncate rounded-md px-2 text-left text-xs font-semibold leading-5 hover:brightness-95 focus-visible:outline-2 focus-visible:outline-brand"
                  style={{
                    backgroundColor: tintOf(color),
                    color: inkOf(color),
                    top: 3 + bar.lane * LANE_HEIGHT,
                    height: LANE_HEIGHT - 2,
                    left: `calc(${(bar.first / dayCount) * 100}% + 3px)`,
                    width: `calc(${((bar.last - bar.first + 1) / dayCount) * 100}% - 6px)`,
                  }}
                >
                  {bar.item.title}
                </button>
              );
            })
        }
        onColumnClick={handleColumnClick}
        renderDay={(index) =>
          timedByDay[index].map((segment) => {
            const top = (segment.start / 60) * HOUR_HEIGHT;
            const height = Math.max(((segment.end - segment.start) / 60) * HOUR_HEIGHT, MIN_BLOCK_HEIGHT);
            const width = (segment.span / segment.columns) * 100;
            const left = (segment.column / segment.columns) * 100;
            const color = colorOf(colorByCalendar.get(segment.item.calendarId));
            const time = timeRangeLabel(new Date(segment.item.startAt), new Date(segment.item.endAt));
            return (
              <button
                key={`${segment.key}-${index}`}
                type="button"
                aria-label={`${segment.item.title}, ${time}`}
                onClick={(clickEvent) => {
                  clickEvent.stopPropagation();
                  onEventClick(segment.item);
                }}
                className="absolute overflow-hidden rounded-lg px-2 py-1 text-left shadow-[0_0_0_2px_#fff] hover:brightness-95 focus-visible:outline-2 focus-visible:outline-brand"
                style={{ top, height, left: `calc(${left}% + 2px)`, width: `calc(${width}% - 6px)`, backgroundColor: tintOf(color), color: inkOf(color) }}
              >
                <span className="block truncate text-xs font-semibold leading-4">{segment.item.title}</span>
                {height >= (45 / 60) * HOUR_HEIGHT && <span className="block truncate text-[11px] leading-[15px] opacity-85">{time}</span>}
              </button>
            );
          })
        }
      />

      {moreDay !== null && (
        <DayEventsDialog
          day={days[moreDay]}
          events={allDay.bars.filter((bar) => bar.first <= moreDay && moreDay <= bar.last).map((bar) => bar.item)}
          colorByCalendar={colorByCalendar}
          onSelect={(event) => {
            setMoreDay(null);
            onEventClick(event);
          }}
          onClose={() => setMoreDay(null)}
        />
      )}
      {bubble}
    </div>
  );
}
