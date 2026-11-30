import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { EventItem } from "@/features/event/types";
import { eventQueryKeys } from "@/features/event/hooks";
import { hasCode } from "@/shared/api/errors";
import { roomApi } from "./api";
import { roomQueryKeys } from "./hooks";

export type TimeSlot = { startAt: string; endAt: string };
type FreeTimes = { windows: TimeSlot[]; freeTimes: TimeSlot[] };
type EventInput = TimeSlot & { title: string };
type Change = { method: "POST"; body: EventInput } | { method: "PATCH"; id: number; body: EventInput & { version: number } } | { method: "DELETE"; id: number };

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

export function useChangeRoomEvent(roomId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (change: Change) => roomApi(roomId, "id" in change ? `/events/${change.id}` : "/events", {
      method: change.method, body: "body" in change ? change.body : undefined,
    }),
    onSuccess: () => Promise.all([roomQueryKeys.events(roomId), roomQueryKeys.freeTimes(roomId), roomQueryKeys.sharedEvents(roomId), eventQueryKeys.all]
      .map(queryKey => client.invalidateQueries({ queryKey }))),
    onError: (error) => {
      if (hasCode(error, "EVENT_VERSION_CONFLICT") || hasCode(error, "EVENT_NOT_FOUND"))
        void client.invalidateQueries({ queryKey: roomQueryKeys.events(roomId) });
    },
  });
}
