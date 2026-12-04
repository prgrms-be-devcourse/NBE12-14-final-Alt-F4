import { CALENDAR_COLORS, inkOf, tintOf } from "@/features/calendar/color";
import type { CSSProperties } from "react";
import { cn } from "@/shared/lib/cn";

// 첫 화면 오른쪽의 예시 월 달력: 실제 데이터가 아닌 고정 그림 (월 보기와 같은 칸·막대 모양)
// 캘린더마다 색 하나 (실제 달력처럼 캘린더 색으로 구분): 파랑·초록·주황
const [BLUE, , ORANGE, , GREEN] = CALENDAR_COLORS.map((color) => color.value);
const WEEKDAYS = ["일", "월", "화", "수", "목", "금", "토"];
const FIRST_WEEKDAY = 2; // 1일이 화요일인 30일짜리 달
const DAYS_IN_MONTH = 30;
const TODAY = 12;

type Chip = { title: string; color: string; allDay?: boolean };
const EVENTS: Record<number, Chip[]> = {
  2: [{ title: "4팀 스크럼", color: GREEN }],
  4: [{ title: "헬스", color: BLUE }],
  6: [{ title: "스터디", color: GREEN }],
  9: [{ title: "기획 회의", color: GREEN }],
  11: [{ title: "기획서 제출", color: BLUE, allDay: true }],
  12: [{ title: "멘토링", color: ORANGE }, { title: "헬스", color: BLUE }],
  13: [{ title: "스터디", color: GREEN }],
  15: [{ title: "모의 코테", color: ORANGE }],
  18: [{ title: "헬스", color: BLUE }],
  20: [{ title: "중간 발표", color: ORANGE, allDay: true }],
  23: [{ title: "스터디", color: GREEN }],
  25: [{ title: "헬스", color: BLUE }],
  27: [{ title: "치과", color: BLUE }],
  30: [{ title: "스터디", color: GREEN }],
};

export function LandingMonthPreview() {
  // 앞뒤 빈칸까지 5주(35칸)
  const cells = Array.from({ length: 35 }, (_, index) => index - FIRST_WEEKDAY + 1);
  return (
    <div aria-hidden className="relative w-full select-none">
      <div className="overflow-hidden rounded-card bg-white shadow-raised">
        <div className="border-b border-line px-5 py-3.5">
          <span className="text-[15px] font-semibold">이번 달</span>
        </div>
        <div className="grid grid-cols-7 px-2 text-center text-[11px] font-medium text-muted">
          {WEEKDAYS.map((weekday, index) => (
            <div key={weekday} className={cn("py-1.5", index === 0 && "text-red-500", index === 6 && "text-blue-500")}>
              {weekday}
            </div>
          ))}
        </div>
        <div className="grid grid-cols-7 border-t border-line px-2 pb-2">
          {cells.map((day, index) => {
            const inMonth = day >= 1 && day <= DAYS_IN_MONTH;
            const weekday = index % 7;
            return (
              <div key={index} className="flex h-[74px] min-w-0 flex-col gap-[3px] overflow-hidden border-b border-r border-line pt-1">
                <span
                  className={cn(
                    "mx-1.5 flex h-[22px] w-[22px] shrink-0 items-center justify-center rounded-full text-[11.5px] font-medium",
                    day === TODAY ? "bg-brand font-semibold text-white" : !inMonth ? "text-zinc-300" : weekday === 0 ? "text-red-500" : weekday === 6 ? "text-blue-500" : "text-foreground",
                  )}
                >
                  {inMonth ? day : day < 1 ? 31 + day : day - DAYS_IN_MONTH}
                </span>
                {inMonth && EVENTS[day]?.map((chip) => <PreviewChip key={chip.title} chip={chip} />)}
              </div>
            );
          })}
        </div>
      </div>
      {/* 일정이 바뀌면 바로 보인다는 걸 알리는 떠 있는 카드 */}
      {/* 좁은 화면에서는 화면 끝에 붙지 않게 안쪽에 둔다 */}
      <div className="absolute -bottom-10 left-3 flex items-center gap-3 rounded-2xl bg-white px-4 py-3 shadow-pop sm:-left-8">
        <span className="h-9 w-1 rounded-full" style={{ backgroundColor: ORANGE }} />
        <span className="flex flex-col">
          <span className="text-[11px] text-muted">부트캠프 12기 · 방금 바뀜</span>
          <span className="text-sm font-semibold">멘토링 오후 2시 → 오후 3시</span>
        </span>
      </div>
    </div>
  );
}

// 종일: 옅은 색 막대 / 시간 일정: 색 점 + 제목 (월 보기와 같은 규칙)
// 좁은 화면(sm 미만): 칸이 46px 남짓이라 점을 빼고 시간 일정도 옅은 색 막대로 그려 제목이 보이게 한다
function PreviewChip({ chip }: { chip: Chip }) {
  if (chip.allDay) {
    return (
      <span className="mx-1 truncate rounded-md px-1.5 text-[10.5px] font-semibold leading-[18px] max-sm:mx-0.5 max-sm:px-1 max-sm:text-[10px]" style={{ backgroundColor: tintOf(chip.color), color: inkOf(chip.color) }}>
        {chip.title}
      </span>
    );
  }
  return (
    <span
      className="mx-1 flex min-w-0 items-center gap-1 px-0.5 text-[10.5px] leading-[18px] max-sm:mx-0.5 max-sm:rounded-md max-sm:bg-(--chip-tint) max-sm:px-1 max-sm:text-[10px] max-sm:text-(--chip-ink)"
      style={{ "--chip-tint": tintOf(chip.color), "--chip-ink": inkOf(chip.color) } as CSSProperties}
    >
      <span className="h-1.5 w-1.5 shrink-0 rounded-full max-sm:hidden" style={{ backgroundColor: chip.color }} />
      <span className="truncate font-medium">{chip.title}</span>
    </span>
  );
}
