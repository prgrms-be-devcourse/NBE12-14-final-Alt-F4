"use client";

import { Check } from "lucide-react";
import { useState, type FormEvent } from "react";
import { errorMessage, hasCode } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { CopyButton } from "@/shared/ui/CopyButton";
import { TextField } from "@/shared/ui/TextField";
import { useFindUserByTag, useInviteToRoom, useIssueInviteLink, useRevokeInviteLink } from "../hooks";

// 방장만 보는 초대 칸 두 개: 태그로 찾아 초대하기, 초대 링크 만들기·폐기

// "민수#HRNW3Y"처럼 붙여 넣어도 # 뒤만 쓴다 (소문자는 서버가 받는다)
function normalizeTag(input: string): string {
  const trimmed = input.trim();
  return trimmed.slice(trimmed.lastIndexOf("#") + 1).trim();
}

function inviteErrorText(error: unknown): string {
  if (hasCode(error, "USER_NOT_FOUND")) return "해당 태그의 회원이 없어요.";
  if (hasCode(error, "ALREADY_ROOM_MEMBER")) return "이미 참여 중인 회원이에요.";
  if (hasCode(error, "DUPLICATE_INVITATION")) return "이미 초대했어요. 상대가 아직 응답하지 않았어요.";
  if (hasCode(error, "NOT_ROOM_OWNER")) return "방장만 초대할 수 있어요.";
  if (hasCode(error, "ROOM_NOT_FOUND")) return "방을 찾을 수 없어요.";
  return errorMessage(error);
}

export function TagInviteSection({ roomId }: { roomId: string }) {
  const find = useFindUserByTag();
  const invite = useInviteToRoom();
  const [input, setInput] = useState("");
  const [inputError, setInputError] = useState<string | undefined>();
  const found = find.data;

  function handleFind(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const tag = normalizeTag(input);
    invite.reset();
    // 빈 값은 보내지 않는다 (빈 경로는 오류 코드 없는 404가 온다)
    if (!tag) {
      find.reset();
      setInputError("태그를 입력해 주세요.");
      return;
    }
    find.mutate(tag);
  }

  return (
    <section className={`${cardClass} flex flex-col gap-3`}>
      <div className="flex flex-col gap-1">
        <h2 className="text-base font-semibold">사람 초대</h2>
        <p className="text-xs text-muted">상대의 태그를 넣어 찾아요. 닉네임#태그를 그대로 붙여 넣어도 돼요.</p>
      </div>
      <form noValidate onSubmit={handleFind} className="flex items-start gap-2">
        <div className="min-w-0 flex-1">
          <TextField
            label="회원 태그"
            name="inviteeTag"
            value={input}
            maxLength={40}
            placeholder="예: HRNW3Y"
            error={inputError ?? (find.isError ? inviteErrorText(find.error) : undefined)}
            onChange={(event) => {
              // 입력이 바뀌면 찾은 결과를 지운다 (다른 사람을 초대하지 않게)
              setInput(event.target.value);
              setInputError(undefined);
              find.reset();
              invite.reset();
            }}
          />
        </div>
        <Button type="submit" variant="secondary" disabled={find.isPending} className="mt-[22px]">
          {find.isPending ? "찾는 중…" : "찾기"}
        </Button>
      </form>

      {found && (
        <div className="flex items-center gap-3 rounded-2xl border border-line px-3.5 py-3">
          <span aria-hidden className="flex h-8 w-8 items-center justify-center rounded-full bg-[#dde5ff] text-[13px] font-bold text-brand-ink">
            {found.nickname.slice(0, 1)}
          </span>
          <span className="min-w-0 flex-1 truncate text-sm">
            {found.nickname}
            <span className="text-zinc-400">#{found.tag}</span>
          </span>
          <Button size="sm" disabled={invite.isPending || invite.isSuccess} onClick={() => invite.mutate({ roomId, inviteeTag: found.tag })}>
            {invite.isPending ? "보내는 중…" : "초대"}
          </Button>
        </div>
      )}
      {invite.isSuccess && (
        <p role="status" className="flex items-center gap-1.5 text-sm text-green-700">
          <Check className="h-4 w-4" aria-hidden />
          초대를 보냈어요. 상대의 알림 서랍에 보여요.
        </p>
      )}
      {invite.isError && (
        <p role="alert" className="text-sm text-red-600">
          {inviteErrorText(invite.error)}
        </p>
      )}
    </section>
  );
}

