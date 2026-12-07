import type { Metadata } from "next";
import { InviteScreen } from "@/features/room/components/InviteScreen";

export const metadata: Metadata = { title: "초대 확인" };

// 로그인 확인 전에는 AuthGuard가 로딩을 그린다 (instant 검사 제외)
export const instant = false;

// 조율방 초대 링크 확인·참여 (캘린더 초대 링크 API가 생기면 같이 쓸지 정한다)
export default async function Page({ params }: PageProps<"/invite/[token]">) {
  const { token } = await params;
  return <InviteScreen token={token} />;
}
