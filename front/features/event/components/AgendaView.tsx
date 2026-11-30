"use client";

import { keepPreviousData, useInfiniteQuery } from "@tanstack/react-query";
import { addDays, format, isSameDay, startOfDay } from "date-fns";
import { ko } from "date-fns/locale";
import { Fragment, useEffect, useLayoutEffect, useMemo, useRef } from "react";
import { colorOf } from "@/features/calendar/color";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { browserTimeZone } from "@/shared/lib/date";
import { Button } from "@/shared/ui/Button";
import { Spinner } from "@/shared/ui/Spinner";
import { fetchEvents } from "../api";
import { eventQueryKeys } from "../hooks";
import { compareEvents, eventDays, occurrenceKey } from "../lib/eventDays";
import { hourText, timeRangeLabel } from "../lib/timeText";
import { AGENDA_AUTO_DAYS, AGENDA_PAGE_DAYS } from "../lib/viewRange";
import type { EventItem } from "../types";

type Props = {
  start: Date; // 목록 시작 날짜
  now: Date;
  colorByCalendar: ReadonlyMap<number, string | null>;
  hiddenCalendarIds: ReadonlySet<number>;
  onEventClick: (event: EventItem) => void;
  onLoadedRangeChange?: (range: { from: number; end: number } | null) => void; // 받은 범위 (툴바 제목용)
};

type Row = { event: EventItem; time: string; part: string };

