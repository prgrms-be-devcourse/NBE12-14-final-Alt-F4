"use client";

import { TZDate } from "@date-fns/tz";
import { addDays, format, isSameDay } from "date-fns";
import { EyeOff } from "lucide-react";
import { useState, type ReactNode } from "react";
import { colorOf } from "@/features/calendar/color";
import Link from "next/link";
import { useRoomIdByCalendarId } from "@/features/room/hooks";
import { canEditEvents } from "@/features/calendar/permissions";
import type { CalendarSummary } from "@/features/calendar/types";
import { errorMessage, saveErrorMessage } from "@/shared/api/errors";
import { browserTimeZone, sameTimeZone } from "@/shared/lib/date";
import { useIdempotencyKey } from "@/shared/api/idempotency";
import { Button } from "@/shared/ui/Button";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { isConflictError, isGoneError, useCreateEvent, useDeleteEvent, useEvent, useHideEvent, useUpdateEvent } from "../hooks";
import { eventToValues, newEventValues } from "../lib/eventForm";
import { describeRepeat, hasCount, parseRrule } from "../lib/recurrence";
import type { EventUpdateBody } from "../types";
import type { EventItem, RecurrenceScope } from "../types";
import { EventForm } from "./EventForm";

// 캘린더 화면에서 여는 일정 창들: 만들기 → (일정 클릭) 상세 → 수정·삭제
export type EventDialogState =
  | { kind: "create"; day: Date; start?: string; end?: string; allDay?: boolean } // start·end: 시간 격자 빈 칸, allDay: 종일 줄
  | { kind: "detail"; event: EventItem }
  | { kind: "edit"; event: EventItem; scope?: RecurrenceScope };

type Props = {
  state: EventDialogState;
  calendars: CalendarSummary[];
  hiddenCalendarIds: ReadonlySet<string>;
  onChange: (state: EventDialogState | null) => void;
};

export function EventDialogs({ state, calendars, hiddenCalendarIds, onChange }: Props) {
  const editable = calendars.filter((calendar) => canEditEvents(calendar.role));
  const close = () => onChange(null);

  if (state.kind === "create") {
    return <CreateEventDialog day={state.day} options={{ start: state.start, end: state.end, allDay: state.allDay }} calendars={editable} hiddenCalendarIds={hiddenCalendarIds} onClose={close} />;
  }
  if (state.kind === "detail") {
    return <EventDetailDialog event={state.event} calendars={calendars} onEdit={(scope) => onChange({ kind: "edit", event: state.event, scope })} onClose={close} />;
  }
  return <EditEventDialog event={state.event} scope={state.scope} calendars={editable} onClose={close} />;
}

// 입력한 내용이 있으면 닫기 전에 버릴지 묻는다
function useDiscardGuard(onClose: () => void) {
  const [dirty, setDirty] = useState(false);
  const [asking, setAsking] = useState(false);
  const requestClose = () => (dirty ? setAsking(true) : onClose());
  const confirm = asking ? (
    <ConfirmDialog
      title="작성 중인 내용"
      message="작성 중인 내용을 버릴까요?"
      confirmLabel="버리기"
      danger
      onConfirm={onClose}
      onClose={() => setAsking(false)}
    />
  ) : null;
  return { setDirty, requestClose, confirm };
}

