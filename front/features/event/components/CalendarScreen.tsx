"use client";

import { useRouter, useSearchParams } from "next/navigation";
import { startOfDay } from "date-fns";
import { ChevronDown, Plus } from "lucide-react";
import { useCallback, useEffect, useMemo, useState } from "react";
import { CalendarSidebar } from "@/features/calendar/components/CalendarSidebar";
import { CreateCalendarDialog } from "@/features/calendar/components/CreateCalendarDialog";
import { GroupNameDialog } from "@/features/calendar/components/GroupNameDialog";
import { useChangeCalendarDisplay, useGroups } from "@/features/calendar/hooks";
import { cn } from "@/shared/lib/cn";
import { clampEventDate, formatDateParam, parseDateParam } from "@/shared/lib/date";
import { MenuButton, type MenuItem } from "@/shared/ui/MenuButton";
import { agendaTitle, sameVisibleMonths, stepDate, toView, weekDays, type VisibleDays } from "../lib/viewRange";
import { setShortcutsEnabled, useShortcutsEnabled } from "../shortcutsSetting";
import type { CalendarView } from "../types";
import { CalendarToolbar } from "./CalendarToolbar";
import { EventDialogs, type EventDialogState } from "./EventDialogs";
import { SidebarMiniMonth } from "./MiniMonth";
import { AgendaView } from "./AgendaView";
import { MonthView } from "./MonthView";
import { TimeGridView } from "./TimeGridView";
import { useCalendarShortcuts } from "./useCalendarShortcuts";
import { useNow } from "./useNow";
import { YearView } from "./YearView";

