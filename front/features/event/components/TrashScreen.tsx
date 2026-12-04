"use client";

import { addDays, addMilliseconds, format, isSameDay } from "date-fns";
import { ko } from "date-fns/locale";
import { ArrowLeft, RotateCcw, Trash2 } from "lucide-react";
import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { useId, useState } from "react";
import { colorOf } from "@/features/calendar/color";
import { useGroups } from "@/features/calendar/hooks";
import { canEditEvents } from "@/features/calendar/permissions";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { IconButton } from "@/shared/ui/IconButton";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { Spinner } from "@/shared/ui/Spinner";
import { isGoneError, useDeleteEventPermanently, useRestoreEvent, useTrash } from "../hooks";
import { hourText, timeRangeLabel } from "../lib/timeText";
import type { TrashedEvent } from "../types";
import { useNow } from "./useNow";

// 백엔드 TRASH_RETENTION과 같다
const RETENTION_DAYS = 30;
const DAY_MS = 24 * 60 * 60 * 1000;

// /trash?calendarId=: 캘린더별 휴지통. 왼쪽에서 캘린더를 고르고 오른쪽에서 삭제한 일정·회차를 복원하거나 영구 삭제한다
// 일정 편집 권한(OWNER·EDITOR)이 있는 캘린더만 보인다
export function TrashScreen() {
  const searchParams = useSearchParams();
  const groups = useGroups();
  const calendars = (groups.data ?? []).flatMap((group) => group.calendars).filter((calendar) => canEditEvents(calendar.role));
  const requestedId = Number(searchParams.get("calendarId"));
  // 주소의 캘린더가 없거나 편집 권한이 없으면 첫 캘린더
  const selected = calendars.find((calendar) => calendar.id === requestedId) ?? calendars[0];

  return (
    <main className="mx-auto flex w-full max-w-6xl flex-col gap-5 px-4 py-6">
      <div className="flex items-center gap-2">
        <Link
          href="/calendar"
          className="flex h-9 w-9 items-center justify-center rounded-full text-zinc-600 hover:bg-zinc-100 focus-visible:outline-2 focus-visible:outline-brand"
          aria-label="캘린더로 돌아가기"
        >
          <ArrowLeft className="h-5 w-5" aria-hidden />
        </Link>
        <h1 className="text-[22px] font-semibold">휴지통</h1>
      </div>

      {groups.isPending ? (
        <Spinner />
      ) : groups.isError ? (
        <div role="alert" className="flex items-center gap-3 text-sm text-red-600">
          {errorMessage(groups.error)}
          <Button variant="secondary" size="sm" onClick={() => void groups.refetch()}>
            다시 불러오기
          </Button>
        </div>
      ) : !selected ? (
        <p className="text-sm text-muted">일정을 편집할 수 있는 캘린더가 없어요. 휴지통은 일정 편집 권한이 있는 캘린더에만 있어요.</p>
      ) : (
        <div className="flex flex-col gap-6 md:flex-row">
          <nav aria-label="휴지통을 볼 캘린더" className="flex shrink-0 flex-col gap-1 md:w-60">
            <h2 className="mb-1 px-3 text-sm font-medium text-muted">내 캘린더의 휴지통</h2>
            {calendars.map((calendar) => {
              const active = calendar.id === selected.id;
              return (
                <Link
                  key={calendar.id}
                  href={`/trash?calendarId=${calendar.id}`}
                  replace
                  aria-current={active ? "page" : undefined}
                  className={cn(
                    "flex min-h-10 items-center gap-3 rounded-r-full px-3 text-sm focus-visible:outline-2 focus-visible:outline-brand",
                    active ? "bg-brand-soft font-semibold text-brand-ink" : "text-foreground hover:bg-zinc-100",
                  )}
                >
                  <span className="h-3 w-3 shrink-0 rounded-full" style={{ backgroundColor: colorOf(calendar.color) }} />
                  <span className="min-w-0 truncate">{calendar.name}</span>
                </Link>
              );
            })}
          </nav>
          {/* 캘린더를 바꾸면 안내(이미 처리됨) 상태도 새로 시작한다 */}
          <TrashList key={selected.id} calendarId={selected.id} />
        </div>
      )}
    </main>
  );
}

