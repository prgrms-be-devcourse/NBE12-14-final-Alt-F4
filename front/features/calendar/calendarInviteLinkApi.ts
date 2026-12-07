import { api } from "@/shared/api/client";
import type { CalendarRole } from "./types";

export type CalendarInviteLinkRole = Extract<CalendarRole, "VIEWER" | "EDITOR">;

type IssuedCalendarInviteLink = {
  token: string;
  role: CalendarInviteLinkRole;
  expiresAt: string;
  createdAt: string;
};

type CalendarInviteLinkPreview = {
  calendarId: string;
  calendarName: string;
  role: CalendarInviteLinkRole;
  expiresAt: string;
  alreadyMember: boolean;
};

export function issueCalendarInviteLink(calendarId: string, role: CalendarInviteLinkRole) {
  return api<IssuedCalendarInviteLink>(`/api/v1/calendars/${calendarId}/invite-links`, { method: "POST", body: { role } });
}

export function revokeCalendarInviteLink(calendarId: string) {
  return api<void>(`/api/v1/calendars/${calendarId}/invite-links`, { method: "DELETE" });
}

export function fetchCalendarInviteLink(token: string) {
  return api<CalendarInviteLinkPreview>(`/api/v1/calendar-invite-links/${encodeURIComponent(token)}`);
}

export function acceptCalendarInviteLink(token: string, groupId: string) {
  return api<{ calendarId: string }>(`/api/v1/calendar-invite-links/${encodeURIComponent(token)}/accept`, {
    method: "POST",
    body: { groupId },
  });
}
