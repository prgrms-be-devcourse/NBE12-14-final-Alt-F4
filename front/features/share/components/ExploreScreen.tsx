"use client";

import { ChevronRight, Search, Tag } from "lucide-react";
import Link from "next/link";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import type { FormEvent } from "react";
import { useSessionStatus } from "@/features/auth/hooks";
import { errorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { usePublicShares } from "../hooks";
import { MAX_SHARE_TAG_LENGTH } from "../tags";
import { ShareCoverImage } from "./ShareCoverImage";

const searchFieldClass = "flex h-10 min-w-0 items-center gap-2.5 rounded-xl bg-white px-3.5 shadow-[0_1px_2px_rgba(16,24,40,0.06),0_0_0_1px_var(--color-line)] focus-within:shadow-[0_0_0_2px_var(--color-brand)] sm:flex-1";

// /explore: 공개 캘린더 목록과 검색 (로그인하지 않아도 보인다)
// 검색어와 태그를 주소에 둔다. 뒤로 가기로 이전 검색 결과를 다시 열 수 있다
export function ExploreScreen() {
  useSessionStatus(); // 로그인 상태가 바뀌면 다시 그려 조회를 다시 한다 (hooks.ts 참고)
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const keyword = (searchParams.get("q") ?? "").trim();
  const tag = (searchParams.get("tag") ?? "").trim();
  const shares = usePublicShares(keyword, tag);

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

  return (
    <main className="mx-auto flex w-full max-w-5xl flex-col gap-5 px-4 py-8 sm:px-8 sm:py-10">
      <div className="flex flex-col gap-1.5">
        <h1 className="text-[22px] font-semibold sm:text-[26px]">공개 캘린더 둘러보기</h1>
        <p className="text-sm text-muted">다른 사람이 공개한 캘린더를 찾아보고, 마음에 들면 내 목록에 구독해요.</p>
      </div>

      {/* 뒤로 가기로 조건이 바뀌면 입력 칸에도 그 값을 다시 표시한다 */}
      <form key={searchParams.toString()} role="search" onSubmit={handleSubmit} className="flex max-w-2xl flex-col gap-2 sm:flex-row">
        <label className={searchFieldClass}>
          <Search className="h-[18px] w-[18px] shrink-0 text-muted" aria-hidden />
          <span className="sr-only">검색어</span>
          <input
            type="search"
            name="q"
            defaultValue={keyword}
            placeholder="제목이나 설명으로 찾기"
            className="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400"
          />
        </label>
        <label className={searchFieldClass}>
          <Tag className="h-[18px] w-[18px] shrink-0 text-muted" aria-hidden />
          <span className="sr-only">태그</span>
          <input
            type="search"
            name="tag"
            defaultValue={tag}
            maxLength={MAX_SHARE_TAG_LENGTH}
            placeholder="태그 이름으로 찾기"
            className="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400"
          />
        </label>
        <Button type="submit" className="self-end sm:self-auto">
          검색
        </Button>
      </form>

      {shares.isPending ? (
        <Spinner />
      ) : shares.isError ? (
        <div role="alert" className="flex items-center gap-3">
          <p className="text-sm text-red-600">{errorMessage(shares.error)}</p>
          <Button variant="secondary" onClick={() => void shares.refetch()}>
            다시 시도
          </Button>
        </div>
      ) : shares.data.length === 0 ? (
        <div className={cn(cardClass, "py-10 text-center text-sm text-muted")}>찾는 공개 캘린더가 없어요.</div>
      ) : (
        <>
          {(keyword || tag) && (
            <p className="text-[13px] text-muted">
              {keyword && <>검색어 &apos;{keyword}&apos; · </>}
              {tag && <>태그 &apos;{tag}&apos; · </>}
              검색 결과 {shares.data.length}개
            </p>
          )}
          <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
            {shares.data.map((share) => (
              <li key={share.shareId}>
                <Link
                  href={`/shares/${share.shareId}`}
                  className="flex h-full min-h-[132px] flex-col gap-2 rounded-card bg-white p-5 shadow-card transition-shadow hover:shadow-raised focus-visible:outline-2 focus-visible:outline-brand"
                >
                  {share.imageUrl && <ShareCoverImage src={share.imageUrl} className="aspect-video" />}
                  <span className="text-base font-semibold">{share.title}</span>
                  {share.content && <span className="line-clamp-3 text-[13.5px] leading-[1.55] text-zinc-600">{share.content}</span>}
                  <span className="mt-auto flex items-center gap-1 text-[13px] font-semibold text-brand">
                    자세히 보기
                    <ChevronRight className="h-3.5 w-3.5" aria-hidden />
                  </span>
                </Link>
              </li>
            ))}
          </ul>
        </>
      )}
    </main>
  );
}
