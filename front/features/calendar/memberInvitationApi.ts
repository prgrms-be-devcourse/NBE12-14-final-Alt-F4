import { api } from "@/shared/api/client";
import type { CalendarRole } from "./types";

export type CalendarInvitationRole = Extract<CalendarRole, "VIEWER" | "EDITOR">;

export const calendarInvitationRoleLabels: Record<CalendarInvitationRole, string> = {
  VIEWER: "보기",
  EDITOR: "편집",
};

export type CalendarMemberInvitation = {
  id: string;
  calendarId: string;
  calendarName: string;
  inviterNickname: string;
  role: CalendarInvitationRole;
  status: "PENDING";
  createdAt: string;
};

export function sendCalendarMemberInvitation({ calendarId, inviteeTag, role }: {
  calendarId: string;
  inviteeTag: string;
  role: CalendarInvitationRole;
}) {
  return api<{ id: string }>(`/api/v1/calendars/${calendarId}/invitations`, {
    method: "POST",
    body: { inviteeTag, role },
  });
}

export function fetchCalendarMemberInvitations() {
  return api<CalendarMemberInvitation[]>("/api/v1/calendar-invitations");
}

export type CalendarInvitationResponse = { id: string } & ({ action: "accept"; groupId: string } | { action: "decline" });

export function respondToCalendarMemberInvitation(response: CalendarInvitationResponse) {
  return api<void>(`/api/v1/calendar-invitations/${response.id}/${response.action}`, {
    method: "POST",
    body: response.action === "accept" ? { groupId: response.groupId } : undefined,
  });
}
