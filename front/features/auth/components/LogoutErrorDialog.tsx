"use client";

import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";

type Props = {
  error: string | null;
  pending: boolean;
  onRetry: () => void;
  onClose: () => void;
};

export function LogoutErrorDialog({ error, pending, onRetry, onClose }: Props) {
  if (!error) return null;
  return (
    <ConfirmDialog
      title="로그아웃을 완료하지 못했어요"
      message="서버에서 로그아웃됐는지 확인할 수 없어요. 다시 시도해 주세요."
      error={error}
      confirmLabel="다시 시도"
      pending={pending}
      onConfirm={onRetry}
      onClose={onClose}
    />
  );
}
