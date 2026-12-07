"use client";

import { useMutation } from "@tanstack/react-query";
import { useId, useState, type FormEvent } from "react";
import { findUserByTag } from "@/features/room/api";
import { errorMessage, hasCode } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Dropdown } from "@/shared/ui/Dropdown";
import { TextField } from "@/shared/ui/TextField";
import { calendarInvitationRoleLabels, sendCalendarMemberInvitation, type CalendarInvitationRole } from "../memberInvitationApi";

function inviteErrorText(error: unknown): string {
  if (hasCode(error, "USER_NOT_FOUND")) return "해당 태그의 회원이 없어요.";
  if (hasCode(error, "CALENDAR_RELATION_ALREADY_EXISTS")) return "이미 이 캘린더를 이용 중인 회원이에요.";
  if (hasCode(error, "DUPLICATE_INVITATION")) return "이미 초대를 보냈어요. 상대가 아직 응답하지 않았어요.";
  if (hasCode(error, "FORBIDDEN")) return "캘린더 소유자만 회원을 초대할 수 있어요.";
  return errorMessage(error);
}

export function CalendarMemberInvitationSection({ calendarId }: { calendarId: string }) {
  const tagId = useId();
  const [input, setInput] = useState("");
  const [inputError, setInputError] = useState<string>();
  const [role, setRole] = useState<CalendarInvitationRole>("VIEWER");
  const find = useMutation({ mutationFn: findUserByTag });
  const send = useMutation({ mutationFn: sendCalendarMemberInvitation });
  const found = find.data;
  const busy = find.isPending || send.isPending;

  function handleFind(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const tag = input.slice(input.lastIndexOf("#") + 1).trim();
    send.reset();
    if (!tag) {
      find.reset();
      setInputError("태그를 입력해 주세요.");
      return;
    }
    find.mutate(tag);
  }

  return (
    <section className={`${cardClass} flex flex-col gap-3`}>
      <h2 className="text-base font-semibold">회원 지정 초대</h2>
      <form noValidate onSubmit={handleFind} className="flex items-start gap-2">
        <div className="min-w-0 flex-1">
          <TextField
            id={tagId}
            name="inviteeTag"
            label="회원 태그"
            value={input}
            placeholder="예: HRNW3Y"
            hint="닉네임#태그를 그대로 붙여 넣어도 돼요."
            error={inputError ?? (find.isError ? inviteErrorText(find.error) : undefined)}
            disabled={busy}
            onChange={(event) => {
              setInput(event.target.value);
              setInputError(undefined);
              find.reset();
              send.reset();
            }}
          />
        </div>
        <Button type="submit" variant="secondary" disabled={busy} className="mt-[22px]">
          {find.isPending ? "찾는 중…" : "찾기"}
        </Button>
      </form>

      {found && (
        <div className="flex flex-col gap-3 rounded-2xl border border-line p-3.5">
          <p className="break-words text-sm font-semibold">
            {found.nickname}<span className="font-normal text-muted">#{found.tag}</span>
          </p>
          <div className="flex items-end gap-2">
            <Dropdown<CalendarInvitationRole>
              label="초대 권한"
              value={role}
              onChange={setRole}
              disabled={busy || send.isSuccess}
              className="min-w-0 flex-1"
              options={[
                { value: "VIEWER", label: calendarInvitationRoleLabels.VIEWER, description: "일정을 볼 수 있어요." },
                { value: "EDITOR", label: calendarInvitationRoleLabels.EDITOR, description: "일정을 추가하고 수정할 수 있어요." },
              ]}
            />
            <Button disabled={busy || send.isSuccess} onClick={() => send.mutate({ calendarId, inviteeTag: found.tag, role })}>
              {send.isPending ? "보내는 중…" : "초대 보내기"}
            </Button>
          </div>
        </div>
      )}
      {send.isSuccess && <p role="status" className="text-sm text-green-700">초대를 보냈어요. 상대의 알림에서 확인할 수 있어요.</p>}
      {send.isError && <p role="alert" className="text-sm text-red-600">{inviteErrorText(send.error)}</p>}
    </section>
  );
}
