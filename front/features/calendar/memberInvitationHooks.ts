"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { eventQueryKeys } from "@/features/event/hooks";
import { invalidateRoomShares } from "@/features/room/invalidate";
import { hasCode } from "@/shared/api/errors";
import { calendarQueryKeys } from "./hooks";
import {
  fetchCalendarMemberInvitations,
  respondToCalendarMemberInvitation,
  type CalendarMemberInvitation,
} from "./memberInvitationApi";

const invitationsKey = ["calendar", "member-invitations"] as const;

export function useCalendarMemberInvitations(options: { refetchInterval?: number; refetchOnMount?: "always" } = {}) {
  return useQuery({ queryKey: invitationsKey, queryFn: fetchCalendarMemberInvitations, ...options });
}

export function useRespondToCalendarMemberInvitation() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: respondToCalendarMemberInvitation,
    onSuccess: async (_result, response) => {
      queryClient.setQueryData<CalendarMemberInvitation[]>(invitationsKey, (invitations) =>
        invitations?.filter((invitation) => invitation.id !== response.id),
      );
      const refresh = [queryClient.invalidateQueries({ queryKey: invitationsKey })];
      if (response.action === "accept") {
        refresh.push(
          queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups }),
          queryClient.invalidateQueries({ queryKey: eventQueryKeys.all }),
          // 예전에 조율방에 공유한 캘린더면 가려졌던 공유가 다시 보인다
          invalidateRoomShares(queryClient),
        );
      }
      await Promise.all(refresh);
    },
    onError: async (error) => {
      if (hasCode(error, "INVITATION_NOT_FOUND") || hasCode(error, "INVITATION_ALREADY_RESPONDED")) {
        await queryClient.invalidateQueries({ queryKey: invitationsKey });
      }
      if (hasCode(error, "GROUP_NOT_FOUND")) {
        await queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups });
      }
    },
  });
}
