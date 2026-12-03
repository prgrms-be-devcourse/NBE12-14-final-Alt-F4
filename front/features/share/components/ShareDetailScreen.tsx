"use client";

import { ChevronLeft } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useState } from "react";
import { useSessionStatus } from "@/features/auth/hooks";
import { errorMessage, hasCode } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { useShare } from "../hooks";
import { ShareCoverImage } from "./ShareCoverImage";
import { ShareMonthPreview } from "./ShareMonthPreview";
import { ShareSubscribeSection } from "./ShareSubscribeSection";

// /shares/[shareId]: 공개 공유 페이지 (로그인하지 않아도 보인다)
// 묶인 캘린더를 하나씩 골라 월간 미리보기로 보고, 로그인했으면 내 목록에 구독한다
export function ShareDetailScreen() {
  useSessionStatus(); // 로그인 상태가 바뀌면 다시 그려 조회를 다시 한다 (hooks.ts 참고)
  const shareId = useParams<{ shareId: string }>().shareId;
  const share = useShare(shareId);
  const [picked, setPicked] = useState<number | null>(null);

  if (share.isPending) return <Spinner fullScreen />;
  if (share.isError) {
    const notFound = hasCode(share.error, "SHARE_NOT_FOUND");
    return (
      <main className="flex flex-1 flex-col items-center gap-3 px-4 py-24 text-center">
        <p className="text-sm text-zinc-600">{notFound ? "공개 캘린더가 없거나 비공개로 바뀌었어요." : errorMessage(share.error)}</p>
        {notFound ? (
          <Link href="/explore" className={buttonClass("secondary")}>
            둘러보기로
          </Link>
        ) : (
          <Button variant="secondary" onClick={() => void share.refetch()}>
            다시 시도
          </Button>
        )}
      </main>
    );
  }

  const { calendars } = share.data;
  // 고른 캘린더가 공유에서 빠졌으면 첫 캘린더로
  const calendarId = calendars.some((calendar) => calendar.calendarId === picked) ? picked : (calendars[0]?.calendarId ?? null);

  return (
    <main className="mx-auto flex w-full max-w-[1160px] flex-col gap-4 px-4 py-6 sm:px-8 sm:py-8">
      <Link href="/explore" className="flex items-center gap-0.5 self-start text-sm text-brand hover:text-brand-hover">
        <ChevronLeft className="h-4 w-4" aria-hidden />
        둘러보기로
      </Link>
      {share.data.imageUrl && <ShareCoverImage src={share.data.imageUrl} className="aspect-video max-h-72" />}
      <div className="flex flex-col gap-1.5">
        <h1 className="text-[22px] font-semibold sm:text-[26px]">{share.data.title}</h1>
        {share.data.content && <p className="whitespace-pre-line text-sm leading-[1.55] text-zinc-600">{share.data.content}</p>}
      </div>

      {calendars.length === 0 ? (
        <div className={cn(cardClass, "py-10 text-center text-sm text-muted")}>공유된 캘린더가 없어요.</div>
      ) : (
        <>
          <div role="group" aria-label="미리 볼 캘린더" className="flex flex-wrap gap-1.5">
            {calendars.map((calendar) => {
              const on = calendar.calendarId === calendarId;
              return (
                <button
                  key={calendar.calendarId}
                  type="button"
                  aria-pressed={on}
                  onClick={() => setPicked(calendar.calendarId)}
                  className={cn(
                    "h-8 rounded-full border px-3.5 text-[13px] outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
                    on ? "border-transparent bg-brand-soft font-semibold text-brand-ink" : "border-line-strong bg-white text-zinc-700 hover:bg-zinc-50",
                  )}
                >
                  {calendar.name}
                </button>
              );
            })}
          </div>
          <div className="flex flex-wrap items-start gap-5">
            <div className="min-w-0 flex-[999_1_520px]">{calendarId !== null && <ShareMonthPreview shareId={share.data.shareId} calendarId={calendarId} calendarName={calendars.find((calendar) => calendar.calendarId === calendarId)?.name ?? ""} />}</div>
            <div className="min-w-0 flex-[1_1_300px] lg:max-w-[360px]">
              <ShareSubscribeSection share={share.data} />
            </div>
          </div>
        </>
      )}
    </main>
  );
}
