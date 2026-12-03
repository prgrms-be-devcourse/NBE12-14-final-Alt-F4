import { ArrowLeft } from "lucide-react";
import Link from "next/link";
import { cn } from "@/shared/lib/cn";
import { iconButtonClass } from "./IconButton";
import { TooltipBubble } from "./Tooltip";

// 화면 제목 왼쪽의 ← 돌아가기: 아이콘 버튼 모양의 링크. 마우스를 올리면 갈 곳이 말풍선으로 보인다 (구글 캘린더 설정과 같은 자리)
// -ml-2: 둥근 바탕의 여백만큼 당겨서 화살표가 아래 줄 글자와 왼쪽 끝이 맞게 한다
export function BackLink({ href, label, className }: { href: string; label: string; className?: string }) {
  return (
    <Link href={href} aria-label={label} className={cn(iconButtonClass(), "-ml-2", className)}>
      <ArrowLeft className="h-5 w-5" aria-hidden />
      <TooltipBubble text={label} />
    </Link>
  );
}
