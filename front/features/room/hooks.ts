"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { calendarQueryKeys } from "@/features/calendar/hooks";
import {
  acceptInvitation,
  acceptInviteLink,
  createRoom,
  fetchInvitations,
  fetchInvitePreview,
  fetchRoom,
  fetchRooms,
  findUserByTag,
  inviteToRoom,
  issueInviteLink,
  revokeInviteLink,
} from "./api";

export const roomQueryKeys = {
  list: ["room", "list"] as const,
  detail: (roomId: string) => ["room", "detail", roomId] as const,
  invitations: ["room", "invitations"] as const,
  invitePreview: (token: string) => ["room", "invite-preview", token] as const,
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

export function useRoom(roomId: string) {
  return useQuery({ queryKey: roomQueryKeys.detail(roomId), queryFn: () => fetchRoom(roomId) });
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

export function useAcceptInvitation() {
  const invalidate = useInvalidateAfterJoin();
  return useMutation({ mutationFn: acceptInvitation, onSuccess: invalidate });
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
