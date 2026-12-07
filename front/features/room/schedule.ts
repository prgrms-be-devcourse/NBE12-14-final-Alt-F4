import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { EventItem } from "@/features/event/types";
import { eventQueryKeys } from "@/features/event/hooks";
import { hasCode } from "@/shared/api/errors";
import { IDEMPOTENCY_HEADER, useIdempotencyKey } from "@/shared/api/idempotency";
import { roomApi } from "./api";
import { roomQueryKeys } from "./hooks";
import { invalidateRoomShares } from "./invalidate";

export type TimeSlot = { startAt: string; endAt: string };
type FreeTimes = { windows: TimeSlot[]; freeTimes: TimeSlot[] };
type EventInput = TimeSlot & { title: string };
type Change = { method: "POST"; body: EventInput } | { method: "PATCH"; id: string; body: EventInput & { version: number } } | { method: "DELETE"; id: string };

export function useFreeTimes(roomId: string, from: string, to: string, enabled = true) {
  return useQuery({
    queryKey: [...roomQueryKeys.freeTimes(roomId), from, to],
    queryFn: () => roomApi<FreeTimes>(roomId, "/free-times", { query: { from, to } }),
    placeholderData: keepPreviousData, refetchOnWindowFocus: true, enabled,
  });
}

export function useRoomEvents(roomId: string, from: string, to: string) {
  return useQuery({
    queryKey: [...roomQueryKeys.events(roomId), from, to],
    queryFn: () => roomApi<EventItem[]>(roomId, "/events", { query: { from, to } }),
    refetchOnWindowFocus: true,
  });
}

// 확정·수정·취소는 서버가 Idempotency-Key를 요구한다. 같은 변경을 다시 보내면(응답 유실 뒤) 같은 키라 한 번만 실행된다
export function useChangeRoomEvent(roomId: string) {
  const client = useQueryClient();
  const idempotency = useIdempotencyKey();
  return useMutation({
    mutationFn: (change: Change) => roomApi(roomId, "id" in change ? `/events/${change.id}` : "/events", {
      method: change.method, body: "body" in change ? change.body : undefined,
      headers: { [IDEMPOTENCY_HEADER]: idempotency.take(change) },
    }),
    onSuccess: () => {
      idempotency.reset();
      // 확정 일정을 다른 방에 공유했을 수 있어 공유 일정·빈 시간은 모든 방을 다시 받는다
      return Promise.all([
        ...[roomQueryKeys.events(roomId), eventQueryKeys.all].map(queryKey => client.invalidateQueries({ queryKey })),
        invalidateRoomShares(client),
      ]);
    },
    onError: (error) => {
      if (hasCode(error, "EVENT_VERSION_CONFLICT") || hasCode(error, "EVENT_NOT_FOUND"))
        void client.invalidateQueries({ queryKey: roomQueryKeys.events(roomId) });
    },
  });
}
