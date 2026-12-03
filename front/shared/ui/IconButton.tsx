import type { ComponentProps } from "react";
import { cn } from "@/shared/lib/cn";
import { tooltipHostClass, TooltipBubble, type TooltipSide } from "./Tooltip";

type Size = "md" | "sm";
type Props = ComponentProps<"button"> & { label: string; size?: Size; tooltipSide?: TooltipSide };

// 아이콘 버튼 모양 (같은 모양의 링크 BackLink도 쓴다)
export function iconButtonClass(size: Size = "md"): string {
  return cn(
    tooltipHostClass,
    // 꺼지면 아이콘만 흐리게 (버튼 전체를 흐리게 하면 안쪽 말풍선까지 흐려진다)
    "inline-flex shrink-0 items-center justify-center rounded-full text-zinc-600 transition-colors outline-none hover:bg-zinc-100 hover:text-foreground focus-visible:ring-[3px] focus-visible:ring-brand/30 disabled:cursor-not-allowed disabled:hover:bg-transparent disabled:[&>:not([data-tooltip])]:opacity-40",
    size === "md" ? "h-9 w-9" : "h-7 w-7",
  );
}

// 아이콘만 있는 둥근 버튼. label은 화면 읽기용 이름(aria-label)이고, 마우스를 올리면 말풍선으로도 보인다
// 말풍선 글은 title을 주면 그 글, 아니면 label (브라우저 기본 title 말풍선은 쓰지 않는다)
export function IconButton({ label, size = "md", className, type = "button", title, tooltipSide, children, ...props }: Props) {
  return (
    <button type={type} aria-label={label} className={cn(iconButtonClass(size), className)} {...props}>
      {children}
      <TooltipBubble text={title ?? label} side={tooltipSide} />
    </button>
  );
}
