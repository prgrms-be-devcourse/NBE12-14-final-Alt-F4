// 공유 페이지: 캘린더 여러 개를 묶어 공개한 페이지. shareId는 숫자가 아닌 공개 코드다
// 조회 세 개(목록·상세·캘린더 미리보기)는 로그인하지 않아도 부를 수 있고, 공개 공유만 돌려준다
// 만들기와 구독은 로그인이 필요하다

// POST /api/v1/shares: 공유 정보 JSON 파트와 선택 이미지 파일로 공유 페이지를 등록한다
export type ShareCreateRequest = {
  title: string; // 255자 이하
  content: string | null;
  calendarIds: string[]; // 1개 이상, 모두 내가 OWNER
  isPublic: boolean;
  tags: string[];
};

export type ShareCreateResponse = { shareId: string };

export type ShareUpdateRequest = {
  title: string;
  content: string | null;
  isPublic: boolean;
  calendarIds?: string[];
  tags?: string[];
};

// GET /api/v1/shares?keyword=&tag=: 공개 공유 목록 (제목·설명·태그 검색과 태그 필터)
export type ShareSummary = { shareId: string; title: string; content: string | null; imageUrl: string | null };
export type SharePage = {
  content: ShareSummary[];
  totalPages: number;
  totalElements: number;
  number: number;
  first: boolean;
  last: boolean;
};

export type ExploreHomeCategory = {
  id: string;
  displayOrder: number;
  categoryName: string;
  shareIds: string[];
};
export type ExploreHome = { categories: ExploreHomeCategory[] };
export type ExploreHomeUpdateRequest = {
  categories: Array<Omit<ExploreHomeCategory, "id"> & { id: string | null }>;
};

// GET /api/v1/shares/mine: 내가 만든 공유 페이지 목록
export type MyShare = ShareSummary & {
  isPublic: boolean;
  calendars: Array<{ calendarId: string; name: string }>;
  tags: string[];
};

// GET /api/v1/shares/{shareId}
export type ShareDetail = ShareSummary & { calendars: Array<{ calendarId: string; name: string }> };

// GET /api/v1/shares/{shareId}/calendars/{calendarId}?from&to&timezone: 구독 전 미리보기
// 반복 일정은 회차마다 한 줄이다 (occurrenceStart로 구분). 카테고리는 기간에 일정이 없어도 모두 온다
export type SharePreviewCategory = { id: string; name: string; color: string | null };
export type SharePreviewEvent = {
  id: string;
  categoryId: string | null;
  title: string;
  startAt: string;
  endAt: string;
  isAllDay: boolean;
  occurrenceStart: string;
};
export type SharePreview = { calendarId: string; categories: SharePreviewCategory[]; events: SharePreviewEvent[] };

// POST /api/v1/shares/{shareId}/subscriptions: 고른 캘린더를 이름이 같은 내 그룹에 구독한다 (없으면 그룹을 만든다)
// 하나라도 실패하면(이미 내 목록에 있음 등) 전부 실패한다
export type SubscribeFromShareRequest = { groupName: string; calendarIds: string[] }; // groupName 100자 이하
export type SubscribeFromShareResponse = { subscriptionIds: string[] };
