"use client";

import { format } from "date-fns";
import { ChevronRight, Plus } from "lucide-react";
import Link from "next/link";
import { useState } from "react";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { browserTimeZone } from "@/shared/lib/date";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { isPastRoom, roomRangeText } from "../format";
import { useRooms } from "../hooks";

// /rooms: 내가 참여 중인 조율방. 끝 날짜가 지난 방은 흐리게
export function RoomListScreen() {
  const rooms = useRooms();
  const [today] = useState(() => format(new Date(), "yyyy-MM-dd"));
  const [myTimeZone] = useState(browserTimeZone);

  return (
    <main className="mx-auto flex w-full max-w-3xl min-w-0 flex-col gap-5 px-4 py-6 sm:px-8 sm:py-10">
      <div className="flex items-center">
        <h1 className="text-2xl font-semibold tracking-tight">일정 조율</h1>
        <Link href="/rooms/new" className={cn(buttonClass(), "ml-auto")}>
          <Plus className="h-4 w-4" aria-hidden />새 조율방
        </Link>
      </div>
      {rooms.isPending && <Spinner />}
      {rooms.isError && (
        <div className="flex items-center gap-3">
          <p className="text-sm text-red-600">{errorMessage(rooms.error)}</p>
          <Button variant="secondary" onClick={() => void rooms.refetch()}>
            다시 시도
          </Button>
        </div>
      )}
      {rooms.data?.length === 0 && (
        <div className={cn(cardClass, "flex flex-col items-center gap-3 py-10 text-center")}>
          <p className="text-sm text-muted">참여 중인 조율방이 없어요.</p>
          <Link href="/rooms/new" className={buttonClass()}>
            첫 조율방 만들기
          </Link>
        </div>
      )}
      <ul className="divide-y divide-line overflow-hidden rounded-card bg-white shadow-card empty:hidden">
        {rooms.data?.map((room) => {
          const past = isPastRoom(room, today);
          return (
            <li key={room.id}>
              <Link
                href={`/rooms/${room.id}`}
                className="group flex items-center gap-3 px-3 py-4 hover:bg-brand-soft/40 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-brand sm:gap-5 sm:px-5"
              >
                <time dateTime={room.startDate} aria-label={`조율 시작일 ${room.startDate}`} className={cn(
                  "flex w-12 shrink-0 flex-col items-center rounded-lg py-1.5 tabular-nums",
                  past ? "bg-field text-muted" : "bg-brand-soft text-brand-ink",
                )}>
                  <span className="text-xs">{Number(room.startDate.slice(5, 7))}월</span>
                  <span className="text-2xl font-semibold leading-tight">{Number(room.startDate.slice(8, 10))}</span>
                </time>
                <span className="min-w-0 flex-1">
                <span className="flex flex-wrap items-center gap-2 break-all font-semibold">
                  {room.name}
                  {room.isOwner && <span className="rounded-full bg-brand-soft px-2 text-[11px] font-semibold text-brand-ink">방장</span>}
                  {past && <span className="rounded-full bg-zinc-100 px-2 text-[11px] font-semibold text-zinc-600">지난 방</span>}
                </span>
                <span className="mt-1 block text-[13px] leading-5 text-muted">{roomRangeText(room, myTimeZone)}</span>
                </span>
                <ChevronRight size={16} aria-hidden className="shrink-0 text-muted group-hover:text-brand" />
              </Link>
            </li>
          );
        })}
      </ul>
    </main>
  );
}
