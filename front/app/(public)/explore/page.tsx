import type { Metadata } from "next";
import { ExploreScreen } from "@/features/share/components/ExploreScreen";

export const metadata: Metadata = { title: "공개 캘린더 둘러보기" };

// 로그인하지 않아도 보인다 (조회 API는 익명 GET 허용)
export default function Page() {
  return <ExploreScreen />;
}
