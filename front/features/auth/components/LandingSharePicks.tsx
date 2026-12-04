"use client";

import { ChevronLeft, ChevronRight, ImagePlus } from "lucide-react";
import Link from "next/link";
import { useEffect, useRef, type PointerEvent } from "react";
import { ShareCoverImage } from "@/features/share/components/ShareCoverImage";
import { usePublicShares } from "@/features/share/hooks";
import { useExploreRail } from "@/features/share/lib/useExploreRail";

const AUTO_STEP_MS = 4000;
// 관성 넘기기: 놓기 직전 VELOCITY_WINDOW_MS 동안의 속도(px/ms)에 THROW_MS를 곱한 만큼 더 미끄러진다
const VELOCITY_WINDOW_MS = 100;
const THROW_MS = 300;
const arrowClass =
  "absolute top-1/2 z-10 flex h-10 w-10 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand";

// 첫 화면의 공개 캘린더 줄 (로그인 없이 조회): 가로로 넘겨 보고, 가만히 두면 4초마다 한 장씩 넘어간다
// 불러오지 못했거나 하나도 없으면 섹션을 숨긴다
export function LandingSharePicks() {
  const shares = usePublicShares("", "");
  const picks = shares.data?.pages[0]?.content ?? [];
  const { trackRef, canScrollLeft, canScrollRight, scrollByCards } = useExploreRail(picks.length, 260);
  const railRef = useRef<HTMLDivElement>(null);
  const focused = useRef(false);
  const lastTouched = useRef(0); // 손으로 밀거나 버튼을 누른 때: 그 뒤 한 번은 쉬고 넘긴다
  // 마우스로 잡고 끄는 중. samples: 최근 움직임(시각·위치)으로 놓을 때의 속도를 잰다
  const drag = useRef<{ x: number; left: number; moved: boolean; samples: { t: number; x: number }[] } | null>(null);
  const justDragged = useRef(false); // 끌기를 마친 직후의 클릭은 카드 열기로 치지 않는다
  const glide = useRef(0); // 놓은 뒤 미끄러지는 애니메이션 (requestAnimationFrame id)

  useEffect(() => () => cancelAnimationFrame(glide.current), []);

  useEffect(() => {
    const track = trackRef.current;
    if (!track || picks.length === 0) return;
    // 동작 줄이기를 켠 사람에게는 저절로 넘기지 않는다
    if (window.matchMedia("(prefers-reduced-motion: reduce)").matches) return;
    const canHover = window.matchMedia("(hover: hover)").matches;
    const timer = window.setInterval(() => {
      if (drag.current || focused.current || document.hidden) return;
      // 마우스가 줄 위에 있으면 멈춘다. 들어오는 이벤트 대신 지금 상태를 본다 (줄이 가만히 있는 마우스 아래로 스크롤돼 들어와도 멈추게)
      if (canHover && railRef.current?.matches(":hover")) return;
      if (Date.now() - lastTouched.current < AUTO_STEP_MS) return;
      const maxScroll = track.scrollWidth - track.clientWidth;
      if (maxScroll <= 1) return; // 다 들어가면 넘길 게 없다
      if (maxScroll - track.scrollLeft <= 1) {
        track.scrollTo({ left: 0, behavior: "smooth" }); // 끝이면 처음으로
        return;
      }
      const card = track.querySelector("li")?.getBoundingClientRect().width ?? 0;
      const gap = Number.parseFloat(getComputedStyle(track).columnGap) || 0;
      track.scrollBy({ left: card + gap, behavior: "smooth" });
    }, AUTO_STEP_MS);
    return () => window.clearInterval(timer);
  }, [picks.length, trackRef]);

  if (picks.length === 0) return null;

  const touched = () => {
    lastTouched.current = Date.now();
  };

  // 마우스로 잡고 옆으로 끌어 넘기기 (손가락·트랙패드는 브라우저가 알아서 가로 스크롤한다)
  // 끄는 동안은 칸 맞춤·부드러운 이동을 끄고, 놓으면 그 속도로 미끄러지다 카드 칸에 선다
  function startDrag(event: PointerEvent<HTMLUListElement>) {
    if (event.pointerType !== "mouse" || event.button !== 0) return;
    justDragged.current = false; // 지난 끌기 뒤에 클릭이 안 왔으면 여기서 푼다
    const track = event.currentTarget;
    cancelAnimationFrame(glide.current); // 미끄러지는 중에 다시 잡으면 그 자리에 선다
    // 자동 넘김 등으로 부드럽게 움직이는 중이면 그 자리에 세운다 (잡은 뒤에도 계속 움직이다 튀지 않게)
    track.style.scrollSnapType = "none";
    track.style.scrollBehavior = "auto";
    track.scrollTo({ left: track.scrollLeft, behavior: "instant" });
    drag.current = { x: event.clientX, left: track.scrollLeft, moved: false, samples: [{ t: event.timeStamp, x: event.clientX }] };
  }
  function moveDrag(event: PointerEvent<HTMLUListElement>) {
    const state = drag.current;
    if (!state) return;
    const track = event.currentTarget;
    const dx = event.clientX - state.x;
    if (!state.moved) {
      if (Math.abs(dx) < 5) return; // 살짝 흔들린 클릭은 그냥 클릭
      state.moved = true;
      track.setPointerCapture(event.pointerId);
      track.style.cursor = "grabbing";
    }
    touched();
    track.scrollLeft = state.left - dx;
    state.samples.push({ t: event.timeStamp, x: event.clientX });
    while (state.samples.length > 2 && event.timeStamp - state.samples[0].t > VELOCITY_WINDOW_MS) state.samples.shift();
  }
  function endDrag(event: PointerEvent<HTMLUListElement>) {
    const state = drag.current;
    drag.current = null;
    if (!state) return;
    const track = event.currentTarget;
    if (!state.moved) {
      // 그냥 클릭: 세웠던 칸 맞춤을 되돌린다
      track.style.scrollBehavior = "";
      track.style.scrollSnapType = "";
      return;
    }
    justDragged.current = true;
    touched();
    const card = track.querySelector("li")?.getBoundingClientRect().width ?? 0;
    const gap = Number.parseFloat(getComputedStyle(track).columnGap) || 0;
    const step = card + gap;
    // 놓기 직전 속도만큼 더 미끄러진 자리에서 가장 가까운 카드 칸 (멈췄다 놓았으면 속도 0)
    const first = state.samples[0];
    const last = state.samples[state.samples.length - 1];
    const recent = event.timeStamp - last.t < VELOCITY_WINDOW_MS && last.t > first.t;
    const velocity = recent ? (last.x - first.x) / (last.t - first.t) : 0;
    const maxScroll = track.scrollWidth - track.clientWidth;
    const thrown = Math.min(Math.max(track.scrollLeft - velocity * THROW_MS, 0), maxScroll);
    const left = step > 0 ? Math.min(Math.round(thrown / step) * step, maxScroll) : thrown;
    track.style.cursor = "";
    glideTo(track, left, Math.abs(velocity));
  }

  // 놓은 자리에서 left까지 점점 느려지며 간다 (브라우저 기본 부드러운 스크롤은 천천히 출발해서 놓는 순간 멈칫한다)
  // easeOutCubic의 출발 속도는 3 × 거리 ÷ 시간이라, 시간을 놓을 때 속도에 맞추면 끌던 속도 그대로 이어진다
  // 칸 맞춤은 다 간 뒤에 되돌린다 (가는 도중에 되돌리면 브라우저가 칸에 맞추느라 툭 튄다)
  function glideTo(track: HTMLUListElement, left: number, speed: number) {
    const from = track.scrollLeft;
    const distance = left - from;
    const finish = () => {
      track.style.scrollBehavior = "";
      track.style.scrollSnapType = "";
    };
    if (Math.abs(distance) < 1) return finish();
    const duration = Math.min(Math.max(speed > 0.05 ? (3 * Math.abs(distance)) / speed : 300, 250), 900);
    const start = performance.now();
    const tick = (now: number) => {
      const progress = Math.min((now - start) / duration, 1);
      track.scrollLeft = from + distance * (1 - (1 - progress) ** 3);
      if (progress < 1) glide.current = requestAnimationFrame(tick);
      else finish();
    };
    glide.current = requestAnimationFrame(tick);
  }

  return (
    <section aria-labelledby="landing-shares" className="flex flex-col gap-6">
      <div className="flex items-end justify-between gap-4">
        <h2 id="landing-shares" className="text-[22px] font-semibold">
          이런 캘린더를 구독할 수 있어요
        </h2>
        <Link href="/explore" className="shrink-0 text-sm font-semibold text-brand hover:underline">
          전체 보기
        </Link>
      </div>
      <div
        ref={railRef}
        className="group/rail relative -my-3"
        onPointerDown={touched}
        onWheel={touched}
        // 키보드로 들어왔을 때만 멈춘다 (마우스로 누른 버튼에 포커스가 남아 계속 멈춰 있지 않게)
        onFocus={(event) => {
          focused.current = event.target.matches(":focus-visible");
        }}
        onBlur={(event) => {
          if (!event.currentTarget.contains(event.relatedTarget)) focused.current = false;
        }}
      >
        {/* py-3: 카드 그림자가 가로 스크롤 상자에 잘리지 않게 */}
        <ul
          ref={trackRef}
          onPointerDown={startDrag}
          onPointerMove={moveDrag}
          onPointerUp={endDrag}
          onPointerCancel={endDrag}
          onDragStart={(event) => event.preventDefault()} // 카드 링크·이미지를 끌어 옮기는 브라우저 기본 동작을 막는다
          onClickCapture={(event) => {
            if (!justDragged.current) return;
            justDragged.current = false;
            event.preventDefault();
            event.stopPropagation();
          }}
          className="flex snap-x snap-mandatory gap-5 overflow-x-auto scroll-smooth py-3 select-none [&::-webkit-scrollbar]:hidden"
          style={{ scrollbarWidth: "none" }}
        >
          {picks.map((share) => (
            <li key={share.shareId} className="w-[78%] shrink-0 snap-start sm:w-[calc((100%_-_20px)/2)] lg:w-[calc((100%_-_60px)/4)]">
              <Link
                href={`/shares/${share.shareId}`}
                className="flex h-full flex-col overflow-hidden rounded-card bg-white shadow-card transition-shadow hover:shadow-raised focus-visible:outline-2 focus-visible:outline-brand"
              >
                <span className="relative block aspect-[16/9] w-full overflow-hidden bg-zinc-100">
                  {share.imageUrl ? (
                    <ShareCoverImage src={share.imageUrl} className="aspect-[16/9] rounded-none" />
                  ) : (
                    <span className="flex h-full items-center justify-center text-zinc-400">
                      <ImagePlus className="h-8 w-8" aria-hidden />
                    </span>
                  )}
                </span>
                <span className="flex flex-col gap-1 p-5">
                  <span className="text-base font-semibold">{share.title}</span>
                  {share.content && <span className="line-clamp-2 text-sm text-muted">{share.content}</span>}
                </span>
              </Link>
            </li>
          ))}
        </ul>
        {canScrollLeft && (
          <button type="button" aria-label="공개 캘린더 왼쪽 카드 보기" onClick={() => scrollByCards(-1)} className={`${arrowClass} left-0 -translate-x-1/2`}>
            <ChevronLeft className="h-5 w-5" aria-hidden />
          </button>
        )}
        {canScrollRight && (
          <button type="button" aria-label="공개 캘린더 오른쪽 카드 보기" onClick={() => scrollByCards(1)} className={`${arrowClass} right-0 translate-x-1/2`}>
            <ChevronRight className="h-5 w-5" aria-hidden />
          </button>
        )}
      </div>
    </section>
  );
}