// 새 일정의 캘린더: 편집할 수 있는 캘린더 가운데 사이드바에서 켜 둔 첫 캘린더 (다 꺼져 있으면 첫 캘린더)
function CreateEventDialog({
  day,
  options,
  calendars,
  hiddenCalendarIds,
  onClose,
}: {
  day: Date;
  options: { start?: string; end?: string; allDay?: boolean };
  calendars: CalendarSummary[];
  hiddenCalendarIds: ReadonlySet<string>;
  onClose: () => void;
}) {
  const mutation = useCreateEvent();
  const idempotency = useIdempotencyKey();
  const guard = useDiscardGuard(onClose);
  const [initial] = useState(() => {
    const calendar = calendars.find((item) => !hiddenCalendarIds.has(item.id)) ?? calendars[0];
    return calendar ? newEventValues(day, calendar.id, new Date(), options) : null;
  });

  if (!initial) {
    return (
      <Modal title="새 일정" onClose={onClose} width="sm">
        <p className="text-sm text-zinc-600">일정을 넣을 수 있는 캘린더가 없어요. 왼쪽에서 캘린더를 먼저 만들어 주세요.</p>
      </Modal>
    );
  }
  return (
    <Modal title="새 일정" onClose={guard.requestClose} busy={mutation.isPending}>
      <EventForm
        initial={initial}
        calendars={calendars}
        calendarLocked={false}
        occurrenceOnly={false}
        originalRrule={null}
        submitLabel="만들기"
        pending={mutation.isPending}
        error={mutation.error}
        onSubmit={(body, calendarId) => {
          const request = { ...body, calendarId };
          mutation.mutate(
            { ...request, idempotencyKey: idempotency.take(request) },
            {
              onSuccess: () => {
                idempotency.reset();
                onClose();
              },
            },
          );
        }}
        onCancel={guard.requestClose}
        onDirtyChange={guard.setDirty}
      />
      {guard.confirm}
    </Modal>
  );
}

// "모든 일정" 수정은 시리즈의 첫 회차 기준으로 채운다 (고른 회차로 채우면 반복 시작이 그 날로 옮겨진다)
// "이 일정과 이후"는 시리즈 값 + 원래 회차 시각으로 채운다 ("이 일정만"으로 옮긴 회차의 시각·글자가 새 반복의 기준이 되지 않게)
// 폼 값과 보낼 version은 고정한다: 범위 없음·이 일정만은 클릭할 때의 일정, 모든 일정은 창을 연 뒤 새로 받은 시리즈 상세,
// 이후는 창을 연 뒤 받은 시리즈 값 + 클릭할 때의 version (그사이 시리즈가 바뀌었으면 409로 알린다)
function EditEventDialog({
  event,
  scope,
  calendars,
  onClose,
}: {
  event: EventItem;
  scope?: RecurrenceScope;
  calendars: CalendarSummary[];
  onClose: () => void;
}) {
  const countRule = scope === "THIS_AND_FOLLOWING" && hasCount(event.rrule);
  const series = useEvent(event.id, scope === "ALL" || scope === "THIS_AND_FOLLOWING");
  // 시리즈 상세는 이 창을 연 뒤 받은 값만 쓴다 (캐시에 남은 옛 version을 고정하면 내 수정 때문에 409가 난다)
  // isSuccess는 쓰지 않는다: 폼을 연 채 다시 조회하다 실패하면 거짓이 되어 폼이 사라진다. dataUpdatedAt은 실패해도 그대로다
  const [openedAt] = useState(() => Date.now());
  const seriesData = series.data !== undefined && series.dataUpdatedAt >= openedAt ? series.data : undefined;
  const mutation = useUpdateEvent();
  const idempotency = useIdempotencyKey();
  const guard = useDiscardGuard(onClose);
  const source = scope === "ALL" ? seriesData : scope === "THIS_AND_FOLLOWING" ? seriesData && atOccurrence(seriesData, event) : event;
  // 첫 회차면 서버가 "이후"를 ALL과 같게 처리한다
  const firstOccurrence = seriesData !== undefined && Date.parse(seriesData.startAt) === Date.parse(event.occurrenceStart);
  // 남은 횟수는 계산하지 않는다: 첫 회차가 아니면 종료를 다시 고르기 전까지 막는다
  const countBlocked = countRule && seriesData !== undefined && !firstOccurrence;

  function save(body: EventUpdateBody, version: number) {
    // version도 보내는 본문이라 지문에 넣는다 (창을 연 순간 값으로 고정돼 한 창 안에서는 바뀌지 않는다)
    const request = { id: event.id, scope, occurrenceStart: scope ? event.occurrenceStart : undefined, version, body };
    mutation.mutate(
      { ...request, idempotencyKey: idempotency.take(request) },
      {
        onSuccess: () => {
          idempotency.reset();
          onClose();
        },
      },
    );
  }
  const title = scope === "THIS" ? "이 일정만 수정" : scope === "THIS_AND_FOLLOWING" ? "이 일정과 이후 수정" : scope === "ALL" ? "모든 일정 수정" : "일정 수정";

  if (isGoneError(mutation.error) || isGoneError(series.error)) {
    return <GoneDialog title={title} message={goneMessage(mutation.error ?? series.error)} onClose={onClose} />;
  }
  // 목록은 이미 다시 불러왔다. 내 입력으로 다시 보내지 않고 닫은 뒤 새로 열게 한다
  if (isConflictError(mutation.error)) {
    return <GoneDialog title={title} message="다른 곳에서 먼저 수정했어요. 최신 내용을 불러왔으니 다시 열어 수정해 주세요." onClose={onClose} />;
  }

  return (
    <Modal title={title} onClose={guard.requestClose} busy={mutation.isPending}>
      {!source ? (
        // 전에 실패한 상세를 다시 불러오는 중이면 오류 상태가 남아 있어도 Spinner를 보인다
        series.isError && !series.isFetching ? <p className="text-sm text-red-600">{errorMessage(series.error)}</p> : <Spinner />
      ) : (
        <EditEventForm
          key={`${event.id}-${event.occurrenceStart}-${scope}`}
          source={source}
          scope={scope}
          calendars={calendars}
          countBlocked={countBlocked}
          firstOccurrence={firstOccurrence}
          pending={mutation.isPending}
          error={mutation.error}
          onResetError={mutation.reset}
          onSave={save}
          onCancel={guard.requestClose}
          onDirtyChange={guard.setDirty}
        />
      )}
      {guard.confirm}
    </Modal>
  );
}

