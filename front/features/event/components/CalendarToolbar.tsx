"use client";

import { ChevronLeft, ChevronRight, Menu } from "lucide-react";
import { Button } from "@/shared/ui/Button";
import { Dropdown } from "@/shared/ui/Dropdown";
import { IconButton } from "@/shared/ui/IconButton";
import { stepDate, VIEW_KEYS, VIEW_LABELS, VIEWS, viewTitle } from "../lib/viewRange";
import type { CalendarView } from "../types";

type Props = {
  view: CalendarView;
  date: Date;
  today: Date;
  title?: string; // 없으면 보기·날짜로 만든다 (일정 보기는 받은 범위를 받는다)
  shortcutsEnabled: boolean;
  onChange: (view: CalendarView, date: Date) => void;
  onToggleShortcuts: () => void;
  onOpenSidebar: () => void; // 좁은 화면에서 사이드바 서랍 열기
};

const TOGGLE_SHORTCUTS = "TOGGLE_SHORTCUTS";

// ‹ › 이름: 보기마다 한 번에 옮기는 만큼 (일정 목록은 하루씩)
const STEP_LABELS: Record<CalendarView, [previous: string, next: string]> = {
  day: ["전일", "다음 날"],
  week: ["지난주", "다음 주"],
  month: ["이전 달", "다음 달"],
  year: ["이전 연도", "다음 연도"],
  agenda: ["전일", "다음 날"],
};

// 흰 카드 맨 위 한 줄: 오늘, ‹ ›, 제목, 보기 메뉴 (일·주·월·연도·일정 + 단축키 켜기·끄기)
// 새 일정은 사이드바의 "＋ 만들기" 메뉴로 옮겼다
// 좁은 화면(md 미만): 여백·글자를 줄이고, 제목에서 올해 연도를 빼고(2026년 12월 → 12월), 그래도 넘치면 줄임표
// lg 미만: 맨 앞에 ☰(사이드바 서랍)
export function CalendarToolbar({ view, date, today, title, shortcutsEnabled, onChange, onToggleShortcuts, onOpenSidebar }: Props) {
  const hint = (key: string) => (shortcutsEnabled ? ` (${key})` : "");
  const fullTitle = title ?? viewTitle(view, date);
  const shortTitle = fullTitle.replaceAll(`${today.getFullYear()}년 `, "");
  return (
    <div className="flex h-14 shrink-0 items-center gap-1 pl-1.5 pr-2 md:h-16 md:gap-1.5 md:pl-5 md:pr-4">
      <IconButton label="캘린더 목록" onClick={onOpenSidebar} className="lg:hidden">
        <Menu className="h-5 w-5" aria-hidden />
      </IconButton>
      {/* 말풍선에는 단축키를 적지 않는다 (화면 읽기 이름에만 남긴다) */}
      <Button variant="secondary" size="sm" className="h-9 shrink-0 px-3 md:mr-1 md:px-4" aria-label={`오늘${hint("T")}`} onClick={() => onChange(view, today)}>
        오늘
      </Button>
      <IconButton label={`${STEP_LABELS[view][0]}${hint("K")}`} title={STEP_LABELS[view][0]} className="max-md:w-8" onClick={() => onChange(view, stepDate(view, date, -1))}>
        <ChevronLeft className="h-5 w-5" aria-hidden />
      </IconButton>
      <IconButton label={`${STEP_LABELS[view][1]}${hint("J")}`} title={STEP_LABELS[view][1]} className="max-md:w-8" onClick={() => onChange(view, stepDate(view, date, 1))}>
        <ChevronRight className="h-5 w-5" aria-hidden />
      </IconButton>
      <h1 className="ml-1 min-w-0 truncate text-base font-semibold tracking-[-0.01em] md:ml-2 md:text-[22px]">
        <span className="md:hidden">{shortTitle}</span>
        <span className="max-md:hidden">{fullTitle}</span>
      </h1>
      <Dropdown<string>
        label="보기"
        hideLabel
        variant="pill"
        className="ml-auto w-[84px] shrink-0 md:w-24"
        value={view}
        onChange={(value) => (value === TOGGLE_SHORTCUTS ? onToggleShortcuts() : onChange(value as CalendarView, date))}
        options={[
          ...VIEWS.map((option) => ({ value: option, label: VIEW_LABELS[option], trailing: shortcutsEnabled ? VIEW_KEYS[option] : undefined })),
          { type: "separator" as const },
          { value: TOGGLE_SHORTCUTS, label: "키보드 단축키 사용", trailing: shortcutsEnabled ? "켜짐" : "꺼짐" },
        ]}
      />
    </div>
  );
}
