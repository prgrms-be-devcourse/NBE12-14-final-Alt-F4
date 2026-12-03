"use client";

import { useEffect, useRef, useState, type WheelEvent } from "react";

export function useExploreRail(itemCount: number, fallbackCardWidth: number) {
  const trackRef = useRef<HTMLUListElement>(null);
  const [canScrollLeft, setCanScrollLeft] = useState(false);
  const [canScrollRight, setCanScrollRight] = useState(false);

  useEffect(() => {
    const track = trackRef.current;
    if (!track) return;
    const updateEdges = () => {
      const maxScroll = Math.max(0, track.scrollWidth - track.clientWidth);
      setCanScrollLeft(track.scrollLeft > 1);
      setCanScrollRight(maxScroll - track.scrollLeft > 1);
    };
    updateEdges();
    track.addEventListener("scroll", updateEdges, { passive: true });
    const resizeObserver = new ResizeObserver(updateEdges);
    resizeObserver.observe(track);
    const mutationObserver = new MutationObserver(updateEdges);
    mutationObserver.observe(track, { childList: true });
    return () => {
      track.removeEventListener("scroll", updateEdges);
      resizeObserver.disconnect();
      mutationObserver.disconnect();
    };
  }, [itemCount]);

  // 화면에 다 보이는 카드 수만큼, 많아도 3장씩 넘긴다 (모바일 1장 · 태블릿 2장 · 데스크톱 3장. 늘 3장이면 좁은 화면에서 못 본 카드를 건너뛴다)
  function scrollByCards(direction: -1 | 1) {
    const track = trackRef.current;
    if (!track) return;
    const cardWidth = track.querySelector("li")?.getBoundingClientRect().width ?? fallbackCardWidth;
    const gap = Number.parseFloat(getComputedStyle(track).columnGap) || 20;
    const visible = Math.floor((track.clientWidth + gap) / (cardWidth + gap));
    const count = Math.min(Math.max(visible, 1), 3);
    track.scrollBy({ left: direction * (cardWidth + gap) * count, behavior: "smooth" });
  }

  function handleWheel(event: WheelEvent<HTMLUListElement>) {
    if (Math.abs(event.deltaY) > Math.abs(event.deltaX)) {
      event.preventDefault();
      event.currentTarget.scrollLeft += event.deltaY;
    }
  }

  return { trackRef, canScrollLeft, canScrollRight, scrollByCards, handleWheel };
}
