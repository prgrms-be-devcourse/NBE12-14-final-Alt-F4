"use client";

import { startOfDay } from "date-fns";
import { useMemo, useState } from "react";
import { periodText } from "@/features/event/components/EventDialogs";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { useChangeSharedEventDisplayMode, useChangeSharedEventModes, useSharedEventsInPeriod, useUnshareEvents } from "../hooks";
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
  const change = useChangeSharedEventModes(room.id);
  const [notice, setNotice] = useState("");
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

  const busy = change.isPending || unshare.isPending;
  const actionError = change.error ?? unshare.error;

  function toggle(ids: number[], on: boolean) {
    setNotice("");
    change.reset();
    unshare.reset();
    setSelected(previous => {
      const next = new Set(previous);
      for (const id of ids) {
        if (on) next.add(id);
        else next.delete(id);
      }
      return next;
    });
  }

  function applyMode(mode: typeof modes[number]) {
    const ids = mine.filter(({ item }) => selected.has(item.id) && item.displayMode !== mode.value).map(({ item }) => item.id);
    setNotice("");
    unshare.reset();
    change.mutate({ ids, displayMode: mode.value }, { onSuccess: () => {
      setNotice(`${ids.length}개 일정에 ‘${mode.label}’를 적용했어요.`);
      setSelected(new Set());
    } });
  }

  return (
    <Modal title="내 공유 관리" onClose={onClose} busy={busy}>
      <div className="flex flex-col gap-3">
        <p className="text-sm leading-5 text-muted">일정을 선택해 공개 범위를 함께 바꿀 수 있어요. 제목은 나에게만 보여요.</p>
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
          <>
            <label className="flex items-center gap-2 rounded-lg bg-field px-3 py-2 text-sm font-semibold">
              <input type="checkbox" className="accent-brand" disabled={busy}
                checked={picked.length === mine.length} onChange={e => toggle(mine.map(({ item }) => item.id), e.target.checked)} />
              불러온 일정 전체 선택 <span className="ml-auto tabular-nums">{mine.length}개</span>
            </label>
            <div className="grid max-h-[45vh] gap-4 overflow-y-auto">
              {modes.map(mode => {
                const rows = mine.filter(({ item }) => item.displayMode === mode.value);
                if (!rows.length) return null;
                const all = rows.every(({ item }) => selected.has(item.id));
                return <section key={mode.value} className="overflow-hidden rounded-xl border border-line-strong">
                  <header className="flex items-center justify-between gap-2 bg-background px-3 py-2">
                    <h3 className="text-sm font-semibold">{mode.label} 공개 <span className="text-muted">{rows.length}개</span></h3>
                    <button type="button" disabled={busy} className="rounded px-1 py-1 text-xs font-medium text-brand"
                      onClick={() => toggle(rows.map(({item}) => item.id), !all)}>{all ? "그룹 선택 해제" : "그룹 전체 선택"}</button>
                  </header>
                  <ul className="divide-y divide-line">{rows.map(({ item, repeat }) => (
                    <li key={item.id}>
                      <label className="flex cursor-pointer items-center gap-3 px-3 py-2.5 hover:bg-background has-checked:bg-brand-soft">
                        <input type="checkbox" checked={selected.has(item.id)} disabled={busy}
                          className="h-4 w-4 shrink-0 accent-brand" onChange={e => toggle([item.id], e.target.checked)} />
                        <span className="min-w-0"><span className="block break-words text-sm font-medium">{item.title ?? "내 일정"}</span>
                          <span className="block text-xs leading-5 text-muted">{periodText(item)}{repeat && " · 반복"}</span>
                        </span>
                      </label>
                    </li>
                  ))}</ul>
                </section>;
              })}
            </div>
          </>
        )}

        {actionError && (
          <p role="alert" className="text-sm text-red-600">
            {errorMessage(actionError)}
          </p>
        )}
        {notice && <p role="status" className="text-sm text-brand-ink">{notice}</p>}
        {mine.length > 0 && <div className="space-y-2 border-t border-line pt-3">
          <p className="text-sm font-semibold">{picked.length}개 선택</p>
          <div className="flex flex-wrap gap-2">
            {modes.map(mode => (
              <Button key={mode.value} variant="secondary" size="sm"
                disabled={busy || !mine.some(({item}) => selected.has(item.id) && item.displayMode !== mode.value)}
                onClick={() => applyMode(mode)}>{mode.label} 공개</Button>
            ))}
            <Button variant="danger" size="sm" disabled={busy || !picked.length}
              onClick={() => { change.reset(); setNotice(""); unshare.mutate(picked, { onSuccess: () => { setSelected(new Set()); setNotice("선택한 일정을 공유에서 뺐어요."); } }); }}>
              공유 빼기
            </Button>
          </div>
        </div>}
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
