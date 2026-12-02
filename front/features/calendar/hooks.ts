"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { eventQueryKeys } from "@/features/event/hooks";
import { invalidateRoomShares } from "@/features/room/invalidate";
import {
  changeCalendarDisplay,
  changeCalendarNotification,
  changeCategoryVisibility,
  createCalendar,
  createCategory,
  createGroup,
  deleteCalendar,
  deleteCategory,
  deleteGroup,
  fetchCalendar,
  fetchGroups,
  leaveCalendar,
  moveCalendarGroup,
  renameGroup,
  updateCalendar,
  updateCategory,
} from "./api";
import type { CalendarGroup, CalendarSummary } from "./types";

export const calendarQueryKeys = {
  groups: ["calendar", "groups"] as const,
  detail: (id: number) => ["calendar", "detail", id] as const,
};

export function useGroups() {
  return useQuery({ queryKey: calendarQueryKeys.groups, queryFn: fetchGroups });
}

// 주소의 id가 숫자가 아니면 요청하지 않는다
export function useCalendar(id: number) {
  return useQuery({ queryKey: calendarQueryKeys.detail(id), queryFn: () => fetchCalendar(id), enabled: Number.isInteger(id) && id > 0 });
}

// 바꾼 뒤 다시 조회할 것: 사이드바(그룹·캘린더·카테고리), 필요하면 캘린더 상세와 일정
function useCalendarMutation<TArgs, TResult>(
  mutationFn: (args: TArgs) => Promise<TResult>,
  // rooms: 조율방 공유 일정·빈 시간 (캘린더 이름·삭제·구독 해지, 내 공유 목록의 카테고리)
  options: { events?: boolean; detail?: boolean; rooms?: boolean; shares?: boolean } = {},
) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups });
      if (options.detail) await queryClient.invalidateQueries({ queryKey: ["calendar", "detail"] });
      if (options.events) await queryClient.invalidateQueries({ queryKey: eventQueryKeys.all });
      if (options.rooms) await invalidateRoomShares(queryClient);
      if (options.shares) await queryClient.invalidateQueries({ queryKey: ["share"] });
    },
  });
}

export const useCreateGroup = () => useCalendarMutation(createGroup);
export const useRenameGroup = () => useCalendarMutation(renameGroup);
export const useDeleteGroup = () => useCalendarMutation(deleteGroup);

export const useCreateCalendar = () => useCalendarMutation(createCalendar);
export const useUpdateCalendar = () => useCalendarMutation(updateCalendar, { detail: true, rooms: true });
export const useMoveCalendarGroup = () => useCalendarMutation(moveCalendarGroup, { detail: true });
export const useDeleteCalendar = () => useCalendarMutation(deleteCalendar, { events: true, rooms: true, shares: true });
// 마지막 이용자가 구독을 취소하면 원본 캘린더도 삭제될 수 있다
export const useLeaveCalendar = () => useCalendarMutation(leaveCalendar, { events: true, rooms: true, shares: true });

// 내 화면 설정(캘린더 표시·카테고리 숨기기·알림)을 바꾸는 요청의 키 앞부분
// 앞부분이 같아서 isMutating({ mutationKey: displayMutationKey })가 세 종류를 함께 센다 (실시간 동기화도 이 값으로 기다린다)
export const displayMutationKey = ["calendar", "display"] as const;

type CalendarUpdate = (calendar: CalendarSummary) => CalendarSummary;

// 내 화면 설정: 누르자마자 그룹 목록에 반영하고, 실패하면 되돌린다
// 끝나면 목록과 일정을 다시 불러온다 (서버가 끈 캘린더·숨긴 카테고리의 일정을 빼고 주므로, 다시 켜면 일정을 새로 받아야 한다)
// 여러 번 빠르게 누르면 마지막 요청이 끝났을 때만 다시 불러온다 (중간 응답으로 체크가 깜빡이지 않게)
function useMyDisplayMutation<TArgs>(name: string, mutationFn: (args: TArgs) => Promise<void>, apply: (args: TArgs) => CalendarUpdate) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationKey: [...displayMutationKey, name],
    mutationFn,
    onMutate: async (args: TArgs) => {
      await queryClient.cancelQueries({ queryKey: calendarQueryKeys.groups });
      const previous = queryClient.getQueryData<CalendarGroup[]>(calendarQueryKeys.groups);
      const update = apply(args);
      queryClient.setQueryData<CalendarGroup[]>(calendarQueryKeys.groups, (groups) =>
        groups?.map((group) => ({ ...group, calendars: group.calendars.map(update) })),
      );
      return { previous };
    },
    onError: (_error, _variables, context) => {
      if (context?.previous) queryClient.setQueryData(calendarQueryKeys.groups, context.previous);
    },
    onSettled: async () => {
      if (queryClient.isMutating({ mutationKey: displayMutationKey }) > 1) return;
      await queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups });
      await queryClient.invalidateQueries({ queryKey: eventQueryKeys.all });
    },
  });
}

// 사이드바 체크박스 (끈 캘린더의 일정은 화면에서 바로 빠진다)
export const useChangeCalendarDisplay = () =>
  useMyDisplayMutation("calendar", changeCalendarDisplay, ({ id, isVisible }) => (calendar) =>
    calendar.id === id ? { ...calendar, isVisible } : calendar,
  );

// 카테고리 숨기기 (캘린더 설정의 카테고리 줄)
export const useChangeCategoryVisibility = () =>
  useMyDisplayMutation("category", changeCategoryVisibility, ({ id, isVisible }) => (calendar) => ({
    ...calendar,
    categories: calendar.categories.map((category) => (category.id === id ? { ...category, isVisible } : category)),
  }));

// 캘린더 알림 켜고 끄기 (캘린더 설정)
export const useChangeCalendarNotification = () =>
  useMyDisplayMutation("notification", changeCalendarNotification, ({ id, enabled }) => (calendar) =>
    calendar.id === id ? { ...calendar, notificationEnabled: enabled } : calendar,
  );

export const useCreateCategory = () => useCalendarMutation(createCategory);
export const useUpdateCategory = () => useCalendarMutation(updateCategory);
// 지운 카테고리를 단 일정은 카테고리가 비워지므로 일정도 다시 조회한다
export const useDeleteCategory = () => useCalendarMutation(deleteCategory, { events: true, rooms: true });
