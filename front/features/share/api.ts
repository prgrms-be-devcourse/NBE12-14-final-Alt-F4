import { api } from "@/shared/api/client";
import type {
  MyShare,
  ShareCreateRequest,
  ShareCreateResponse,
  ShareDetail,
  SharePreview,
  SharePage,
  ShareSummary,
  ShareUpdateRequest,
  ExploreHome,
  ExploreHomeUpdateRequest,
  SubscribeFromShareRequest,
  SubscribeFromShareResponse,
} from "./types";

export function createShare(body: ShareCreateRequest, image?: File) {
  const formData = new FormData();
  formData.append("request", new Blob([JSON.stringify(body)], { type: "application/json" }));
  if (image) formData.append("image", image);
  return api<ShareCreateResponse>("/api/v1/shares", { method: "POST", body: formData });
}

export function updateShare(shareId: string, body: ShareUpdateRequest, image?: File) {
  if (!image) return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}`, { method: "PATCH", body });
  const formData = new FormData();
  formData.append("request", new Blob([JSON.stringify(body)], { type: "application/json" }));
  formData.append("image", image);
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}`, { method: "PATCH", body: formData });
}

export function deleteShareImage(shareId: string) {
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}/image`, { method: "DELETE" });
}

export function deleteShare(shareId: string) {
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}`, { method: "DELETE" });
}

export function fetchPublicShares(keyword: string, tag: string, page: number) {
  return api<SharePage>("/api/v1/shares", { query: { keyword: keyword || undefined, tag: tag || undefined, page, size: 12 } });
}

export function fetchExploreHome() {
  return api<ExploreHome>("/api/v1/explore-home");
}

export function updateExploreHome(body: ExploreHomeUpdateRequest) {
  return api<ExploreHome>("/api/v1/admin/explore-home", { method: "PUT", body });
}

export function fetchMyShares(keyword: string) {
  return api<MyShare[]>("/api/v1/shares/mine", { query: { keyword: keyword || undefined } });
}

export function findShareTags(keyword: string) {
  return api<string[]>("/api/v1/shares/tags", { query: { keyword } });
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
