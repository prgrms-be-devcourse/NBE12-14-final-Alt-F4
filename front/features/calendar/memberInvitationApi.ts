import { api } from "@/shared/api/client";
import type { CalendarRole } from "./types";

export type CalendarInvitationRole = Extract<CalendarRole, "VIEWER" | "EDITOR">;

export const calendarInvitationRoleLabels: Record<CalendarInvitationRole, string> = {
  VIEWER: "보기",
  EDITOR: "편집",
};

export type CalendarMemberInvitation = {
  id: number;
  calendarId: number;
  calendarName: string;
  inviterNickname: string;
  role: CalendarInvitationRole;
  status: "PENDING";
  createdAt: string;
};

export function sendCalendarMemberInvitation({ calendarId, inviteeTag, role }: {
  calendarId: number;
  inviteeTag: string;
  role: CalendarInvitationRole;
}) {
  return api<{ id: number }>(`/api/v1/calendars/${calendarId}/invitations`, {
    method: "POST",
    body: { inviteeTag, role },
  });
}

export function fetchCalendarMemberInvitations() {
  return api<CalendarMemberInvitation[]>("/api/v1/calendar-invitations");
}

export type CalendarInvitationResponse = { id: number } & ({ action: "accept"; groupId: number } | { action: "decline" });

export function respondToCalendarMemberInvitation(response: CalendarInvitationResponse) {
  return api<void>(`/api/v1/calendar-invitations/${response.id}/${response.action}`, {
    method: "POST",
    body: response.action === "accept" ? { groupId: response.groupId } : undefined,
  });
}