// 수정 폼: 연 순간의 일정 값으로 고정한다 (실시간 신호로 상세가 다시 조회돼도 폼과 보낼 version은 그대로)
function EditEventForm({
  source,
  scope,
  calendars,
  countBlocked,
  firstOccurrence,
  pending,
  error,
  onResetError,
  onSave,
  onCancel,
  onDirtyChange,
}: {
  source: EventItem;
  scope?: RecurrenceScope;
  calendars: CalendarSummary[];
  countBlocked: boolean;
  firstOccurrence: boolean;
  pending: boolean;
  error: unknown;
  onResetError: () => void;
  onSave: (body: EventUpdateBody, version: number) => void;
  onCancel: () => void;
  onDirtyChange: (dirty: boolean) => void;
}) {
  const [opened] = useState(source);
  const [initial] = useState(() => eventToValues(opened));
  // 첫 회차인지도 연 순간 값으로 고정한다 (실시간 신호로 시리즈가 다시 조회돼도 확인 창 조건이 바뀌지 않게)
  const [first] = useState(firstOccurrence);
  // 저장 전에 묻는다: 서버가 따로 바꾸거나 지운 회차를 원래대로 돌린다
  // - 모든 일정(첫 회차의 이후 포함): 일정 값이 바뀌면 예외를 모두 지운다
  // - 이 일정과 이후(첫 회차 아님): 글자만 바꿔도 고른 회차부터의 예외를 지운다 (프론트는 뒤쪽 예외 유무를 모른다)
  const [confirmBody, setConfirmBody] = useState<EventUpdateBody | null>(null);
  const following = scope === "THIS_AND_FOLLOWING";

  return (
    <>
      <EventForm
        initial={initial}
        calendars={calendars}
        calendarLocked
        occurrenceOnly={scope === "THIS"}
        originalRrule={opened.rrule}
        countBlocked={countBlocked}
        submitLabel="저장"
        pending={pending}
        error={error}
        onSubmit={(body, _calendarId, changed) => {
          const ask = opened.rrule !== null && ((scope === "ALL" && changed) || (following && (!first || changed)));
          if (ask) setConfirmBody(body);
          else onSave(body, opened.version);
        }}
        onCancel={onCancel}
        onDirtyChange={onDirtyChange}
      />
      {confirmBody && (
        <ConfirmDialog
          title={following ? "이 일정과 이후 수정" : "모든 일정 수정"}
          message={
            following
              ? "이 일정과 이후를 수정하면, 이후에 따로 바꾸거나 지운 회차가 원래대로 돌아가요. 저장할까요?"
              : "일정 시간이나 반복을 바꾸면, 이 일정만 바꾸거나 지운 회차가 원래대로 돌아가요. 저장할까요?"
          }
          confirmLabel="저장"
          pending={pending}
          error={error ? saveErrorMessage(error) : null}
          onConfirm={() => onSave(confirmBody, opened.version)}
          onClose={() => {
            onResetError();
            setConfirmBody(null);
          }}
        />
      )}
    </>
  );
}

