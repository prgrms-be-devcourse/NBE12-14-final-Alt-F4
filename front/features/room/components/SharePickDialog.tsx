"use client";

import { keepPreviousData, useQuery } from "@tanstack/react-query";
import { startOfDay } from "date-fns";
import { useMemo, useState } from "react";
import { colorOf } from "@/features/calendar/color";
import { useGroups } from "@/features/calendar/hooks";
import { fetchEvents } from "@/features/event/api";
import { periodText } from "@/features/event/components/EventDialogs";
import type { EventItem } from "@/features/event/types";
import { errorMessage, hasCode } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { PartialShareError, useShareEvents, useSharedEventsInPeriod } from "../hooks";
import { loadedPeriod, roomPeriod, splitRange } from "../period";
import type { RoomDetail } from "../types";
import { ShareWeekPicker } from "./ShareWeekPicker";
import { LoadedPeriodBar } from "./LoadedPeriodBar";

function shareErrorText(error: unknown): string {
  if (hasCode(error, "EVENT_NOT_SHAREABLE")) return "이 방의 확정 일정은 공유할 수 없어요.";
  if (hasCode(error, "EVENT_NOT_FOUND")) return "공유할 수 없는 일정이 있어요.";
  if (hasCode(error, "INVALID_INPUT")) return "한 번에 1~50개까지 공유할 수 있어요.";
  if (hasCode(error, "ROOM_NOT_FOUND")) return "방을 찾을 수 없어요.";
  return errorMessage(error);
}