// 메인 캘린더 화면: /calendar?view=month&date=2026-11-25
// 보기와 날짜는 URL에 둔다 (새로고침·뒤로 가기·링크 공유가 그대로 된다)
export function CalendarScreen() {
  const router = useRouter();
  const searchParams = useSearchParams();
  // 1분마다·화면이 다시 보일 때 새로 잡는다 (자정이 지나면 오늘이 바뀐다)
  const today = useNow(60_000);
  const view = toView(searchParams.get("view"));
  const date = parseDateParam(searchParams.get("date"), today);
  const [dialog, setDialog] = useState<EventDialogState | null>(null);
  const [creating, setCreating] = useState<"calendar" | "group" | null>(null);
  // lg 미만에서 사이드바를 서랍으로 열었는지 (넓은 화면에서는 사이드바가 늘 보여서 쓰지 않는다)
  const [sidebarOpen, setSidebarOpen] = useState(false);
  const shortcutsEnabled = useShortcutsEnabled();
  // 일정 보기에서 화면에 보이는 첫 줄·끝 줄의 날짜. 제목을 그 달 범위로 그린다 (달이 바뀔 때만 새 값으로 바꾼다)
  const [agendaVisible, setAgendaVisible] = useState<VisibleDays | null>(null);
  const handleAgendaVisible = useCallback(
    (visible: VisibleDays | null) => setAgendaVisible((previous) => (sameVisibleMonths(previous, visible) ? previous : visible)),
    [],
  );

  const groups = useGroups();
  const changeDisplay = useChangeCalendarDisplay();
  const calendars = (groups.data ?? []).flatMap((group) => group.calendars);
  // 끈 캘린더는 서버에 사람별로 저장된다 (다른 기기에도 실시간으로 반영). 일정은 서버가 빼고 주지만, 누른 즉시 화면에서도 뺀다
  // 그룹 목록이 바뀔 때만 새로 만든다 (일정 보기가 받은 범위를 알릴 때마다 새로 만들면, 받아 둔 기간 전체를 다시 계산한다)
  const hiddenCalendarIds = useMemo(
    () => new Set((groups.data ?? []).flatMap((group) => group.calendars).filter((calendar) => !calendar.isVisible).map((calendar) => calendar.id)),
    [groups.data],
  );
  const colorByCalendar = new Map(calendars.map((calendar) => [calendar.id, calendar.color] as const));

  // "만들기 → 일정"과 C: 주소의 날짜(지금 고른 날짜). 연도 보기만 오늘
  const createDay = view === "year" ? today : date;

  // 범위 밖 날짜(2200년 12월 화면의 2201년 1월 칸 등)는 끝 날짜로 옮긴다 (그대로 두면 주소를 읽을 때 오늘로 돌아간다)
  function navigate(nextView: CalendarView, nextDate: Date) {
    router.push(`/calendar?view=${nextView}&date=${formatDateParam(clampEventDate(nextDate))}`);
  }

  function openCreateEvent() {
    if (groups.isSuccess) setDialog({ kind: "create", day: createDay });
  }

  useCalendarShortcuts(shortcutsEnabled, (action) => {
    if (action === "today") navigate(view, today);
    else if (action === "next") navigate(view, stepDate(view, date, 1));
    else if (action === "previous") navigate(view, stepDate(view, date, -1));
    else if (action === "create") openCreateEvent();
    else navigate(action, date);
  });

  function toggleCalendar(calendarId: number) {
    const calendar = calendars.find((item) => item.id === calendarId);
    if (calendar) changeDisplay.mutate({ id: calendarId, isVisible: !calendar.isVisible, color: calendar.myColor });
  }

  // 미니 달력: 지금 보기를 유지한 채 그 날짜로. 연도 보기에서 고르면 그날 일 보기 (서랍으로 열었으면 닫는다)
  function pickDay(day: Date) {
    setSidebarOpen(false);
    navigate(view === "year" ? "day" : view, day);
  }

  useEffect(() => {
    if (!sidebarOpen) return;
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === "Escape") setSidebarOpen(false);
    };
    window.addEventListener("keydown", handleKeyDown);
    return () => window.removeEventListener("keydown", handleKeyDown);
  }, [sidebarOpen]);

  // 사이드바의 "만들기" 버튼과 좁은 화면의 ＋ 버튼이 같이 쓴다
  const createItems: MenuItem[] = [
    { label: "일정", trailing: shortcutsEnabled ? "C" : undefined, onSelect: openCreateEvent },
    { label: "캘린더", onSelect: () => setCreating("calendar") },
    { label: "그룹", onSelect: () => setCreating("group") },
    { type: "separator" },
    { label: "일정 조율방", onSelect: () => router.push("/rooms/new") },
  ];

  const sidebarTop = (
    <div className="flex flex-col gap-5">
      <MenuButton
        label={
          <span className="flex items-center gap-2.5">
            <Plus className="h-[22px] w-[22px] text-brand" strokeWidth={2.4} aria-hidden />
            만들기
            <ChevronDown className="h-4 w-4 text-muted" aria-hidden />
          </span>
        }
        ariaLabel="만들기"
        // lg 미만에서는 서랍 대신 오른쪽 아래 ＋ 버튼으로 만든다
        className="flex h-12 items-center self-start rounded-2xl bg-white pl-3.5 pr-4 text-sm font-semibold text-foreground shadow-raised outline-none hover:bg-zinc-50 focus-visible:ring-[3px] focus-visible:ring-brand/30 max-lg:hidden"
        items={createItems}
      />
      <SidebarMiniMonth view={view} date={date} today={today} onPick={pickDay} />
    </div>
  );

  return (
    // 화면 높이에 맞춘다 (레이아웃이 화면 높이): 시간 격자·일정 목록이 안쪽에서 스크롤되게
    <div className="flex min-h-0 flex-1">
      {/* lg 이상: 왼쪽에 늘 보이는 사이드바. lg 미만(태블릿·모바일): 툴바의 ☰로 여는 왼쪽 서랍 (바깥을 누르거나 Esc로 닫는다) */}
      <div
        className={cn("flex min-h-0", "max-lg:fixed max-lg:inset-0 max-lg:z-40 max-lg:bg-zinc-900/30", !sidebarOpen && "max-lg:hidden")}
        onClick={(event) => {
          if (event.target === event.currentTarget) setSidebarOpen(false);
        }}
      >
        <CalendarSidebar
          top={sidebarTop}
          hiddenCalendarIds={hiddenCalendarIds}
          onToggleCalendar={toggleCalendar}
          className="max-lg:max-w-[calc(100vw-56px)] max-lg:bg-background max-lg:shadow-dialog"
        />
      </div>
      {/* 흰 카드 (디자인 기준): 툴바와 보기. 좁은 화면에서는 여백 없이 화면을 다 쓴다. 사이드바가 서랍인 태블릿에서는 왼쪽 여백도 둔다 */}
      <main className="flex min-w-0 flex-1 flex-col md:py-3 md:pr-4 md:max-lg:pl-4">
        <div className="flex min-h-0 flex-1 flex-col overflow-hidden bg-white md:rounded-card md:shadow-card">
        <CalendarToolbar
          view={view}
          date={date}
          today={today}
          title={view === "agenda" ? agendaTitle(date, agendaVisible) : undefined}
          shortcutsEnabled={shortcutsEnabled}
          onChange={navigate}
          onToggleShortcuts={() => setShortcutsEnabled(!shortcutsEnabled)}
          onOpenSidebar={() => setSidebarOpen(true)}
        />
        {view === "month" ? (
          <MonthView
            date={date}
            today={today}
            colorByCalendar={colorByCalendar}
            hiddenCalendarIds={hiddenCalendarIds}
            onDayClick={(day) => setDialog({ kind: "create", day })}
            onEventClick={(event) => setDialog({ kind: "detail", event })}
            onStep={(direction) => navigate(view, stepDate(view, date, direction))}
          />
        ) : view === "week" || view === "day" ? (
          <TimeGridView
            view={view}
            days={view === "week" ? weekDays(date).map((day) => startOfDay(day)) : [startOfDay(date)]}
            now={today}
            colorByCalendar={colorByCalendar}
            hiddenCalendarIds={hiddenCalendarIds}
            onCreate={(request) => groups.isSuccess && setDialog({ kind: "create", ...request })}
            onEventClick={(event) => setDialog({ kind: "detail", event })}
            onDayClick={(day) => navigate("day", day)}
          />
        ) : view === "year" ? (
          <YearView year={date.getFullYear()} today={today} onDayClick={(day) => navigate("day", day)} />
        ) : (
          <AgendaView
            start={date}
            now={today}
            colorByCalendar={colorByCalendar}
            hiddenCalendarIds={hiddenCalendarIds}
            onEventClick={(event) => setDialog({ kind: "detail", event })}
            onVisibleRange={handleAgendaVisible}
          />
        )}
        </div>
      </main>
      {/* 아래 탭 줄(md 미만) 위에 띄운다 */}
      <div className="fixed bottom-[calc(76px+env(safe-area-inset-bottom))] right-4 z-30 md:bottom-6 md:right-6 lg:hidden">
        <MenuButton
          label={<Plus className="h-6 w-6" strokeWidth={2.4} aria-hidden />}
          ariaLabel="만들기"
          className="flex h-14 w-14 items-center justify-center rounded-2xl bg-brand text-white shadow-pop outline-none hover:bg-brand-hover focus-visible:ring-[3px] focus-visible:ring-brand/30"
          items={createItems}
        />
      </div>
      {/* 목록을 다시 불러오다 실패해도 열린 창은 그대로 둔다 (isSuccess면 창이 사라져 입력이 날아간다) */}
      {dialog && groups.data !== undefined && <EventDialogs state={dialog} calendars={calendars} hiddenCalendarIds={hiddenCalendarIds} onChange={setDialog} />}
      {creating === "calendar" && groups.data && <CreateCalendarDialog groups={groups.data} initialGroupId={null} onClose={() => setCreating(null)} />}
      {creating === "group" && <GroupNameDialog onClose={() => setCreating(null)} />}
    </div>
  );
}
