"use client";

import { useState } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { calendarQueryKeys } from "@/features/calendar/hooks";
import { eventQueryKeys } from "@/features/event/hooks";
import { errorMessage } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { deleteRoom, leaveRoom } from "../api";
import { roomQueryKeys } from "../hooks";
import { invalidateRoomShares } from "../invalidate";
import type { RoomDetail } from "../types";

export function RoomActions({ room, onLeaving }: { room: RoomDetail; onLeaving: (value: boolean) => void }) {
  const [open, setOpen] = useState(false);
  const client = useQueryClient();
  const router = useRouter();
  const action = room.isOwner ? "방 삭제" : "방 나가기";
  const mutation = useMutation({
    mutationFn: room.isOwner ? deleteRoom : leaveRoom,
    onMutate: () => onLeaving(true),
    onError: () => onLeaving(false),
    onSuccess: () => {
      router.replace("/rooms");
      client.removeQueries({ predicate: ({ queryKey }) => queryKey[0] === "room" && queryKey[2] === room.id });
      for (const queryKey of [roomQueryKeys.list, calendarQueryKeys.groups, eventQueryKeys.all]) {
        void client.invalidateQueries({ queryKey });
      }
      // 이 방 확정 일정을 다른 방에 공유해 뒀으면 그 방에서 빠진다
      void invalidateRoomShares(client);
    },
  });
  return <>
    <Button variant="secondary" onClick={() => { mutation.reset(); setOpen(true); }}>{action}</Button>
    {open && <ConfirmDialog danger title={action} confirmLabel={action} pending={mutation.isPending}
      message={room.isOwner ? "방을 삭제하면 공통 캘린더와 모든 확정 일정이 영구 삭제돼요. 모든 참여자의 달력에서 사라지며 복원할 수 없어요." : "나가면 내 공유 일정이 방에서 빠지고, 확정 일정이 내 달력에서 사라져요. 다시 참여하려면 새 초대나 유효한 초대 링크가 필요해요."}
      error={mutation.error && errorMessage(mutation.error)} onConfirm={() => mutation.mutate(room.id)} onClose={() => setOpen(false)} />}
  </>;
}