function linkErrorText(error: unknown): string {
  if (hasCode(error, "NOT_ROOM_OWNER")) return "방장만 할 수 있어요.";
  if (hasCode(error, "ROOM_NOT_FOUND")) return "방을 찾을 수 없어요.";
  return errorMessage(error);
}

// 토큰은 발급 응답에서만 볼 수 있어 이 화면 상태로만 들고 있다 (나가면 다시 볼 수 없다)
// 살아 있는 링크가 있는지 알려 주는 API가 없어서, 만들 때마다 이전 링크가 폐기된다고 묻는다
export function InviteLinkSection({ roomId }: { roomId: string }) {
  const issue = useIssueInviteLink();
  const revoke = useRevokeInviteLink();
  const [link, setLink] = useState<string | null>(null);
  const [revoked, setRevoked] = useState(false);
  const [confirming, setConfirming] = useState<"issue" | "revoke" | null>(null);
  const mutation = confirming === "revoke" ? revoke : issue;

  function closeConfirm() {
    issue.reset();
    revoke.reset();
    setConfirming(null);
  }

  return (
    <section className={`${cardClass} flex flex-col gap-3`}>
      <div className="flex flex-col gap-1">
        <h2 className="text-base font-semibold">초대 링크</h2>
        <p className="text-xs text-muted">새로 만들면 전에 만든 링크는 더 쓸 수 없어요. 이미 참여한 사람은 그대로예요.</p>
      </div>
      {link && (
        <div className="flex flex-col gap-1.5">
          <div className="flex items-center gap-2">
            <span className="min-w-0 flex-1 truncate rounded-field bg-field px-3 py-2.5 text-[13px] text-zinc-700">{link}</span>
            <CopyButton text={link} />
          </div>
          <p className="text-xs text-muted">이 화면을 나가면 링크를 다시 볼 수 없어요. 잃어버리면 새로 만들어 주세요.</p>
        </div>
      )}
      {revoked && !link && (
        <p role="status" className="text-sm text-zinc-600">
          링크를 폐기했어요.
        </p>
      )}
      <div className="flex gap-2">
        <Button variant="secondary" size="sm" onClick={() => setConfirming("issue")}>
          {link ? "새 링크 만들기" : "링크 만들기"}
        </Button>
        <Button variant="danger" size="sm" onClick={() => setConfirming("revoke")}>
          링크 폐기
        </Button>
      </div>
      {confirming && (
        <ConfirmDialog
          title={confirming === "issue" ? "초대 링크 만들기" : "초대 링크 폐기"}
          message={
            confirming === "issue"
              ? "새로 만들면 전에 만든 링크는 더 쓸 수 없어요. 만들까요?"
              : "이 방의 초대 링크를 폐기할까요? 링크를 받은 사람은 더 참여할 수 없고, 이미 참여한 사람은 그대로예요."
          }
          confirmLabel={confirming === "issue" ? "만들기" : "폐기"}
          danger={confirming === "revoke"}
          pending={mutation.isPending}
          error={mutation.isError ? linkErrorText(mutation.error) : null}
          onConfirm={() => {
            if (confirming === "issue") {
              issue.mutate(roomId, {
                onSuccess: ({ token }) => {
                  setLink(`${window.location.origin}/invite/${token}`);
                  setRevoked(false);
                  setConfirming(null);
                },
              });
            } else {
              revoke.mutate(roomId, {
                onSuccess: () => {
                  setLink(null);
                  setRevoked(true);
                  setConfirming(null);
                },
              });
            }
          }}
          onClose={closeConfirm}
        />
      )}
    </section>
  );
}
