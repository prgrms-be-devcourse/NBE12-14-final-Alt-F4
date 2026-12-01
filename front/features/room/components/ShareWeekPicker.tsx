"use client";

import { addDays, format, startOfDay } from "date-fns";
import { useState } from "react";
import { TimeGrid, HOUR_HEIGHT, wallMinutes } from "@/features/event/components/TimeGrid";
import { weekDays } from "@/features/event/lib/viewRange";
import { eventDays, occurrenceKey } from "@/features/event/lib/eventDays";
import { layoutDay } from "@/features/event/lib/layoutDay";
import type { EventItem } from "@/features/event/types";
import { Button } from "@/shared/ui/Button";

type Props = {
  events: EventItem[]; range: { start: Date; end: Date }; calendarId: number;
  selected: ReadonlySet<number>; locked: ReadonlySet<number>; busy: boolean; onToggle: (id: number) => void;
};

export function ShareWeekPicker({ events, range, calendarId, selected, locked, busy, onToggle }: Props) {
  const [date, setDate] = useState(range.start);
  const days = weekDays(date);
  const first = days[0], next = addDays(first,7);
  const unique = [...new Map(events.map(item => [occurrenceKey(item), item])).values()];
  function choice(item: EventItem) {
    const span = eventDays(item);
    const outside = item.isAllDay ? addDays(span.last,1) <= range.start || span.first >= range.end :
      Date.parse(item.endAt) <= +range.start || Date.parse(item.startAt) >= +range.end;
    const isLocked = locked.has(item.id);
    return <button type="button" title={item.title} aria-pressed={selected.has(item.id) || isLocked}
      disabled={busy || outside || item.calendarId === calendarId || isLocked} onClick={() => onToggle(item.id)}
      className="h-full w-full truncate rounded bg-brand-soft px-1 text-left text-xs aria-pressed:bg-brand aria-pressed:text-white disabled:opacity-50">
      {item.title}{isLocked && " · 공유 중"}
    </button>;
  }
  const allDay = days.map(day => unique.filter(item => {
    if (!item.isAllDay) return false;
    const span = eventDays(item);
    return span.first <= day && day <= span.last;
  }));
  return <section className="flex h-[52vh] flex-col">
    <div className="flex items-center justify-between py-2">
      <Button size="sm" variant="ghost" disabled={first <= range.start} onClick={() => setDate(addDays(date,-7))}>이전 주</Button>
      <span>{format(first,"M월 d일")} ~ {format(days[6],"M월 d일")}</span>
      <Button size="sm" variant="ghost" disabled={next >= range.end} onClick={() => setDate(addDays(date,7))}>다음 주</Button>
    </div>
    <TimeGrid days={days} now={new Date()} scrollKey={first.toISOString()} dimDay={day => day >= range.end || addDays(day,1) <= range.start}
      allDayLanes={Math.max(1,...allDay.map(items => items.length))} allDayHasMore={false} renderAllDay={() => null}
      renderAllDayCell={i => allDay[i].map(item => <div key={occurrenceKey(item)} className="h-5">{choice(item)}</div>)}
      renderDay={i => layoutDay(unique.flatMap(item => {
        if (item.isAllDay) return [];
        const day = startOfDay(days[i]), tomorrow = addDays(day,1);
        const a = Math.max(+day,Date.parse(item.startAt)), b = Math.min(+tomorrow,Date.parse(item.endAt));
        return a < b ? [{ item, key: occurrenceKey(item), start: wallMinutes(new Date(a)), end: b === +tomorrow ? 1440 : wallMinutes(new Date(b)) }] : [];
      })).map(block => <div key={block.key} className="absolute" style={{
        top: block.start*HOUR_HEIGHT/60, height: Math.max(20,(block.end-block.start)*HOUR_HEIGHT/60),
        left: `${100*block.column/block.columns}%`, width: `${100*block.span/block.columns}%`
      }}>{choice(block.item)}</div>)} />
  </section>;
}
