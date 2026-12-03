"use client";

import { format, isSameDay } from "date-fns";
import { ko } from "date-fns/locale";
import { useEffectEvent, useLayoutEffect, useMemo, useRef, type MouseEvent, type ReactNode } from "react";
import { cn } from "@/shared/lib/cn";
import { MIN_VISIBLE_MINUTES } from "../lib/layoutDay";

export const HOUR_HEIGHT = 48; // 한 시간 높이(px)
export const LANE_HEIGHT = 22; // 종일 줄 한 줄 높이(px)
export const MIN_BLOCK_HEIGHT = (MIN_VISIBLE_MINUTES / 60) * HOUR_HEIGHT; // 20px

// 벽시계 분 (시각 줄 글자와 맞춘다. 서머타임 날에도 22:00은 "오후 10시" 줄)
export const wallMinutes = (date: Date) => date.getHours() * 60 + date.getMinutes();

type Props = {
  days: Date[]; // 보여 줄 날 (0시)
  now: Date;
  scrollKey: string; // 이 값이 바뀌거나 처음 열 때만 스크롤을 맞춘다 (주·일을 넘길 때는 그대로)
  visibleMinutes?: { start: number; end: number };
  initialScrollMinute?: number; // 처음 보일 시각(분). 없으면 오늘이 보이면 지금 1시간 전, 아니면 오전 8시
  onDayClick?: (day: Date) => void; // 날짜 숫자 → 그날 일 보기 (없거나 흐린 날이면 숫자만)
  dimDay?: (day: Date) => boolean; // 흐리게 그릴 날 (예: 조율 기간 밖)
  // 종일 줄
  allDayLanes: number; // 막대 줄 수
  allDayHasMore: boolean; // "+N개" 버튼 줄(18px)을 더할지
  renderAllDay: () => ReactNode; // 막대 (종일 줄 안에 absolute로 그린다)
  renderAllDayCell?: (index: number) => ReactNode; // 그날 칸 안 (예: "+N개" 버튼. 칸 클릭으로 번지지 않게 stopPropagation)
  onAllDayClick?: (day: Date) => void;
  // 시간 격자
  renderDay: (index: number) => ReactNode; // 그날 열 안의 블록 (열은 relative)
  onColumnClick?: (day: Date, minute: number) => void; // 빈 칸 클릭 (30분 단위로 내린 분)
  // 보이는 날이 바뀌면 날짜 열을 부드럽게 바꾼다: 앞뒤 이동은 그쪽에서 밀려 들어오고, 날 수가 바뀌면(주↔일) 흐렸다 나타난다
  slideOnChange?: boolean;
};

const SLIDE_PX = 40;
const SLIDE_OPTIONS: KeyframeAnimationOptions = { duration: 220, easing: "cubic-bezier(0.2, 0, 0, 1)" };

// 옮긴 만큼 반대쪽을 잘라서 원래 열 자리 밖(왼쪽 시각 줄 위)에는 그리지 않는다
function slideFrames(direction: 1 | -1): Keyframe[] {
  const clip = direction > 0 ? `inset(0 ${SLIDE_PX}px 0 0)` : `inset(0 0 0 ${SLIDE_PX}px)`;
  return [
    { opacity: 0, transform: `translateX(${direction * SLIDE_PX}px)`, clipPath: clip },
    { opacity: 1, transform: "none", clipPath: "inset(0)" },
  ];
}
const FADE_FRAMES: Keyframe[] = [{ opacity: 0 }, { opacity: 1 }];

