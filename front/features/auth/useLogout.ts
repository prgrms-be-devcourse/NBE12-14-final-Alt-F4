"use client";

import { useQueryClient } from "@tanstack/react-query";
import { useRouter } from "next/navigation";
import { useRef, useState } from "react";
import { errorMessage } from "@/shared/api/errors";
import { logout } from "./api";

// 로그아웃: 서버 쿠키를 지우고, 받아 둔 데이터를 비운 뒤 로그인 화면으로
export function useLogout() {
  const router = useRouter();
  const queryClient = useQueryClient();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const inFlight = useRef(false);

  async function run() {
    if (inFlight.current) return;
    inFlight.current = true;
    setPending(true);
    try {
      await logout();
      setError(null);
      // 로그인 없이 보는 화면에서도 이전 데이터가 남지 않도록 성공한 경우에만 비운다.
      queryClient.clear();
      router.replace("/login");
    } catch (cause) {
      setError(errorMessage(cause));
    } finally {
      inFlight.current = false;
      setPending(false);
    }
  }

  function clearError() {
    if (!inFlight.current) setError(null);
  }

  return { logout: run, pending, error, clearError };
}
