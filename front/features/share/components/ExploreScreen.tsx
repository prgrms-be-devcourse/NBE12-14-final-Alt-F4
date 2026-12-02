"use client";

import { ImagePlus, Search } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useRef, type FormEvent } from "react";
import { useSessionStatus } from "@/features/auth/hooks";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { ExploreHome } from "./ExploreHome";
import { usePublicShares } from "../hooks";

// /explore: 공개 캘린더 목록과 검색 (로그인하지 않아도 보인다)
// 검색어는 주소의 ?q=로 둔다: Enter·검색 버튼을 누를 때만 주소를 바꿔서, 뒤로 가기로 이전 검색으로 돌아간다
export function ExploreScreen() {
  useSessionStatus(); // 로그인 상태가 바뀌면 다시 그려 조회를 다시 한다 (hooks.ts 참고)
  const router = useRouter();
  const pathname = usePathname();
  const keyword = (useSearchParams().get("q") ?? "").trim();
  const shares = usePublicShares(keyword, Boolean(keyword));
  const loadMoreRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const target = loadMoreRef.current;
    if (!target || !shares.hasNextPage || shares.isFetchingNextPage) return;
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) void shares.fetchNextPage();
    }, { rootMargin: "240px" });
    observer.observe(target);
    return () => observer.disconnect();
  }, [shares.fetchNextPage, shares.hasNextPage, shares.isFetchingNextPage]);

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next = String(new FormData(event.currentTarget).get("q") ?? "").trim();
    router.push(next ? `${pathname}?q=${encodeURIComponent(next)}` : pathname);
  }

  return (
    <main className="mx-auto flex w-full max-w-[1600px] flex-col gap-5 px-4 py-8 sm:px-8 sm:py-10">
      <header className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
        <div className="flex flex-col gap-1.5">
          <h1 className="text-[22px] font-semibold sm:text-[26px]">공개 캘린더 둘러보기</h1>
          <p className="text-sm text-muted">다른 사람이 공개한 캘린더를 찾아보고, 마음에 들면 내 목록에 구독해요.</p>
        </div>

        <form role="search" onSubmit={handleSubmit} className="flex w-full max-w-xl gap-2 sm:w-[min(32rem,44vw)] sm:shrink-0">
          <label className="flex h-10 flex-1 items-center gap-2.5 rounded-xl bg-white px-3.5 shadow-[0_1px_2px_rgba(16,24,40,0.06),0_0_0_1px_var(--color-line)] focus-within:shadow-[0_0_0_2px_var(--color-brand)]">
            <Search className="h-[18px] w-[18px] shrink-0 text-muted" aria-hidden />
            <span className="sr-only">검색어</span>
            {/* 뒤로 가기로 검색어가 바뀌면 칸도 그 값으로 다시 그린다 */}
            <input
              key={keyword}
              type="search"
              name="q"
              defaultValue={keyword}
              placeholder="제목이나 설명으로 찾기"
              className="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400"
            />
          </label>
          <Button type="submit">
            검색
          </Button>
        </form>
      </header>

      {keyword ? shares.isPending ? (
        <Spinner />
      ) : shares.isError ? (
        <div role="alert" className="flex items-center gap-3">
          <p className="text-sm text-red-600">{errorMessage(shares.error)}</p>
          <Button variant="secondary" onClick={() => void shares.refetch()}>
            다시 시도
          </Button>
        </div>
      ) : (shares.data?.pages.flatMap((page) => page.content).length ?? 0) === 0 ? (
        <div className={cn(cardClass, "py-10 text-center text-sm text-muted")}>찾는 공개 캘린더가 없어요.</div>
      ) : (
        <>
          {keyword && (
            <p className="text-[13px] text-muted">
              &apos;{keyword}&apos; 검색 결과 {shares.data?.pages[0]?.totalElements ?? 0}개
            </p>
          )}
          <ul className="grid gap-5 sm:grid-cols-2 lg:grid-cols-5">
            {shares.data?.pages.flatMap((page) => page.content).map((share) => (
              <li key={share.shareId}>
                <Link
                  href={`/shares/${share.shareId}`}
                    className="group flex h-full flex-col overflow-hidden rounded-card bg-white text-left shadow-card transition-shadow hover:shadow-raised focus-visible:outline-2 focus-visible:outline-brand"
                >
                  <span className="relative block aspect-[16/9] w-full overflow-hidden bg-zinc-100">
                    {share.imageUrl ? (
                      // eslint-disable-next-line @next/next/no-img-element
                      <img loading="lazy" src={share.imageUrl} alt={`${share.title} 대표 이미지`} className="h-full w-full object-cover transition-transform group-hover:scale-[1.02]" />
                    ) : (
                      <span className="flex h-full items-center justify-center text-zinc-400"><ImagePlus className="h-8 w-8" aria-hidden /></span>
                    )}
                  </span>
                  <span className="p-5 text-base font-semibold">{share.title}</span>
                </Link>
              </li>
            ))}
          </ul>
          {shares.hasNextPage && (
            <div ref={loadMoreRef} className="flex justify-center">
              <Button variant="secondary" onClick={() => void shares.fetchNextPage()} disabled={shares.isFetchingNextPage}>
                {shares.isFetchingNextPage ? "불러오는 중…" : "더 보기"}
              </Button>
            </div>
          )}
        </>
      ) : <ExploreHome />}
    </main>
  );
}
