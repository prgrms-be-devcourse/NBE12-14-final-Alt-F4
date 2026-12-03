"use client";

import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { calendarQueryKeys } from "@/features/calendar/hooks";
import { eventQueryKeys } from "@/features/event/hooks";
import { invalidateRoomShares } from "@/features/room/invalidate";
import { fetchExploreHome, fetchMyShares, fetchPublicShares, fetchShare, fetchSharePreview, findShareTags, subscribeFromShare } from "./api";
import { MAX_SHARE_TAG_LENGTH } from "./tags";

// 공개 조회는 토큰 없이도 된다. 로그인 상태가 바뀌면 토큰 없이 다시 조회한다.
export const shareQueryKeys = {
  lists: ["share", "list"] as const,
  list: (keyword: string, tag: string) => [...shareQueryKeys.lists, keyword, tag] as const,
  exploreHome: () => ["share", "explore-home"] as const,
  myLists: ["share", "mine"] as const,
  mine: (keyword: string) => [...shareQueryKeys.myLists, keyword] as const,
  tags: ["share", "tags"] as const,
  detail: (shareId: string) => ["share", "detail", shareId] as const,
  preview: (shareId: string, calendarId: number, from: string, to: string) => ["share", "preview", shareId, calendarId, from, to] as const,
};

export function usePublicShares(keyword: string, tag: string, enabled = true) {
  return useInfiniteQuery({
    queryKey: shareQueryKeys.list(keyword, tag),
    initialPageParam: 0,
    queryFn: ({ pageParam }) => fetchPublicShares(keyword, tag, pageParam),
    getNextPageParam: (lastPage) => lastPage.last ? undefined : lastPage.number + 1,
    enabled,
  });
}

export function useExploreHome(enabled = true) {
  return useQuery({ queryKey: shareQueryKeys.exploreHome(), queryFn: fetchExploreHome, enabled });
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

// 구독하면 사이드바 그룹과 내 달력 일정이 바뀐다.
export function useSubscribeFromShare() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: subscribeFromShare,
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups }),
        queryClient.invalidateQueries({ queryKey: eventQueryKeys.all }),
        invalidateRoomShares(queryClient),
      ]);
    },
  });
}
