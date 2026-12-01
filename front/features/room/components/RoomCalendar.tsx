"use client";

import { createPortal } from "react-dom";
import { addDays, format, max as maxDate, min as minDate, startOfDay } from "date-fns";
import { ChevronLeft, ChevronRight, Plus } from "lucide-react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { inkOf, tintOf } from "@/features/calendar/color";
import { HOUR_HEIGHT, LANE_HEIGHT, MIN_BLOCK_HEIGHT, TimeGrid, wallMinutes } from "@/features/event/components/TimeGrid";
import { useNow } from "@/features/event/components/useNow";
import { eventDays } from "@/features/event/lib/eventDays";
import { layoutAllDay, layoutDay, type Bar } from "@/features/event/lib/layoutDay";
import { hourText, timeRangeLabel } from "@/features/event/lib/timeText";
import { stepDate, viewTitle, weekDays } from "@/features/event/lib/viewRange";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { browserTimeZone, formatDateParam, parseDateParam, sameTimeZone } from "@/shared/lib/date";
import { Button } from "@/shared/ui/Button";
import { IconButton } from "@/shared/ui/IconButton";
import { Modal } from "@/shared/ui/Modal";
import { useSharedEvents } from "../hooks";
import { dailyStartWallMinute, roomPeriod } from "../period";
import { layoutSharedDay, memberColor, UNKNOWN_MEMBER_COLOR, type DaySegment, type SharedBlock } from "../sharedLayout";
import type { RoomDetail, SharedEvent } from "../types";
import { useFreeTimes, useRoomEvents, type TimeSlot } from "../schedule";
import { RoomEventDialog } from "./RoomEventDialog";
import type { EventItem } from "@/features/event/types";
import { MySharedEventDialog, ShareManageDialog } from "./ShareManageDialog";
import { SharePickDialog } from "./SharePickDialog";

type RoomView = "week" | "day";

// 하루 이상인 공유(종일 포함)는 종일 줄로
const isLong = (item: SharedEvent) => item.isAllDay || addDays(new Date(item.startAt), 1) <= new Date(item.endAt);
const occurrence = (item: SharedEvent) => `${item.id}-${item.startAt}`; // 반복 일정은 회차마다 같은 id

