// 조율방. id는 숫자가 아니라 방 코드(문자열, Sqids)
// 조율 범위: startDate~endDate(마지막 날 포함)의 매일 dailyStartTime~dailyEndTime (timezone 기준 현지 값)
// 끝 시간이 시작보다 이르거나 같으면 다음 날로 넘어간다 (22:00~02:00, 00:00~00:00 = 24시간)
export type RoomSummary = {
  id: string;
  name: string;
  startDate: string; // yyyy-MM-dd
  endDate: string;
  dailyStartTime: string; // HH:mm(:ss)
  dailyEndTime: string;
  timezone: string;
  calendarId: number; // 확정 일정이 들어가는 공통 캘린더 (내 사이드바에도 보인다)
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
  endDate: string;
  dailyStartTime: string; // "09:00"
  dailyEndTime: string;
  timezone: string;
  groupId: number; // 공통 캘린더를 넣을 내 그룹
};

// ===== 초대 =====

// 태그로 찾은 회원 (닉네임을 보고 맞는 사람인지 확인한 뒤 초대한다)
export type UserTag = { tag: string; nickname: string };

// 지정 초대. id는 숫자 그대로, roomId는 방 코드
export type RoomInvitation = {
  id: number;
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
  endDate: string;
  dailyStartTime: string; // HH:mm:ss
  dailyEndTime: string;
  timezone: string;
  alreadyMember: boolean;
};

// 링크 수락·지정 초대 수락 결과: 이 방으로 이동한다
export type RoomJoinResponse = { roomId: string };
