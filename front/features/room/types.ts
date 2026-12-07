// 조율방. id는 숫자가 아니라 방 코드(문자열, Sqids)
// 조율 범위: startDate~endDate(마지막 날 포함)의 매일 dailyStartTime~dailyEndTime (timezone 기준 현지 값)
// endDate가 null이면 끝 없음: 시작 날짜부터 계속 조율한다 (방은 삭제 전까지 남는다)
// 끝 시간이 시작보다 이르거나 같으면 다음 날로 넘어간다 (22:00~02:00, 00:00~00:00 = 24시간)
export type RoomSummary = {
  id: string;
  name: string;
  startDate: string; // yyyy-MM-dd
  endDate: string | null; // null = 끝 없음
  dailyStartTime: string; // HH:mm(:ss)
  dailyEndTime: string;
  timezone: string;
  calendarId: string; // 확정 일정이 들어가는 공통 캘린더 (내 사이드바에도 보인다)
  isOwner: boolean;
};

export type RoomMember = {
  tag: string; // 회원 태그. 화면에는 "닉네임#태그"
  nickname: string;
  isOwner: boolean;
  joinedAt: string;
};

export type RoomDetail = RoomSummary & {
  ownerTag: string;
  members: RoomMember[];
  createdAt: string;
};

export type RoomCreateRequest = {
  name: string;
  startDate: string;
  endDate?: string; // 빼면 끝 없음
  dailyStartTime: string; // "09:00"
  dailyEndTime: string;
  timezone: string;
  groupId: string; // 공통 캘린더를 넣을 내 그룹
};

// ===== 초대 =====

// 태그로 찾은 회원 (닉네임을 보고 맞는 사람인지 확인한 뒤 초대한다)
export type UserTag = { tag: string; nickname: string };

// 지정 초대. id는 숫자 그대로, roomId는 방 코드
export type RoomInvitation = {
  id: string;
  roomId: string;
  roomName: string;
  inviterNickname: string;
  status: "PENDING" | "ACCEPTED" | "DECLINED";
  createdAt: string;
};

// 초대 링크 발급 결과. token 원문은 이 응답에서만 볼 수 있다 (서버에는 해시만 있다)
export type InviteLink = { token: string; createdAt: string };

// 초대 링크 확인 (참여 전이라 참여자·공유 일정은 없다). alreadyMember면 "방으로 이동"
export type InvitePreview = {
  roomId: string;
  name: string;
  ownerNickname: string;
  startDate: string; // yyyy-MM-dd
  endDate: string | null; // null = 끝 없음
  dailyStartTime: string; // HH:mm:ss
  dailyEndTime: string;
  timezone: string;
  alreadyMember: boolean;
};

// 링크 수락·지정 초대 수락 결과: 이 방으로 이동한다
export type RoomJoinResponse = { roomId: string };

// ===== 공유 일정 =====

// TIME_ONLY: 시간만 / CALENDAR_NAME_AND_TIME: 캘린더 이름도
export type SharedEventDisplayMode = "TIME_ONLY" | "CALENDAR_NAME_AND_TIME";

// 공유한 본인에게 돌려주는 응답 (공유, 표시 방식 변경)
export type MySharedEvent = { id: string; eventId: string; displayMode: SharedEventDisplayMode };

// 방의 공유 일정 한 줄. 반복 일정은 조율 기간 안 회차마다 같은 id로 여러 줄이 온다
// 다른 참여자의 줄에는 제목·eventId가 없다 (화면에서 숨기는 게 아니라 응답에 없다)
export type SharedEvent = {
  id: string; // 공유 id (일정 id 아님). 표시 방식 변경·공유 빼기에 쓴다
  tag: string; // 공유한 회원의 태그 (방 상세 members[].tag와 같다)
  nickname: string;
  isMine: boolean;
  displayMode: SharedEventDisplayMode;
  calendarName: string | null; // CALENDAR_NAME_AND_TIME일 때만
  title: string | null; // 내 공유만
  eventId: string | null; // 내 공유만
  calendarId: string | null;
  categoryId: string | null;
  startAt: string;
  endAt: string;
  isAllDay: boolean;
};

// 조율방 채팅 메시지. senderTag로 내 메시지를 가른다. 나간 사람의 메시지도 그대로 온다
// clientMessageId: 보낸 화면이 만든 id (이전 메시지는 null)
export type RoomMessage = { id: string; senderTag: string; nickname: string; content: string; clientMessageId: string | null; createdAt: string };

// 방 주소(/topic/rooms/{방 코드})로 오는 신호. 채팅만 내용이 같이 오고, 나머지는 "다시 조회하라"는 뜻이다
export type RoomSignal =
  | { type: "CHAT_MESSAGE"; roomId: string; message: RoomMessage; occurredAt: string }
  | {
      type: "SHARED_EVENTS_CHANGED" | "ROOM_EVENTS_CHANGED" | "MEMBERS_CHANGED" | "ROOM_DELETED";
      roomId: string;
      message: null;
      occurredAt: string;
    };

export type PendingMessage = { clientMessageId: string; content: string; status: "sending" | "failed" };
