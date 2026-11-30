"use client";

import { Users } from "lucide-react";
import { useState } from "react";
import { GroupPicker, groupNameError, resolveGroupChoice, useEnsureGroup, type GroupChoice } from "@/features/calendar/components/GroupPicker";
import { useGroups } from "@/features/calendar/hooks";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { Modal } from "@/shared/ui/Modal";
import { useAcceptInvitation } from "../hooks";
import type { RoomInvitation } from "../types";

// 알림 서랍 맨 위의 "받은 초대" 칸과 수락 창 (지정 초대는 알림 종류에 없어서 초대 목록을 따로 조회한다)

type ListProps = {
  invitations: RoomInvitation[] | undefined;
  isError: boolean;
  onRetry: () => void;
  onAccept: (invitation: RoomInvitation) => void;
};

export function ReceivedInvitations({ invitations, isError, onRetry, onAccept }: ListProps) {
  if (isError) {
    return (
      <section aria-label="받은 초대" className="flex items-center gap-3 border-b border-line bg-background px-5 py-3 text-sm text-zinc-600">
        <span className="flex-1">받은 초대를 불러오지 못했어요.</span>
        <Button variant="secondary" size="sm" onClick={onRetry}>
          다시 불러오기
        </Button>
      </section>
    );
  }
  if (!invitations || invitations.length === 0) return null;

  return (
    <section aria-label="받은 초대" className="flex flex-col gap-2.5 border-b border-line bg-background px-5 pb-4 pt-3.5">
      <h3 className="text-xs font-semibold text-zinc-600">받은 초대 {invitations.length}</h3>
      <ul className="flex flex-col gap-2">
        {invitations.map((invitation) => (
          <li key={invitation.id} className="flex items-center gap-3 rounded-[14px] bg-white px-3.5 py-3 shadow-card">
            <span aria-hidden className="flex h-9 w-9 shrink-0 items-center justify-center rounded-xl bg-brand-soft text-brand-ink">
              <Users className="h-[18px] w-[18px]" />
            </span>
            <span className="flex min-w-0 flex-1 flex-col gap-0.5">
              <span className="text-[13.5px] leading-snug">
                <b className="font-semibold">{invitation.inviterNickname}</b>님이 <b className="font-semibold">&apos;{invitation.roomName}&apos;</b>에
                초대했어요
              </span>
              <time className="text-[11.5px] text-muted">{formatInvitationTime(invitation.createdAt)}</time>
            </span>
            <Button size="sm" onClick={() => onAccept(invitation)}>
              수락
            </Button>
          </li>
        ))}
      </ul>
    </section>
  );
}

function formatInvitationTime(value: string): string {
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return "";
  return new Intl.DateTimeFormat("ko-KR", { month: "numeric", day: "numeric", hour: "numeric", minute: "2-digit" }).format(date);
}

function acceptErrorText(error: unknown): string {
  if (hasCode(error, "INVITATION_NOT_FOUND")) return "초대가 없어졌어요.";
  if (hasCode(error, "GROUP_NOT_FOUND")) return "그룹을 다시 골라 주세요.";
  if (hasCode(error, "INVITATION_ALREADY_RESPONDED")) return "이미 응답한 초대예요. 방장에게 다시 초대받아야 해요.";
  return errorMessage(error);
}

// 수락: 방 캘린더를 넣을 내 그룹을 고른다 (그룹이 없으면 그 자리에서 만든다). 수락 전에는 방으로 이동하지 않는다 (참여 전엔 404)
export function AcceptInvitationDialog({
  invitation,
  onClose,
  onAccepted,
}: {
  invitation: RoomInvitation;
  onClose: () => void;
  onAccepted: (roomId: string) => void;
}) {
  const groups = useGroups();
  const ensureGroup = useEnsureGroup();
  const accept = useAcceptInvitation();
  const [groupChoice, setGroupChoice] = useState<GroupChoice | null>(null);
  const [localError, setLocalError] = useState<string | undefined>();
  const busy = ensureGroup.pending || accept.isPending;

  async function handleAccept() {
    if (!groups.data) return;
    const choice = resolveGroupChoice(groupChoice, groups.data);
    const nameError = groupNameError(choice);
    setLocalError(nameError);
    accept.reset();
    ensureGroup.reset();
    if (nameError) return;
    let groupId: number;
    try {
      groupId = await ensureGroup.ensure(choice, setGroupChoice);
    } catch {
      return;
    }
    accept.mutate({ id: invitation.id, groupId }, { onSuccess: ({ roomId }) => onAccepted(roomId) });
  }

  const groupError = localError ?? fieldError(ensureGroup.error, "name");
  const commonError = accept.isError ? acceptErrorText(accept.error) : ensureGroup.error && !groupError ? errorMessage(ensureGroup.error) : null;

  return (
    <Modal title="초대 수락" onClose={onClose} width="sm" busy={busy}>
      <div className="flex flex-col gap-4">
        <p className="text-sm leading-6 text-zinc-700">
          &apos;{invitation.roomName}&apos;에 참여해요. 확정한 일정이 들어갈 방 캘린더를 내 어느 그룹에 둘지 골라 주세요.
        </p>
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
        <div className="flex justify-end gap-2">
          <Button variant="ghost" onClick={onClose} disabled={busy}>
            취소
          </Button>
          <Button onClick={() => void handleAccept()} disabled={busy || !groups.isSuccess}>
            {busy ? "수락하는 중…" : "수락"}
          </Button>
        </div>
      </div>
    </Modal>
  );
}
