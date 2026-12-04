import type { ReactNode } from "react";
import { cn } from "@/shared/lib/cn";

export type TooltipSide = "bottom" | "right" | "left";

// 말풍선을 띄울 요소에 붙이는 클래스 (이 요소에 마우스를 올리거나 키보드 포커스가 들어오면 안쪽 TooltipBubble이 뜬다)
export const tooltipHostClass = "group/tip relative";

// 말풍선 모양 (드롭다운 메뉴와 같은 흰 바탕·그림자). 칸이 잘리는 곳에서 화면 기준으로 띄우는 말풍선도 같이 쓴다
export const tooltipLookClass = "pointer-events-none z-20 whitespace-nowrap rounded-lg bg-white px-2 py-1 text-xs font-medium text-zinc-700 shadow-pop";

const sideClass: Record<TooltipSide, string> = {
  bottom: "left-1/2 top-full mt-2 -translate-x-1/2",
  right: "left-full top-1/2 ml-2 -translate-y-1/2",
  left: "right-full top-1/2 mr-2 -translate-y-1/2",
};

// 브라우저 기본 title 말풍선 대신 쓰는 작은 말풍선 (드롭다운 메뉴와 같은 모양)
// 글은 화면에만 보인다: 화면 읽기 이름은 감싼 요소의 aria-label이 맡는다
// 마우스로 누른 뒤에는 남지 않게 키보드 포커스(:focus-visible)일 때만 띄운다
// 포커스는 감싼 요소 자신(아이콘 버튼)일 수도, 안쪽 요소(색 고르기의 숨긴 radio)일 수도 있어서 둘 다 본다
export function TooltipBubble({ text, side = "bottom" }: { text: string; side?: TooltipSide }) {
  return (
    <span
      aria-hidden
      data-tooltip
      className={cn(
        // 숨긴 동안은 scale-0: 투명해도 자리를 차지하면 감싼 스크롤 상자(창 등)에 가로 스크롤 막대가 생긴다. 크기는 바로, 투명도만 천천히 바뀐다
        tooltipLookClass,
        "absolute scale-0 opacity-0 transition-opacity duration-150 group-hover/tip:scale-100 group-hover/tip:opacity-100 group-hover/tip:delay-300 group-focus-visible/tip:scale-100 group-focus-visible/tip:opacity-100 group-has-[:focus-visible]/tip:scale-100 group-has-[:focus-visible]/tip:opacity-100",
        sideClass[side],
      )}
    >
      {text}
    </span>
  );
}

// 요소를 감싸서 말풍선을 붙인다 (감쌀 수 없는 버튼은 tooltipHostClass + TooltipBubble을 직접 쓴다)
export function Tooltip({ text, side, children }: { text: string; side?: TooltipSide; children: ReactNode }) {
  return (
    <span className={cn(tooltipHostClass, "inline-flex")}>
      {children}
      <TooltipBubble text={text} side={side} />
    </span>
  );
}
