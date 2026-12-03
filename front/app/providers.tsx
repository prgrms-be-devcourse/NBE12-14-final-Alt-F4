"use client";

import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { useEffect, useState, type ReactNode } from "react";
import { ApiError } from "@/shared/api/errors";
import { listenToOtherTabs, session } from "@/shared/api/session";

// 서버 데이터는 TanStack Query로 다룬다 (나중에 실시간 신호가 오면 invalidateQueries로 다시 조회)
export function Providers({ children }: { children: ReactNode }) {
  const [queryClient] = useState(
    () =>
      new QueryClient({
        defaultOptions: {
          queries: {
            staleTime: 30_000,
            refetchOnWindowFocus: false,
            // 4xx(없음·권한 없음 등)는 다시 보내도 같으므로 한 번 더 보내지 않는다
            retry: (failureCount, error) => !(error instanceof ApiError && error.status < 500) && failureCount < 1,
          },
        },
      }),
  );

  // 로그아웃·세션 만료·다른 탭의 계정 전환이면 이전 사람의 데이터를 지운다.
  // 연결 장애·재시도는 기존 세션이 끝난 것이 아니므로 폼에 필요한 조회 캐시를 유지한다.
  useEffect(() => {
    return session.subscribe(() => {
      if (!session.hasSessionContext()) queryClient.clear();
    });
  }, [queryClient]);

  useEffect(() => listenToOtherTabs(), []);

  return <QueryClientProvider client={queryClient}>{children}</QueryClientProvider>;
}
