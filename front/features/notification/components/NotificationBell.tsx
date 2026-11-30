"use client";

import { Bell } from "lucide-react";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { AcceptInvitationDialog } from "@/features/room/components/ReceivedInvitations";
import { useInvitations } from "@/features/room/hooks";
import type { RoomInvitation } from "@/features/room/types";
import { IconButton } from "@/shared/ui/IconButton";
import { NotificationDrawer } from "./NotificationDrawer";
import { useNotificationStream, useUnreadNotificationCount } from "../hooks";

export function NotificationBell() {
  const router = useRouter();
  const [open, setOpen] = useState(false);
  // 받은 조율방 초대를 수락하는 창: 서랍 안에 그리면 그 창의 Esc가 서랍까지 닫아서 서랍 바깥(형제)에 그린다
  const [accepting, setAccepting] = useState<RoomInvitation | null>(null);
  const unread = useUnreadNotificationCount(true);
  // 초대는 실시간으로 오지 않아서 60초마다 다시 조회한다 (조회가 실패하면 알림 수만 센다)
  const invitations = useInvitations({ refetchInterval: 60_000 });
  const unreadCount = unread.data?.count ?? 0;
  const invitationCount = invitations.data?.length ?? 0;
  const count = unreadCount + invitationCount;
  const label = [
    "알림",
    unreadCount > 0 && `읽지 않은 알림 ${unreadCount}개`,
    invitationCount > 0 && `받은 초대 ${invitationCount}개`,
  ]
    .filter(Boolean)
    .join(", ");

  useNotificationStream(true);

  return (
    <>
      <div className="relative">
        <IconButton
          label={label}
          onClick={() => setOpen(true)}
          aria-expanded={open}
          className="text-zinc-500 hover:bg-brand-soft hover:text-brand-ink"
        >
          <Bell className="h-5 w-5" aria-hidden />
        </IconButton>
        {count > 0 && (
          <span
            aria-hidden
            className="pointer-events-none absolute -right-1 -top-1 flex h-[18px] min-w-[18px] items-center justify-center rounded-full border-2 border-white bg-red-600 px-1 text-[9px] leading-none font-bold text-white"
          >
            {count > 99 ? "99+" : count}
          </span>
        )}
      </div>
      {open && <NotificationDrawer unreadCount={unreadCount} onAcceptInvitation={setAccepting} onClose={() => setOpen(false)} />}
      {accepting && (
        <AcceptInvitationDialog
          invitation={accepting}
          onClose={() => setAccepting(null)}
          onAccepted={(roomId) => {
            setAccepting(null);
            setOpen(false);
            router.push(`/rooms/${encodeURIComponent(roomId)}`);
          }}
        />
      )}
    </>
  );
}
