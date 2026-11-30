"use client";

import { colorOf } from "@/features/calendar/color";
import { useGroups } from "@/features/calendar/hooks";
import { errorMessage } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { useHiddenEvents, useShowEvent } from "../hooks";
import type { EventItem } from "../types";
import { periodText } from "./EventDialogs";

// 내 설정의 "숨긴 일정": 내 화면에서만 숨긴 일정을 다시 보이게 한다 (반복 일정은 시리즈 한 줄)
export function HiddenEventsSection() {
  const hidden = useHiddenEvents();
  const groups = useGroups();
  const calendars = new Map((groups.data ?? []).flatMap((group) => group.calendars).map((calendar) => [calendar.id, calendar]));

  return (
    <section className={`${cardClass} flex flex-col gap-2`}>
      <div className="mb-1 flex flex-col gap-1">
        <h2 className="text-base font-semibold">
          숨긴 일정 {hidden.data && hidden.data.length > 0 && <span className="font-medium text-muted">{hidden.data.length}</span>}
        </h2>
        <p className="text-xs text-muted">내 화면에서만 숨긴 일정이에요. 다른 사람에게는 그대로 보여요.</p>
      </div>
      {hidden.isPending ? (
        <Spinner />
      ) : hidden.isError ? (
        <div role="alert" className="flex items-center gap-3 text-sm text-red-600">
          {errorMessage(hidden.error)}
          <Button variant="secondary" size="sm" onClick={() => void hidden.refetch()}>
            다시 불러오기
          </Button>
        </div>
      ) : hidden.data.length === 0 ? (
        <p className="text-sm text-muted">숨긴 일정이 없어요.</p>
      ) : (
        <ul className="flex flex-col">
          {hidden.data.map((event) => {
            const calendar = calendars.get(event.calendarId);
            return <HiddenEventRow key={event.id} event={event} calendarName={calendar?.name} color={calendar?.color} />;
          })}
        </ul>
      )}
    </section>
  );
}

function HiddenEventRow({ event, calendarName, color }: { event: EventItem; calendarName?: string; color?: string | null }) {
  const show = useShowEvent();
  return (
    <li className="flex min-h-15 items-center gap-3 border-t border-line py-2">
      <span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-[3px]" style={{ backgroundColor: colorOf(color) }} />
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="truncate text-sm font-medium">{event.title}</span>
        <span className="text-xs text-muted">
          {periodText(event)}
          {event.rrule && " · 반복"}
          {calendarName && ` · ${calendarName}`}
        </span>
        {show.isError && (
          <span role="alert" className="text-xs text-red-600">
            {errorMessage(show.error)}
          </span>
        )}
      </span>
      <Button variant="secondary" size="sm" onClick={() => show.mutate(event.id)} disabled={show.isPending}>
        다시 보이기
      </Button>
    </li>
  );
}