// 조율방 달력: 참여자들이 공유한 "바쁜 시간"을 보는 사람의 시간대로 주·일 격자에 그린다
// 주소는 /rooms/{코드}?view=week&date=yyyy-MM-dd (메인 달력과 같은 규칙, 조율 기간 안에서만 움직인다)
export function RoomCalendar({ room, onRefetchRoom, freeTimesContainer, onFreeTimeSelected, onSuggestTime }: {
  room: RoomDetail;
  onRefetchRoom: () => void;
  freeTimesContainer: HTMLDivElement | null;
  onFreeTimeSelected: () => void;
  onSuggestTime: (message: string) => void;
}) {
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const now = useNow(60_000);
  const [myTimeZone] = useState(browserTimeZone);
  const [hiddenTags, setHiddenTags] = useState<ReadonlySet<string>>(new Set());
  const [dialog, setDialog] = useState<"pick" | "manage" | { item: SharedEvent } | { title: string; items: SharedEvent[]; slot?: TimeSlot } | null>(null);

  const period = useMemo(() => roomPeriod(room), [room]);
  const view: RoomView = searchParams.get("view") === "day" ? "day" : "week";
  // 날짜: 없거나 기간보다 앞이면 기간 시작, 뒤면 기간 끝 바로 전 (내 시간대의 날짜)
  const firstDay = startOfDay(period.start);
  // 끝 없는 방은 뒤로 자르지 않는다
  const lastDay = period.end ? startOfDay(new Date(period.end.getTime() - 1)) : null;
  const requested = parseDateParam(searchParams.get("date"), firstDay);
  const date = requested < firstDay ? firstDay : lastDay && requested > lastDay ? lastDay : requested;
  const days = view === "week" ? weekDays(date).map((day) => startOfDay(day)) : [startOfDay(date)];
  const viewStart = days[0];
  const viewEnd = addDays(days[days.length - 1], 1);
  const canPrev = viewStart > period.start;
  const canNext = period.end === null || viewEnd < period.end;

  const shared = useSharedEvents(room.id, viewStart, viewEnd);

  const free = useFreeTimes(room.id, viewStart.toISOString(), viewEnd.toISOString());
  const events = useRoomEvents(room.id, viewStart.toISOString(), viewEnd.toISOString());
  const windows = free.isPlaceholderData ? [] : free.data?.windows ?? [];
  // 한 주의 열은 같은 시각 축을 쓴다. 자정을 넘는 범위는 각 날짜에 걸친 부분으로 나눠 본다.
  const dailyParts = days.flatMap(day => {
    const nextDay = addDays(day, 1);
    return windows.flatMap(slot => {
      const start = new Date(Math.max(+day, Date.parse(slot.startAt)));
      const end = new Date(Math.min(+nextDay, Date.parse(slot.endAt)));
      if (start >= end) return [];
      const first = wallMinutes(start);
      const last = +end === +nextDay ? 1440 : wallMinutes(end) + (end.getSeconds() > 0 ? 1 : 0);
      // 서머타임 종료 때 같은 시각이 반복되는 날에는 두 순간을 모두 표시한다.
      if (start.getTimezoneOffset() !== new Date(+end - 1).getTimezoneOffset()) return [{ start: 0, end: 1440 }];
      return [{ start: first, end: last }];
    });
  });
  const visibleMinutes = dailyParts.length ? {
    start: Math.min(...dailyParts.map(part => part.start)),
    end: Math.max(...dailyParts.map(part => part.end)),
  } : undefined;
  const [minimum, setMinimum] = useState(0);
  const available = (free.isPlaceholderData ? [] : free.data?.freeTimes ?? [])
    .filter(slot => Date.parse(slot.endAt) - Date.parse(slot.startAt) >= minimum * 60_000);
  const byDate = new Map<string, TimeSlot[]>();
  for (const slot of available) {
    const day = format(new Date(slot.startAt), "M월 d일");
    byDate.set(day, [...(byDate.get(day) ?? []), slot]);
  }
  const [editing, setEditing] = useState<{ slot: TimeSlot; event?: EventItem } | null>(null);
  const firstRange = useFreeTimes(room.id, period.start.toISOString(), addDays(period.start, 2).toISOString(), !windows.some(w => Date.parse(w.endAt) > +now));
  const defaultSlot = windows.find(w => Date.parse(w.endAt) > +now) ?? firstRange.data?.windows[0] ?? windows[0];
  function openSlot(start: number, limit: number) {
    setEditing({ slot: { startAt: new Date(start).toISOString(), endAt: new Date(Math.min(start + 3600000, limit)).toISOString() } });
  }
  const grid = useRef<HTMLDivElement>(null);
  function slotStyle(slot: TimeSlot, day: Date) {
    const next = addDays(day, 1);
    const start = new Date(Math.max(+day, Date.parse(slot.startAt)));
    const end = new Date(Math.min(+next, Date.parse(slot.endAt)));
    if (start >= end) return null;
    const minute = wallMinutes(start);
    return { top: minute * HOUR_HEIGHT / 60, height: Math.max(2, ((+end === +next ? 1440 : wallMinutes(end)) - minute) * HOUR_HEIGHT / 60) };
  }

  // 사람별 색: 방 상세의 참여 순서
  const orderByTag = useMemo(() => new Map(room.members.map((member, index) => [member.tag, index])), [room.members]);
  const colorOf = (tag: string) => {
    const index = orderByTag.get(tag);
    return index === undefined ? UNKNOWN_MEMBER_COLOR : memberColor(index);
  };

  // 참여자 목록에 없는 사람의 공유가 오면(방 상세가 오래됨) 방 상세를 한 번만 다시 조회한다
  const refetchedTags = useRef(new Set<string>());
  useEffect(() => {
    const unknown = (shared.data ?? []).map((item) => item.tag).filter((tag) => !orderByTag.has(tag) && !refetchedTags.current.has(tag));
    if (unknown.length === 0) return;
    for (const tag of unknown) refetchedTags.current.add(tag);
    onRefetchRoom();
  }, [shared.data, orderByTag, onRefetchRoom]);

  const dayCount = days.length;
  const viewStartKey = viewStart.getTime();
  const { allDay, blocksByDay } = useMemo(() => {
    const start = new Date(viewStartKey);
    const visible = (shared.data ?? []).filter((item) => !hiddenTags.has(item.tag));
    const bars: Bar<SharedEvent>[] = [];
    const segments: DaySegment[][] = Array.from({ length: dayCount }, () => []);
    for (const item of visible) {
      if (isLong(item)) {
        const span = eventDays(item);
        const first = Math.round((startOfDay(maxDate([span.first, start])).getTime() - start.getTime()) / 86_400_000);
        const last = Math.round((startOfDay(minDate([span.last, addDays(start, dayCount - 1)])).getTime() - start.getTime()) / 86_400_000);
        if (last >= 0 && first < dayCount && first <= last) bars.push({ item, key: occurrence(item), first: Math.max(first, 0), last: Math.min(last, dayCount - 1) });
        continue;
      }
      const itemStart = new Date(item.startAt);
      const itemEnd = new Date(item.endAt);
      for (let index = 0; index < dayCount; index += 1) {
        const dayStart = addDays(start, index);
        const next = addDays(dayStart, 1);
        const segmentStart = maxDate([itemStart, dayStart]);
        const segmentEnd = minDate([itemEnd, next]);
        if (segmentStart >= segmentEnd) continue;
        const startMinute = segmentStart.getTime() === dayStart.getTime() ? 0 : wallMinutes(segmentStart);
        const endMinute = segmentEnd >= next ? 1440 : Math.max(wallMinutes(segmentEnd), startMinute);
        segments[index].push({ item, key: `${occurrence(item)}-${index}`, start: startMinute, end: endMinute });
      }
    }
    const orderOf = (tag: string) => orderByTag.get(tag) ?? Number.MAX_SAFE_INTEGER;
    return { allDay: layoutAllDay(bars, dayCount), blocksByDay: segments.map((list) => layoutSharedDay(list, orderOf)) };
  }, [shared.data, hiddenTags, viewStartKey, dayCount, orderByTag]);

  function go(nextView: RoomView, nextDate: Date) {
    const clamped = nextDate < firstDay ? firstDay : lastDay && nextDate > lastDay ? lastDay : nextDate;
    router.replace(`${pathname}?view=${nextView}&date=${formatDateParam(clamped)}`, { scroll: false });
  }

  function toggleTag(tag: string) {
    setHiddenTags((previous) => {
      const next = new Set(previous);
      if (next.has(tag)) next.delete(tag);
      else next.add(tag);
      return next;
    });
  }

  const dimDay = (day: Date) => addDays(day, 1) <= period.start || (period.end !== null && day >= period.end);
  const zoneText = sameTimeZone(room.timezone, myTimeZone) ? `내 시간(${myTimeZone}) 기준` : `내 시간(${myTimeZone}) 기준 · 방은 ${room.timezone}`;

  return (
    <div ref={grid}><section aria-label="조율방 달력" className="flex h-[max(440px,calc(100dvh-9rem))] flex-col overflow-hidden rounded-card bg-white shadow-card">
      <header className="flex shrink-0 flex-wrap items-center justify-between gap-x-4 gap-y-3 px-3 pb-3 pt-4 sm:px-5">
        <div className="flex flex-wrap items-center gap-1.5">
        <div className="flex shrink-0 items-center gap-1.5">
        <IconButton label={view === "week" ? "이전 주" : "이전 날"} size="sm" disabled={!canPrev} onClick={() => go(view, stepDate(view, date, -1))}>
          <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
        </IconButton>
        <IconButton label={view === "week" ? "다음 주" : "다음 날"} size="sm" disabled={!canNext} onClick={() => go(view, stepDate(view, date, 1))}>
          <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
        </IconButton>
        <h2 className="ml-1 whitespace-nowrap text-lg font-semibold tracking-tight">{viewTitle(view, date)}</h2>
        </div>
        <div role="group" aria-label="보기" className="flex rounded-full bg-field p-[3px]">
          {(["week", "day"] as const).map((item) => (
            <button
              key={item}
              type="button"
              aria-pressed={view === item}
              onClick={() => go(item, date)}
              className={cn(
                "h-7 rounded-full px-3.5 text-[12.5px] outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
                view === item ? "bg-white font-semibold shadow-card" : "font-medium text-zinc-600",
              )}
            >
              {item === "week" ? "주" : "일"}
            </button>
          ))}
        </div>
        <span className="ml-1 text-[12.5px] text-muted">{zoneText}</span>
        </div>
        <div className="flex flex-wrap items-center gap-1.5">
        <Button size="sm" disabled={!defaultSlot} onClick={() => defaultSlot && openSlot(Date.parse(defaultSlot.startAt), Date.parse(defaultSlot.endAt))}>일정 확정</Button>
        <Button variant="secondary" size="sm" onClick={() => setDialog("manage")}>
          내 공유 관리
        </Button>
        <Button variant="secondary" size="sm" onClick={() => setDialog("pick")}>
          <Plus className="h-4 w-4" aria-hidden />
          일정 공유하기
        </Button>
        </div>
      </header>

      <div role="group" aria-label="참여자 보기" className="flex shrink-0 items-center gap-1.5 overflow-x-auto border-b border-line px-3 pb-3 sm:px-5">
        <span className="shrink-0 text-xs text-muted">참여자</span>
        {room.members.map((member, index) => {
          const off = hiddenTags.has(member.tag);
          return (
            <button
              key={member.tag}
              type="button"
              aria-pressed={!off}
              onClick={() => toggleTag(member.tag)}
              className={cn(
                "flex h-7 shrink-0 items-center gap-1.5 rounded-full border bg-white pl-2.5 pr-3 text-[12.5px] font-medium outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
                off ? "border-line text-zinc-400" : "border-line-strong text-foreground",
              )}
            >
              <span aria-hidden className="h-[9px] w-[9px] rounded-full" style={{ backgroundColor: off ? "#e4e4e7" : memberColor(index) }} />
              {member.nickname}
            </button>
          );
        })}

      </div>

      {shared.isError && (
        <div role="alert" className="flex items-center gap-3 border-y border-red-200 bg-red-50 px-4 py-2 text-sm text-red-700">
          <span>{errorMessage(shared.error)}</span>
          <Button variant="secondary" size="sm" onClick={() => void shared.refetch()}>
            다시 시도
          </Button>
        </div>
      )}

      {(free.error || events.error) && <p role="alert">{errorMessage(free.error ?? events.error)}</p>}
      <TimeGrid
        visibleMinutes={visibleMinutes}
        onColumnClick={(day, minute) => {
          const start = new Date(day).setMinutes(minute);
          const range = windows.find(w => Date.parse(w.startAt) <= start && start < Date.parse(w.endAt));
          const gap = available.find(w => Date.parse(w.startAt) <= start && start < Date.parse(w.endAt));
          if (range) openSlot(start, Date.parse((gap ?? range).endAt));
        }}
        days={days}
        now={now}
        scrollKey={`${room.id}-${view}`}
        // 처음에는 매일 범위가 시작하는 시각 30분 전이 보이게 (해외 참여자는 새벽일 수 있다)
        initialScrollMinute={Math.max(dailyStartWallMinute(room) - 30, 0)}
        onDayClick={view === "week" ? (day) => go("day", day) : undefined}
        dimDay={dimDay}
        allDayLanes={allDay.lanes}
        allDayHasMore={allDay.hiddenPerDay.some(Boolean)}
        renderAllDayCell={(index) =>
          allDay.hiddenPerDay[index] > 0 && (
            <button
              type="button"
              onClick={() =>
                setDialog({
                  title: `${format(days[index], "M월 d일")} 종일 공유`,
                  items: allDay.bars.filter((bar) => bar.first <= index && index <= bar.last).map((bar) => bar.item),
                })
              }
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
              const color = colorOf(bar.item.tag);
              const label = bar.item.isMine ? (bar.item.title ?? "내 일정") : bar.item.nickname;
              return (
                <button
                  type="button"
                  onClick={() => setDialog(bar.item.isMine ? { item: bar.item } : { title: "공유한 일정", items: [bar.item] })}
                  key={bar.key}
                  title={detailText(bar.item)}
                  className="absolute truncate rounded-md px-2 text-xs font-semibold leading-5"
                  style={{
                    backgroundColor: tintOf(color),
                    color: inkOf(color),
                    top: 3 + bar.lane * LANE_HEIGHT,
                    height: LANE_HEIGHT - 2,
                    left: `calc(${(bar.first / dayCount) * 100}% + 3px)`,
                    width: `calc(${((bar.last - bar.first + 1) / dayCount) * 100}% - 6px)`,
                  }}
                >
                  {[label, bar.item.calendarName].filter(Boolean).join(" · ")}
                </button>
              );
            })
        }
        renderDay={(index) => <>
          <div aria-hidden className="pointer-events-none absolute inset-0 bg-zinc-100/45" />
          {windows.map(slot => {
            const style = slotStyle(slot, days[index]);
            return style && <div aria-hidden key={slot.startAt} style={style} className="pointer-events-none absolute inset-x-0 bg-brand-soft/65" />;
          })}
          {available.map(slot => {
            const style = slotStyle(slot, days[index]);
            return style && <div aria-hidden data-free-start={slot.startAt} key={slot.startAt} style={style} className="pointer-events-none absolute inset-x-0 bg-emerald-200/70" />;
          })}
          {blocksByDay[index].map((block) => (
            <SharedBlockView
              key={block.key}
              block={block}
              color={block.more ? null : colorOf(block.tag)}
              onOpen={() => {
                if (block.mine) return setDialog({ item: block.items[0] });
                const start = new Date(days[index]).setMinutes(block.start);
                const end = new Date(days[index]).setMinutes(block.end);
                const range = windows.find(w => Date.parse(w.startAt) < end && start < Date.parse(w.endAt));
                const slot = range && {
                  startAt: new Date(Math.max(start, Date.parse(range.startAt))).toISOString(),
                  endAt: new Date(Math.min(end, Date.parse(range.endAt))).toISOString(),
                };
                setDialog({ title: "공유한 일정", items: block.items, slot });
              }}
              onMoreClick={() => setDialog({ title: "같은 시간의 공유", items: block.more ?? [] })}
            />
          ))}
          {layoutDay((events.data ?? []).flatMap(item => {
            const style = slotStyle(item, days[index]);
            return style ? [{ item, key: String(item.id), start: style.top * 60 / HOUR_HEIGHT, end: (style.top + style.height) * 60 / HOUR_HEIGHT }] : [];
          })).map(({ item, start, end, column, columns, span }) => {
            const style = { top: start * HOUR_HEIGHT / 60, height: Math.max(MIN_BLOCK_HEIGHT,(end-start)*HOUR_HEIGHT/60), left: `${100*column/columns}%`, width: `${100*span/columns}%` };
            return <button key={item.id} style={style} onClick={e => { e.stopPropagation(); setEditing({ event: item, slot: item }); }}
              className="absolute inset-x-1 z-[2] truncate rounded border-2 border-brand bg-brand-soft px-1 text-left text-xs font-semibold text-brand-ink">✓ {item.title}</button>;
          })}
        </>}
      />

      {dialog === "pick" && <SharePickDialog room={room} onClose={() => setDialog(null)} />}
      {dialog === "manage" && <ShareManageDialog room={room} onClose={() => setDialog(null)} />}
      {dialog && typeof dialog === "object" && "item" in dialog && <MySharedEventDialog roomId={room.id} item={shared.data?.find(item => item.id === dialog.item.id && item.startAt === dialog.item.startAt) ?? dialog.item} onClose={() => setDialog(null)} />}
      {dialog && typeof dialog === "object" && "items" in dialog && <SharedListDialog onConfirm={dialog.slot ? () => {
        if (dialog.slot) setEditing({ slot: dialog.slot });
        setDialog(null);
      } : undefined} onSelect={item => setDialog({ item })} title={dialog.title} items={dialog.items} colorOf={colorOf} onClose={() => setDialog(null)} />}
    </section>
      {freeTimesContainer && createPortal(
        <details open className="rounded-2xl border border-line-strong bg-white p-4 text-sm">
          <summary className="cursor-pointer font-semibold marker:text-zinc-400">겹치지 않는 시간</summary>
          <p className="mt-2 text-xs leading-5 text-zinc-600">
            공유 일정과 이 방의 확정 일정을 제외한 시간이에요. 공유하지 않은 일정은 반영되지 않아요.
          </p>
          <label className="my-3 flex items-center justify-between gap-2 border-y border-line py-2.5">
            <span className="font-medium">최소 길이</span>
            <select className="rounded-lg border border-line-strong bg-white px-2 py-1.5 text-sm"
              value={minimum} onChange={e => setMinimum(Number(e.target.value))}>
              <option value={0}>전체</option>
              <option value={30}>30분 이상</option>
              <option value={60}>1시간 이상</option>
            </select>
          </label>
          <div className="grid max-h-72 gap-3 overflow-y-auto xl:max-h-[65vh]">
            {[...byDate].map(([day, slots]) => (
              <section key={day} className="rounded-xl border border-line bg-background p-2">
                <h3 className="px-1 pb-2 pt-1 font-semibold">{day}</h3>
                <ul className="grid gap-1">
                  {slots.map(slot => {
                    const start = new Date(slot.startAt);
                    const end = new Date(slot.endAt);
                    const endLabel = format(end, format(end, "M월 d일") === day ? "HH:mm" : "M/d HH:mm");
                    return (
                      <li key={slot.startAt} className="rounded-lg bg-white p-1">
                        <button type="button" className="flex min-h-10 w-full items-center justify-between gap-2 rounded-lg bg-white px-2.5 py-1.5 text-left hover:bg-brand-soft focus-visible:outline-brand"
                          onClick={() => {
                            onFreeTimeSelected();
                            requestAnimationFrame(() => grid.current?.querySelector(`[data-free-start="${slot.startAt}"]`)?.scrollIntoView({ block: "center" }));
                          }}>
                          <span className="font-medium tabular-nums">{format(start, "HH:mm")} – {endLabel}</span>
                          <span className="shrink-0 rounded-full bg-emerald-50 px-2 py-1 text-xs font-medium text-emerald-800">{durationText(start, end)}</span>
                        </button>
                        <button type="button" className="ml-2 rounded px-1 py-1 text-xs font-medium text-brand hover:underline"
                          onClick={() => onSuggestTime(`${format(start, "M월 d일 HH:mm")} ~ ${endLabel} (${myTimeZone}) 어떠세요?`)}>
                          채팅으로 제안
                        </button>
                      </li>
                    );
                  })}
                </ul>
              </section>
            ))}
          </div>
          {free.isSuccess && !available.length && <p className="text-sm text-muted">이 구간에 조건에 맞는 겹치지 않는 시간이 없어요. {canNext && <button className="text-brand" onClick={() => go(view, stepDate(view, date, 1))}>다음 {view === "day" ? "날" : "주"} 보기</button>}</p>}
        </details>, freeTimesContainer)}
      {editing && <RoomEventDialog room={room} {...editing} onClose={() => setEditing(null)} />}
    </div>
  );
}

