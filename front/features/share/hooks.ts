"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { calendarQueryKeys } from "@/features/calendar/hooks";
import { eventQueryKeys } from "@/features/event/hooks";
import { invalidateRoomShares } from "@/features/room/invalidate";
import { fetchMyShares, fetchPublicShares, fetchShare, fetchSharePreview, findShareTags, subscribeFromShare } from "./api";
import { MAX_SHARE_TAG_LENGTH } from "./tags";

// 공개 조회는 토큰 없이도 된다. 만료된 토큰의 갱신이 실패하면 Providers가 캐시를 비워 조회가 조용히 취소되므로,
// 이 훅을 쓰는 화면은 useSessionStatus()를 읽어 로그인 상태가 바뀌면 다시 그린다 (다시 그릴 때 토큰 없이 다시 조회한다)
export const shareQueryKeys = {
  lists: ["share", "list"] as const,
  list: (keyword: string, tag: string) => [...shareQueryKeys.lists, keyword, tag] as const,
  myLists: ["share", "mine"] as const,
  mine: (keyword: string) => [...shareQueryKeys.myLists, keyword] as const,
  tags: ["share", "tags"] as const,
  detail: (shareId: string) => ["share", "detail", shareId] as const,
  preview: (shareId: string, calendarId: number, from: string, to: string) => ["share", "preview", shareId, calendarId, from, to] as const,
};

export function usePublicShares(keyword: string, tag: string) {
  return useQuery({ queryKey: shareQueryKeys.list(keyword, tag), queryFn: () => fetchPublicShares(keyword, tag) });
}

export function useMyShares(keyword: string) {
  return useQuery({ queryKey: shareQueryKeys.mine(keyword), queryFn: () => fetchMyShares(keyword) });
}

export function useShareTagSuggestions(keyword: string) {
  const [search, setSearch] = useState("");

  useEffect(() => {
    const timer = window.setTimeout(() => setSearch(keyword), 250);
    return () => window.clearTimeout(timer);
  }, [keyword]);

  const suggestions = useQuery({
    queryKey: [...shareQueryKeys.tags, search],
    queryFn: () => findShareTags(search),
    enabled: search === keyword && search.length > 0 && search.length <= MAX_SHARE_TAG_LENGTH,
    retry: false,
  });
  return search === keyword ? suggestions.data ?? [] : [];
}

export function useShare(shareId: string) {
  return useQuery({ queryKey: shareQueryKeys.detail(shareId), queryFn: () => fetchShare(shareId) });
}

// 월간 미리보기 [from, to). 같은 캘린더에서 달을 바꾸는 동안만 이전 달을 그대로 둔다 (다른 캘린더 일정이 섞여 보이지 않게)
export function useSharePreview(params: { shareId: string; calendarId: number; from: Date; to: Date; timezone: string }) {
  const { shareId, calendarId, timezone } = params;
  const from = params.from.toISOString();
  const to = params.to.toISOString();
  return useQuery({
    queryKey: shareQueryKeys.preview(shareId, calendarId, from, to),
    queryFn: () => fetchSharePreview({ shareId, calendarId, from, to, timezone }),
    placeholderData: (previous, previousQuery) => (previousQuery?.queryKey[3] === calendarId ? previous : undefined),
  });
}

// 구독하면 사이드바 그룹과 내 달력 일정이 바뀐다
// 그룹 목록이 다시 올 때까지 기다린 뒤 성공으로 바꾼다 (그 전에 끝나면 방금 구독한 캘린더를 다시 고를 수 있어 409가 난다)
export function useSubscribeFromShare() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: subscribeFromShare,
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups }),
        queryClient.invalidateQueries({ queryKey: eventQueryKeys.all }),
        // 예전에 조율방에 공유한 캘린더면 가려졌던 공유가 다시 보인다
        invalidateRoomShares(queryClient),
      ]);
    },
  });
}
