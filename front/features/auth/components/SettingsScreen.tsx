"use client";

import { useState } from "react";
import { NicknameForm, WithdrawalDialog } from "./AccountSettings";
import { HiddenEventsSection } from "@/features/event/components/HiddenEventsSection";
import { errorMessage } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { CopyButton } from "@/shared/ui/CopyButton";
import { Spinner } from "@/shared/ui/Spinner";
import { useMe } from "../hooks";

// /settings: 내 정보 수정·탈퇴, 숨긴 일정
export function SettingsScreen() {
  const me = useMe();
  const [withdrawalOpen, setWithdrawalOpen] = useState(false);

  return (
    <main className="mx-auto flex w-full max-w-2xl flex-col gap-5 px-4 py-8">
      <h1 className="text-[22px] font-semibold">내 설정</h1>

      <section className={`${cardClass} flex flex-col`}>
        <h2 className="mb-2 text-base font-semibold">내 정보</h2>
        {me.isPending ? (
          <Spinner />
        ) : me.isError ? (
          <div role="alert" className="flex items-center gap-3 text-sm text-red-600">
            {errorMessage(me.error)}
            <Button variant="secondary" size="sm" onClick={() => void me.refetch()}>
              다시 불러오기
            </Button>
          </div>
        ) : (
          <>
          <NicknameForm key={me.data.id} nickname={me.data.nickname} />
          <dl className="mt-4 flex flex-col text-sm">
            <div className="flex min-h-11 items-center border-b border-line">
              <dt className="w-24 shrink-0 text-muted">닉네임</dt>
              <dd className="min-w-0 break-words">{me.data.nickname}</dd>
            </div>
            <div className="flex min-h-14 items-center gap-3 border-b border-line py-2">
              <dt className="w-24 shrink-0 text-muted">태그</dt>
              <dd className="flex min-w-0 flex-1 flex-col gap-0.5">
                <span className="font-semibold tracking-wide">#{me.data.tag}</span>
                <span className="text-xs text-muted">다른 사람이 나를 조율방에 초대할 때 이 태그로 찾아요.</span>
              </dd>
              <CopyButton text={me.data.tag} />
            </div>
            {me.data.email && (
              <div className="flex min-h-11 items-center">
                <dt className="w-24 shrink-0 text-muted">이메일</dt>
                <dd className="min-w-0 break-all">{me.data.email}</dd>
              </div>
            )}
          </dl>
          </>
        )}
      </section>

      <HiddenEventsSection />
      {me.isSuccess && <section className={`${cardClass} flex flex-col gap-3`}>
        <h2 className="text-base font-semibold">회원 탈퇴</h2>
        <p className="text-sm text-muted">탈퇴하기 전에 삭제되는 정보와 남는 정보를 확인해 주세요.</p>
        <Button variant="secondary" onClick={() => setWithdrawalOpen(true)}>회원 탈퇴</Button>
      </section>}
      {withdrawalOpen && <WithdrawalDialog onClose={() => setWithdrawalOpen(false)} />}
    </main>
  );
}