// "일정 공유하기": 조율 기간의 내 일정을 골라 방에 공유한다 (제목 없이 바쁜 시간만 보인다)
// 이미 공유한 일정은 체크한 채 막아 두고, 새로 체크한 일정만 보낸다. 빼기는 "내 공유 관리"에서 한다
export function SharePickDialog({ room, onClose }: { room: RoomDetail; onClose: () => void }) {
  const period = useMemo(() => roomPeriod(room), [room]);
  // 끝 없는 방은 오늘부터 90일씩 늘려 부른다 (끝 있는 방은 조율 기간 전체)
  const [today] = useState(() => startOfDay(new Date()));
  const [steps, setSteps] = useState(1);
  const range = useMemo(() => loadedPeriod(period, today, steps), [period, today, steps]);
  const startIso = range.start.toISOString();
  const endIso = range.end.toISOString();
  // 조율 기간의 내 일정 (90일씩 나눠 받는다). 메인 달력 기간 키와 섞이지 않게 따로 둔다
  // 서버가 사이드바에서 끈 캘린더, 숨긴 일정·카테고리는 빼고 준다
  const events = useQuery({
    queryKey: ["event", "room-pick", room.id, startIso, endIso],
    queryFn: async () => {
      const parts = splitRange(new Date(startIso), new Date(endIso));
      const pages = await Promise.all(parts.map(({ from, to }) => fetchEvents({ from: from.toISOString(), to: to.toISOString(), timezone: room.timezone })));
      return pages.flat();
    },
    placeholderData: keepPreviousData,
  });
  const groups = useGroups();
  const shares = useSharedEventsInPeriod(room.id, range, true);
  const share = useShareEvents(room.id);
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set());
  const [weekView, setWeekView] = useState(false);
  const [categoryId, setCategoryId] = useState<number | "all">("all");

  const calendars = useMemo(() => (groups.data ?? []).flatMap((group) => group.calendars), [groups.data]);
  // 반복 일정은 회차마다 같은 id라 한 줄로 (첫 회차). 이 방의 확정 일정(공통 캘린더)은 공유할 수 없어 뺀다
  const rows = useMemo(() => {
    const unique = new Map<number, { event: EventItem; repeat: boolean }>();
    for (const event of [...(events.data ?? [])].sort((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt))) {
      if (event.calendarId === room.calendarId) continue;
      const found = unique.get(event.id);
      if (found) found.repeat = true;
      else unique.set(event.id, { event, repeat: event.rrule !== null });
    }
    return [...unique.values()];
  }, [events.data, room.calendarId]);
  const locked = useMemo(() => new Set((shares.data ?? []).filter((item) => item.isMine && item.eventId !== null).map((item) => item.eventId as number)), [shares.data]);
  const categories = useMemo(() => {
    const used = new Set(rows.map((row) => row.event.categoryId));
    return calendars.flatMap((calendar) => calendar.categories).filter((category) => used.has(category.id));
  }, [rows, calendars]);

  const visibleRows = categoryId === "all" ? rows : rows.filter((row) => row.event.categoryId === categoryId);
  const byCalendar = calendars
    .map((calendar) => ({ calendar, rows: visibleRows.filter((row) => row.event.calendarId === calendar.id) }))
    .filter((group) => group.rows.length > 0);
  // 새로 체크한 일정만 (그사이 공유돼 "공유 중"이 된 것은 뺀다)
  const picked = [...selected].filter((id) => !locked.has(id));
  const visibleIds = new Set(visibleRows.map((row) => row.event.id));
  const pickedOutside = picked.filter((id) => !visibleIds.has(id)).length;

  function toggle(ids: number[], on: boolean) {
    setSelected((previous) => {
      const next = new Set(previous);
      for (const id of ids) {
        if (on) next.add(id);
        else next.delete(id);
      }
      return next;
    });
  }

  const loading = events.isPending || groups.isPending || shares.isPending;
  const loadError = events.error ?? groups.error ?? shares.error;
  const partial = share.error instanceof PartialShareError ? share.error : null;
  const shareError = share.isError
    ? partial
      ? `${partial.total}개 중 ${partial.shared}개를 공유했어요. 나머지는 다시 시도해 주세요. (${shareErrorText(partial.cause)})`
      : shareErrorText(share.error)
    : null;

  return (
    <Modal title="일정 공유하기" onClose={onClose} busy={share.isPending}>
      <div className="flex flex-col gap-3">
        <p className="text-sm leading-6 text-zinc-700">
          조율 기간의 내 일정 중 &quot;이 시간엔 안 돼요&quot;를 알릴 일정을 골라요. 다른 참여자에게는 제목 없이 시간만 보여요.
        </p>
        <p className="rounded-xl bg-field px-3 py-2 text-[12.5px] leading-5 text-zinc-600">
          지금 고른 일정만 공유돼요. 새로 만든 일정은 자동으로 공유되지 않아요. 숨기거나 끈 캘린더의 일정은 여기에 나오지 않아요.
        </p>
        {period.end === null && (
          <LoadedPeriodBar start={range.start} end={range.end} busy={events.isFetching || shares.isFetching} onMore={() => setSteps((value) => value + 1)} />
        )}

        <div role="group" aria-label="일정 선택 방식" className="flex gap-2">
          <Button size="sm" variant="secondary" aria-pressed={!weekView} onClick={() => setWeekView(false)}>목록</Button>
          <Button size="sm" variant="secondary" aria-pressed={weekView} onClick={() => setWeekView(true)}>내 달력에서 고르기</Button>
        </div>
        {loading ? (
          <Spinner />
        ) : loadError ? (
          <p role="alert" className="text-sm text-red-600">
            {errorMessage(loadError)}
          </p>
        ) : weekView ? (
          <ShareWeekPicker events={events.data ?? []} range={range} calendarId={room.calendarId} selected={selected} locked={locked}
            busy={share.isPending} onToggle={id => toggle([id], !selected.has(id))} />
        ) : rows.length === 0 ? (
          <p className="py-6 text-center text-sm text-muted">조율 기간에 공유할 수 있는 내 일정이 없어요.</p>
        ) : (
          <>
            {categories.length > 0 && (
              <div role="group" aria-label="카테고리" className="flex flex-wrap gap-1.5">
                <CategoryChip label="모든 카테고리" pressed={categoryId === "all"} onClick={() => setCategoryId("all")} />
                {categories.map((category) => (
                  <CategoryChip
                    key={category.id}
                    label={category.name}
                    color={colorOf(category.color)}
                    pressed={categoryId === category.id}
                    onClick={() => setCategoryId(category.id)}
                  />
                ))}
              </div>
            )}
            <div className="-mx-1 max-h-[46vh] overflow-y-auto px-1">
              {byCalendar.map(({ calendar, rows: calendarRows }) => {
                const selectable = calendarRows.filter((row) => !locked.has(row.event.id)).map((row) => row.event.id);
                const allOn = selectable.length > 0 && selectable.every((id) => selected.has(id));
                return (
                  <section key={calendar.id} className="border-b border-line py-2 last:border-b-0">
                    <label className="flex h-8 items-center gap-2.5 text-[13px] font-semibold text-zinc-700">
                      <input
                        type="checkbox"
                        checked={allOn}
                        disabled={selectable.length === 0}
                        onChange={(event) => toggle(selectable, event.target.checked)}
                        className="h-4 w-4 accent-brand"
                      />
                      <span aria-hidden className="h-2.5 w-2.5 rounded-[3px]" style={{ backgroundColor: colorOf(calendar.color) }} />
                      {calendar.name} 일정 전부 선택
                      <span className="ml-auto font-medium text-muted">{calendarRows.length}개</span>
                    </label>
                    <ul>
                      {calendarRows.map(({ event, repeat }) => {
                        const isLocked = locked.has(event.id);
                        return (
                          <li key={event.id}>
                            <label className={cn("flex min-h-11 items-center gap-2.5 pl-6 text-sm", isLocked && "text-muted")}>
                              <input
                                type="checkbox"
                                checked={isLocked || selected.has(event.id)}
                                disabled={isLocked || share.isPending}
                                onChange={(changeEvent) => toggle([event.id], changeEvent.target.checked)}
                                className="h-4 w-4 accent-brand"
                              />
                              <span className="flex min-w-0 flex-1 flex-col">
                                <span className="truncate font-medium">{event.title}</span>
                                <span className="text-xs text-muted">{periodText(event)}</span>
                              </span>
                              {isLocked ? (
                                <span className="shrink-0 rounded-full bg-zinc-100 px-2 text-[11px] font-semibold leading-5 text-zinc-600">공유 중</span>
                              ) : (
                                repeat && <span className="shrink-0 rounded-full bg-brand-soft px-2 text-[11px] font-semibold leading-5 text-brand-ink">모든 회차가 공유돼요</span>
                              )}
                            </label>
                          </li>
                        );
                      })}
                    </ul>
                  </section>
                );
              })}
              {byCalendar.length === 0 && <p className="py-6 text-center text-sm text-muted">이 카테고리의 일정이 없어요.</p>}
            </div>
          </>
        )}

        {shareError && (
          <p role="alert" className="text-sm text-red-600">
            {shareError}
          </p>
        )}
        <div className="flex items-center gap-2 border-t border-line pt-3">
          <span className="text-[13px] text-zinc-600">
            새로 고른 일정 <b className="text-foreground">{picked.length}개</b>
            {/* 카테고리로 거르기 전에 고른 일정도 함께 공유된다: 화면에 안 보이는 개수를 알린다 */}
            {pickedOutside > 0 && ` (다른 카테고리 ${pickedOutside}개 포함)`}
          </span>
          <div className="flex-1" />
          <Button variant="ghost" onClick={onClose} disabled={share.isPending}>
            취소
          </Button>
          <Button disabled={picked.length === 0 || share.isPending} onClick={() => share.mutate(picked, { onSuccess: onClose })}>
            {share.isPending ? "공유하는 중…" : `${picked.length}개 공유`}
          </Button>
        </div>
      </div>
    </Modal>
  );
}

function CategoryChip({ label, color, pressed, onClick }: { label: string; color?: string; pressed: boolean; onClick: () => void }) {
  return (
    <button
      type="button"
      aria-pressed={pressed}
      onClick={onClick}
      className={cn(
        "flex h-7 items-center gap-1.5 rounded-full border px-3 text-[12.5px] outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
        pressed ? "border-transparent bg-brand-soft font-semibold text-brand-ink" : "border-line-strong bg-white text-zinc-700",
      )}
    >
      {color && <span aria-hidden className="h-2 w-2 rounded-full" style={{ backgroundColor: color }} />}
      {label}
    </button>
  );
}
