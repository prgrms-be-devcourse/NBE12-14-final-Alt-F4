"use client";

import { useMutation } from "@tanstack/react-query";
import { useState } from "react";
import { errorMessage } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { CopyButton } from "@/shared/ui/CopyButton";
import { Dropdown } from "@/shared/ui/Dropdown";
import { issueCalendarInviteLink, revokeCalendarInviteLink, type CalendarInviteLinkRole } from "../calendarInviteLinkApi";

type IssuedLink = { url: string; role: CalendarInviteLinkRole; expiresAt: string };

export function CalendarInviteLinkSection({ calendarId }: { calendarId: number }) {
  const [role, setRole] = useState<CalendarInviteLinkRole>("VIEWER");
  const [link, setLink] = useState<IssuedLink | null>(null);
  const [confirming, setConfirming] = useState<"issue" | "revoke" | null>(null);
  const issue = useMutation({ mutationFn: () => issueCalendarInviteLink(calendarId, role) });
  const revoke = useMutation({ mutationFn: () => revokeCalendarInviteLink(calendarId) });
  const revoking = confirming === "revoke";
  const mutation = revoking ? revoke : issue;

  function openConfirm(action: "issue" | "revoke") {
    issue.reset();
    revoke.reset();
    setConfirming(action);
  }

  function confirm() {
    if (revoking) {
      revoke.mutate(undefined, {
        onSuccess: () => {
          setLink(null);
          setConfirming(null);
        },
      });
      return;
    }
    issue.mutate(undefined, {
      onSuccess: ({ token, role, expiresAt }) => {
        setLink({ url: `${window.location.origin}/calendar-invite/${encodeURIComponent(token)}`, role, expiresAt });
        setConfirming(null);
      },
    });
  }

  return (
    <section className={`${cardClass} flex flex-col gap-3`}>
      <div className="flex flex-col gap-1">
        <h2 className="text-base font-semibold">캘린더 초대 링크</h2>
        <p className="text-xs text-muted">링크로 참여하는 사람에게 권한을 지정할 수 있어요. 링크는 발급 후 7일 동안 유효해요.</p>
      </div>
      <Dropdown<CalendarInviteLinkRole>
        label="초대 권한"
        className="max-w-xs"
        value={role}
        onChange={setRole}
        options={[
          { value: "VIEWER", label: "보기" },
          { value: "EDITOR", label: "편집" },
        ]}
      />
      {link && (
        <div className="flex flex-col gap-1.5">
          <div className="flex items-center gap-2">
            <span title={link.url} className="min-w-0 flex-1 truncate rounded-field bg-field px-3 py-2.5 text-[13px] text-zinc-700">
              {link.url}
            </span>
            <CopyButton text={link.url} label="링크 복사" />
          </div>
          <p className="text-xs text-muted">
            {link.role === "EDITOR" ? "편집" : "보기"} 권한 ·{" "}
            <time dateTime={link.expiresAt}>
              {new Date(link.expiresAt).toLocaleString("ko-KR", { dateStyle: "medium", timeStyle: "short" })}
            </time>{" "}
            만료
          </p>
          <p role="status" className="text-xs text-muted">이 화면을 떠나기 전에 링크를 복사해 주세요.</p>
        </div>
      )}
      {revoke.isSuccess && <p role="status" className="text-sm text-zinc-600">링크를 폐기했어요.</p>}
      <div className="flex flex-wrap gap-2">
        <Button variant="secondary" size="sm" onClick={() => openConfirm("issue")}>
          {link ? "링크 재발급" : "링크 발급"}
        </Button>
        <Button variant="danger" size="sm" onClick={() => openConfirm("revoke")}>
          링크 폐기
        </Button>
      </div>
      {confirming && (
        <ConfirmDialog
          title={revoking ? "초대 링크 폐기" : "초대 링크 발급"}
          message={
            revoking
              ? "링크를 폐기하면 링크로 새로 참여할 수 없어요. 이미 참여한 사람은 계속 이용할 수 있어요."
              : "새 링크를 발급하면 이전 링크는 폐기돼요."
          }
          confirmLabel={revoking ? "폐기" : "발급"}
          danger={revoking}
          pending={mutation.isPending}
          error={mutation.isError ? errorMessage(mutation.error) : null}
          onConfirm={confirm}
          onClose={() => setConfirming(null)}
        />
      )}
    </section>
  );
}
