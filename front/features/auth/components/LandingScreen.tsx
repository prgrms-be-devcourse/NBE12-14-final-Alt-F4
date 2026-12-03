"use client";

import { CalendarDays, Compass, UserPlus, Users, type LucideIcon } from "lucide-react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect } from "react";
import { restoreSession } from "@/shared/api/session";
import { cn } from "@/shared/lib/cn";
import { buttonClass } from "@/shared/ui/Button";
import { Spinner } from "@/shared/ui/Spinner";
import { useSessionStatus } from "../hooks";
import { LandingMonthPreview } from "./LandingMonthPreview";
import { LandingSharePicks } from "./LandingSharePicks";

const FEATURES: { icon: LucideIcon; title: string; text: string }[] = [
  { icon: CalendarDays, title: "내 캘린더 관리", text: "반복 일정과 카테고리로 개인 일정을 정리하고, 연·월·주·일 보기와 일정 목록으로 확인해요." },
  { icon: UserPlus, title: "함께 쓰는 캘린더", text: "초대 링크로 사람을 부르고 보기·편집 권한을 나눠요. 누가 일정을 바꾸면 모두의 화면에 바로 반영돼요." },
  { icon: Compass, title: "공개 캘린더 구독", text: "부트캠프, 스포츠, 학사 일정처럼 공개된 캘린더를 찾아 구독하고, 일정이 바뀌면 알림을 받아요." },
  { icon: Users, title: "일정 조율방", text: "참여자들의 바쁜 시간을 한 달력에 겹쳐 보고, 다 같이 비는 시간을 골라 일정으로 확정해요." },
];

// 첫 화면 (로그인 전): 소개와 시작 버튼, 예시 달력, 기능 소개, 공개 캘린더 몇 개
// 이미 로그인돼 있으면(쿠키로 복구되면) 캘린더로 보낸다
export function LandingScreen() {
  const status = useSessionStatus();
  const router = useRouter();

  useEffect(() => {
    if (status === "unknown") void restoreSession();
    else if (status === "authenticated") router.replace("/calendar");
  }, [status, router]);

  // 로그인돼 있는지 아는 동안은 로그인 버튼을 잠깐 보였다 숨기지 않게 로딩만 보인다
  if (status === "unknown" || status === "authenticated") return <Spinner fullScreen />;

  return (
    <div className="flex flex-1 flex-col break-keep">
      <header className="sticky top-0 z-10 border-b border-line bg-white/90 backdrop-blur">
        <div className="mx-auto flex max-w-[1160px] items-center gap-4 px-4 py-3 sm:px-8">
          <Link href="/" className="flex items-center gap-2.5 whitespace-nowrap text-lg font-bold text-foreground">
            <span className="flex h-9 w-9 items-center justify-center rounded-[10px] bg-brand text-white">
              <CalendarDays className="h-5 w-5" aria-hidden />
            </span>
            Live Calendar
          </Link>
          <nav aria-label="주요 메뉴" className="hidden flex-1 sm:block">
            <Link href="/explore" className="rounded-full px-3 py-2 text-sm text-zinc-600 hover:bg-zinc-100 hover:text-foreground">
              공개 캘린더 둘러보기
            </Link>
          </nav>
          <div className="ml-auto flex gap-2">
            <Link href="/login" className={buttonClass("secondary", "sm")}>
              로그인
            </Link>
            {/* 좁은 화면에서는 바로 아래 큰 글의 같은 버튼만 둔다 (로고와 버튼이 한 줄에 들어가게) */}
            <Link href="/signup" className={cn(buttonClass("primary", "sm"), "max-sm:hidden")}>
              무료로 시작하기
            </Link>
          </div>
        </div>
      </header>

      <main className="mx-auto flex w-full max-w-[1160px] flex-col gap-20 px-4 pb-20 sm:px-8">
        <section className="flex flex-col items-center gap-14 pt-14 lg:flex-row lg:gap-16 lg:pt-20">
          <div className="flex flex-col items-start gap-6 lg:flex-[1_1_0]">
            <h1 className="text-[34px] font-bold leading-[1.25] tracking-[-0.02em] sm:text-[44px]">
              {/* "한 캘린더에,"는 붙여서 줄을 바꾼다 (좁은 화면에서 "한"만 윗줄에 남지 않게) */}
              흩어진 일정을 <span className="whitespace-nowrap">한 캘린더에,</span>
              <br />
              <span className="text-brand">바뀌면 바로 보이게</span>
            </h1>
            <p className="max-w-[460px] text-[15px] leading-[1.7] text-zinc-600">
              내 일정은 그대로 관리하면서, 함께 쓰는 캘린더와 관심 있는 공개 캘린더를 한 화면에서 확인하세요. 일정이 바뀌면 다시 등록할 필요 없이 바로 반영되고 알림으로 알려드려요.
            </p>
            <div className="flex flex-wrap gap-3">
              <Link href="/signup" className={buttonClass()}>
                무료로 시작하기
              </Link>
              <Link href="/explore" className={buttonClass("secondary")}>
                공개 캘린더 둘러보기
              </Link>
            </div>
          </div>
          <div className="w-full max-w-[560px] lg:flex-[1.2_1_0]">
            <LandingMonthPreview />
          </div>
        </section>

        <section aria-labelledby="landing-features" className="flex flex-col gap-6">
          <h2 id="landing-features" className="text-[22px] font-semibold">
            Live Calendar로 할 수 있는 일
          </h2>
          <ul className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
            {FEATURES.map(({ icon: Icon, title, text }) => (
              <li key={title} className="flex flex-col gap-3 rounded-card bg-white p-6 shadow-card">
                <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-brand-soft text-brand">
                  <Icon className="h-5 w-5" aria-hidden />
                </span>
                <h3 className="text-base font-semibold">{title}</h3>
                <p className="text-sm leading-[1.6] text-muted">{text}</p>
              </li>
            ))}
          </ul>
        </section>

        <LandingSharePicks />
      </main>
    </div>
  );
}
