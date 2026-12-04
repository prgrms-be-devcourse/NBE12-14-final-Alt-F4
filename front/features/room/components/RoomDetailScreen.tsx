"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState, type ReactNode } from "react";
import { errorMessage } from "@/shared/api/errors";
import { browserTimeZone } from "@/shared/lib/date";
import { cardClass } from "@/shared/ui/card";
import { CopyButton } from "@/shared/ui/CopyButton";
import { Spinner } from "@/shared/ui/Spinner";
import { useMe } from "@/features/auth/hooks";
import { ROOM_UNAVAILABLE } from "../api";
import { roomRangeText } from "../format";
import { useRoom, useRoomChannel } from "../hooks";
import { memberColor } from "../sharedLayout";
import { MessageCircle, Users, X } from "lucide-react";
import { BackLink } from "@/shared/ui/BackLink";
import { Button, buttonClass } from "@/shared/ui/Button";
import { RoomActions } from "./RoomActions";
import { RoomCalendar } from "./RoomCalendar";
import { RoomChatPanel } from "./RoomChatPanel";
import { InviteLinkSection, TagInviteSection } from "./RoomInviteSections";

// /rooms/[roomId]: 조율 달력, 방 정보, 참여자 채팅
export function RoomDetailScreen({ roomId }: { roomId: string }) {
  const room = useRoom(roomId);
  const router = useRouter();
  const leaving = useRef(false);
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const [panel, setPanel] = useState<"info" | "chat" | null>(null);
  const [freeTimesContainer, setFreeTimesContainer] = useState<HTMLDivElement | null>(null);
  const infoOpen = panel === "info";
  const chatOpen = panel === "chat";
  const me = useMe();
  const [unread, setUnread] = useState(0);
  const [myTimeZone] = useState(browserTimeZone);
  // 방 화면을 보는 동안 채팅·방 신호를 받는다. 방이 삭제되면 목록으로
  useRoomChannel(room.data?.id, () => {
    if (leaving.current) return;
    leaving.current = true;
    window.alert("삭제된 방이에요.");
    router.replace("/rooms");
  }, message => {
    if ((!chatOpen || document.hidden) && message.senderTag !== me.data?.tag) setUnread(count => count + 1);
  });
  useEffect(() => {
    function seen() { if (chatOpen && !document.hidden) setUnread(0); }
    document.addEventListener("visibilitychange", seen);
    return () => document.removeEventListener("visibilitychange", seen);
  }, [chatOpen]);

  useEffect(() => {
    function unavailable(event: Event) {
      if (!leaving.current && (event as CustomEvent<string>).detail.toUpperCase() === roomId) {
        leaving.current = true;
        router.replace("/rooms");
        window.alert("삭제됐거나 이미 나간 방이에요.");
      }
    }
    window.addEventListener(ROOM_UNAVAILABLE, unavailable);
    return () => window.removeEventListener(ROOM_UNAVAILABLE, unavailable);
  }, [roomId, router]);

  if (room.isPending) return <Spinner fullScreen />;
  if (room.isError) {
    return (
      <main className="flex flex-col items-center gap-3 px-4 py-24 text-center">
        <p className="text-sm text-zinc-600">{errorMessage(room.error)}</p>
        <Link href="/rooms" className={buttonClass("secondary")}>
          목록으로
        </Link>
      </main>
    );
  }

  return (
    <main className="flex w-full min-w-0 flex-col gap-3 p-3 sm:p-5">
      <header className="flex flex-wrap items-center justify-between gap-x-5 gap-y-3">
        <div className="flex min-w-0 items-start gap-1">
        <BackLink href="/rooms" label="목록으로" />
        <div className="min-w-0">
          <div className="flex items-center gap-2">
        <h1 className="break-all text-2xl font-semibold tracking-tight">{room.data.name}</h1>
        {room.data.isOwner && <span className="shrink-0 rounded-full bg-brand-soft px-2 py-0.5 text-xs text-brand-ink">방장</span>}
        </div>
          <p className="mt-1 text-sm leading-5 text-muted">{roomRangeText(room.data, myTimeZone)}</p>
        </div>
        </div>
        <div className="flex flex-wrap items-center gap-2">
        <Button variant="secondary" size="sm" className="aria-expanded:bg-brand-soft aria-expanded:text-brand-ink" aria-expanded={chatOpen} onClick={() => { setPanel(chatOpen ? null : "chat"); setUnread(0); }}>
          <MessageCircle size={16} />채팅
          {unread > 0 && <span className="rounded-full bg-brand px-1.5 text-xs text-white tabular-nums" aria-label={`새 메시지 ${unread}개`}>{unread}</span>}
        </Button>
        <Button variant="secondary" size="sm" className="aria-expanded:bg-brand-soft aria-expanded:text-brand-ink" aria-expanded={infoOpen} onClick={() => setPanel(infoOpen ? null : "info")}><Users size={16} />방 정보</Button>
        </div>
      </header>
      {room.data.isOwner && room.data.members.length === 1 && !infoOpen && <button className="self-start text-sm text-brand" onClick={() => setPanel("info")}>아직 혼자예요. 방 정보에서 사람을 초대하세요.</button>}
      <div className="flex min-w-0 gap-3">
        <div className="min-w-0 flex-1">
          <RoomCalendar
            room={room.data}
            onRefetchRoom={() => void room.refetch()}
            freeTimesContainer={freeTimesContainer}
            onSuggestTime={message => {
              setDrafts(previous => ({ ...previous, [roomId]: [previous[roomId], message].filter(Boolean).join("\n") }));
              setUnread(0);
              setPanel("chat");
            }}
            onFreeTimeSelected={() => {
              if (!window.matchMedia("(min-width: 64rem)").matches) setPanel(null);
            }}
          />
        </div>
        {panel && <RoomSidePanel title={chatOpen ? "채팅" : "방 정보"} onClose={() => setPanel(null)}>
          {chatOpen ? <RoomChatPanel key={roomId} roomId={room.data.id} text={drafts[roomId] ?? ""} setText={text => setDrafts(previous => ({ ...previous, [roomId]: text }))} /> : <>
            {/* 방 주소: 참여자끼리 방을 열 때 쓴다 (참여 전에는 방 상세가 404라 초대에는 초대 링크를 쓴다) */}
            <div className="flex flex-wrap items-center gap-2 text-sm">
              <span className="text-muted">방 코드</span>
              <span className="font-semibold tracking-wide">{room.data.id}</span>
              <CopyButton text={() => `${window.location.origin}/rooms/${encodeURIComponent(room.data.id)}`} label="방 주소 복사" />
              <span className="text-xs text-muted">참여자끼리 방을 열 때 쓰는 주소예요. 초대는 초대 링크로 해요.</span>
            </div>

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

            <RoomActions room={room.data} onLeaving={value => { leaving.current = value; }} />
            <div ref={setFreeTimesContainer} />
          </>}
        </RoomSidePanel>}
      </div>
    </main>
  );
}

