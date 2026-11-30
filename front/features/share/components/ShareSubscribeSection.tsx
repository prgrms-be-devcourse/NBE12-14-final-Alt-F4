"use client";

import Link from "next/link";
import { useMemo, useState, type FormEvent } from "react";
import { useSessionStatus } from "@/features/auth/hooks";
import { useGroups } from "@/features/calendar/hooks";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button, buttonClass } from "@/shared/ui/Button";
import { Spinner } from "@/shared/ui/Spinner";
import { TextField } from "@/shared/ui/TextField";
import { useSubscribeFromShare } from "../hooks";
import type { ShareDetail } from "../types";

const GROUP_NAME_MAX = 100;

const cardClass = "flex flex-col gap-3.5 rounded-card bg-white p-5 shadow-card sm:p-[22px]";

// 공유 상세의 "내 목록에 구독하기" 칸 (로그인 상태별)
// 로그인 확인 중이면 자리만 잡고, 서버에 닿지 못하면 그리지 않는다
export function ShareSubscribeSection({ share }: { share: ShareDetail }) {
  const status = useSessionStatus();
  if (status === "unreachable") return null;
  return (
    <section aria-labelledby="share-subscribe-title" className={cardClass}>
      <h2 id="share-subscribe-title" className="text-base font-semibold">
        내 목록에 구독하기
      </h2>
      {status === "unknown" ? (
        <Spinner />
      ) : status === "anonymous" ? (
        <>
          <p className="text-[13px] leading-5 text-muted">로그인하면 이 캘린더를 내 사이드바에 넣고 일정을 함께 볼 수 있어요.</p>
          <Link href={`/login?next=${encodeURIComponent(`/shares/${share.shareId}`)}`} className={buttonClass("secondary")}>
            로그인하고 구독하기
          </Link>
        </>
      ) : (
        <SubscribeForm share={share} />
      )}
    </section>
  );
}

// 로그인했을 때만 그린다 (내 그룹 목록이 필요하다)
// 이미 내 목록에 있는 캘린더는 막아 둔다: 하나라도 이미 있으면 서버가 전부 실패시킨다
function SubscribeForm({ share }: { share: ShareDetail }) {
  const groups = useGroups();
  const subscribe = useSubscribeFromShare();
  const [unchecked, setUnchecked] = useState<ReadonlySet<number>>(new Set()); // 나머지는 모두 켠 채 시작한다
  const [nameError, setNameError] = useState<string | undefined>();

  const mine = useMemo(() => new Set((groups.data ?? []).flatMap((group) => group.calendars.map((calendar) => calendar.id))), [groups.data]);

  if (groups.isPending) return <Spinner />;
  if (groups.isError) {
    return (
      <p role="alert" className="text-sm text-red-600">
        {errorMessage(groups.error)}
      </p>
    );
  }

  const selectable = share.calendars.filter((calendar) => !mine.has(calendar.calendarId));
  const picked = selectable.filter((calendar) => !unchecked.has(calendar.calendarId)).map((calendar) => calendar.calendarId);

  function toggle(calendarId: number, on: boolean) {
    setUnchecked((previous) => {
      const next = new Set(previous);
      if (on) next.delete(calendarId);
      else next.add(calendarId);
      return next;
    });
  }

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const groupName = String(new FormData(event.currentTarget).get("groupName") ?? "").trim();
    const error = groupName ? undefined : "그룹 이름을 입력해 주세요.";
    setNameError(error);
    if (error || picked.length === 0) return;
    subscribe.mutate({ shareId: share.shareId, groupName, calendarIds: picked });
  }

  const groupNameError = nameError ?? fieldError(subscribe.error, "groupName");
  const commonError =
    subscribe.isError && !groupNameError
      ? hasCode(subscribe.error, "PUBLIC_SHARE_CALENDAR_NOT_FOUND")
        ? "고른 캘린더가 더 이상 공유되지 않아요."
        : hasCode(subscribe.error, "CALENDAR_RELATION_ALREADY_EXISTS")
          ? "이미 내 목록에 있는 캘린더가 있어요."
          : errorMessage(subscribe.error)
      : null;

  return (
    <form noValidate onSubmit={handleSubmit} className="flex flex-col gap-3.5">
      <fieldset className="flex flex-col gap-0.5">
        <legend className="pb-1.5 text-[13px] font-semibold text-zinc-700">구독할 캘린더</legend>
        {share.calendars.map((calendar) => {
          const already = mine.has(calendar.calendarId);
          return (
            <label key={calendar.calendarId} className={cn("flex min-h-10 items-center gap-2.5 text-sm", already ? "text-zinc-400" : "cursor-pointer")}>
              <input
                type="checkbox"
                checked={already || !unchecked.has(calendar.calendarId)}
                disabled={already || subscribe.isPending}
                onChange={(event) => toggle(calendar.calendarId, event.target.checked)}
                className="h-4 w-4 shrink-0 accent-brand"
              />
              <span className="min-w-0 flex-1 truncate">{calendar.name}</span>
              {already && <span className="shrink-0 text-xs text-muted">이미 내 목록에 있어요</span>}
            </label>
          );
        })}
      </fieldset>

      {selectable.length === 0 ? (
        <p className="text-[13px] text-muted">모든 캘린더가 이미 내 목록에 있어요.</p>
      ) : (
        <>
          <TextField
            label="넣을 그룹 이름"
            name="groupName"
            defaultValue={share.title.trim().slice(0, GROUP_NAME_MAX).trim()}
            maxLength={GROUP_NAME_MAX}
            hint="같은 이름 그룹이 있으면 그 그룹에 넣고, 없으면 새로 만들어요."
            error={groupNameError}
            disabled={subscribe.isPending}
            onChange={() => setNameError(undefined)}
          />
          {commonError && (
            <p role="alert" className="text-sm text-red-600">
              {commonError}
            </p>
          )}
          <Button type="submit" disabled={picked.length === 0 || subscribe.isPending}>
            {subscribe.isPending ? "구독하는 중…" : `${picked.length}개 구독`}
          </Button>
        </>
      )}

      {subscribe.isSuccess && (
        <p role="status" className="text-sm text-green-700">
          구독했어요 ·{" "}
          <Link href="/calendar" className="font-semibold underline underline-offset-2">
            내 달력에서 보기
          </Link>
        </p>
      )}
    </form>
  );
}
