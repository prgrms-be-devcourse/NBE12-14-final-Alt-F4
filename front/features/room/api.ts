import { api } from "@/shared/api/client";
import type { InviteLink, InvitePreview, RoomCreateRequest, RoomDetail, RoomInvitation, RoomJoinResponse, RoomSummary, UserTag } from "./types";

// 내가 지금 참여 중인 방 (최근에 만든 방부터)
export function fetchRooms() {
  return api<RoomSummary[]>("/api/v1/rooms");
}

// 참여자만 볼 수 있다
export function fetchRoom(roomId: string) {
  return api<RoomDetail>(`/api/v1/rooms/${encodeURIComponent(roomId)}`);
}

// 만든 사람이 방장이 되고, 공통 캘린더가 함께 만들어진다
export function createRoom(body: RoomCreateRequest) {
  return api<RoomDetail>("/api/v1/rooms", { method: "POST", body });
}

// ===== 초대 =====

// 태그로 회원 찾기 (없는 회원·못 읽는 태그는 404 USER_NOT_FOUND)
export function findUserByTag(tag: string) {
  return api<UserTag>(`/api/v1/users/tags/${encodeURIComponent(tag)}`);
}

// 방장만. 이미 참여 중이면 409 ALREADY_ROOM_MEMBER, 응답을 기다리는 초대가 있으면 409 DUPLICATE_INVITATION
export function inviteToRoom({ roomId, inviteeTag }: { roomId: string; inviteeTag: string }) {
  return api<RoomInvitation>(`/api/v1/rooms/${encodeURIComponent(roomId)}/invitations`, { method: "POST", body: { inviteeTag } });
}

// 내가 받은 응답 전 초대 (최신순). 이미 참여한 방·삭제된 방은 서버가 뺀다
export function fetchInvitations() {
  return api<RoomInvitation[]>("/api/v1/invitations");
}

// groupId: 방 캘린더를 넣을 내 그룹
export function acceptInvitation({ id, groupId }: { id: number; groupId: number }) {
  return api<RoomJoinResponse>(`/api/v1/invitations/${id}/accept`, { method: "POST", body: { groupId } });
}

// 방장만. 발급(재발급)하면 그 방의 이전 링크는 모두 폐기된다
export function issueInviteLink(roomId: string) {
  return api<InviteLink>(`/api/v1/rooms/${encodeURIComponent(roomId)}/invite-links`, { method: "POST" });
}

// 방장만. 이미 참여한 회원은 그대로
export function revokeInviteLink(roomId: string) {
  return api<void>(`/api/v1/rooms/${encodeURIComponent(roomId)}/invite-links`, { method: "DELETE" });
}

// 확인만 (참여하지 않는다). 틀린·폐기된 링크는 404 INVITE_LINK_NOT_FOUND
export function fetchInvitePreview(token: string) {
  return api<InvitePreview>(`/api/v1/invite-links/${encodeURIComponent(token)}`);
}

export function acceptInviteLink({ token, groupId }: { token: string; groupId: number }) {
  return api<RoomJoinResponse>(`/api/v1/invite-links/${encodeURIComponent(token)}/accept`, { method: "POST", body: { groupId } });
}
