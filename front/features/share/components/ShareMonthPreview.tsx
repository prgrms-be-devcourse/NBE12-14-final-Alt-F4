"use client";

import { addDays, addMonths, format, isSameDay, isSameMonth, startOfMonth } from "date-fns";
import { ko } from "date-fns/locale";
import { ChevronLeft, ChevronRight } from "lucide-react";
import { useMemo, useState, type CSSProperties } from "react";
import { inkOf, tintOf } from "@/features/calendar/color";
import { periodText, Row } from "@/features/event/components/EventDialogs";
import { useNow } from "@/features/event/components/useNow";
import { eventDays } from "@/features/event/lib/eventDays";
import { layoutWeeks, spansDays, visiblePieces } from "@/features/event/lib/monthLanes";
import { monthGrid, WEEKDAYS } from "@/features/event/lib/monthGrid";
import { hourText, timeRangeLabel } from "@/features/event/lib/timeText";
import { errorMessage, hasCode } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { browserTimeZone } from "@/shared/lib/date";
import { Button } from "@/shared/ui/Button";
import { IconButton } from "@/shared/ui/IconButton";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { useFloatingTooltip, type FloatingTooltip } from "@/shared/ui/useFloatingTooltip";
import { useSharePreview } from "../hooks";
import type { SharePreviewEvent } from "../types";

// 한 칸에 4줄까지. 넘치는 날은 3줄 + "+N개 더"
const MAX_LINES = 4;
// 카테고리가 없거나 카테고리에 색이 없는 일정 (colorOf(null)은 파랑이라 직접 정한다)
const NO_CATEGORY_COLOR = "#a1a1aa";

type DayItem = { event: SharePreviewEvent; color: string };

const eventKey = (event: SharePreviewEvent) => `${event.id}:${event.occurrenceStart}`;

// 종일 먼저, 그다음 시작 시각, 같으면 긴 일정 먼저 (메인 월간 보기와 같은 순서)
function compare(a: SharePreviewEvent, b: SharePreviewEvent): number {
  if (a.isAllDay !== b.isAllDay) return a.isAllDay ? -1 : 1;
  return Date.parse(a.startAt) - Date.parse(b.startAt) || Date.parse(b.endAt) - Date.parse(a.endAt) || a.id.localeCompare(b.id);
}

function weekdayColor(day: Date): string | null {
  if (day.getDay() === 0) return "text-red-500";
  if (day.getDay() === 6) return "text-blue-500";
  return null;
}

