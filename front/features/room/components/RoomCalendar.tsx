"use client";

import { addDays, format, max as maxDate, min as minDate, startOfDay } from "date-fns";
import { ChevronLeft, ChevronRight, Plus } from "lucide-react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useMemo, useRef, useState } from "react";
import { inkOf, tintOf } from "@/features/calendar/color";
import { HOUR_HEIGHT, LANE_HEIGHT, MIN_BLOCK_HEIGHT, TimeGrid, wallMinutes } from "@/features/event/components/TimeGrid";
import { useNow } from "@/features/event/components/useNow";
import { eventDays } from "@/features/event/lib/eventDays";
import { layoutAllDay, type Bar } from "@/features/event/lib/layoutDay";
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
import { ShareManageDialog } from "./ShareManageDialog";
import { SharePickDialog } from "./SharePickDialog";

type RoomView = "week" | "day";

// 하루 이상인 공유(종일 포함)는 종일 줄로
const isLong = (item: SharedEvent) => item.isAllDay || addDays(new Date(item.startAt), 1) <= new Date(item.endAt);
const occurrence = (item: SharedEvent) => `${item.id}-${item.startAt}`; // 반복 일정은 회차마다 같은 id

// 조율방 달력: 참여자들이 공유한 "바쁜 시간"을 보는 사람의 시간대로 주·일 격자에 그린다
// 주소는 /rooms/{코드}?view=week&date=yyyy-MM-dd (메인 달력과 같은 규칙, 조율 기간 안에서만 움직인다)
export function RoomCalendar({ room, onRefetchRoom }: { room: RoomDetail; onRefetchRoom: () => void }) {
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const now = useNow(60_000);
  const [myTimeZone] = useState(browserTimeZone);
  const [hiddenTags, setHiddenTags] = useState<ReadonlySet<string>>(new Set());
  const [dialog, setDialog] = useState<"pick" | "manage" | { title: string; items: SharedEvent[] } | null>(null);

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
    <section aria-label="공유 일정 달력" className="flex h-[min(720px,calc(100dvh-8rem))] flex-col overflow-hidden rounded-card bg-white shadow-card">
      <header className="flex shrink-0 flex-wrap items-center gap-2 px-4 pb-2.5 pt-3.5 sm:pl-5">
        <h2 className="mr-1 text-lg font-semibold">{viewTitle(view, date)}</h2>
        <IconButton label={view === "week" ? "이전 주" : "이전 날"} size="sm" disabled={!canPrev} onClick={() => go(view, stepDate(view, date, -1))}>
          <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
        </IconButton>
        <IconButton label={view === "week" ? "다음 주" : "다음 날"} size="sm" disabled={!canNext} onClick={() => go(view, stepDate(view, date, 1))}>
          <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
        </IconButton>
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
        <div className="flex-1" />
        <Button variant="secondary" size="sm" onClick={() => setDialog("manage")}>
          내 공유 관리
        </Button>
        <Button size="sm" onClick={() => setDialog("pick")}>
          <Plus className="h-4 w-4" aria-hidden />
          일정 공유하기
        </Button>
      </header>

      <div role="group" aria-label="참여자 보기" className="flex shrink-0 flex-wrap items-center gap-1.5 px-4 pb-3 sm:px-5">
        {room.members.map((member, index) => {
          const off = hiddenTags.has(member.tag);
          return (
            <button
              key={member.tag}
              type="button"
              aria-pressed={!off}
              onClick={() => toggleTag(member.tag)}
              className={cn(
                "flex h-7 items-center gap-1.5 rounded-full border bg-white pl-2.5 pr-3 text-[12.5px] font-medium outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
                off ? "border-line text-zinc-400" : "border-line-strong text-foreground",
              )}
            >
              <span aria-hidden className="h-[9px] w-[9px] rounded-full" style={{ backgroundColor: off ? "#e4e4e7" : memberColor(index) }} />
              {member.nickname}
            </button>
          );
        })}
        <span className="ml-1 text-xs text-muted">누르면 그 사람 일정을 숨기거나 보여요</span>
      </div>

      {shared.isError && (
        <div role="alert" className="flex items-center gap-3 border-y border-red-200 bg-red-50 px-4 py-2 text-sm text-red-700">
          <span>{errorMessage(shared.error)}</span>
          <Button variant="secondary" size="sm" onClick={() => void shared.refetch()}>
            다시 시도
          </Button>
        </div>
      )}

      <TimeGrid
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
                <div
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
                  {label}
                </div>
              );
            })
        }
        renderDay={(index) =>
          blocksByDay[index].map((block) => (
            <SharedBlockView
              key={block.key}
              block={block}
              color={block.more ? null : colorOf(block.tag)}
              onMineClick={() => setDialog("manage")}
              onMoreClick={() => setDialog({ title: "같은 시간의 공유", items: block.more ?? [] })}
            />
          ))
        }
      />

      {dialog === "pick" && <SharePickDialog room={room} onClose={() => setDialog(null)} />}
      {dialog === "manage" && <ShareManageDialog room={room} onClose={() => setDialog(null)} />}
      {dialog && typeof dialog === "object" && <SharedListDialog title={dialog.title} items={dialog.items} colorOf={colorOf} onClose={() => setDialog(null)} />}
    </section>
  );
}

