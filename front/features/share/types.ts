// POST /api/v1/shares: 공유 정보 JSON 파트와 선택 이미지 파일로 공유 페이지를 등록한다
export type ShareCreateRequest = {
  title: string; // 255자 이하
  content: string | null;
  calendarIds: number[]; // 1개 이상, 모두 내가 OWNER
  isPublic: boolean;
};

export type ShareCreateResponse = { shareId: string };

export type ShareUpdateRequest = {
  title: string;
  content: string | null;
  isPublic: boolean;
};
