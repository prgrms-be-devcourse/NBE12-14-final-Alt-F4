import { api } from "@/shared/api/client";
import type { ShareCreateRequest, ShareCreateResponse, ShareUpdateRequest } from "./types";

export function createShare(body: ShareCreateRequest, image?: File) {
  const formData = new FormData();
  formData.append("request", new Blob([JSON.stringify(body)], { type: "application/json" }));
  if (image) formData.append("image", image);
  return api<ShareCreateResponse>("/api/v1/shares", { method: "POST", body: formData });
}

export function updateShare(shareId: string, body: ShareUpdateRequest) {
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}`, { method: "PATCH", body });
}

export function replaceShareImage(shareId: string, image: File) {
  const formData = new FormData();
  formData.append("image", image);
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}/image`, { method: "PUT", body: formData });
}

export function deleteShareImage(shareId: string) {
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}/image`, { method: "DELETE" });
}

export function deleteShare(shareId: string) {
  return api<void>(`/api/v1/shares/${encodeURIComponent(shareId)}`, { method: "DELETE" });
}
