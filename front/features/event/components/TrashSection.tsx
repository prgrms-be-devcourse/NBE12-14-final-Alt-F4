"use client";

import { useState } from "react";
import { errorMessage } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { Spinner } from "@/shared/ui/Spinner";
import { isGoneError, useDeleteEventPermanently, useRestoreEvent, useTrash } from "../hooks";
import type { TrashedEvent } from "../types";
import { periodText } from "./EventDialogs";
import { useNow } from "./useNow";

// 백엔드 TRASH_RETENTION과 같다
const RETENTION_DAYS = 30;
const DAY_MS = 24 * 60 * 60 * 1000;

// 캘린더 설정의 "휴지통": 삭제한 일정·회차를 30일 동안 보관한다. 일정 편집 권한(OWNER·EDITOR)만 보인다
export function TrashSection({ calendarId }: { calendarId: number }) {
  const trash = useTrash(calendarId, true);
  const now = useNow();
  // 복원·영구 삭제가 404: 목록은 다시 불러오고(그 줄은 사라진다) 칸 위에 한 줄 남긴다
  const [gone, setGone] = useState(false);

  return (
    <section className={`${cardClass} flex flex-col gap-2`}>
      <div className="mb-1 flex flex-col gap-1">
        <h2 className="text-base font-semibold">
          휴지통 {trash.data && trash.data.length > 0 && <span className="font-medium text-muted">{trash.data.length}</span>}
        </h2>
        <p className="text-xs text-muted">&apos;이 일정과 이후&apos; 삭제(첫 회차 제외)는 휴지통에 들어가지 않아요.</p>
      </div>
      {gone && (
        <p role="alert" className="text-sm text-red-600">
          이미 다른 곳에서 처리된 일정이에요.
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
        <p className="text-sm text-muted">휴지통이 비어 있어요. 삭제한 일정은 {RETENTION_DAYS}일 동안 여기에 보관돼요.</p>
      ) : (
        <ul className="flex flex-col">
          {trash.data.map((item) => (
            <TrashRow key={`${item.kind}-${item.id}-${item.occurrenceStart ?? ""}`} item={item} now={now} onAction={setGone} />
          ))}
        </ul>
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
  // 404 안내는 칸(TrashSection)에 둔다: 목록을 다시 불러오면 이 줄이 사라져 줄 안의 상태도 없어진다
  // 성공 콜백은 목록을 다시 불러온 뒤라 이 줄이 이미 사라져 불리지 않을 수 있어, 안내는 누를 때 지운다
  const onGone = (error: unknown) => {
    if (isGoneError(error)) onAction(true);
  };

  return (
    <li className="flex min-h-15 items-center gap-3 border-t border-line py-2">
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="truncate text-sm font-medium">{item.title}</span>
        <span className="text-xs text-muted">
          {periodText(item)}
          {item.kind === "OCCURRENCE" ? " · 회차" : item.rrule && " · 반복"}
        </span>
        <span className="text-xs text-muted">
          {item.deletedBy?.nickname ?? "알 수 없음"} 님이 삭제 · {daysLeft}일 뒤 영구 삭제
        </span>
        {restore.isError && !isGoneError(restore.error) && (
          <span role="alert" className="text-xs text-red-600">
            {errorMessage(restore.error)}
          </span>
        )}
      </span>
      <Button variant="ghost" size="sm" onClick={() => setConfirming(true)} disabled={busy}>
        영구 삭제
      </Button>
      <Button
        variant="secondary"
        size="sm"
        onClick={() => {
          onAction(false);
          restore.mutate(target, { onError: onGone });
        }}
        disabled={busy}
      >
        {restore.isPending ? "복원 중…" : "복원"}
      </Button>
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
    </li>
  );
}