// 공유 상세의 월간 미리보기 (읽기 전용). 메인 MonthView는 내 일정 조회가 붙어 있어 따로 그린다
// 일정을 누르면 상세 창 (미리보기 API가 주는 시간·캘린더·카테고리만. 장소·설명은 구독해야 보인다)
export function ShareMonthPreview({ shareId, calendarId, calendarName }: { shareId: string; calendarId: string; calendarName: string }) {
  const now = useNow();
  const [month, setMonth] = useState(() => startOfMonth(new Date()));
  const [timezone] = useState(browserTimeZone);
  const [moreDay, setMoreDay] = useState<Date | null>(null);
  const [selected, setSelected] = useState<SharePreviewEvent | null>(null);
  const { days, from, to } = useMemo(() => monthGrid(month), [month]);
  const preview = useSharePreview({ shareId, calendarId, from, to, timezone });
  // 일정에 마우스를 올리면 뜨는 말풍선 (날짜 칸이 넘친 일정을 잘라내서 화면 기준으로 띄운다)
  const { tooltip, bubble } = useFloatingTooltip();

  // 주마다 줄 배치(이어진 막대)와 날짜별 일정("+N개 더" 창)을 한 번에 만든다 (칸마다 전체 일정을 다시 거르지 않게)
  const { weeks, byDay } = useMemo(() => {
    const colorById = new Map((preview.data?.categories ?? []).map((category) => [category.id, category.color]));
    const map = new Map<string, DayItem[]>();
    const items = [...(preview.data?.events ?? [])].sort(compare).map((event) => {
      const color = (event.categoryId !== null && colorById.get(event.categoryId)) || NO_CATEGORY_COLOR;
      return { item: { event, color }, ...eventDays(event) };
    });
    for (const { item, first, last } of items) {
      for (let day = first < from ? from : first; day <= last && day < to; day = addDays(day, 1)) {
        const key = day.toDateString();
        map.set(key, [...(map.get(key) ?? []), item]);
      }
    }
    const weekStarts = Array.from({ length: 6 }, (_, index) => days[index * 7]);
    return { weeks: layoutWeeks(weekStarts, items), byDay: map };
  }, [preview.data, from, to, days]);

  const selectedCategory = selected?.categoryId != null ? preview.data?.categories.find((category) => category.id === selected.categoryId) : undefined;

  return (
    <section aria-label="월간 미리보기" className="flex min-w-0 flex-col overflow-hidden rounded-card bg-white shadow-card">
      <header className="flex items-center gap-1 px-4 pb-2 pt-3.5 sm:pl-5">
        <h2 className="mr-2 text-lg font-semibold">{format(month, "yyyy년 M월")}</h2>
        <IconButton label="이전 달" size="sm" onClick={() => setMonth((previous) => addMonths(previous, -1))}>
          <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
        </IconButton>
        <IconButton label="다음 달" size="sm" onClick={() => setMonth((previous) => addMonths(previous, 1))}>
          <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
        </IconButton>
        {preview.isFetching && (
          <span className="ml-2">
            <Spinner />
          </span>
        )}
        <span className="ml-auto text-xs text-muted">미리보기 · 읽기 전용</span>
      </header>
      {preview.isError && (
        <div role="alert" className="flex items-center gap-3 border-y border-red-200 bg-red-50 px-4 py-2 text-sm text-red-700">
          <span>{hasCode(preview.error, "SHARE_NOT_FOUND") ? "이 캘린더는 더 이상 공유되지 않아요." : errorMessage(preview.error)}</span>
          <Button variant="secondary" size="sm" onClick={() => void preview.refetch()}>
            다시 시도
          </Button>
        </div>
      )}
      <div className="grid grid-cols-7 px-2 text-center text-xs font-medium text-muted">
        {WEEKDAYS.map((weekday, index) => (
          <div key={weekday} className={cn("py-1.5", index === 0 && "text-red-500", index === 6 && "text-blue-500")}>
            {weekday}
          </div>
        ))}
      </div>
      {/* 일정이 많은 주는 줄이 늘어난다 (읽기 전용이라 화면 높이에 맞출 필요가 없다). 여러 날 일정은 이어진 막대 하나 (메인 월간 보기와 같음) */}
      <div className="flex flex-col border-t border-line px-2 pb-2">
        {weeks.map((week) => {
          const { pieces, hidden, moreRow, rows } = visiblePieces(week, MAX_LINES);
          const weekDays = Array.from({ length: 7 }, (_, index) => addDays(week.start, index));
          return (
            // 막대 층이 칸 위에 떠 있어서 높이를 직접 준다: 날짜 줄 35 + 줄마다 25 + 아래 여백 5
            <div key={week.start.toISOString()} className="relative grid grid-cols-7" style={{ minHeight: Math.max(96, 35 + rows * 25 + 5) }}>
              {weekDays.map((day) => {
                const inMonth = isSameMonth(day, month);
                const isToday = isSameDay(day, now);
                return (
                  <div key={day.toISOString()} className="min-w-0 border-b border-r border-line pb-1 pt-1.5">
                    <span
                      className={cn(
                        "mx-2 flex h-[26px] w-[26px] shrink-0 items-center justify-center rounded-full text-[12.5px] font-medium",
                        isToday ? "bg-brand font-semibold text-white" : inMonth ? (weekdayColor(day) ?? "text-foreground") : "text-zinc-400",
                      )}
                    >
                      {format(day, "d")}
                    </span>
                  </div>
                );
              })}
              <div className="pointer-events-none absolute inset-x-0 top-[35px] grid auto-rows-[22px] grid-cols-7 gap-y-[3px]">
                {pieces.map((piece) => (
                  <PreviewChip
                    key={`${eventKey(piece.item.event)}:${piece.start}`}
                    item={piece.item}
                    bar={piece.item.event.isAllDay || spansDays(piece)}
                    showTime={!piece.item.event.isAllDay && isSameDay(piece.first, addDays(week.start, piece.start))}
                    joinLeft={piece.joinLeft}
                    joinRight={piece.joinRight}
                    style={{ gridColumn: `${piece.start + 1} / ${piece.end + 2}`, gridRow: piece.lane + 1 }}
                    tooltip={tooltip}
                    onClick={() => setSelected(piece.item.event)}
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
        <Modal title={format(moreDay, "M월 d일 (EEE)", { locale: ko })} onClose={() => setMoreDay(null)} width="sm">
          <ul className="flex flex-col gap-2">
            {(byDay.get(moreDay.toDateString()) ?? []).map(({ event, color }) => (
              <li key={eventKey(event)}>
                <button
                  type="button"
                  onClick={() => {
                    setMoreDay(null);
                    setSelected(event);
                  }}
                  className="flex w-full items-center gap-2.5 rounded-lg px-2.5 py-2 text-left text-sm hover:bg-zinc-100/70 focus-visible:outline-2 focus-visible:outline-brand"
                >
                  <span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: color }} />
                  <span className="min-w-0 flex-1 truncate font-medium">{event.title}</span>
                  <span className="shrink-0 text-muted">{event.isAllDay ? "종일" : timeRangeLabel(new Date(event.startAt), new Date(event.endAt))}</span>
                </button>
              </li>
            ))}
          </ul>
        </Modal>
      )}
      {selected && (
        <Modal title={selected.title} onClose={() => setSelected(null)}>
          <dl className="flex flex-col gap-2 text-sm">
            <Row label="시간">{periodText(selected)}</Row>
            <Row label="캘린더">{calendarName}</Row>
            {selectedCategory && (
              <Row label="카테고리">
                <span className="inline-flex items-center gap-1.5">
                  <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: selectedCategory.color ?? NO_CATEGORY_COLOR }} />
                  {selectedCategory.name}
                </span>
              </Row>
            )}
          </dl>
        </Modal>
      )}
    </section>
  );
}

// 종일·여러 날 일정: 색을 옅게 깐 막대 (이어지는 쪽 모서리는 편다) / 하루 안의 시간 일정: 색 점 + 시작 시각 + 제목
type ChipProps = {
  item: DayItem;
  bar: boolean;
  showTime: boolean;
  style: CSSProperties; // 막대 층에서의 자리 (grid-column·grid-row)
  joinLeft: boolean;
  joinRight: boolean;
  tooltip: FloatingTooltip;
  onClick: () => void;
};

function PreviewChip({ item, bar, showTime, joinLeft, joinRight, style, tooltip, onClick }: ChipProps) {
  const { event, color } = item;
  const time = showTime ? hourText(new Date(event.startAt)) : null;
  const tipText = event.isAllDay ? event.title : `${timeRangeLabel(new Date(event.startAt), new Date(event.endAt))} ${event.title}`;
  return (
    <button
      type="button"
      onClick={onClick}
      onPointerEnter={(pointer) => {
        if (pointer.pointerType === "mouse") tooltip.show(pointer.currentTarget, tipText);
      }}
      onPointerLeave={tooltip.hide}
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
      {/* 칸이 좁으면 시각을 숨기고 제목을 보인다 (시각은 마우스 올림 글에도 있다) */}
      {time && <span className={cn("hidden shrink-0 xl:inline", bar ? "font-medium" : "text-muted")}>{time}</span>}
      <span className={cn("truncate", !bar && "font-medium text-foreground")}>{event.title}</span>
    </button>
  );
}
