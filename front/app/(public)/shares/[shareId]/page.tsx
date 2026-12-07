import type { Metadata } from "next";
import { ShareDetailScreen } from "@/features/share/components/ShareDetailScreen";

export const metadata: Metadata = { title: "공유 캘린더" };

// 로그인하지 않아도 보인다 (조회 API는 익명 GET 허용). 구독 칸만 로그인 상태에 따라 다르다
export default async function Page({ params }: PageProps<"/shares/[shareId]">) {
  const { shareId } = await params;
  return <ShareDetailScreen shareId={shareId} />;
}