function durationText(start: Date, end: Date) {
  const minutes = Math.floor((end.getTime() - start.getTime()) / 60000);
  if (minutes < 1) return "1분 미만";
  const hours = Math.floor(minutes / 60);
  return [hours && `${hours}시간`, minutes % 60 && `${minutes % 60}분`].filter(Boolean).join(" ");
}

// hover·포커스 때 보이는 자세한 내용 (닉네임, 시간, 캘린더 이름이 공개됐으면 캘린더 이름)
function detailText(item: SharedEvent): string {
  const time = item.isAllDay ? "종일" : timeRangeLabel(new Date(item.startAt), new Date(item.endAt));
  return [item.isMine ? `${item.nickname} (나)` : item.nickname, item.title, time, item.calendarName && `캘린더: ${item.calendarName}`].filter(Boolean).join(" · ");
}

function SharedBlockView({
  block,
  color,
  onOpen,
  onMoreClick,
}: {
  block: SharedBlock;
  color: string | null;
  onOpen: () => void;
  onMoreClick: () => void;
}) {
  const minutes = block.end - block.start;
  const style = {
    top: (block.start / 60) * HOUR_HEIGHT,
    height: Math.max((minutes / 60) * HOUR_HEIGHT, MIN_BLOCK_HEIGHT),
    left: `calc(${(block.column / block.columns) * 100}% + 2px)`,
    width: `calc(${(block.span / block.columns) * 100}% - 6px)`,
  };

  if (block.more) {
    return (
      <button
        type="button"
        onClick={e => { e.stopPropagation(); onMoreClick(); }}
        aria-label={`같은 시간에 ${block.moreCount}명 더`}
        className="absolute overflow-hidden rounded-lg bg-zinc-100 px-1.5 py-1 text-left text-xs font-semibold text-zinc-700 shadow-[inset_0_0_0_1px_#dde1e7] hover:bg-zinc-200/70 focus-visible:outline-2 focus-visible:outline-brand"
        style={style}
      >
        +{block.moreCount}
      </button>
    );
  }

  const first = block.items[0];
  const label = block.mine ? (first.title ?? "내 일정") : first.nickname;
  const start = new Date(first.startAt);
  const time = block.items.length > 1 ? "" : timeRangeLabel(start, new Date(first.endAt));
  const detail = block.items.map(detailText).join("\n");
  const calendarName = block.items.length === 1 ? first.calendarName : null;
  const subtitle = [calendarName, time].filter(Boolean).join(" · ");
  const content =
    minutes >= 45 ? (
      <>
        <span className="block truncate text-xs font-semibold leading-4">{label}</span>
        {subtitle && <span className="block truncate text-[11px] leading-[15px] opacity-85">{subtitle}</span>}
      </>
    ) : minutes >= 30 ? (
      <span className="block truncate text-xs font-semibold leading-4">
        {label} · {calendarName ?? hourText(start)}
      </span>
    ) : minutes >= 15 ? (
      <span className="block truncate text-xs font-semibold leading-4">{label}</span>
    ) : null;
  const className = cn("absolute overflow-hidden rounded-lg text-left", minutes >= 15 ? "px-1.5 py-1" : "p-0");
  const base = color ?? UNKNOWN_MEMBER_COLOR;
  // 내 공유는 사람 색 테두리로 구분한다 (흰 테두리는 겹친 블록 사이 틈)
  const blockStyle = {
    ...style,
    backgroundColor: tintOf(base),
    color: inkOf(base),
    boxShadow: block.mine ? `inset 0 0 0 1.5px ${base}, 0 0 0 2px #fff` : "0 0 0 2px #fff",
  };

  return (
    <button
      type="button"
      title={detail}
      aria-label={`${detail}, ${block.mine ? "공유 설정 열기" : "자세히 보기"}`}
      onClick={e => { e.stopPropagation(); onOpen(); }}
      className={cn(className, "hover:brightness-95 focus-visible:outline-2 focus-visible:outline-brand")}
      style={blockStyle}
    >
      {content}
      {block.items.length > 1 && (
        <span className="absolute right-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-white px-1 text-[10px] font-bold">{block.items.length}</span>
      )}
    </button>
  );
}

