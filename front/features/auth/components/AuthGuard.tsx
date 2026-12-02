"use client";

import { useRouter } from "next/navigation";
import { useEffect, useId, useRef, type ReactNode } from "react";
import { createPortal } from "react-dom";
import { restoreSession, session } from "@/shared/api/session";
import { Button } from "@/shared/ui/Button";
import { Spinner } from "@/shared/ui/Spinner";
import { useSessionSnapshot } from "../hooks";

// 로그인이 필요한 화면을 감싼다
// 화면을 보여 줄지만 정한다. 실제 보호는 백엔드 401이다 (Next 서버는 Refresh 쿠키를 볼 수 없어 proxy.ts는 쓰지 않는다)
export function AuthGuard({ children }: { children: ReactNode }) {
  const { status, generation, hasSessionContext } = useSessionSnapshot();
  const router = useRouter();

  useEffect(() => {
    if (status === "unknown") {
      void restoreSession();
    } else if (status === "anonymous") {
      // 직접 로그아웃했으면 돌아갈 주소를 남기지 않는다 (다음 사람이 이전 사람의 화면으로 가지 않게)
      if (session.wasSignedOutByUser()) {
        router.replace("/login");
        return;
      }
      // 주소는 이벤트 시점에 window에서 읽는다 (usePathname은 미리 렌더에 영향을 준다)
      const next = window.location.pathname + window.location.search;
      router.replace(`/login?next=${encodeURIComponent(next)}`);
    }
  }, [status, generation, router]);

  if (status !== "authenticated" && !hasSessionContext) {
    if (status === "unreachable") return <UnreachableScreen />;
    return <Spinner fullScreen />;
  }

  // 재시도 중의 unknown에서도 같은 트리를 유지한다. 화면을 교체하면 폼의 입력 상태가 사라진다.
  return (
    <>
      {children}
      {status !== "authenticated" && <SessionRecoveryDialog retrying={status === "unknown"} />}
    </>
  );
}

// 마지막에 연 네이티브 dialog가 뒤의 폼·기존 모달 조작을 막는다.
// 재시도는 세션만 복구한다. 실패했던 저장 요청을 자동으로 다시 보내지는 않는다.
function SessionRecoveryDialog({ retrying }: { retrying: boolean }) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const descriptionId = useId();
  useEffect(() => {
    const dialog = dialogRef.current;
    if (!dialog) return;
    dialog.showModal();
    return () => dialog.close();
  }, []);

  return createPortal(
    <dialog
      ref={dialogRef}
      aria-labelledby={titleId}
      aria-describedby={descriptionId}
      onCancel={(event) => event.preventDefault()}
      className="m-auto w-[calc(100%-2rem)] max-w-sm rounded-card bg-white p-6 text-foreground shadow-dialog backdrop:bg-zinc-900/30"
    >
      <h2 id={titleId} className="text-[17px] font-semibold">서버 연결을 확인해 주세요</h2>
      <p id={descriptionId} className="mt-2 text-sm text-muted">작성 중인 내용은 유지하고 있어요. 연결을 복구한 뒤 계속할 수 있어요.</p>
      <div className="mt-5 flex justify-end" aria-live="polite" aria-busy={retrying}>
        <Button disabled={retrying} onClick={() => session.retry()}>{retrying ? "다시 연결하는 중…" : "다시 시도"}</Button>
      </div>
    </dialog>,
    document.body,
  );
}

export function UnreachableScreen() {
  return (
    <main className="flex flex-1 flex-col items-center justify-center gap-3 px-4 py-24 text-center">
      <p className="text-sm text-zinc-600">서버에 연결할 수 없어요. 잠시 후 다시 시도해 주세요.</p>
      <Button onClick={() => session.retry()}>다시 시도</Button>
    </main>
  );
}
