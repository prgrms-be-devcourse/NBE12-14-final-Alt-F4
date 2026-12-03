"use client";

import { ImagePlus, Search, Tag } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useEffect, useRef, type FormEvent } from "react";
import { useSessionStatus } from "@/features/auth/hooks";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { usePublicShares } from "../hooks";
import { MAX_SHARE_TAG_LENGTH } from "../tags";
import { ExploreHome } from "./ExploreHome";
import { ShareCoverImage } from "./ShareCoverImage";

const searchFieldClass = "flex h-10 min-w-0 items-center gap-2.5 rounded-xl bg-white px-3.5 shadow-[0_1px_2px_rgba(16,24,40,0.06),0_0_0_1px_var(--color-line)] focus-within:shadow-[0_0_0_2px_var(--color-brand)] sm:flex-1";

export function ExploreScreen() {
  useSessionStatus();
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const keyword = (searchParams.get("q") ?? "").trim();
  const tag = (searchParams.get("tag") ?? "").trim();
  const isSearching = Boolean(keyword || tag);
  const shares = usePublicShares(keyword, tag, isSearching);
  const { fetchNextPage, hasNextPage, isFetchingNextPage } = shares;
  const loadMoreRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    const target = loadMoreRef.current;
    if (!target || !hasNextPage || isFetchingNextPage) return;
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting)) void fetchNextPage();
    }, { rootMargin: "240px" });
    observer.observe(target);
    return () => observer.disconnect();
  }, [fetchNextPage, hasNextPage, isFetchingNextPage]);

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const nextKeyword = String(form.get("q") ?? "").trim();
    const nextTag = String(form.get("tag") ?? "").trim();
    const params = new URLSearchParams();
    if (nextKeyword) params.set("q", nextKeyword);
    if (nextTag) params.set("tag", nextTag);
    const query = params.toString();
    router.push(query ? `${pathname}?${query}` : pathname);
  }

  const results = shares.data?.pages.flatMap((page) => page.content) ?? [];

  return (
    <main className="mx-auto flex w-full max-w-[1600px] flex-col gap-5 px-4 py-8 sm:px-8 sm:py-10">
      <header className="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
        <div className="flex flex-col gap-1.5">
          <h1 className="text-[22px] font-semibold sm:text-[26px]">공개 캘린더 둘러보기</h1>
          <p className="text-sm text-muted">다른 사람이 공개한 캘린더를 찾아보고, 마음에 들면 내 목록에 구독해요.</p>
        </div>
        <form key={searchParams.toString()} role="search" onSubmit={handleSubmit} className="flex w-full max-w-xl flex-col gap-2 sm:w-[min(32rem,44vw)] sm:shrink-0 sm:flex-row">
          <label className={searchFieldClass}>
            <Search className="h-[18px] w-[18px] shrink-0 text-muted" aria-hidden />
            <span className="sr-only">검색어</span>
            <input type="search" name="q" defaultValue={keyword} placeholder="제목이나 설명으로 찾기" className="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400" />
          </label>
          <label className={searchFieldClass}>
            <Tag className="h-[18px] w-[18px] shrink-0 text-muted" aria-hidden />
            <span className="sr-only">태그</span>
            <input type="search" name="tag" defaultValue={tag} maxLength={MAX_SHARE_TAG_LENGTH} placeholder="태그 이름으로 찾기" className="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400" />
          </label>
          <Button type="submit" className="self-end sm:self-auto">검색</Button>
        </form>
      </header>

      {!isSearching ? <ExploreHome /> : shares.isPending ? <Spinner /> : shares.isError ? (
        <div role="alert" className="flex items-center gap-3">
          <p className="text-sm text-red-600">{errorMessage(shares.error)}</p>
          <Button variant="secondary" onClick={() => void shares.refetch()}>다시 시도</Button>
        </div>
      ) : results.length === 0 ? (
        <div className={cn(cardClass, "py-10 text-center text-sm text-muted")}>찾는 공개 캘린더가 없어요.</div>
      ) : (
        <>
          <p className="text-[13px] text-muted">
            {keyword && <>검색어 &apos;{keyword}&apos; · </>}
            {tag && <>태그 &apos;{tag}&apos; · </>}
            검색 결과 {shares.data?.pages[0]?.totalElements ?? results.length}개
          </p>
          <ul className="grid gap-5 sm:grid-cols-2 lg:grid-cols-5">
            {results.map((share) => (
              <li key={share.shareId}>
                <Link href={`/shares/${share.shareId}`} className="group flex h-full flex-col overflow-hidden rounded-card bg-white text-left shadow-card transition-shadow hover:shadow-raised focus-visible:outline-2 focus-visible:outline-brand">
                  <span className="relative block aspect-[16/9] w-full overflow-hidden bg-zinc-100">
                    {share.imageUrl ? <ShareCoverImage src={share.imageUrl} className="aspect-[16/9] rounded-none" /> : (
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
      )}
    </main>
  );
}
