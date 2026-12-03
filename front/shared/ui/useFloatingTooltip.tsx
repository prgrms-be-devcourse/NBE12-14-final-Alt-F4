"use client";

import { useEffect, useRef, useState } from "react";
import { cn } from "@/shared/lib/cn";
import { tooltipLookClass } from "./Tooltip";

export type FloatingTooltip = { show: (target: HTMLElement, text: string) => void; hide: () => void };

// 넘친 내용을 잘라내는 칸(달력 날짜 칸 등) 안의 요소에 쓰는 말풍선: 칸 안이 아니라 화면 기준(fixed)으로 띄워 잘리지 않는다
// 모양·지연은 TooltipBubble과 같다 (0.3초 뒤 표시). bubble을 화면 어딘가에 그려 두고, 요소에서 show/hide를 부른다
export function useFloatingTooltip() {
  const [tip, setTip] = useState<{ text: string; x: number; y: number } | null>(null);
  const timer = useRef(0);

  useEffect(() => () => window.clearTimeout(timer.current), []);
  // 스크롤하면 요소는 움직이는데 말풍선은 제자리라 닫고, 누르면(일정 열기 등) 닫는다
  useEffect(() => {
    if (!tip) return;
    const close = () => setTip(null);
    window.addEventListener("scroll", close, true);
    window.addEventListener("pointerdown", close, true);
    return () => {
      window.removeEventListener("scroll", close, true);
      window.removeEventListener("pointerdown", close, true);
    };
  }, [tip]);

  const tooltip: FloatingTooltip = {
    show(target, text) {
      window.clearTimeout(timer.current);
      timer.current = window.setTimeout(() => {
        const rect = target.getBoundingClientRect();
        setTip({ text, x: rect.left + rect.width / 2, y: rect.bottom + 8 });
      }, 300);
    },
    hide() {
      window.clearTimeout(timer.current);
      setTip(null);
    },
  };

  const bubble = tip && (
    <span
      aria-hidden
      // 가운데 정렬하되 화면 양끝을 넘지 않게 그린 뒤 너비를 재서 자리를 잡는다
      ref={(element) => {
        if (!element) return;
        const width = element.offsetWidth;
        element.style.left = `${Math.min(Math.max(tip.x - width / 2, 8), window.innerWidth - width - 8)}px`;
      }}
      className={cn(tooltipLookClass, "fixed")}
      style={{ top: tip.y }}
    >
      {tip.text}
    </span>
  );

  return { tooltip, bubble };
}