// hover·포커스 때 보이는 자세한 내용 (닉네임, 시간, 캘린더 이름이 공개됐으면 캘린더 이름)
function detailText(item: SharedEvent): string {
  const time = item.isAllDay ? "종일" : timeRangeLabel(new Date(item.startAt), new Date(item.endAt));
  return [item.isMine ? `${item.nickname} (나)` : item.nickname, item.title, time, item.calendarName && `캘린더: ${item.calendarName}`].filter(Boolean).join(" · ");
}

function SharedBlockView({
  block,
  color,
  onMineClick,
  onMoreClick,
}: {
  block: SharedBlock;
  color: string | null;
  onMineClick: () => void;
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
        onClick={onMoreClick}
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
  // 블록 크기에 맞춰 글자를 줄인다 (실제 시간 기준): 45분↑ 두 줄, 30분↑ 한 줄 "이름 · 시각", 15분↑ 이름만, 더 짧으면 색만
  const content =
    minutes >= 45 ? (
      <>
        <span className="block truncate text-xs font-semibold leading-4">{label}</span>
        {time && <span className="block truncate text-[11px] leading-[15px] opacity-85">{time}</span>}
      </>
    ) : minutes >= 30 ? (
      <span className="block truncate text-xs font-semibold leading-4">
        {label} · {hourText(start)}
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

  return block.mine ? (
    <button type="button" title={detail} aria-label={`${detail}, 내 공유 관리 열기`} onClick={onMineClick} className={cn(className, "hover:brightness-95 focus-visible:outline-2 focus-visible:outline-brand")} style={blockStyle}>
      {content}
    </button>
  ) : (
    <div role="img" title={detail} aria-label={detail} className={className} style={blockStyle}>
      {content}
      {block.items.length > 1 && (
        <span className="absolute right-1 top-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-white px-1 text-[10px] font-bold">{block.items.length}</span>
      )}
    </div>
  );
}

// "+N"과 종일 "+N개"를 눌렀을 때: 색 점, 닉네임, 시간 목록
function SharedListDialog({ title, items, colorOf, onClose }: { title: string; items: SharedEvent[]; colorOf: (tag: string) => string; onClose: () => void }) {
  return (
    <Modal title={title} onClose={onClose} width="sm">
      <ul className="flex flex-col gap-2">
        {items.map((item) => (
          <li key={`${item.id}-${item.startAt}`} className="flex items-center gap-2.5 text-sm">
            <span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: colorOf(item.tag) }} />
            <span className="font-medium">{item.isMine ? (item.title ?? "내 일정") : item.nickname}</span>
            <span className="text-muted">{item.isAllDay ? "종일" : timeRangeLabel(new Date(item.startAt), new Date(item.endAt))}</span>
            {item.calendarName && <span className="truncate text-xs text-muted">{item.calendarName}</span>}
          </li>
        ))}
      </ul>
    </Modal>
  );
}
