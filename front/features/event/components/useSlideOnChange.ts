"use client";

import { useLayoutEffect, useRef, type RefObject } from "react";

const SLIDE_PX = 40;
const SLIDE_OPTIONS: KeyframeAnimationOptions = { duration: 220, easing: "cubic-bezier(0.2, 0, 0, 1)" };
const FADE_FRAMES: Keyframe[] = [{ opacity: 0 }, { opacity: 1 }];

// 옮긴 만큼 반대쪽을 잘라서 원래 자리 밖(예: 왼쪽 시각 줄 위)에는 그리지 않는다
function slideFrames(direction: 1 | -1): Keyframe[] {
  const clip = direction > 0 ? `inset(0 ${SLIDE_PX}px 0 0)` : `inset(0 0 0 ${SLIDE_PX}px)`;
  return [
    { opacity: 0, transform: `translateX(${direction * SLIDE_PX}px)`, clipPath: clip },
    { opacity: 1, transform: "none", clipPath: "inset(0)" },
  ];
}

// 보이는 기간이 바뀌면 targets를 부드럽게 바꾼다: 앞뒤 이동은 그쪽에서 밀려 들어오고, 날 수가 바뀌면(주↔일) 흐렸다 나타난다
// first: 보이는 첫날(ms), count: 보이는 날 수. 처음 그릴 때와 움직임 줄이기 설정에서는 움직이지 않는다
export function useSlideOnChange(enabled: boolean, first: number, count: number, targets: readonly RefObject<HTMLElement | null>[]) {
  const shown = useRef({ first, count });
  useLayoutEffect(() => {
    const before = shown.current;
    shown.current = { first, count };
    if (!enabled || (before.first === first && before.count === count)) return;
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const frames = before.count === count ? slideFrames(first > before.first ? 1 : -1) : FADE_FRAMES;
    for (const target of targets) target.current?.animate(frames, SLIDE_OPTIONS);
  }, [enabled, first, count, targets]);
}
