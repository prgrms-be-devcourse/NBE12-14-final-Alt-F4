import { api } from "@/shared/api/client";
import type {
  ShareCreateRequest,
  ShareCreateResponse,
  ShareDetail,
  SharePreview,
  ShareSummary,
  SubscribeFromShareRequest,
  SubscribeFromShareResponse,
} from "./types";

export function createShare(body: ShareCreateRequest) {
  return api<ShareCreateResponse>("/api/v1/shares", { method: "POST", body });
}

export function fetchPublicShares(keyword: string) {
  return api<ShareSummary[]>("/api/v1/shares", { query: { keyword: keyword || undefined } });
}

export function fetchShare(shareId: string) {
  return api<ShareDetail>(`/api/v1/shares/${encodeURIComponent(shareId)}`);
}

export function fetchSharePreview(params: { shareId: string; calendarId: number; from: string; to: string; timezone: string }) {
  const { shareId, calendarId, ...query } = params;
  return api<SharePreview>(`/api/v1/shares/${encodeURIComponent(shareId)}/calendars/${calendarId}`, { query });
}

export function subscribeFromShare({ shareId, ...body }: SubscribeFromShareRequest & { shareId: string }) {
  return api<SubscribeFromShareResponse>(`/api/v1/shares/${encodeURIComponent(shareId)}/subscriptions`, { method: "POST", body });
}
