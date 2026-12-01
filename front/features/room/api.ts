import { api } from "@/shared/api/client";
import { hasCode } from "@/shared/api/errors";
import { IDEMPOTENCY_HEADER } from "@/shared/api/idempotency";
import type {
  InviteLink,
  InvitePreview,
  MySharedEvent,
  RoomCreateRequest,
  RoomDetail,
  RoomInvitation,
  RoomJoinResponse,
  RoomMessage,
  RoomSummary,
  SharedEvent,
  SharedEventDisplayMode,
  UserTag,
} from "./types";

// 방 화면이 열린 동안 접근 권한을 잃으면 해당 방에서만 목록으로 돌아간다.
export const ROOM_UNAVAILABLE = "room-unavailable";
export async function roomApi<T>(roomId: string, suffix = "", options?: Parameters<typeof api>[1]) {
  try {
    return await api<T>(`/api/v1/rooms/${encodeURIComponent(roomId)}${suffix}`, options);
  } catch (error) {
    if (hasCode(error, "ROOM_NOT_FOUND")) window.dispatchEvent(new CustomEvent(ROOM_UNAVAILABLE, { detail: roomId }));
    throw error;
  }
}

// 내가 지금 참여 중인 방 (최근에 만든 방부터)
export function fetchRooms() {
  return api<RoomSummary[]>("/api/v1/rooms");
}

// 참여자만 볼 수 있다
export function fetchRoom(roomId: string) {
  return roomApi<RoomDetail>(roomId, ``);
}

// 만든 사람이 방장이 되고, 공통 캘린더가 함께 만들어진다
// idempotencyKey: 응답이 유실돼 다시 보내도 방이 하나만 생기게 한다 (useIdempotencyKey)
export function createRoom({ body, idempotencyKey }: { body: RoomCreateRequest; idempotencyKey: string }) {
  return api<RoomDetail>("/api/v1/rooms", { method: "POST", body, headers: { [IDEMPOTENCY_HEADER]: idempotencyKey } });
}

// ===== 초대 =====

// 태그로 회원 찾기 (없는 회원·못 읽는 태그는 404 USER_NOT_FOUND)
export function findUserByTag(tag: string) {
  return api<UserTag>(`/api/v1/users/tags/${encodeURIComponent(tag)}`);
}

// 방장만. 이미 참여 중이면 409 ALREADY_ROOM_MEMBER, 응답을 기다리는 초대가 있으면 409 DUPLICATE_INVITATION
export function inviteToRoom({ roomId, inviteeTag }: { roomId: string; inviteeTag: string }) {
  return roomApi<RoomInvitation>(roomId, `/invitations`, { method: "POST", body: { inviteeTag } });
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
  return roomApi<InviteLink>(roomId, `/invite-links`, { method: "POST" });
}

// 방장만. 이미 참여한 회원은 그대로
export function revokeInviteLink(roomId: string) {
  return roomApi<void>(roomId, `/invite-links`, { method: "DELETE" });
}

// 확인만 (참여하지 않는다). 틀린·폐기된 링크는 404 INVITE_LINK_NOT_FOUND
export function fetchInvitePreview(token: string) {
  return api<InvitePreview>(`/api/v1/invite-links/${encodeURIComponent(token)}`);
}

export function acceptInviteLink({ token, groupId }: { token: string; groupId: number }) {
  return api<RoomJoinResponse>(`/api/v1/invite-links/${encodeURIComponent(token)}/accept`, { method: "POST", body: { groupId } });
}

// ===== 공유 일정 =====

// 내 일정 여러 개를 한 번에 공유 (최대 50개, 하나라도 공유할 수 없으면 아무것도 저장되지 않는다). 처음엔 모두 "시간만"
export function shareEvents({ roomId, eventIds }: { roomId: string; eventIds: number[] }) {
  return roomApi<MySharedEvent[]>(roomId, `/shared-events`, { method: "POST", body: { eventIds } });
}

// 기간 [from, to)와 겹치는 공유 일정 (최대 93일). from·to는 toISOString()(Z)로
export function fetchSharedEvents({ roomId, from, to }: { roomId: string; from: string; to: string }) {
  return roomApi<SharedEvent[]>(roomId, `/shared-events`, { query: { from, to } });
}

// 내 공유만
export function changeSharedEventDisplayMode({ roomId, id, displayMode }: { roomId: string; id: number; displayMode: SharedEventDisplayMode }) {
  return roomApi<MySharedEvent>(roomId, `/shared-events/${id}`, { method: "PATCH", body: { displayMode } });
}

// 내 공유만 (남의 공유·이미 뺀 공유는 404 SHARED_EVENT_NOT_FOUND)
export function unshareEvent({ roomId, id }: { roomId: string; id: number }) {
  return roomApi<void>(roomId, `/shared-events/${id}`, { method: "DELETE" });
}

export const MESSAGE_PAGE_SIZE = 50; // 서버가 한 번에 주는 채팅 개수

// 최신순. before가 있으면 그 메시지보다 오래된 것만 (위로 스크롤해 더 불러오기)
export function fetchMessages({ roomId, before }: { roomId: string; before?: number }) {
  return roomApi<RoomMessage[]>(roomId, `/messages`, { query: { before } });
}

// 1~1000자. 방 주소를 구독한 참여자 모두에게 CHAT_MESSAGE로도 간다 (나에게도)
// clientMessageId: 메시지마다 만든 id. 실패 뒤 같은 id로 다시 보내면 서버가 한 번만 저장한다
export function sendMessage({ roomId, content, clientMessageId }: { roomId: string; content: string; clientMessageId: string }) {
  return roomApi<RoomMessage>(roomId, `/messages`, { method: "POST", body: { content, clientMessageId } });
}

export function leaveRoom(roomId: string) {
  return roomApi<void>(roomId, `/members/me`, { method: "DELETE" });
}

export function deleteRoom(roomId: string) {
  return roomApi<void>(roomId, ``, { method: "DELETE" });
}
