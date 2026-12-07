"use client";

import { keepPreviousData, queryOptions, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { hasCode } from "@/shared/api/errors";
import { browserTimeZone } from "@/shared/lib/date";
import { invalidateRoomShares } from "@/features/room/invalidate";
import {
  createEvent,
  deleteEvent,
  deleteEventPermanently,
  fetchEvent,
  fetchEvents,
  fetchHiddenEvents,
  fetchTrash,
  hideEvent,
  restoreEvent,
  showEvent,
  updateEvent,
} from "./api";

export const eventQueryKeys = {
  all: ["event"] as const,
  range: (from: string, to: string) => ["event", "range", from, to] as const,
  detail: (id: string) => ["event", "detail", id] as const,
  hidden: ["event", "hidden"] as const, // ["event", …] 아래라 일정이 바뀌면(표시 신호 포함) 같이 다시 조회된다
  trash: (calendarId: string) => ["event", "trash", calendarId] as const, // 일정 삭제·복원 뒤와 실시간 신호(EVENTS_CHANGED)로 같이 다시 조회된다
};

// 기간 조회의 키와 함수 (화면 조회와 미리 받기가 같은 캐시를 쓰게)
function eventRangeQuery(from: Date, to: Date) {
  const fromIso = from.toISOString();
  const toIso = to.toISOString();
  return queryOptions({
    queryKey: eventQueryKeys.range(fromIso, toIso),
    queryFn: () => fetchEvents({ from: fromIso, to: toIso, timezone: browserTimeZone() }),
  });
}

// 화면에 보이는 기간의 일정 (반복 일정은 서버가 회차로 펼쳐 준다)
export function useEventsInRange(from: Date, to: Date) {
  return useQuery({
    ...eventRangeQuery(from, to),
    // 달을 바꾸는 동안 이전 화면을 그대로 둔다 (빈 격자로 깜빡이지 않게)
    placeholderData: keepPreviousData,
  });
}

// 앞뒤 기간을 미리 받아 둔다: 넘기자마자 일정이 보이게
// 지금 기간을 받은 뒤에(ready) 부르고, 1분 안에 받은 기간은 다시 받지 않는다. ranges는 쓰는 쪽에서 useMemo로 고정한다
export function usePrefetchEventRanges(ranges: readonly { from: Date; to: Date }[], ready: boolean) {
  const queryClient = useQueryClient();
  useEffect(() => {
    if (!ready) return;
    for (const { from, to } of ranges) void queryClient.prefetchQuery({ ...eventRangeQuery(from, to), staleTime: 60_000 });
  }, [ranges, ready, queryClient]);
}

// 수정 폼의 원본이라 열 때마다 다시 조회한다 (캐시에 남은 옛 상세로 폼을 열지 않게)
export function useEvent(id: string, enabled: boolean) {
  return useQuery({ queryKey: eventQueryKeys.detail(id), queryFn: () => fetchEvent(id), enabled, refetchOnMount: "always" });
}

// 일정이 바뀌면 보이는 기간의 목록을 모두 다시 조회한다 (반복·이후 수정은 여러 날이 바뀐다)
// 조율방에 공유한 일정일 수 있어 방의 공유 일정·빈 시간도 다시 받는다
function useInvalidateEvents() {
  const queryClient = useQueryClient();
  return () => Promise.all([queryClient.invalidateQueries({ queryKey: eventQueryKeys.all }), invalidateRoomShares(queryClient)]);
}

export function useCreateEvent() {
  const invalidate = useInvalidateEvents();
  return useMutation({ mutationFn: createEvent, onSuccess: invalidate });
}

// 다른 사람이 먼저 지운 일정·회차: 목록을 다시 불러와 화면에서도 없앤다
export function isGoneError(error: unknown): boolean {
  return hasCode(error, "EVENT_NOT_FOUND") || hasCode(error, "OCCURRENCE_NOT_FOUND");
}

// 수정 폼을 연 뒤 다른 곳에서 먼저 고친 일정: 최신 내용을 다시 불러온다
export function isConflictError(error: unknown): boolean {
  return hasCode(error, "EVENT_VERSION_CONFLICT");
}

export function useUpdateEvent() {
  const invalidate = useInvalidateEvents();
  return useMutation({
    mutationFn: updateEvent,
    onSuccess: invalidate,
    onError: (error) => {
      if (isGoneError(error) || isConflictError(error)) void invalidate();
    },
  });
}

export function useHiddenEvents() {
  return useQuery({ queryKey: eventQueryKeys.hidden, queryFn: fetchHiddenEvents });
}

// 숨기기·다시 보이기 뒤에는 기간 목록과 숨긴 일정 목록을 다시 조회한다
export function useHideEvent() {
  const invalidate = useInvalidateEvents();
  return useMutation({ mutationFn: hideEvent, onSuccess: invalidate });
}

export function useShowEvent() {
  const invalidate = useInvalidateEvents();
  return useMutation({ mutationFn: showEvent, onSuccess: invalidate });
}

export function useDeleteEvent() {
  const invalidate = useInvalidateEvents();
  return useMutation({
    mutationFn: deleteEvent,
    onSuccess: invalidate,
    onError: (error) => {
      if (isGoneError(error) || isConflictError(error)) void invalidate();
    },
  });
}

// 캘린더 휴지통. 편집 권한이 있는 캘린더만 부른다 (없으면 서버가 404)
export function useTrash(calendarId: string) {
  return useQuery({ queryKey: eventQueryKeys.trash(calendarId), queryFn: () => fetchTrash(calendarId) });
}

// 복원·영구 삭제: 성공하면 휴지통과 달력을 다시 조회한다
// 404(다른 사람이 먼저 복원·영구 삭제, 30일 지남, 회차의 시리즈가 휴지통에 있음)도 다시 조회해 목록을 맞춘다
export function useRestoreEvent() {
  const invalidate = useInvalidateEvents();
  return useMutation({
    mutationFn: restoreEvent,
    onSuccess: invalidate,
    onError: (error) => {
      if (isGoneError(error)) void invalidate();
    },
  });
}

export function useDeleteEventPermanently() {
  const invalidate = useInvalidateEvents();
  return useMutation({
    mutationFn: deleteEventPermanently,
    onSuccess: invalidate,
    onError: (error) => {
      if (isGoneError(error)) void invalidate();
    },
  });
}
