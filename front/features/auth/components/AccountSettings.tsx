"use client";

import { useState, type FormEvent } from "react";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { announceToOtherTabs, session } from "@/shared/api/session";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { Modal } from "@/shared/ui/Modal";
import { PasswordField } from "@/shared/ui/PasswordField";
import { TextField } from "@/shared/ui/TextField";
import { updateMe, withdraw } from "../api";
import { authQueryKeys } from "../hooks";
import { isValidNickname, NICKNAME_MAX_LENGTH } from "../nickname";

export function NicknameForm({ nickname }: { nickname: string }) {
  const client = useQueryClient();
  const [value, setValue] = useState(nickname);
  const [localError, setLocalError] = useState<string>();
  const mutation = useMutation({
    mutationFn: updateMe,
    onSuccess: me => { client.setQueryData(authQueryKeys.me, me); },
  });
  const error = localError ?? fieldError(mutation.error, "nickname");
  function submit(event: FormEvent) {
    event.preventDefault();
    if (!isValidNickname(value.trim())) {
      setLocalError("한글, 영문, 숫자 2~20자로 입력해 주세요.");
      return;
    }
    if (!mutation.isPending) mutation.mutate({ nickname: value.trim() });
  }
  return <form onSubmit={submit} className="flex flex-col gap-3">
    <TextField label="닉네임" name="nickname" value={value} maxLength={NICKNAME_MAX_LENGTH}
      hint="한글, 영문, 숫자 2~20자" error={error} disabled={mutation.isPending}
      onChange={event => { setValue(event.target.value); setLocalError(undefined); mutation.reset(); }} />
    <Button type="submit" disabled={mutation.isPending || value.trim() === nickname}>닉네임 변경</Button>
    {mutation.isSuccess && <p role="status" className="text-sm text-brand">닉네임을 변경했어요.</p>}
    {mutation.isError && !error && <p role="alert" className="text-sm text-red-600">{errorMessage(mutation.error)}</p>}
  </form>;
}

export function WithdrawalDialog({ onClose }: { onClose: () => void }) {
  const client = useQueryClient();
  const router = useRouter();
  const [password, setPassword] = useState("");
  const finish = () => { client.clear(); router.replace("/login"); };
  const mutation = useMutation({
    mutationFn: withdraw,
    onSuccess: finish,
    onError: error => {
      if (hasCode(error, "USER_NOT_FOUND")) {
        session.signOut(true);
        announceToOtherTabs("logout");
        finish();
      }
    },
  });
  const passwordError = fieldError(mutation.error, "password")
    ?? (hasCode(mutation.error, "INVALID_PASSWORD") ? "비밀번호가 올바르지 않습니다." : undefined);
  return <Modal title="회원 탈퇴" onClose={onClose} busy={mutation.isPending}>
    <div className="mb-5 space-y-3 text-sm leading-relaxed">
      <p>혼자 쓰는 캘린더와 일정, 내 그룹, 공유 페이지, 알림, 내가 방장인 조율방이 삭제돼요.</p>
      <p>다른 사람과 함께 쓰는 내 캘린더는 남아요. 다른 사람의 캘린더·조율방에 남긴 일정과 채팅은 “탈퇴한 회원”으로 표시돼요.</p>
      <p>같은 이메일로 다시 가입할 수 있지만, 탈퇴는 되돌릴 수 없어요.</p>
    </div>
    <form className="flex flex-col gap-4" onSubmit={event => {
      event.preventDefault();
      if (password && !mutation.isPending) mutation.mutate({ password });
    }}>
      <PasswordField label="현재 비밀번호" name="withdrawPassword" autoComplete="current-password"
        value={password} error={passwordError} disabled={mutation.isPending}
        onChange={event => { setPassword(event.target.value); mutation.reset(); }} />
      {mutation.isError && !passwordError && <p role="alert" className="text-sm text-red-600">{errorMessage(mutation.error)}</p>}
      <Button type="submit" disabled={!password || mutation.isPending} className="bg-red-600 text-white">회원 탈퇴</Button>
    </form>
  </Modal>;
}