// "+N"과 종일 "+N개"를 눌렀을 때: 색 점, 닉네임, 시간 목록
function SharedListDialog({ title, items, colorOf, onClose, onSelect, onConfirm }: { onConfirm?: () => void; onSelect: (item: SharedEvent) => void; title: string; items: SharedEvent[]; colorOf: (tag: string) => string; onClose: () => void }) {
  return (
    <Modal title={title} onClose={onClose} width="sm">
      <ul className="flex flex-col gap-2">
        {items.map((item) => (
          <li key={`${item.id}-${item.startAt}`} className="flex items-center gap-2.5 text-sm">
            <span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: colorOf(item.tag) }} />
            {item.isMine ? <button className="font-medium text-brand" onClick={() => onSelect(item)}>{item.title ?? "내 일정"}</button> : <span className="font-medium">{item.nickname}</span>}
            <span className="text-muted">{item.isAllDay ? "종일" : timeRangeLabel(new Date(item.startAt), new Date(item.endAt))}</span>
            {item.calendarName && <span className="min-w-0 break-all text-xs text-muted">{item.calendarName}</span>}
          </li>
        ))}
      </ul>
      {onConfirm && <Button className="mt-4" onClick={onConfirm}>이 시간으로 일정 확정</Button>}
    </Modal>
  );
}
