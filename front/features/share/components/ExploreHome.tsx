"use client";

import { useEffect, useRef, useState } from "react";
import { ChevronLeft, ChevronRight, ImagePlus } from "lucide-react";
import Link from "next/link";
import { Button } from "@/shared/ui/Button";
import { Spinner } from "@/shared/ui/Spinner";
import { useExploreHome, useShare } from "../hooks";
import type { ExploreHomeCategory } from "../types";

export function ExploreHome() {
  const home = useExploreHome();

  if (home.isPending) return <Spinner />;
  if (home.isError) {
    return (
      <div role="alert" className="flex items-center gap-3">
        <p className="text-sm text-zinc-900">탐색 홈을 불러오지 못했어요.</p>
        <Button variant="secondary" onClick={() => void home.refetch()}>다시 시도</Button>
      </div>
    );
  }

  return (
    <div className="flex flex-col gap-8">
      {home.data.categories.map((category) => (
        <ExploreCategory key={category.id} category={category} />
      ))}
    </div>
  );
}

function ExploreCategory({ category }: { category: ExploreHomeCategory }) {
  const trackRef = useRef<HTMLUListElement>(null);
  const [canScroll, setCanScroll] = useState(false);

  useEffect(() => {
    const track = trackRef.current;
    if (!track) return;
    const updateOverflow = () => setCanScroll(track.scrollWidth > track.clientWidth + 1);
    updateOverflow();
    const observer = new ResizeObserver(updateOverflow);
    observer.observe(track);
    return () => observer.disconnect();
  }, [category.shareIds.length]);

  function scrollByCards(direction: -1 | 1) {
    const track = trackRef.current;
    if (!track) return;
    const cardWidth = track.querySelector("li")?.getBoundingClientRect().width ?? 290;
    const gap = Number.parseFloat(getComputedStyle(track).columnGap) || 20;
    track.scrollBy({ left: direction * (cardWidth + gap) * 3, behavior: "smooth" });
  }

  return (
    <section aria-labelledby={`explore-category-${category.id}`} className="flex flex-col gap-3">
      <h2 id={`explore-category-${category.id}`} className="text-lg font-semibold">{category.categoryName}</h2>
      {category.shareIds.length === 0 ? (
        <p className="text-sm text-muted">아직 등록된 공유 페이지가 없어요.</p>
      ) : (
        <div className="group/rail relative">
          <ul
            ref={trackRef}
            className="flex snap-x snap-mandatory gap-5 overflow-x-auto scroll-smooth [&::-webkit-scrollbar]:hidden"
            style={{ scrollbarWidth: "none" }}
          >
            {category.shareIds.map((shareId) => (
              <li key={shareId} className="w-[290px] shrink-0 snap-start">
                <ExploreShareCard shareId={shareId} />
              </li>
            ))}
          </ul>
          {canScroll && (
            <>
              <button
                type="button"
                aria-label={`${category.categoryName} 왼쪽 카드 보기`}
                onClick={() => scrollByCards(-1)}
                className="absolute left-2 top-1/2 z-10 flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand"
              >
                <ChevronLeft className="h-5 w-5" aria-hidden />
              </button>
              <button
                type="button"
                aria-label={`${category.categoryName} 오른쪽 카드 보기`}
                onClick={() => scrollByCards(1)}
                className="absolute right-2 top-1/2 z-10 flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand"
              >
                <ChevronRight className="h-5 w-5" aria-hidden />
              </button>
            </>
          )}
        </div>
      )}
    </section>
  );
}

function ExploreShareCard({ shareId }: { shareId: string }) {
  const share = useShare(shareId);

  if (share.isPending) {
    return (
      <div aria-label="공유 페이지 불러오는 중" className="overflow-hidden rounded-card bg-white shadow-card">
        <div className="aspect-[16/9] animate-pulse bg-zinc-100" />
        <div className="h-[68px] animate-pulse bg-white p-5"><div className="h-4 w-2/3 rounded bg-zinc-100" /></div>
      </div>
    );
  }
  if (share.isError) {
    return <div role="status" className="flex aspect-[16/9] items-center justify-center rounded-card bg-zinc-100 p-5 text-center text-sm text-muted">공유 페이지를 불러오지 못했어요.</div>;
  }

  return (
    <Link href={`/shares/${shareId}`} className="group flex h-full flex-col overflow-hidden rounded-card bg-white text-left shadow-card transition-shadow hover:shadow-raised focus-visible:outline-2 focus-visible:outline-brand">
      <span className="relative block aspect-[16/9] w-full overflow-hidden bg-zinc-100">
        {share.data.imageUrl ? (
          // eslint-disable-next-line @next/next/no-img-element
          <img loading="lazy" src={share.data.imageUrl} alt={`${share.data.title} 대표 이미지`} className="h-full w-full object-cover transition-transform group-hover:scale-[1.02]" />
        ) : (
          <span className="flex h-full items-center justify-center text-zinc-400"><ImagePlus className="h-8 w-8" aria-hidden /></span>
        )}
      </span>
      <span className="p-5 text-base font-semibold">{share.data.title}</span>
    </Link>
  );
}
