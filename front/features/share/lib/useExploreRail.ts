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

  function scrollByCards(direction: -1 | 1) {
    const track = trackRef.current;
    if (!track) return;
    const cardWidth = track.querySelector("li")?.getBoundingClientRect().width ?? fallbackCardWidth;
    const gap = Number.parseFloat(getComputedStyle(track).columnGap) || 20;
    track.scrollBy({ left: direction * (cardWidth + gap) * 3, behavior: "smooth" });
  }

  function handleWheel(event: WheelEvent<HTMLUListElement>) {
    if (Math.abs(event.deltaY) > Math.abs(event.deltaX)) {
      event.preventDefault();
      event.currentTarget.scrollLeft += event.deltaY;
    }
  }

  return { trackRef, canScrollLeft, canScrollRight, scrollByCards, handleWheel };
}
