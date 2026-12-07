"use client";

import { CalendarDays } from "lucide-react";
import { useState, type FormEvent } from "react";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { Modal } from "@/shared/ui/Modal";
import { useGroups } from "../hooks";
import { calendarInvitationRoleLabels, type CalendarMemberInvitation } from "../memberInvitationApi";
import { useRespondToCalendarMemberInvitation } from "../memberInvitationHooks";
import { GroupPicker, groupNameError, resolveGroupChoice, useEnsureGroup, type GroupChoice } from "./GroupPicker";

export type CalendarInvitationAction = {
  invitation: CalendarMemberInvitation;
  type: "accept" | "decline";
};

export function CalendarInvitationInbox({ invitations, isError, onRetry, onAction }: {
  invitations: CalendarMemberInvitation[] | undefined;
  isError: boolean;
  onRetry: () => void;
  onAction: (action: CalendarInvitationAction) => void;
}) {
  if (isError) {
    return (
      <section aria-label="받은 캘린더 초대" className="flex items-center gap-3 border-b border-line bg-background px-5 py-3 text-sm text-zinc-600">
        <p role="alert" className="flex-1">캘린더 초대를 불러오지 못했어요.</p>
        <Button variant="secondary" size="sm" onClick={onRetry}>다시 불러오기</Button>
      </section>
    );
  }
  if (!invitations?.length) return null;

  return (
    <section aria-label="받은 캘린더 초대" className="flex flex-col gap-2.5 border-b border-line bg-background px-5 pb-4 pt-3.5">
      <h3 className="text-xs font-semibold text-zinc-600">받은 캘린더 초대 {invitations.length}</h3>
      <ul className="flex flex-col gap-2">
        {invitations.map((invitation) => (
          <li key={invitation.id} className="flex flex-wrap items-center gap-3 rounded-[14px] bg-white px-3.5 py-3 shadow-card">
            <span aria-hidden className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-brand-soft text-brand-ink">
              <CalendarDays className="h-[18px] w-[18px]" />
            </span>
            <div className="min-w-0 flex-1">
              <p className="break-words text-[13.5px] leading-snug">
                <b className="font-semibold">{invitation.inviterNickname}</b>님이 <b className="font-semibold">{invitation.calendarName}</b>에 초대했어요.
              </p>
              <p className="mt-0.5 text-xs text-muted">{calendarInvitationRoleLabels[invitation.role]} 권한</p>
            </div>
            <div className="ml-auto flex shrink-0 gap-1">
              <Button size="sm" variant="ghost" aria-label={`${invitation.calendarName} 초대 거절`} onClick={() => onAction({ invitation, type: "decline" })}>
                거절
              </Button>
              <Button size="sm" aria-label={`${invitation.calendarName} 초대 수락`} onClick={() => onAction({ invitation, type: "accept" })}>
                수락
              </Button>
            </div>
          </li>
        ))}
      </ul>
    </section>
  );
}

function responseErrorText(error: unknown): string {
  if (hasCode(error, "INVITATION_NOT_FOUND")) return "초대를 찾을 수 없어요.";
  if (hasCode(error, "INVITATION_ALREADY_RESPONDED")) return "이미 응답한 초대예요.";
  if (hasCode(error, "CALENDAR_RELATION_ALREADY_EXISTS")) return "이미 이용 중인 캘린더예요.";
  if (hasCode(error, "GROUP_NOT_FOUND")) return "그룹을 다시 골라 주세요.";
  return errorMessage(error);
}

type DialogProps = {
  invitation: CalendarMemberInvitation;
  onClose: () => void;
  onResponded: () => void;
};

export function CalendarInvitationDialog({ action, onClose, onResponded }: Omit<DialogProps, "invitation"> & { action: CalendarInvitationAction }) {
  const props = { invitation: action.invitation, onClose, onResponded };
  return action.type === "accept" ? <AcceptInvitationDialog {...props} /> : <DeclineInvitationDialog {...props} />;
}

function AcceptInvitationDialog({ invitation, onClose, onResponded }: DialogProps) {
  const groups = useGroups();
  const ensureGroup = useEnsureGroup();
  const respond = useRespondToCalendarMemberInvitation();
  const [groupChoice, setGroupChoice] = useState<GroupChoice | null>(null);
  const [localError, setLocalError] = useState<string>();
  const busy = ensureGroup.pending || respond.isPending;

  async function handleAccept(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy || !groups.data) return;
    const choice = resolveGroupChoice(groupChoice, groups.data);
    const nameError = groupNameError(choice);
    setLocalError(nameError);
    ensureGroup.reset();
    respond.reset();
    if (nameError) return;
    let groupId: string;
    try {
      groupId = await ensureGroup.ensure(choice, setGroupChoice);
    } catch {
      return;
    }
    respond.mutate({ id: invitation.id, action: "accept", groupId }, { onSuccess: onResponded });
  }

  const groupError = localError ?? fieldError(ensureGroup.error, "name");
  const commonError = respond.error ? responseErrorText(respond.error) : ensureGroup.error && !groupError ? errorMessage(ensureGroup.error) : null;

  return (
    <Modal title="캘린더 초대 수락" onClose={onClose} width="sm" busy={busy}>
      <form onSubmit={(event) => void handleAccept(event)} className="flex flex-col gap-4">
        <p className="text-sm leading-6 text-zinc-700">
          <b className="font-semibold">{invitation.calendarName}</b>에 {calendarInvitationRoleLabels[invitation.role]} 권한으로 참여해요.
        </p>
        <GroupPicker
          label="캘린더를 넣을 내 그룹"
          value={groupChoice}
          error={groupError}
          disabled={busy}
          onChange={(choice) => {
            setGroupChoice(choice);
            setLocalError(undefined);
            ensureGroup.reset();
            respond.reset();
          }}
        />
        {commonError && <p role="alert" className="text-sm text-red-600">{commonError}</p>}
        <div className="flex justify-end gap-2">
          <Button variant="ghost" disabled={busy} onClick={onClose}>취소</Button>
          <Button type="submit" disabled={busy || !groups.isSuccess}>{busy ? "수락하는 중…" : "수락"}</Button>
        </div>
      </form>
    </Modal>
  );
}

function DeclineInvitationDialog({ invitation, onClose, onResponded }: DialogProps) {
  const respond = useRespondToCalendarMemberInvitation();
  return (
    <ConfirmDialog
      title="캘린더 초대 거절"
      message={<><b className="font-semibold">{invitation.calendarName}</b> 초대를 거절할까요?</>}
      confirmLabel="거절"
      pending={respond.isPending}
      error={respond.error ? responseErrorText(respond.error) : null}
      onConfirm={() => respond.mutate({ id: invitation.id, action: "decline" }, { onSuccess: onResponded })}
      onClose={onClose}
    />
  );
}