function TrashList({ calendarId }: { calendarId: number }) {
  const trash = useTrash(calendarId);
  const titleId = useId();
  const now = useNow();
  // 복원·영구 삭제가 404: 목록은 다시 불러오고(그 줄은 사라진다) 표 위에 한 줄 남긴다
  const [gone, setGone] = useState(false);

  return (
    <section className="flex min-w-0 flex-1 flex-col gap-3">
      <div className="flex flex-col gap-1">
        <h2 id={titleId} className="text-lg font-semibold">
          휴지통에 있는 일정
        </h2>
        <p className="text-sm text-muted">
          삭제한 일정은 {RETENTION_DAYS}일 뒤 영구 삭제돼요. &apos;이 일정과 이후&apos; 삭제(첫 회차 제외)는 휴지통에 들어가지 않아요.
        </p>
      </div>
      {gone && (
        <p role="alert" className="text-sm text-red-600">
          이미 복원됐거나 다른 곳에서 처리된 일정이에요.
        </p>
      )}
      {trash.isPending ? (
        <Spinner />
      ) : trash.isError ? (
        <div role="alert" className="flex items-center gap-3 text-sm text-red-600">
          {errorMessage(trash.error)}
          <Button variant="secondary" size="sm" onClick={() => void trash.refetch()}>
            다시 불러오기
          </Button>
        </div>
      ) : trash.data.length === 0 ? (
        <p className="py-6 text-sm text-muted">삭제한 일정이 없어요.</p>
      ) : (
        // 좁은 화면에서는 표만 가로로 움직인다 (페이지는 가로로 넘치지 않는다)
        <div className="overflow-x-auto rounded-xl border border-line">
          <table aria-labelledby={titleId} className="w-full min-w-[640px] text-left text-sm">
            <thead className="border-b border-line text-xs text-muted">
              <tr>
                <th scope="col" className="px-4 py-3 font-medium">날짜</th>
                <th scope="col" className="px-4 py-3 font-medium">시간</th>
                <th scope="col" className="px-4 py-3 font-medium">제목</th>
                <th scope="col" className="px-4 py-3 font-medium">삭제한 사람</th>
                <th scope="col" className="px-4 py-3 font-medium">삭제일</th>
                <th scope="col" className="px-4 py-3 text-right font-medium">작업</th>
              </tr>
            </thead>
            <tbody>
              {trash.data.map((item) => (
                <TrashRow key={`${item.kind}-${item.id}-${item.occurrenceStart ?? ""}`} item={item} now={now} onAction={setGone} />
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function TrashRow({ item, now, onAction }: { item: TrashedEvent; now: Date; onAction: (gone: boolean) => void }) {
  const restore = useRestoreEvent();
  const purge = useDeleteEventPermanently();
  const [confirming, setConfirming] = useState(false);
  const busy = restore.isPending || purge.isPending;
  const daysLeft = Math.max(1, Math.ceil((Date.parse(item.expiresAt) - now.getTime()) / DAY_MS));
  const target = { id: item.id, occurrenceStart: item.occurrenceStart ?? undefined };
  const { dateText, timeText } = whenText(item);
  // 404 안내는 표(TrashList)에 둔다: 목록을 다시 불러오면 이 줄이 사라져 줄 안의 상태도 없어진다
  // 성공 콜백은 목록을 다시 불러온 뒤라 이 줄이 이미 사라져 불리지 않을 수 있어, 안내는 누를 때 지운다
  const onGone = (error: unknown) => {
    if (isGoneError(error)) onAction(true);
  };

  return (
    <tr className="border-b border-line last:border-b-0">
      <td className="whitespace-nowrap px-4 py-3">{dateText}</td>
      <td className="whitespace-nowrap px-4 py-3">{timeText}</td>
      <td className="px-4 py-3">
        <span className="flex flex-col gap-0.5">
          <span className="break-words font-medium">{item.title}</span>
          {(item.kind === "OCCURRENCE" || item.rrule) && (
            <span className="text-xs text-muted">{item.kind === "OCCURRENCE" ? "반복 일정의 한 회차" : "반복 일정 전체"}</span>
          )}
          {restore.isError && !isGoneError(restore.error) && (
            <span role="alert" className="text-xs text-red-600">
              {errorMessage(restore.error)}
            </span>
          )}
        </span>
      </td>
      <td className="whitespace-nowrap px-4 py-3">{item.deletedBy?.nickname ?? "알 수 없음"}</td>
      <td className="whitespace-nowrap px-4 py-3">
        <span className="flex flex-col gap-0.5">
          {format(new Date(item.deletedAt), "M월 d일 (EEE)", { locale: ko })}
          <span className="text-xs text-muted">{daysLeft}일 뒤 영구 삭제</span>
        </span>
      </td>
      <td className="px-4 py-3">
        <span className="flex items-center justify-end gap-1">
          <IconButton
            label={`'${item.title}' 복원`}
            tooltipSide="left"
            disabled={busy}
            onClick={() => {
              onAction(false);
              restore.mutate(target, { onError: onGone });
            }}
          >
            <RotateCcw className="h-[18px] w-[18px]" aria-hidden />
          </IconButton>
          <IconButton
            label={`'${item.title}' 영구 삭제`}
            tooltipSide="left"
            disabled={busy}
            onClick={() => {
              onAction(false);
              setConfirming(true);
            }}
          >
            <Trash2 className="h-[18px] w-[18px]" aria-hidden />
          </IconButton>
        </span>
        {confirming && (
          <ConfirmDialog
            title="영구 삭제"
            message={`'${item.title}' ${item.kind === "OCCURRENCE" ? "회차를" : "일정을"} 영구 삭제할까요? 영구 삭제하면 되돌릴 수 없어요.`}
            confirmLabel="영구 삭제"
            danger
            pending={purge.isPending}
            error={purge.isError ? errorMessage(purge.error) : null}
            onConfirm={() => {
              onAction(false);
              purge.mutate(target, {
                onSuccess: () => setConfirming(false),
                onError: (error) => {
                  if (!isGoneError(error)) return;
                  setConfirming(false);
                  onGone(error);
                },
              });
            }}
            onClose={() => {
              purge.reset();
              setConfirming(false);
            }}
          />
        )}
      </td>
    </tr>
  );
}

// 표의 날짜·시간 칸. 여러 날에 걸치면 날짜 칸에 끝 날짜까지 쓴다
// 종일 일정은 UTC 날짜 그대로 (periodText와 같은 규칙: endAt은 마지막 날 다음 날 0시)
function whenText(item: TrashedEvent): { dateText: string; timeText: string } {
  const start = new Date(item.startAt);
  const end = new Date(item.endAt);
  if (item.isAllDay) {
    const first = new Date(start.getUTCFullYear(), start.getUTCMonth(), start.getUTCDate());
    const last = addDays(new Date(end.getUTCFullYear(), end.getUTCMonth(), end.getUTCDate()), -1);
    return { dateText: dateRangeText(first, last), timeText: "종일" };
  }
  // 끝이 다음 날 0시 정각이면 같은 날로 본다 (timeRangeLabel과 같은 규칙)
  const lastDay = addMilliseconds(end, -1);
  if (isSameDay(start, lastDay)) return { dateText: dayText(start), timeText: timeRangeLabel(start, end) };
  return { dateText: dateRangeText(start, lastDay), timeText: `${hourText(start)}~${hourText(end)}` };
}

function dayText(date: Date): string {
  return format(date, "yyyy년 M월 d일 (EEE)", { locale: ko });
}

function dateRangeText(first: Date, last: Date): string {
  if (isSameDay(first, last) || last < first) return dayText(first);
  return `${dayText(first)} ~ ${format(last, "M월 d일 (EEE)", { locale: ko })}`;
}
