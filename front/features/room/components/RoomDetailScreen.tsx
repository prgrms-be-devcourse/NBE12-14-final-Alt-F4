"use client";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { errorMessage } from "@/shared/api/errors";
import { browserTimeZone } from "@/shared/lib/date";
import { cardClass } from "@/shared/ui/card";
import { CopyButton } from "@/shared/ui/CopyButton";
import { Spinner } from "@/shared/ui/Spinner";
import { roomRangeText } from "../format";
import { useRoom, useRoomChannel } from "../hooks";
import { memberColor } from "../sharedLayout";
import { RoomCalendar } from "./RoomCalendar";
import { RoomChatPanel } from "./RoomChatPanel";
import { InviteLinkSection, TagInviteSection } from "./RoomInviteSections";

// /rooms/[roomId]: 조율 범위, 참여자, (방장) 초대, 공유 일정 달력. 빈 시간·확정·채팅은 뒤에 붙인다
export function RoomDetailScreen() {
  const roomId = useParams<{ roomId: string }>().roomId;
  const room = useRoom(roomId);
  const router = useRouter();
  const [myTimeZone] = useState(browserTimeZone);
  // 방 화면을 보는 동안 채팅·방 신호를 받는다. 방이 삭제되면 목록으로
  useRoomChannel(room.data?.id, () => {
    window.alert("삭제된 방이에요.");
    router.replace("/rooms");
  });

  if (room.isPending) return <Spinner fullScreen />;
  if (room.isError) {
    return (
      <main className="flex flex-col items-center gap-3 px-4 py-24 text-center">
        <p className="text-sm text-zinc-600">{errorMessage(room.error)}</p>
        <Link href="/rooms" className="text-sm text-brand hover:underline">
          목록으로
        </Link>
      </main>
    );
  }

  return (
    <main className="flex w-full flex-col gap-7 px-4 py-8 sm:px-6">
      {/* 정보·참여자·초대 카드는 좁게, 달력만 화면 너비로 */}
      <div className="mx-auto flex w-full max-w-2xl flex-col gap-6">
        <div className="flex items-center gap-2">
          <h1 className="min-w-0 break-words text-[22px] font-semibold">{room.data.name}</h1>
          {room.data.isOwner && <span className="rounded-full bg-brand-soft px-2 text-xs font-semibold text-brand-ink">방장</span>}
          <Link href="/rooms" className="ml-auto shrink-0 text-sm text-brand hover:underline">
            목록으로
          </Link>
        </div>
        {/* 방 주소: 참여자끼리 방을 열 때 쓴다 (참여 전에는 방 상세가 404라 초대에는 초대 링크를 쓴다) */}
        <div className="flex flex-wrap items-center gap-2 text-sm">
          <span className="text-muted">방 코드</span>
          <span className="font-semibold tracking-wide">{room.data.id}</span>
          <CopyButton text={() => `${window.location.origin}/rooms/${encodeURIComponent(room.data.id)}`} label="방 주소 복사" />
          <span className="text-xs text-muted">참여자끼리 방을 열 때 쓰는 주소예요. 초대는 초대 링크로 해요.</span>
        </div>
        <p className="text-sm text-zinc-600">{roomRangeText(room.data, myTimeZone)}</p>
        <p className="text-sm">
          <Link href="/calendar" className="text-brand hover:underline">
            캘린더에서 보기
          </Link>
          <span className="text-zinc-500"> · 확정한 일정은 사이드바의 이 방 캘린더에 보여요.</span>
        </p>

        <section className={`${cardClass} flex flex-col gap-3`}>
          <h2 className="text-base font-semibold">참여자 {room.data.members.length}명</h2>
          <ul className="flex flex-col gap-1">
            {room.data.members.map((member, index) => (
              <li key={member.tag} className="flex items-center gap-2 text-sm">
                {/* 달력의 사람별 색과 같다 (참여 순서) */}
                <span aria-hidden className="h-2.5 w-2.5 shrink-0 rounded-full" style={{ backgroundColor: memberColor(index) }} />
                <span>
                  {member.nickname}
                  <span className="text-zinc-400">#{member.tag}</span>
                </span>
                {member.isOwner && <span className="rounded-full bg-zinc-100 px-2 text-[11px] font-semibold text-zinc-600">방장</span>}
              </li>
            ))}
          </ul>
        </section>

        {room.data.isOwner && (
          <>
            <TagInviteSection roomId={room.data.id} />
            <InviteLinkSection roomId={room.data.id} />
          </>
        )}

        <RoomChatPanel roomId={room.data.id} />
      </div>

      <RoomCalendar room={room.data} onRefetchRoom={() => void room.refetch()} />
    </main>
  );
}