// "이 일정과 이후" 폼의 기준: 시리즈 값(글자·카테고리·종일·시간대·반복) + 원래 회차 시각 + 클릭할 때의 version
// 끝은 시리즈 길이만큼 (서버가 회차를 펼칠 때와 같은 순간 차이)
// version을 시리즈 상세 값으로 쓰면 클릭한 뒤 다른 곳에서 시리즈를 바꿔도 409가 나지 않는다 (반복이 풀렸으면 단건 일정이 말없이 옮겨진다)
function atOccurrence(series: EventItem, clicked: EventItem): EventItem {
  const start = Date.parse(clicked.occurrenceStart);
  const end = start + (Date.parse(series.endAt) - Date.parse(series.startAt));
  return {
    ...series,
    startAt: clicked.occurrenceStart,
    endAt: new Date(end).toISOString(),
    occurrenceStart: clicked.occurrenceStart,
    version: clicked.version,
  };
}

function goneMessage(error: unknown): string {
  return `${errorMessage(error)} 다른 곳에서 지워졌을 수 있어요.`;
}

// 다른 곳에서 먼저 지웠거나 고친 일정: 목록은 이미 다시 불러왔고, 닫기만 남긴다
function GoneDialog({ title, message, onClose }: { title: string; message: string; onClose: () => void }) {
  return (
    <Modal title={title} onClose={onClose} width="sm">
      <p role="alert" className="text-sm text-zinc-700">
        {message}
      </p>
      <div className="mt-5 flex justify-end">
        <Button onClick={onClose} data-autofocus>
          닫기
        </Button>
      </div>
    </Modal>
  );
}

const scopeLabels: Record<RecurrenceScope, string> = {
  THIS: "이 일정만",
  THIS_AND_FOLLOWING: "이 일정과 이후",
  ALL: "모든 일정",
};