// 주·일 시간 격자 뼈대: 날짜 머리, 종일 줄, 0~24시 시간 줄, 지금 선, 처음 스크롤 위치
// 무엇을 그릴지(일정·공유 일정)와 조회는 쓰는 쪽이 정한다 (메인 달력 TimeGridView, 조율방 달력)
export function TimeGrid({
  days,
  now,
  scrollKey,
  initialScrollMinute,
  visibleMinutes,
  onDayClick,
  dimDay,
  allDayLanes,
  allDayHasMore,
  renderAllDay,
  renderAllDayCell,
  onAllDayClick,
  renderDay,
  onColumnClick,
  slideOnChange = false,
}: Props) {
  const scrollRef = useRef<HTMLDivElement>(null);
  const dayCount = days.length;
  const startMinute = visibleMinutes?.start ?? 0;
  const endMinute = visibleMinutes?.end ?? 1440;
  const firstKey = days[0].getTime();

  // 날짜 열 세 곳(머리·종일 줄·시간 격자)을 같이 움직인다. 시각 줄은 그대로 둔다
  const headerColumns = useRef<HTMLDivElement>(null);
  const allDayColumns = useRef<HTMLDivElement>(null);
  const timeColumns = useRef<HTMLDivElement>(null);
  const shown = useRef({ first: firstKey, count: dayCount });
  useLayoutEffect(() => {
    const before = shown.current;
    shown.current = { first: firstKey, count: dayCount };
    if (!slideOnChange || (before.first === firstKey && before.count === dayCount)) return;
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const frames = before.count === dayCount ? slideFrames(firstKey > before.first ? 1 : -1) : FADE_FRAMES;
    for (const element of [headerColumns.current, allDayColumns.current, timeColumns.current]) element?.animate(frames, SLIDE_OPTIONS);
  }, [firstKey, dayCount, slideOnChange]);

  const scrollToStart = useEffectEvent(() => {
    const container = scrollRef.current;
    if (!container) return;
    const hasToday = days.some((day) => isSameDay(day, now));
    const minute = initialScrollMinute ?? (hasToday ? Math.max(wallMinutes(now) - 60, 0) : 8 * 60);
    container.scrollTop = (Math.max(0, minute - startMinute) / 60) * HOUR_HEIGHT;
  });
  useLayoutEffect(() => scrollToStart(), [scrollKey, startMinute, endMinute]);

  function handleColumnClick(event: MouseEvent<HTMLDivElement>, day: Date) {
    if (!onColumnClick) return;
    const rect = event.currentTarget.getBoundingClientRect();
    const minute = Math.min(Math.max(Math.floor(((event.clientY - rect.top) / HOUR_HEIGHT) * 2) * 30, 0), 23 * 60 + 30);
    onColumnClick(day, minute);
  }

  const offsetLabel = useMemo(() => {
    const part = new Intl.DateTimeFormat("ko", { timeZoneName: "shortOffset" }).formatToParts(new Date(firstKey)).find((item) => item.type === "timeZoneName");
    return part?.value ?? "";
  }, [firstKey]);
  const allDayHeight = Math.max(allDayLanes, 1) * LANE_HEIGHT + (allDayHasMore ? 18 : 0) + 6;
  const columns = { gridTemplateColumns: `repeat(${dayCount}, minmax(0, 1fr))` };

  return (
    <div className="flex min-h-0 flex-1 flex-col">
      {/* 날짜 머리 */}
      {/* 머리·종일 줄도 스크롤 막대 자리를 비워 둔다 (막대가 자리를 차지하는 OS에서 열이 어긋나지 않게) */}
      {/* 가로도 숨긴다: 열이 옆에서 밀려 들어오는 동안 가로 스크롤 막대가 잠깐 생기지 않게 */}
      <div className="flex overflow-hidden pr-3 [scrollbar-gutter:stable]">
        <div className="w-16 shrink-0" />
        <div ref={headerColumns} className="grid flex-1" style={columns}>
          {days.map((day) => {
            const isToday = isSameDay(day, now);
            const weekday = day.getDay();
            const dim = dimDay?.(day) ?? false;
            const number = format(day, "d");
            return (
              <div key={day.toISOString()} className={cn("flex flex-col items-center gap-1 pb-2.5 pt-1", dim && "opacity-40")}>
                <span className={cn("text-xs font-medium", weekday === 0 ? "text-red-500" : weekday === 6 ? "text-blue-500" : "text-muted")}>
                  {format(day, "EEE", { locale: ko })}
                </span>
                {onDayClick && !dim ? (
                  <button
                    type="button"
                    onClick={() => onDayClick(day)}
                    aria-label={`${format(day, "M월 d일")} 일 보기`}
                    className={cn(
                      "flex h-10 w-10 items-center justify-center rounded-full text-xl font-medium focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-brand",
                      isToday ? "bg-brand font-semibold text-white hover:bg-brand-hover" : "hover:bg-zinc-100",
                    )}
                  >
                    {number}
                  </button>
                ) : (
                  <span className={cn("flex h-10 w-10 items-center justify-center rounded-full text-xl font-medium", isToday && "bg-brand font-semibold text-white")}>
                    {number}
                  </span>
                )}
              </div>
            );
          })}
        </div>
      </div>

      {/* 종일 줄 */}
      <div className="flex overflow-hidden border-y border-line pr-3 [scrollbar-gutter:stable]">
        <div className="flex w-16 shrink-0 items-start justify-end pr-2.5 pt-2 text-[11px] text-muted">{offsetLabel}</div>
        <div ref={allDayColumns} className="relative flex-1" style={{ height: allDayHeight }}>
          <div className="absolute inset-0 grid" style={columns}>
            {days.map((day, index) => (
              <div
                key={day.toISOString()}
                onClick={onAllDayClick ? () => onAllDayClick(day) : undefined}
                className={cn(
                  "relative border-l border-line",
                  onAllDayClick && "cursor-pointer hover:bg-brand-soft/30",
                  dimDay?.(day) && "bg-zinc-50",
                )}
              >
                {renderAllDayCell?.(index)}
              </div>
            ))}
          </div>
          {renderAllDay()}
        </div>
      </div>

      {/* 시간 격자 */}
      <div ref={scrollRef} className="min-h-0 flex-1 overflow-y-auto pr-3 [scrollbar-gutter:stable]">
        <div className="relative overflow-clip" style={{ height: (endMinute - startMinute) * HOUR_HEIGHT / 60 }}>
        <div className="absolute inset-x-0 flex" style={{ height: 24 * HOUR_HEIGHT, top: -startMinute * HOUR_HEIGHT / 60 }}>
          <div className="relative w-16 shrink-0">
            {Array.from({ length: 23 }, (_, index) => index + 1).map((hour) => (
              <span key={hour} className={cn("absolute right-2.5 whitespace-nowrap text-[11px] text-muted", hour * 60 === endMinute ? "-translate-y-full" : hour * 60 !== startMinute && "-translate-y-1/2")} style={{ top: hour * HOUR_HEIGHT }}>
                {hour < 12 ? `오전 ${hour}시` : hour === 12 ? "오후 12시" : `오후 ${hour - 12}시`}
              </span>
            ))}
          </div>
          <div ref={timeColumns} className="grid flex-1" style={columns}>
            {days.map((day, index) => {
              const isToday = isSameDay(day, now);
              return (
                <div
                  key={day.toISOString()}
                  onClick={onColumnClick ? (clickEvent) => handleColumnClick(clickEvent, day) : undefined}
                  className={cn(
                    "relative border-l border-line",
                    onColumnClick && "cursor-pointer",
                    isToday && "bg-brand-soft/30",
                    dimDay?.(day) && "bg-zinc-50",
                  )}
                  style={{
                    // 정시 선은 연하게, 30분 선은 더 연하게
                    backgroundImage: `repeating-linear-gradient(to bottom, #eef0f3 0, #eef0f3 1px, transparent 1px, transparent ${HOUR_HEIGHT / 2}px, #f6f7f9 ${HOUR_HEIGHT / 2}px, #f6f7f9 ${HOUR_HEIGHT / 2 + 1}px, transparent ${HOUR_HEIGHT / 2 + 1}px, transparent ${HOUR_HEIGHT}px)`,
                  }}
                >
                  {renderDay(index)}
                  {isToday && (
                    <div className="pointer-events-none absolute inset-x-0 z-10" style={{ top: (wallMinutes(now) / 60) * HOUR_HEIGHT }} aria-hidden>
                      <div className="relative h-0.5 bg-[#e5484d]">
                        <span className="absolute -left-1.5 -top-1 h-2.5 w-2.5 rounded-full bg-[#e5484d]" />
                      </div>
                    </div>
                  )}
                </div>
              );
            })}
          </div>
        </div>
        </div>
      </div>
    </div>
  );
}
