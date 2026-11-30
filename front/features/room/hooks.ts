"use client";

import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { calendarQueryKeys } from "@/features/calendar/hooks";
import { hasCode } from "@/shared/api/errors";
import {
  acceptInvitation,
  acceptInviteLink,
  changeSharedEventDisplayMode,
  createRoom,
  fetchInvitations,
  fetchInvitePreview,
  fetchRoom,
  fetchRooms,
  fetchSharedEvents,
  findUserByTag,
  inviteToRoom,
  issueInviteLink,
  revokeInviteLink,
  shareEvents,
  unshareEvent,
} from "./api";
import { splitRange } from "./period";
import type { SharedEventDisplayMode } from "./types";

export const roomQueryKeys = {
  list: ["room", "list"] as const,
  detail: (roomId: string) => ["room", "detail", roomId] as const,
  invitations: ["room", "invitations"] as const,
  invitePreview: (token: string) => ["room", "invite-preview", token] as const,
  // 공유 일정: 이 앞부분으로 무효화하면 보는 주의 조회와 조율 기간 전체 조회가 함께 다시 불린다
  sharedEvents: (roomId: string) => ["room", "shared-events", roomId] as const,
  sharedEventsRange: (roomId: string, from: string, to: string) => ["room", "shared-events", roomId, from, to] as const,
  // 끝 없는 방은 "더 보기"로 구간이 늘어서 구간을 키에 넣는다
  sharedEventsPeriod: (roomId: string, start: number, end: number) => ["room", "shared-events", roomId, "period", start, end] as const,
};

export function useRooms() {
  return useQuery({ queryKey: roomQueryKeys.list, queryFn: fetchRooms });
}

// 조율방 공통 캘린더인지는 방 목록의 calendarId로 판단한다 (역할 VIEWER로 짐작하지 않는다)
// ready: 방 목록 조회가 끝남 (실패해도 true, 그때는 빈 Map이라 캘린더 목록은 그대로 보인다)
export function useRoomIdByCalendarId(): { map: ReadonlyMap<number, string>; ready: boolean } {
  const rooms = useRooms();
  const map = new Map((rooms.data ?? []).map((room) => [room.calendarId, room.id]));
  return { map, ready: !rooms.isPending };
}

// 참여자가 바뀌어도 신호가 없어서, 다른 탭에 갔다가 돌아오면 다시 조회한다 (앱 기본값은 false)
export function useRoom(roomId: string) {
  return useQuery({ queryKey: roomQueryKeys.detail(roomId), queryFn: () => fetchRoom(roomId), refetchOnWindowFocus: true });
}

// 방을 만들면 공통 캘린더가 내 그룹에 생기므로 사이드바도 다시 조회한다
// 받은 응답은 상세 캐시에 넣어 두어 이동한 뒤 다시 요청하지 않는다
export function useCreateRoom() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: createRoom,
    onSuccess: async (room) => {
      queryClient.setQueryData(roomQueryKeys.detail(room.id), room);
      await queryClient.invalidateQueries({ queryKey: roomQueryKeys.list });
      await queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups });
    },
  });
}

// ===== 초대 =====

// 태그로 찾기는 버튼을 눌러 한 번 부른다 (결과를 캐시하지 않는다)
export function useFindUserByTag() {
  return useMutation({ mutationFn: findUserByTag });
}

export function useInviteToRoom() {
  return useMutation({ mutationFn: inviteToRoom });
}

// 받은 초대는 실시간으로 오지 않는다: 부르는 곳마다 다시 조회 방법을 준다 (종 배지는 60초마다, 서랍은 열 때마다)
export function useInvitations(options: { refetchInterval?: number; refetchOnMount?: "always" } = {}) {
  return useQuery({ queryKey: roomQueryKeys.invitations, queryFn: fetchInvitations, ...options });
}

// 참여하면 내 방 목록과 사이드바(방 캘린더가 내 그룹에 생긴다)가 바뀐다. 참여는 서버 신호가 없어 내 탭에서 직접 다시 조회한다
function useInvalidateAfterJoin() {
  const queryClient = useQueryClient();
  return async () => {
    await Promise.all([
      queryClient.invalidateQueries({ queryKey: roomQueryKeys.invitations }),
      queryClient.invalidateQueries({ queryKey: roomQueryKeys.list }),
      queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups }),
    ]);
  };
}

// 실패해도 받은 초대를 다시 조회한다: 초대가 없어졌거나 이미 응답했으면 목록·배지에서 빠져야 한다
export function useAcceptInvitation() {
  const queryClient = useQueryClient();
  const invalidate = useInvalidateAfterJoin();
  return useMutation({
    mutationFn: acceptInvitation,
    onSuccess: invalidate,
    onError: () => queryClient.invalidateQueries({ queryKey: roomQueryKeys.invitations }),
  });
}