function EventDetailDialog({
  event,
  calendars,
  onEdit,
  onClose,
}: {
  event: EventItem;
  calendars: CalendarSummary[];
  onEdit: (scope?: RecurrenceScope) => void;
  onClose: () => void;
}) {
  const calendar = calendars.find((item) => item.id === event.calendarId);
  const category = calendar?.categories.find((item) => item.id === event.categoryId);
  const roomId = useRoomIdByCalendarId().map.get(event.calendarId);
  const canEdit = canEditEvents(calendar?.role);
  const isRecurring = event.rrule !== null;
  // 반복 일정은 수정·삭제 전에 범위를 고른다. 삭제는 범위를 고른 뒤(반복이 아니면 바로) 확인 창으로 묻는다
  // 휴지통으로 가는 삭제: 반복 없음·모든 일정·이 일정만 (이후는 첫 회차일 때만)
  const [choosing, setChoosing] = useState<"edit" | "delete" | null>(null);
  const [confirmingDelete, setConfirmingDelete] = useState<{ scope?: RecurrenceScope } | null>(null);
  const deletion = useDeleteEvent();
  // 내 화면에서만 숨기기: 역할과 상관없이 누구나 (반복 일정은 시리즈 전체)
  const [confirmingHide, setConfirmingHide] = useState(false);
  const hiding = useHideEvent();
  const [myTimeZone] = useState(browserTimeZone);

  function remove(scope?: RecurrenceScope) {
    deletion.mutate({ id: event.id, scope, occurrenceStart: scope ? event.occurrenceStart : undefined, version: event.version }, { onSuccess: onClose });
  }

  if (isGoneError(deletion.error)) return <GoneDialog title={event.title} message={goneMessage(deletion.error)} onClose={onClose} />;
  // 목록은 이미 다시 불러왔다. 이 창의 옛 내용으로 다시 지우지 않고 닫은 뒤 새로 열게 한다
  if (isConflictError(deletion.error)) {
    return <GoneDialog title={event.title} message="다른 곳에서 먼저 수정했어요. 최신 내용을 불러왔으니 다시 열어 확인해 주세요." onClose={onClose} />;
  }

  return (
    <Modal title={event.title} onClose={onClose} busy={deletion.isPending}>
      <dl className="flex flex-col gap-2 text-sm">
        <Row label="시간">{periodText(event)}</Row>
        {!event.isAllDay && !sameTimeZone(event.timezone, myTimeZone) && (
          <Row label="시간대">
            {event.timezone} · 그곳 시간 {zonePeriodText(event)}
            <span className="block text-xs text-zinc-500">위 시간은 내 시간대({myTimeZone}) 기준이에요.</span>
          </Row>
        )}
        <Row label="캘린더">
          <span className="inline-flex items-center gap-1.5">
            <span className="h-2.5 w-2.5 rounded-full" style={{ backgroundColor: colorOf(calendar?.color) }} />
            {calendar?.name ?? "알 수 없음"}
          </span>
        </Row>
        {category && <Row label="카테고리">{category.name}</Row>}
        {isRecurring && <Row label="반복">{repeatText(event)}</Row>}
        {event.location && <Row label="장소">{event.location}</Row>}
        {event.description && <Row label="설명">{event.description}</Row>}
      </dl>

      {choosing === null && (
        <div className="mt-5 flex items-center gap-2 border-t border-line pt-3">
          <Button variant="ghost" size="sm" onClick={() => setConfirmingHide(true)} disabled={deletion.isPending}>
            <EyeOff className="h-4 w-4" aria-hidden />
            내 화면에서 숨기기
          </Button>
          <div className="flex-1" />
          {roomId && <Link className="text-sm text-brand" href={`/rooms/${roomId}`}>조율방에서 바꿀 수 있어요 →</Link>}
          {canEdit && (
            <>
              <Button variant="danger" onClick={() => (isRecurring ? setChoosing("delete") : setConfirmingDelete({}))} disabled={deletion.isPending}>
                삭제
              </Button>
              <Button onClick={() => (isRecurring ? setChoosing("edit") : onEdit())}>수정</Button>
            </>
          )}
        </div>
      )}

      {confirmingHide && (
        <ConfirmDialog
          title="이 일정을 숨길까요?"
          message={
            <>
              내 화면에서만 숨겨요. 다른 사람에게는 그대로 보여요. 설정의 숨긴 일정에서 다시 볼 수 있어요.
              {isRecurring && <span className="mt-2 block rounded-lg bg-field px-3 py-2">반복 일정은 모든 회차가 숨겨져요.</span>}
            </>
          }
          confirmLabel="숨기기"
          pending={hiding.isPending}
          error={hiding.isError ? errorMessage(hiding.error) : null}
          onConfirm={() => hiding.mutate(event.id, { onSuccess: onClose })}
          onClose={() => {
            hiding.reset();
            setConfirmingHide(false);
          }}
        />
      )}

      {choosing && (
        <div className="mt-5 flex flex-col gap-2 rounded-2xl bg-field p-3">
          <p className="text-sm font-medium">{choosing === "edit" ? "어떤 일정을 수정할까요?" : "어떤 일정을 삭제할까요?"}</p>
          {(Object.keys(scopeLabels) as RecurrenceScope[]).map((scope) => (
            <Button
              key={scope}
              variant="secondary"
              disabled={deletion.isPending}
              onClick={() => (choosing === "edit" ? onEdit(scope) : setConfirmingDelete({ scope }))}
            >
              {scopeLabels[scope]}
            </Button>
          ))}
          <Button variant="ghost" onClick={() => setChoosing(null)}>
            취소
          </Button>
        </div>
      )}

      {confirmingDelete && (
        <ConfirmDialog
          {...deleteConfirmText(confirmingDelete.scope, event.title)}
          confirmLabel="삭제"
          danger
          pending={deletion.isPending}
          error={deletion.isError ? errorMessage(deletion.error) : null}
          onConfirm={() => remove(confirmingDelete.scope)}
          onClose={() => {
            deletion.reset();
            setConfirmingDelete(null);
          }}
        />
      )}
    </Modal>
  );
}

