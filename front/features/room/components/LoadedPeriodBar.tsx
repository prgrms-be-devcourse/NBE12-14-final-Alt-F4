import { format } from "date-fns";
import { Button } from "@/shared/ui/Button";

// 끝 없는 방에서 지금 불러온 구간과 "더 보기" (조율 기간 전체를 부르는 창들이 같이 쓴다)
export function LoadedPeriodBar({ start, end, busy, onMore }: { start: Date; end: Date; busy: boolean; onMore: () => void }) {
  return (
    <div className="flex items-center justify-between gap-2 text-[12.5px] text-muted">
      <span>
        {format(start, "M월 d일")} ~ {format(new Date(end.getTime() - 1), "M월 d일")} 일정
      </span>
      <Button variant="ghost" size="sm" disabled={busy} onClick={onMore}>
        90일 더 보기
      </Button>
    </div>
  );
}
