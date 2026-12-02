"use client";

import { addDays, format, startOfDay } from "date-fns";
import { useState, type FormEvent } from "react";
import { Modal } from "@/shared/ui/Modal";
import { TextField } from "@/shared/ui/TextField";
import { Button } from "@/shared/ui/Button";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import type { EventItem } from "@/features/event/types";
import { useSharedEvents } from "../hooks";
import { useChangeRoomEvent, useFreeTimes, type TimeSlot } from "../schedule";
import type { RoomDetail } from "../types";
import { TZDate } from "@date-fns/tz";

export function RoomEventDialog({ room, slot, event, onClose }: { room: RoomDetail; slot: TimeSlot; event?: EventItem; onClose: () => void }) {
  const local = (iso: string) => format(new Date(iso), "yyyy-MM-dd'T'HH:mm:ss");
  const [title, setTitle] = useState(event?.title ?? "");
  const [start, setStart] = useState(local(slot.startAt));
  const [end, setEnd] = useState(local(slot.endAt));
  const [cancel, setCancel] = useState(false);
  const [rangeError, setRangeError] = useState("");
  const a = new Date(start), b = new Date(end);
  const day = startOfDay(Number.isFinite(+a) ? a : new Date(slot.startAt));
  const from = addDays(day, -1), to = addDays(day, 3);
  const ranges = useFreeTimes(room.id, from.toISOString(), to.toISOString());
  const shared = useSharedEvents(room.id, from, to);
  const mutation = useChangeRoomEvent(room.id);
  const stale = hasCode(mutation.error, "EVENT_VERSION_CONFLICT") || hasCode(mutation.error, "EVENT_NOT_FOUND");
  const overlaps = [...new Set((shared.data ?? []).filter(item => {
    if (!item.isAllDay) return Date.parse(item.startAt) < +b && Date.parse(item.endAt) > +a;
    const midnight = (iso: string) => {
      const [y,m,d] = iso.slice(0,10).split("-").map(Number);
      return +new TZDate(y,m-1,d,room.timezone);
    };
    return midnight(item.startAt) < +b && midnight(item.endAt) > +a;
  }).map(item => item.nickname))];
  function save(e: FormEvent) {
    e.preventDefault();
    if (!(a < b && !ranges.isPlaceholderData && ranges.data?.windows.some(w => Date.parse(w.startAt) <= +a && +b <= Date.parse(w.endAt)))) {
      setRangeError("조율 범위 안의 시간으로만 확정할 수 있어요.");
      return;
    }
    const body = { title: title.trim(), startAt: a.toISOString(), endAt: b.toISOString() };
    mutation.mutate(event ? { method: "PATCH", id: event.id, body: { ...body, version: event.version } } : { method: "POST", body }, { onSuccess: onClose });
  }
  if (stale) return <Modal title="확정 일정이 변경됐어요" onClose={onClose}><p>{hasCode(mutation.error, "EVENT_NOT_FOUND") ? "다른 참여자가 먼저 취소했어요." : "다른 참여자가 먼저 수정했어요. 최신 일정을 다시 선택해 주세요."}</p><Button onClick={onClose}>닫기</Button></Modal>;
  if (cancel && event) return <ConfirmDialog danger title="일정을 취소할까요?" message="취소하면 이 확정 일정이 모든 참여자의 달력에서 영구 삭제돼요. 휴지통에 남지 않으며 복원할 수 없어요." confirmLabel="일정 취소" pending={mutation.isPending} error={mutation.error && errorMessage(mutation.error)} onClose={() => setCancel(false)} onConfirm={() => mutation.mutate({ method: "DELETE", id: event.id }, { onSuccess: onClose })} />;
  return <Modal title={event ? "확정 일정 수정" : "일정 확정"} busy={mutation.isPending} onClose={onClose}>
    <form onSubmit={save} className="flex flex-col gap-3">
      <TextField label="제목" name="title" required maxLength={200} value={title} onChange={e => setTitle(e.target.value)} error={fieldError(mutation.error,"title")} />
      <TextField label="시작" name="startAt" type="datetime-local" step="1" required value={start} onChange={e => { setStart(e.target.value); setRangeError(""); }} error={fieldError(mutation.error,"startAt")} />
      <TextField label="끝" name="endAt" type="datetime-local" step="1" required value={end} onChange={e => { setEnd(e.target.value); setRangeError(""); }} error={fieldError(mutation.error,"endAt")} />
      {overlaps.length > 0 && <p className="text-sm text-muted">{overlaps.join(", ")}님과 겹쳐요.</p>}
      {(rangeError || mutation.error || ranges.error) && <p role="alert">{rangeError || errorMessage(mutation.error ?? ranges.error)}</p>}
      <div className="flex justify-end gap-2">{event && <Button variant="secondary" onClick={() => setCancel(true)} type="button">일정 취소</Button>}
      <Button type="submit" disabled={!title.trim() || mutation.isPending || !ranges.data || ranges.isPlaceholderData}>{event ? "수정" : "확정"}</Button></div>
    </form>
  </Modal>;
}