// 삭제 확인 창의 제목·문구 (휴지통에 들어가는지 알린다)
function deleteConfirmText(scope: RecurrenceScope | undefined, title: string): { title: string; message: string } {
  switch (scope) {
    case "THIS":
      return { title: "이 일정만 삭제", message: "이 회차를 삭제할까요? 삭제한 회차는 30일 동안 휴지통에서 되돌릴 수 있어요." };
    case "THIS_AND_FOLLOWING":
      // 프론트는 첫 회차인지 모르므로 문구로 알린다
      return {
        title: "이 일정과 이후 삭제",
        message: "이 회차부터는 휴지통에 들어가지 않고 바로 지워져요. 첫 회차를 고르면 모든 일정 삭제와 같아 휴지통으로 옮겨져요. 삭제할까요?",
      };
    default:
      return { title: "일정 삭제", message: `'${title}' 일정을 삭제할까요? 삭제한 일정은 30일 동안 휴지통에서 되돌릴 수 있어요.` };
  }
}

// 상세 창의 "이름 · 값" 한 줄 (공유 미리보기 일정 상세도 같은 모양을 쓴다)
export function Row({ label, children }: { label: string; children: ReactNode }) {
  return (
    <div className="flex gap-3">
      <dt className="w-16 shrink-0 text-muted">{label}</dt>
      <dd className="min-w-0 whitespace-pre-wrap break-words text-foreground">{children}</dd>
    </div>
  );
}

// 종일: UTC 날짜 그대로(끝은 하루 뺌) / 시간: 브라우저 시간대
export function periodText(event: Pick<EventItem, "isAllDay" | "startAt" | "endAt">): string {
  if (event.isAllDay) {
    const start = new Date(event.startAt);
    const first = new Date(start.getUTCFullYear(), start.getUTCMonth(), start.getUTCDate());
    const end = new Date(event.endAt);
    const last = addDays(new Date(end.getUTCFullYear(), end.getUTCMonth(), end.getUTCDate()), -1);
    return isSameDay(first, last) || last < first
      ? `${format(first, "yyyy년 M월 d일")} (종일)`
      : `${format(first, "yyyy년 M월 d일")} – ${format(last, "M월 d일")} (종일)`;
  }
  const start = new Date(event.startAt);
  const end = new Date(event.endAt);
  return isSameDay(start, end)
    ? `${format(start, "yyyy년 M월 d일 HH:mm")} – ${format(end, "HH:mm")}`
    : `${format(start, "yyyy년 M월 d일 HH:mm")} – ${format(end, "M월 d일 HH:mm")}`;
}

// 시간 일정을 일정 시간대 기준으로 ("11월 25일 20:00 – 21:00")
function zonePeriodText(event: EventItem): string {
  try {
    const start = new TZDate(Date.parse(event.startAt), event.timezone);
    const end = new TZDate(Date.parse(event.endAt), event.timezone);
    return isSameDay(start, end) ? `${format(start, "M월 d일 HH:mm")} – ${format(end, "HH:mm")}` : `${format(start, "M월 d일 HH:mm")} – ${format(end, "M월 d일 HH:mm")}`;
  } catch {
    return "";
  }
}

// 반복 문구: 이 회차의 원래 날짜(시간 일정은 일정 시간대, 종일은 UTC 날짜) 기준. "이 일정만"으로 옮긴 회차도 옮기기 전 날짜로
function repeatText(event: EventItem): string {
  let startDate = event.occurrenceStart.slice(0, 10);
  if (!event.isAllDay) {
    try {
      startDate = format(new TZDate(Date.parse(event.occurrenceStart), event.timezone), "yyyy-MM-dd");
    } catch {
      // 시간대를 모르면 UTC 날짜
    }
  }
  return describeRepeat(parseRrule(event.rrule, { startDate, isAllDay: event.isAllDay, timezone: event.timezone }), startDate);
}
