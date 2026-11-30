"use client";

import { startOfDay } from "date-fns";
import { useMemo, useState } from "react";
import { periodText } from "@/features/event/components/EventDialogs";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { useChangeSharedEventDisplayMode, useSharedEventsInPeriod, useUnshareEvents } from "../hooks";
import { loadedPeriod, roomPeriod } from "../period";
import type { RoomDetail, SharedEvent, SharedEventDisplayMode } from "../types";
import { LoadedPeriodBar } from "./LoadedPeriodBar";

const modes: Array<{ value: SharedEventDisplayMode; label: string }> = [
  { value: "TIME_ONLY", label: "시간만" },
  { value: "CALENDAR_NAME_AND_TIME", label: "캘린더 이름도" },
];

// "내 공유 관리": 내가 공유한 일정마다 다른 참여자에게 무엇을 보일지 고르고, 뺄 공유를 체크해 뺀다
// 반복 일정은 회차마다 줄이 오므로 공유 id로 한 줄씩 묶는다
export function ShareManageDialog({ room, onClose }: { room: RoomDetail; onClose: () => void }) {
  const period = useMemo(() => roomPeriod(room), [room]);
  // 끝 없는 방은 오늘부터 90일씩 늘려 부른다. 보이는 구간 밖의 공유는 "더 보기"로 본다
  const [today] = useState(() => startOfDay(new Date()));
  const [steps, setSteps] = useState(1);
  const range = useMemo(() => loadedPeriod(period, today, steps), [period, today, steps]);
  const shares = useSharedEventsInPeriod(room.id, range, true);
  const change = useChangeSharedEventDisplayMode(room.id);
  const unshare = useUnshareEvents(room.id);
  const [selected, setSelected] = useState<ReadonlySet<number>>(new Set());

  const mine = useMemo(() => {
    const unique = new Map<number, { item: SharedEvent; repeat: boolean }>();
    for (const item of [...(shares.data ?? [])].sort((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt))) {
      if (!item.isMine) continue;
      const found = unique.get(item.id);
      if (found) found.repeat = true;
      else unique.set(item.id, { item, repeat: false });
    }
    return [...unique.values()];
  }, [shares.data]);
  // 이미 빠진 공유는 체크에서도 뺀다
  const picked = [...selected].filter((id) => mine.some((row) => row.item.id === id));

  function toggle(id: number, on: boolean) {
    setSelected((previous) => {
      const next = new Set(previous);
      if (on) next.add(id);
      else next.delete(id);
      return next;
    });
  }

  const actionError = change.error ?? unshare.error;

  return (
    <Modal title="내 공유 관리" onClose={onClose} busy={unshare.isPending}>
      <div className="flex flex-col gap-3">
        <p className="text-[13px] leading-5 text-muted">다른 참여자에게 무엇을 보일지 고르고, 뺄 공유는 체크해요. 제목은 나에게만 보여요.</p>
        {period.end === null && (
          <LoadedPeriodBar start={range.start} end={range.end} busy={shares.isFetching} onMore={() => setSteps((value) => value + 1)} />
        )}
        {shares.isPending ? (
          <Spinner />
        ) : shares.isError ? (
          <p role="alert" className="text-sm text-red-600">
            {errorMessage(shares.error)}
          </p>
        ) : mine.length === 0 ? (
          <p className="py-6 text-center text-sm text-muted">아직 공유한 일정이 없어요.</p>
        ) : (
          <ul className="-mx-1 max-h-[50vh] overflow-y-auto px-1">
            {mine.map(({ item, repeat }) => {
              const pending = change.isPending && change.variables?.id === item.id;
              const title = item.title ?? "내 일정";
              return (
                <li key={item.id} className="flex items-center gap-3 border-b border-line py-2.5 last:border-b-0">
                  <input
                    type="checkbox"
                    aria-label={`${title} 공유 빼기`}
                    checked={selected.has(item.id)}
                    disabled={unshare.isPending}
                    onChange={(event) => toggle(item.id, event.target.checked)}
                    className="h-4 w-4 shrink-0 accent-red-600"
                  />
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-sm font-medium">{title}</span>
                    <span className="text-xs text-muted">
                      {periodText(item)}
                      {repeat && " · 반복"}
                    </span>
                  </span>
                  <DisplayModePicker item={item} pending={pending} onChange={displayMode => change.mutate({ id: item.id, displayMode })} />
                </li>
              );
            })}
          </ul>
        )}

        {actionError && (
          <p role="alert" className="text-sm text-red-600">
            {errorMessage(actionError)}
          </p>
        )}
        <div className="flex items-center gap-2 border-t border-line pt-3">
          <span className="text-[13px] text-zinc-600">
            뺄 공유 <b className="text-foreground">{picked.length}개</b>
          </span>
          <div className="flex-1" />
          <Button variant="ghost" onClick={onClose} disabled={unshare.isPending}>
            닫기
          </Button>
          <Button
            variant="danger"
            disabled={picked.length === 0 || unshare.isPending}
            onClick={() => unshare.mutate(picked, { onSuccess: () => setSelected(new Set()) })}
          >
            {unshare.isPending ? "빼는 중…" : `${picked.length}개 공유 빼기`}
          </Button>
        </div>
      </div>
    </Modal>
  );
}

function DisplayModePicker({ item, pending, onChange }: { item: SharedEvent; pending: boolean; onChange: (mode: SharedEventDisplayMode) => void }) {
  return (
    <div role="group" aria-label={`${item.title ?? "내 일정"} 표시 방식`} className="flex shrink-0 rounded-full bg-field p-[3px]">
      {modes.map((mode) => {
        const on = item.displayMode === mode.value;
        return (
          <button
            key={mode.value}
            type="button"
            aria-pressed={on}
            disabled={pending || on}
            onClick={() => onChange(mode.value)}
            className={cn(
              "h-[26px] rounded-full px-2.5 text-xs outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
              on ? "bg-white font-semibold shadow-card" : "font-medium text-zinc-600 hover:text-foreground",
            )}
          >
            {mode.label}
          </button>
        );
      })}
    </div>
  );
}

export function MySharedEventDialog({ roomId, item, onClose }: { roomId: string; item: SharedEvent; onClose: () => void }) {
  const change = useChangeSharedEventDisplayMode(roomId);
  const unshare = useUnshareEvents(roomId);
  const busy = change.isPending || unshare.isPending;
  const error = change.error ?? unshare.error;
  return (
    <Modal title={item.title ?? "내 일정"} width="sm" busy={busy} onClose={onClose}>
      <p className="text-sm text-muted">{periodText(item)}</p>
      <div className="my-5 flex flex-wrap items-center justify-between gap-2">
        <span className="text-sm font-medium">참여자에게 보이는 정보</span>
        <DisplayModePicker item={item} pending={busy} onChange={displayMode => change.mutate({ id: item.id, displayMode })} />
      </div>
      {error && <p role="alert" className="text-sm text-red-600">{errorMessage(error)}</p>}
      <div className="flex justify-between border-t border-line pt-3">
        <Button variant="danger" disabled={busy} onClick={() => unshare.mutate([item.id], { onSuccess: onClose })}>공유 빼기</Button>
        <Button variant="secondary" disabled={busy} onClick={onClose}>닫기</Button>
      </div>
    </Modal>
  );
}