export function useIssueInviteLink() {
  return useMutation({ mutationFn: issueInviteLink });
}

export function useRevokeInviteLink() {
  return useMutation({ mutationFn: revokeInviteLink });
}

export function useInvitePreview(token: string) {
  return useQuery({ queryKey: roomQueryKeys.invitePreview(token), queryFn: () => fetchInvitePreview(token) });
}

// 참여하면 확인 화면의 alreadyMember도 바뀐다
export function useAcceptInviteLink() {
  const queryClient = useQueryClient();
  const invalidate = useInvalidateAfterJoin();
  return useMutation({
    mutationFn: acceptInviteLink,
    onSuccess: async (_result, { token }) => {
      await invalidate();
      await queryClient.invalidateQueries({ queryKey: roomQueryKeys.invitePreview(token) });
    },
  });
}

// ===== 공유 일정 =====

// 보는 주(일)의 공유 일정. 공유 일정은 신호가 없어서 다른 탭에 갔다가 돌아오면 다시 조회한다
export function useSharedEvents(roomId: string, from: Date, to: Date) {
  const fromIso = from.toISOString();
  const toIso = to.toISOString();
  return useQuery({
    queryKey: roomQueryKeys.sharedEventsRange(roomId, fromIso, toIso),
    queryFn: () => fetchSharedEvents({ roomId, from: fromIso, to: toIso }),
    placeholderData: keepPreviousData,
    refetchOnWindowFocus: true,
  });
}

// 조율 기간 전체의 공유 일정 (90일씩 나눠 받아 합친다). 고르기 창의 "공유 중"과 내 공유 관리 창이 쓴다
export function useSharedEventsInPeriod(roomId: string, period: { start: Date; end: Date }, enabled: boolean) {
  const startKey = period.start.getTime();
  const endKey = period.end.getTime();
  return useQuery({
    queryKey: roomQueryKeys.sharedEventsPeriod(roomId, startKey, endKey),
    // "더 보기"로 구간이 늘 때 목록이 비었다가 다시 그려지지 않게 이전 결과를 보여 둔다
    placeholderData: keepPreviousData,
    queryFn: async () => {
      const parts = splitRange(new Date(startKey), new Date(endKey));
      const pages = await Promise.all(parts.map(({ from, to }) => fetchSharedEvents({ roomId, from: from.toISOString(), to: to.toISOString() })));
      return pages.flat();
    },
    enabled,
  });
}

function useInvalidateSharedEvents(roomId: string) {
  const queryClient = useQueryClient();
  return () => queryClient.invalidateQueries({ queryKey: roomQueryKeys.sharedEvents(roomId) });
}

export const SHARE_BATCH_SIZE = 50; // 한 번에 공유할 수 있는 최대 개수 (서버 @Size(max=50))

// 50개씩 차례로 공유한다. 실패한 묶음에서 멈추고, 앞 묶음은 이미 저장돼 있으므로 몇 개를 공유했는지 함께 알려 준다
export class PartialShareError extends Error {
  constructor(
    readonly shared: number,
    readonly total: number,
    readonly cause: unknown,
  ) {
    super("일부만 공유했어요");
  }
}

export function useShareEvents(roomId: string) {
  const invalidate = useInvalidateSharedEvents(roomId);
  return useMutation({
    mutationFn: async (eventIds: number[]) => {
      let shared = 0;
      for (let index = 0; index < eventIds.length; index += SHARE_BATCH_SIZE) {
        const batch = eventIds.slice(index, index + SHARE_BATCH_SIZE);
        try {
          await shareEvents({ roomId, eventIds: batch });
        } catch (error) {
          throw new PartialShareError(shared, eventIds.length, error);
        }
        shared += batch.length;
      }
      return shared;
    },
    onSettled: invalidate,
  });
}

export function useChangeSharedEventDisplayMode(roomId: string) {
  const invalidate = useInvalidateSharedEvents(roomId);
  return useMutation({
    mutationFn: (args: { id: number; displayMode: SharedEventDisplayMode }) => changeSharedEventDisplayMode({ roomId, ...args }),
    onSettled: invalidate,
  });
}

// 일괄 삭제 API가 없어 하나씩 뺀다. 이미 빠진 공유(404)는 넘어간다
export function useUnshareEvents(roomId: string) {
  const invalidate = useInvalidateSharedEvents(roomId);
  return useMutation({
    mutationFn: async (ids: number[]) => {
      for (const id of ids) {
        try {
          await unshareEvent({ roomId, id });
        } catch (error) {
          if (!hasCode(error, "SHARED_EVENT_NOT_FOUND")) throw error;
        }
      }
    },
    onSettled: invalidate,
  });
}