function RoomSidePanel({ title, children, onClose }: { title: string; children: ReactNode; onClose: () => void }) {
  const ref = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const dialog = ref.current;
    if (!dialog) return;
    const desktop = window.matchMedia("(min-width: 64rem)");
    function sync() {
      dialog!.close();
      if (desktop.matches) dialog!.show();
      else dialog!.showModal();
    }
    sync();
    desktop.addEventListener("change", sync);
    return () => desktop.removeEventListener("change", sync);
  }, []);
  return <dialog ref={ref} aria-label={title} onCancel={e => { if (e.target === e.currentTarget) onClose(); }}
    onKeyDown={(e) => { if (e.key === "Escape" && e.target instanceof Element && e.target.closest("dialog") === ref.current) onClose(); }}
    className="fixed inset-y-0 left-auto right-0 m-0 h-dvh max-h-dvh w-[min(360px,100vw)] overflow-y-auto bg-white p-4 shadow-card backdrop:bg-black/25 lg:static lg:h-fit lg:max-h-[86dvh] lg:shrink-0 lg:rounded-card">
    <div className="flex flex-col gap-4"><div className="flex justify-between"><h2 className="font-semibold">{title}</h2>
    <button aria-label={`${title} 닫기`} onClick={onClose}><X size={18} /></button></div>{children}</div>
  </dialog>;
}
