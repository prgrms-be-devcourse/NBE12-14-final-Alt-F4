"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { useSessionStatus } from "@/features/auth/hooks";
import { startRealtimeSync } from "./connection";

// 로그인한 화면(AuthGuard 안)에 하나만 둔다. 연결 복구 중 화면을 보존해도 실시간 연결은 끊는다.
export function RealtimeSync() {
  const queryClient = useQueryClient();
  const status = useSessionStatus();
  useEffect(() => {
    if (status !== "authenticated") return;
    return startRealtimeSync(queryClient);
  }, [queryClient, status]);
  return null;
}
