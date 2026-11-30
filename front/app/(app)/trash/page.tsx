import type { Metadata } from "next";
import { TrashScreen } from "@/features/event/components/TrashScreen";

export const metadata: Metadata = { title: "휴지통" };

// 로그인 확인 전에는 AuthGuard가 이 페이지 대신 로딩을 그린다 (instant 검사 제외)
export const instant = false;

export default function TrashPage() {
  return <TrashScreen />;
}
