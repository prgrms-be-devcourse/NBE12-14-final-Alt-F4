import type { Metadata } from "next";
import { SettingsScreen } from "@/features/auth/components/SettingsScreen";

export const metadata: Metadata = { title: "내 설정" };

// 로그인 확인 전에는 AuthGuard가 이 페이지 대신 로딩을 그린다 (instant 검사 제외)
export const instant = false;

// 내 정보 (회원 담당: 정보 수정·탈퇴 API가 생기면 이 화면에 붙인다)
export default function Page() {
  return <SettingsScreen />;
}
