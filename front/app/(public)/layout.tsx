import { Suspense, type ReactNode } from "react";
import { Spinner } from "@/shared/ui/Spinner";
import { AppRail } from "../_components/AppRail";

// 로그인 없이도 볼 화면 묶음 (둘러보기, 공유 페이지, 초대 링크)
// 왼쪽 아이콘 줄은 로그인한 화면과 같다 (로그인돼 있으면 메뉴·내 메뉴, 아니면 로그인 버튼)
// 공유 조회 API(목록·상세·미리보기)는 익명 GET을 허용한다. 초대 링크 화면은 AuthGuard로 로그인을 요구한다
export default function PublicLayout({ children }: { children: ReactNode }) {
  return (
    <Suspense fallback={<Spinner fullScreen />}>
      {/* 좁은 화면(md 미만)에서는 메뉴 줄이 화면 아래로 간다 */}
      <div className="flex h-dvh max-md:flex-col-reverse">
        <AppRail />
        <div className="flex min-h-0 min-w-0 flex-1 flex-col overflow-y-auto">{children}</div>
      </div>
    </Suspense>
  );
}
