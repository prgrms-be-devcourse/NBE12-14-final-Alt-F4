"use client";

import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useState, type FormEvent, type ReactNode } from "react";
import { AuthGuard } from "@/features/auth/components/AuthGuard";
import { nextQuery, useSessionStatus } from "@/features/auth/hooks";
import { eventQueryKeys } from "@/features/event/hooks";
import { invalidateRoomShares } from "@/features/room/invalidate";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { acceptCalendarInviteLink, fetchCalendarInviteLink } from "../calendarInviteLinkApi";
import { calendarQueryKeys, useGroups } from "../hooks";
import { GroupPicker, groupNameError, resolveGroupChoice, useEnsureGroup, type GroupChoice } from "./GroupPicker";

const calendarInviteLinkPreviewKey = (token: string) => ["calendar-invite-link", "preview", token] as const;
const invalidLinkMessage = "유효하지 않거나 만료된 초대 링크예요.";

export function CalendarInviteLinkScreen() {
  const { token } = useParams<{ token: string }>();
  const status = useSessionStatus();

  if (status === "anonymous") {
    const returnPath = `/calendar-invite/${encodeURIComponent(token)}`;
    return (
      <CalendarInviteLinkCard>
        <p className="text-sm text-zinc-600">로그인하면 초대를 확인하고 캘린더를 추가할 수 있어요.</p>
        <Link href={`/login${nextQuery(returnPath)}`} className={buttonClass("primary")}>로그인</Link>
      </CalendarInviteLinkCard>
    );
  }

  return (
    <AuthGuard>
      <CalendarInviteLinkContent token={token} />
    </AuthGuard>
  );
}

function CalendarInviteLinkCard({ children }: { children: ReactNode }) {
  return (
    <main className="flex flex-1 justify-center px-4 py-16 sm:py-24">
      <section aria-labelledby="calendar-invite-title" className={`${cardClass} flex w-full max-w-[480px] flex-col gap-5 self-start`}>
        <h1 id="calendar-invite-title" className="text-[22px] font-semibold">캘린더 초대</h1>
        {children}
      </section>
    </main>
  );
}

function CalendarInviteLinkContent({ token }: { token: string }) {
  const preview = useQuery({
    queryKey: calendarInviteLinkPreviewKey(token),
    queryFn: () => fetchCalendarInviteLink(token),
    staleTime: 0,
  });

  if (preview.isPending) return <Spinner fullScreen />;

  return (
    <CalendarInviteLinkCard>
      {preview.isError ? (
        <>
          <p role="alert" className="text-sm text-red-600">
            {hasCode(preview.error, "INVITE_LINK_NOT_FOUND") ? invalidLinkMessage : errorMessage(preview.error)}
          </p>
          <div className="flex flex-wrap gap-2">
            {!hasCode(preview.error, "INVITE_LINK_NOT_FOUND") && (
              <Button variant="secondary" onClick={() => void preview.refetch()}>다시 시도</Button>
            )}
            <Link href="/calendar" className={buttonClass("ghost")}>내 캘린더로</Link>
          </div>
        </>
      ) : (
        <>
          <div className="flex flex-col gap-2 rounded-2xl bg-background px-4 py-3.5">
            <h2 className="break-words text-base font-semibold">{preview.data.calendarName}</h2>
            <p className="text-sm text-zinc-600">초대 권한 {preview.data.role === "EDITOR" ? "편집" : "보기"}</p>
            <p className="text-xs text-muted">
              <time dateTime={preview.data.expiresAt}>
                {new Date(preview.data.expiresAt).toLocaleString("ko-KR", { dateStyle: "medium", timeStyle: "short" })}
              </time>{" "}
              만료
            </p>
          </div>
          {preview.data.alreadyMember ? (
            <>
              <p className="text-sm text-zinc-600">이미 이용 중인 캘린더예요.</p>
              <Link href="/calendar" className={buttonClass("primary")}>내 캘린더로</Link>
            </>
          ) : (
            <CalendarInviteLinkAcceptForm key={token} token={token} />
          )}
        </>
      )}
    </CalendarInviteLinkCard>
  );
}

function CalendarInviteLinkAcceptForm({ token }: { token: string }) {
  const router = useRouter();
  const queryClient = useQueryClient();
  const groups = useGroups();
  const ensureGroup = useEnsureGroup();
  const [groupChoice, setGroupChoice] = useState<GroupChoice | null>(null);
  const [localError, setLocalError] = useState<string | undefined>();
  const accept = useMutation({
    mutationFn: (groupId: string) => acceptCalendarInviteLink(token, groupId),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups }),
        queryClient.invalidateQueries({ queryKey: eventQueryKeys.all }),
        // 예전에 조율방에 공유한 캘린더면 가려졌던 공유가 다시 보인다
        invalidateRoomShares(queryClient),
        queryClient.invalidateQueries({ queryKey: calendarInviteLinkPreviewKey(token), refetchType: "none" }),
      ]);
    },
    onError: (error) => {
      if (hasCode(error, "GROUP_NOT_FOUND")) return queryClient.invalidateQueries({ queryKey: calendarQueryKeys.groups });
      if (hasCode(error, "CALENDAR_RELATION_ALREADY_EXISTS")) {
        return queryClient.invalidateQueries({ queryKey: calendarInviteLinkPreviewKey(token) });
      }
    },
  });
  const busy = ensureGroup.pending || accept.isPending;
  const groupError = localError ?? fieldError(ensureGroup.error, "name");
  const commonError = accept.isError
    ? hasCode(accept.error, "INVITE_LINK_NOT_FOUND")
      ? invalidLinkMessage
      : hasCode(accept.error, "GROUP_NOT_FOUND")
        ? "그룹을 다시 골라 주세요."
        : errorMessage(accept.error)
    : ensureGroup.error && !groupError
      ? errorMessage(ensureGroup.error)
      : null;

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!groups.data || busy) return;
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
    accept.mutate(groupId, { onSuccess: () => router.replace("/calendar") });
  }

  return (
    <form className="flex flex-col gap-4" onSubmit={(event) => void handleSubmit(event)}>
      <GroupPicker
        label="캘린더를 추가할 그룹"
        value={groupChoice}
        error={groupError}
        disabled={busy}
        onChange={(value) => {
          setGroupChoice(value);
          setLocalError(undefined);
        }}
      />
      {commonError && <p role="alert" className="text-sm text-red-600">{commonError}</p>}
      <Button type="submit" disabled={busy || !groups.isSuccess}>
        {busy ? "추가하는 중…" : "캘린더 추가"}
      </Button>
    </form>
  );
}