// 일정(목록) 보기: 고른 날짜부터 아래로 끝없이 90일씩 이어 받는다 (구글 캘린더 방식)
// - 시작 + 360일까지는 목록 끝이 화면에 보이면 저절로 이어 받는다 (일정이 적어 화면이 안 차도 360일까지 채운다)
// - 그 뒤로는 사용자가 아래로 스크롤해 맨 아래 가까이 왔을 때만 받는다 (빈 기간이 이어져도 요청이 끝없이 나가지 않게). 더 내릴 수 없으면 "더 보기"
// 백엔드는 기간과 겹치는 일정을 모두 줘서, 경계를 걸친 일정이 두 페이지에 다 온다 → occurrenceKey로 중복을 뺀다
export function AgendaView({ start, now, colorByCalendar, hiddenCalendarIds, onEventClick, onLoadedRangeChange }: Props) {
  const from = startOfDay(start);
  const query = useInfiniteQuery({
    queryKey: [...eventQueryKeys.all, "agenda", from.toISOString()],
    initialPageParam: from.toISOString(),
    queryFn: async ({ pageParam }) => {
      const pageFrom = new Date(pageParam);
      const pageTo = addDays(pageFrom, AGENDA_PAGE_DAYS);
      const events = await fetchEvents({ from: pageFrom.toISOString(), to: pageTo.toISOString(), timezone: browserTimeZone() });
      return { events, to: pageTo.toISOString() };
    },
    getNextPageParam: (last) => last.to,
    placeholderData: keepPreviousData,
  });

  const fromKey = from.getTime();
  const pages = query.data?.pages;
  const loadedEnd = pages?.length ? new Date(pages[pages.length - 1].to) : from;
  const loadedEndKey = loadedEnd.getTime();
  // 받은 끝이 시작 + 360일 전이면 화면이 안 차도 알아서 채운다
  const autoUntilKey = addDays(from, AGENDA_AUTO_DAYS).getTime();
  const filling = loadedEndKey < autoUntilKey;

  // 어떤 요청이든 진행 중이면 쉰다: fetchNextPage는 진행 중인 다시 받기(실시간 신호·수정 뒤 전체 다시 받기)를 취소하고 옛 데이터 뒤에 붙이기 때문이다
  // 자동으로 받을 때는 cancelRefetch: false로 부른다 (진행 중인 요청이 있으면 취소하지 않고 그 요청을 기다린다. 두 번째 안전장치)
  // 실패하면 멈추고 "다시 시도"를 기다린다
  const scrollRef = useRef<HTMLDivElement>(null);
  const sentinelRef = useRef<HTMLDivElement>(null);
  const { hasNextPage, isFetching, isError, isPending, fetchNextPage } = query;

  // 360일까지: 목록 끝 표시가 화면(스크롤 상자) 가까이 오면 다음 페이지를 받는다
  // 받은 뒤 다시 관찰을 시작하므로, 일정이 적어 화면이 안 채워지면 360일까지 차례로 이어 받는다
  // isPending: 스크롤 상자는 첫 로딩이 끝나야 생기므로, 그때 다시 돌아 관찰을 시작한다
  useEffect(() => {
    const root = scrollRef.current;
    const sentinel = sentinelRef.current;
    if (!root || !sentinel || !filling || !hasNextPage || isFetching || isError) return;
    const observer = new IntersectionObserver(
      (entries) => {
        if (entries.some((entry) => entry.isIntersecting)) void fetchNextPage({ cancelRefetch: false });
      },
      { root, rootMargin: "0px 0px 400px 0px" },
    );
    observer.observe(sentinel);
    return () => observer.disconnect();
  }, [filling, hasNextPage, isFetching, isError, isPending, fetchNextPage]);

  // 360일 뒤로는(그 전에도) 아래로 스크롤해 맨 아래 가까이(남은 높이 400px 이하) 왔을 때만 받는다
  // 위치가 직전보다 커졌을 때(아래로 내림)만 본다: 목록이 늘어나는 것만으로는 scroll이 나지 않고,
  // 맨 위로 올리기·내용이 줄어 위치가 당겨지는 것은 위치가 줄어드는 쪽이라 받지 않는다
  useEffect(() => {
    const root = scrollRef.current;
    if (!root) return;
    let lastTop = root.scrollTop;
    const onScroll = () => {
      const top = root.scrollTop;
      const down = top > lastTop;
      lastTop = top;
      if (down && root.scrollHeight - top - root.clientHeight <= 400 && hasNextPage && !isFetching && !isError) void fetchNextPage({ cancelRefetch: false });
    };
    root.addEventListener("scroll", onScroll, { passive: true });
    return () => root.removeEventListener("scroll", onScroll);
  }, [hasNextPage, isFetching, isError, isPending, fetchNextPage]);

  // 받은 범위를 화면(툴바 제목)에 알린다. 진짜 데이터일 때만 (이전 데이터를 잠깐 보여 주는 중이면 알리지 않는다)
  // useLayoutEffect: 캐시된 데이터로 다시 열 때 받기 전 제목이 한 번 그려졌다 바뀌는 깜빡임을 막는다
  const loadedFromKey = query.data && !query.isPlaceholderData ? Date.parse(query.data.pageParams[0] as string) : null;
  useLayoutEffect(() => {
    if (loadedFromKey === null) return;
    onLoadedRangeChange?.({ from: loadedFromKey, end: loadedEndKey });
    return () => onLoadedRangeChange?.(null);
  }, [loadedFromKey, loadedEndKey, onLoadedRangeChange]);

  // 시작 날짜가 바뀌면(‹ ›·날짜 고르기) 목록 맨 위부터 보인다 (스크롤 상자를 그대로 써서 이전 위치가 남는다)
  // useLayoutEffect: 이미 받아 둔 날짜로 옮길 때 예전 위치로 한 번 그려졌다 올라가는 깜빡임을 막는다
  useLayoutEffect(() => {
    scrollRef.current?.scrollTo({ top: 0 });
  }, [fromKey]);

  // 날짜별 줄: [시작 날, 지금까지 받은 끝) 안의 날만 (시작 날보다 앞선 날·아직 안 받은 날은 그리지 않는다)
  const groups = useMemo(() => {
    const unique = new Map<string, EventItem>();
    for (const page of pages ?? []) for (const event of page.events) unique.set(occurrenceKey(event), event);
    const byDay = new Map<number, Row[]>();
    const sorted = [...unique.values()].filter((event) => !hiddenCalendarIds.has(event.calendarId)).sort(compareEvents);
    for (const event of sorted) {
      const { first, last } = eventDays(event);
      const total = Math.round((last.getTime() - first.getTime()) / 86_400_000) + 1;
      for (let day = first, index = 1; day <= last; day = addDays(day, 1), index += 1) {
        if (day.getTime() < fromKey || day.getTime() >= loadedEndKey) continue;
        const rows = byDay.get(day.getTime()) ?? [];
        rows.push({ event, time: timeText(event, day, first, last), part: total > 1 ? ` (${index}/${total}일)` : "" });
        byDay.set(day.getTime(), rows);
      }
    }
    return byDay;
  }, [pages, hiddenCalendarIds, fromKey, loadedEndKey]);

  // 오늘이 목록 기간에 있으면 일정이 없어도 오늘 줄을 보인다 (지금 시각 선)
  const todayKey = startOfDay(now).getTime();
  const showToday = todayKey >= fromKey && todayKey < loadedEndKey;
  const dayKeys = [...new Set([...groups.keys(), ...(showToday ? [todayKey] : [])])].sort((a, b) => a - b);
  // 받은 기간에 일정이 하나도 없으면 오늘 줄이 있어도 알린다. 앞으로 계속 없는 것처럼 읽히지 않게 받은 끝 날짜를 쓴다
  const lastLoadedDay = addDays(loadedEnd, -1);
  const lastLoadedText = format(lastLoadedDay, lastLoadedDay.getFullYear() === now.getFullYear() ? "M월 d일" : "yyyy년 M월 d일");
  const emptyText = `${lastLoadedText}까지 일정이 없어요.`;

  // "다시 시도": 다음 기간을 받다 실패했으면 그 기간만, 아니면 받아 둔 기간을 전부 다시 받는다
  // 요청 중에는 막는다 (다시 받는 중에도 오류 상태가 남아 버튼이 보이므로, 두 번 눌러 취소·재시작되지 않게)
  const retry = () => void (query.isFetchNextPageError ? query.fetchNextPage() : query.refetch());

  if (query.isPending) return <Spinner fullScreen />;

  return (
    <div ref={scrollRef} className="min-h-0 flex-1 overflow-y-auto">
      {query.isError && (
        <div role="alert" className="flex items-center gap-3 border-b border-red-200 bg-red-50 px-4 py-2 text-sm text-red-700">
          <span>{errorMessage(query.error)}</span>
          <Button variant="secondary" onClick={retry} disabled={query.isFetching} className="py-1">
            다시 시도
          </Button>
        </div>
      )}
      <ul>
        {dayKeys.map((key) => {
          const day = new Date(key);
          const rows = groups.get(key) ?? [];
          const isToday = isSameDay(day, now);
          // 지금 시각 선의 위치: 종일과 지금보다 먼저 시작한 일정 다음
          const lineIndex = isToday ? rows.filter((row) => row.event.isAllDay || new Date(row.event.startAt) <= now).length : -1;
          return (
            <li key={key} className="flex gap-4 border-b border-line px-6 py-2.5">
              <div className="flex w-24 shrink-0 items-center gap-2 self-start pt-1">
                <span className={cn("flex h-8 w-8 items-center justify-center rounded-full text-lg font-medium", isToday && "bg-brand font-semibold text-white")}>
                  {format(day, "d")}
                </span>
                <span className={cn("text-xs", isToday ? "font-semibold text-brand-ink" : "text-muted")}>{format(day, "M월, EEE", { locale: ko })}</span>
              </div>
              <div className="flex min-w-0 flex-1 flex-col">
                {rows.map((row, index) => (
                  <Fragment key={occurrenceKey(row.event)}>
                    {index === lineIndex && <NowLine />}
                    <button
                      type="button"
                      onClick={() => onEventClick(row.event)}
                      className="flex items-center gap-3 rounded-lg px-2.5 py-2 text-left text-sm hover:bg-zinc-100/70 focus-visible:outline-2 focus-visible:outline-brand"
                    >
                      <span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: colorOf(colorByCalendar.get(row.event.calendarId)) }} />
                      <span className="w-40 shrink-0 text-muted">{row.time}</span>
                      <span className="min-w-0 truncate font-medium">
                        {row.event.title}
                        {row.part && <span className="text-zinc-400">{row.part}</span>}
                      </span>
                    </button>
                  </Fragment>
                ))}
                {lineIndex === rows.length && <NowLine />}
              </div>
            </li>
          );
        })}
      </ul>
      {/* 조회가 실패했으면 일정이 없다고 하지 않는다 (위 오류 띠만) */}
      {/* 이전 날짜의 데이터를 잠깐 보여 주는 중에는 옛 끝 날짜로 "일정이 없어요"를 말하지 않는다 */}
      {!query.isError && !query.isPlaceholderData && groups.size === 0 && <p className="px-6 py-10 text-center text-sm text-zinc-500">{emptyText}</p>}
      {/* 맨 아래: 위에서부터 처음 맞는 상태 하나만 (오래 내린 뒤에는 위쪽 오류 띠가 안 보이므로 오류도 여기에 보인다) */}
      <div ref={sentinelRef} className="flex flex-col items-center gap-2 px-6 py-6 text-sm text-zinc-500">
        {query.isFetchNextPageError ? (
          <>
            <p>다음 일정을 불러오지 못했어요.</p>
            <Button variant="secondary" onClick={retry} disabled={query.isFetching}>
              다시 시도
            </Button>
          </>
        ) : query.isError ? (
          // 전체 다시 받기가 실패해도 받아 둔 목록이 있으면 여기서 다시 시도한다 (멀리 내린 뒤에도 빠져나갈 수 있게). 첫 페이지 실패는 위쪽 오류 띠만
          // 다음 기간 실패 뒤 실시간 신호 등으로 다시 받는 중이면 실패 문구 대신 로딩만 보인다 (아직 실패한 게 아니므로)
          query.isFetching ? (
            <Spinner />
          ) : query.data && (
            <>
              <p>일정을 다시 불러오지 못했어요.</p>
              <Button variant="secondary" onClick={retry} disabled={query.isFetching}>
                다시 시도
              </Button>
            </>
          )
        ) : query.isPlaceholderData ? (
          <Spinner />
        ) : query.isFetchingNextPage ? (
          <>
            <Spinner />
            <Button variant="secondary" disabled>
              더 보기
            </Button>
          </>
        ) : (
          <>
            {groups.size > 0 && <p>{lastLoadedText}까지 불러왔어요</p>}
            <Button variant="secondary" onClick={() => void query.fetchNextPage({ cancelRefetch: false })} disabled={query.isFetching}>
              더 보기
            </Button>
          </>
        )}
      </div>
    </div>
  );
}

function NowLine() {
  return (
    <div className="relative my-1 h-0.5 bg-red-500" aria-hidden>
      <span className="absolute -left-1 -top-1 h-2.5 w-2.5 rounded-full bg-red-500" />
    </div>
  );
}

// 줄의 시간 문구: 종일 / 하루짜리 시간 일정 / 여러 날 시간 일정의 첫날·가운데·마지막 날
function timeText(event: EventItem, day: Date, first: Date, last: Date): string {
  if (event.isAllDay) return "종일";
  const start = new Date(event.startAt);
  const end = new Date(event.endAt);
  if (isSameDay(first, last)) return timeRangeLabel(start, end);
  if (isSameDay(day, first)) return `${hourText(start)}~`;
  if (isSameDay(day, last)) return `~${hourText(end)}`;
  return "종일";
}
