"use client";

import { CalendarDays } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { AuthGuard } from "@/features/auth/components/AuthGuard";
import { GroupPicker, groupNameError, resolveGroupChoice, useEnsureGroup, type GroupChoice } from "@/features/calendar/components/GroupPicker";
import { useGroups } from "@/features/calendar/hooks";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { browserTimeZone } from "@/shared/lib/date";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { roomRangeText } from "../format";
import { useAcceptInviteLink, useInvitePreview } from "../hooks";

// /invite/[token]: 조율방 초대 링크 확인·참여 (로그인 없이 열리는 화면이라 AuthGuard로 감싼다)
// 로그인하지 않았으면 로그인(또는 가입)했다가 이 화면으로 돌아온다
export function InviteScreen({ token }: { token: string }) {
  return (
    <AuthGuard>
      <InviteContent token={token} />
    </AuthGuard>
  );
}

function InviteContent({ token }: { token: string }) {
  const router = useRouter();
  const preview = useInvitePreview(token);
  const groups = useGroups();
  const ensureGroup = useEnsureGroup();
  const accept = useAcceptInviteLink();
  const [groupChoice, setGroupChoice] = useState<GroupChoice | null>(null);
  const [localError, setLocalError] = useState<string | undefined>();
  const [myTimeZone] = useState(browserTimeZone);
  const busy = ensureGroup.pending || accept.isPending;

  if (preview.isPending) return <Spinner fullScreen />;
  if (preview.isError) {
    return (
      <main className="flex flex-1 flex-col items-center gap-3 px-4 py-24 text-center">
        <p className="text-sm text-zinc-600">
          {hasCode(preview.error, "INVITE_LINK_NOT_FOUND") ? "링크가 틀렸거나 더 이상 쓸 수 없어요." : errorMessage(preview.error)}
        </p>
        <Link href="/rooms" className={buttonClass("secondary")}>
          내 조율방으로
        </Link>
      </main>
    );
  }

  const room = preview.data;

  async function handleJoin() {
    if (!groups.data) return;
    const choice = resolveGroupChoice(groupChoice, groups.data);
    const nameError = groupNameError(choice);
    setLocalError(nameError);
    accept.reset();
    ensureGroup.reset();
    if (nameError) return;
    let groupId: string;
    try {
      groupId = await ensureGroup.ensure(choice, setGroupChoice);
    } catch {
      return;
    }
    accept.mutate({ token, groupId }, { onSuccess: ({ roomId }) => router.replace(`/rooms/${encodeURIComponent(roomId)}`) });
  }

  const groupError = localError ?? fieldError(ensureGroup.error, "name");
  const commonError = accept.isError
    ? hasCode(accept.error, "INVITE_LINK_NOT_FOUND")
      ? "링크가 틀렸거나 더 이상 쓸 수 없어요."
      : hasCode(accept.error, "GROUP_NOT_FOUND")
        ? "그룹을 다시 골라 주세요."
        : errorMessage(accept.error)
    : ensureGroup.error && !groupError
      ? errorMessage(ensureGroup.error)
      : null;

  return (
    <main className="flex flex-1 justify-center px-4 py-16 sm:py-24">
      <section aria-labelledby="invite-title" className={`${cardClass} flex w-full max-w-[480px] flex-col gap-5 self-start`}>
        <div className="flex flex-col gap-2.5">
          <span className="self-start rounded-full bg-brand-soft px-2.5 text-xs font-semibold leading-[22px] text-brand-ink">조율방 초대</span>
          <h1 id="invite-title" className="break-words text-[22px] font-semibold">
            {room.name}
          </h1>
          <p className="text-sm text-zinc-600">
            <b className="font-semibold text-foreground">{room.ownerNickname}</b>님이 만든 방이에요
          </p>
        </div>
        <div className="flex items-start gap-2 rounded-2xl bg-background px-4 py-3.5 text-sm">
          <CalendarDays className="mt-0.5 h-4 w-4 shrink-0 text-muted" aria-hidden />
          <span>{roomRangeText(room, myTimeZone)}</span>
        </div>

        {room.alreadyMember ? (
          <>
            <p className="text-sm text-zinc-600">이미 참여 중인 방이에요.</p>
            <Link href={`/rooms/${encodeURIComponent(room.roomId)}`} className={buttonClass("primary")}>
              방으로 이동
            </Link>
          </>
        ) : (
          <>
            <GroupPicker
              label="방 캘린더를 넣을 내 그룹"
              value={groupChoice}
              error={groupError}
              disabled={busy}
              onChange={(value) => {
                setGroupChoice(value);
                setLocalError(undefined);
              }}
            />
            {commonError && (
              <p role="alert" className="text-sm text-red-600">
                {commonError}
              </p>
            )}
            <Button onClick={() => void handleJoin()} disabled={busy || !groups.isSuccess}>
              {busy ? "참여하는 중…" : "참여하기"}
            </Button>
          </>
        )}
      </section>
    </main>
  );
}
