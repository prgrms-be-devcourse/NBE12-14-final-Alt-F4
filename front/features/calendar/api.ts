import { api } from "@/shared/api/client";
import { IDEMPOTENCY_HEADER } from "@/shared/api/idempotency";
import type { CalendarCreateRequest, CalendarDetail, CalendarGroup, CalendarUpdateRequest } from "./types";

// ===== 그룹 (내 개인 폴더) =====

// 내 그룹 → 캘린더 → 카테고리를 한 번에
export function fetchGroups(): Promise<CalendarGroup[]> {
  return api<CalendarGroup[]>("/api/v1/groups");
}

export function createGroup({ name, idempotencyKey }: { name: string; idempotencyKey: string }) {
  return api<{ id: string }>("/api/v1/groups", { method: "POST", body: { name }, headers: { [IDEMPOTENCY_HEADER]: idempotencyKey } });
}

export function renameGroup({ id, name }: { id: string; name: string }) {
  return api<{ id: string }>(`/api/v1/groups/${id}`, { method: "PATCH", body: { name } });
}

// 캘린더가 들어 있는 그룹은 409로 막힌다
export function deleteGroup(id: string) {
  return api<void>(`/api/v1/groups/${id}`, { method: "DELETE" });
}

// ===== 캘린더 =====

export function createCalendar({ idempotencyKey, ...request }: CalendarCreateRequest & { idempotencyKey: string }) {
  return api<CalendarDetail>("/api/v1/calendars", { method: "POST", body: request, headers: { [IDEMPOTENCY_HEADER]: idempotencyKey } });
}

export function fetchCalendar(id: string) {
  return api<CalendarDetail>(`/api/v1/calendars/${id}`);
}

// OWNER만
export function updateCalendar({ id, body }: { id: string; body: CalendarUpdateRequest }) {
  return api<CalendarDetail>(`/api/v1/calendars/${id}`, { method: "PATCH", body });
}

// 내 화면에서 넣어 둘 그룹만 바꾼다 (다른 사람에게는 영향 없음)
export function moveCalendarGroup({ id, groupId }: { id: string; groupId: string }) {
  return api<CalendarDetail>(`/api/v1/calendars/${id}/group`, { method: "PATCH", body: { groupId } });
}

// 내 화면에서 보일지와 내 색 (역할과 상관없이). 모든 칸 보내기: color를 빼면 내 색이 지워지므로 지금 myColor를 같이 보낸다
export function changeCalendarDisplay({ id, isVisible, color }: { id: string; isVisible: boolean; color: string | null }) {
  return api<void>(`/api/v1/calendars/${id}/display`, { method: "PATCH", body: { isVisible, color } });
}

// 이 캘린더의 일정 알림을 받을지 (역할과 상관없이 이용 관계가 있으면 된다)
export function changeCalendarNotification({ id, enabled }: { id: string; enabled: boolean }) {
  return api<void>(`/api/v1/calendars/${id}/notification`, { method: "PATCH", body: { notificationEnabled: enabled } });
}

// OWNER만. 일정·카테고리·다른 사람의 이용 관계까지 모두 지운다 (되돌릴 수 없음)
export function deleteCalendar(id: string) {
  return api<void>(`/api/v1/calendars/${id}`, { method: "DELETE" });
}

// OWNER가 아닌 사람이 이 캘린더를 내 목록에서 빼기 (구독 해지)
export function leaveCalendar(id: string) {
  return api<void>(`/api/v1/calendars/${id}/subscription`, { method: "DELETE" });
}

// ===== 카테고리 (OWNER·EDITOR) =====

export function createCategory({ idempotencyKey, ...body }: { calendarId: string; name: string; color: string | null; idempotencyKey: string }) {
  return api<{ id: string }>("/api/v1/categories", { method: "POST", body, headers: { [IDEMPOTENCY_HEADER]: idempotencyKey } });
}

export function updateCategory({ id, name, color }: { id: string; name: string; color: string | null }) {
  return api<{ id: string }>(`/api/v1/categories/${id}`, { method: "PATCH", body: { name, color } });
}

// 이 카테고리를 단 일정은 남고 카테고리만 비워진다
export function deleteCategory(id: string) {
  return api<void>(`/api/v1/categories/${id}`, { method: "DELETE" });
}

// 내 화면에서만 이 카테고리 일정을 숨기기·다시 보이기 (편집 권한이 없어도 된다)
export function changeCategoryVisibility({ id, isVisible }: { id: string; isVisible: boolean }) {
  return api<void>(`/api/v1/categories/${id}/hidden`, { method: isVisible ? "DELETE" : "PUT" });
}
