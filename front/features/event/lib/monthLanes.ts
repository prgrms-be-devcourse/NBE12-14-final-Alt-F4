import { addDays, differenceInCalendarDays } from "date-fns";

// 월 격자에서 여러 날에 걸친 일정을 이어진 막대 하나로 그리기 위한 줄(레인) 배치 (구글 캘린더 방식)
// - 한 주 안에서 같은 일정은 늘 같은 줄에 놓인다 (날짜 칸마다 따로 정렬하면 막대가 날마다 다른 줄로 흩어진다)
// - 여러 날 일정이 먼저 줄을 잡고(시작이 이른 순, 같으면 긴 순), 하루짜리 일정은 남은 줄을 받은 순서대로 채운다

export type Spanned<T> = { item: T; first: Date; last: Date }; // first·last: 걸치는 첫날·마지막 날 (eventDays)

type Segment<T> = Spanned<T> & { lane: number; start: number; end: number }; // start·end: 그 주의 요일 칸 (0~6, 끝 포함)
export type WeekLanes<T> = { start: Date; segments: Segment<T>[] };

// 실제로 그릴 막대 조각. 넘친 날에서 막대가 끊기면 한 일정이 조각 여러 개가 된다
// joinLeft·joinRight: 그쪽으로 일정이 이어진다 (모서리를 펴서 이어짐을 보인다)
export type LanePiece<T> = Spanned<T> & { lane: number; start: number; end: number; joinLeft: boolean; joinRight: boolean };

export const spansDays = (spanned: Pick<Spanned<unknown>, "first" | "last">) => differenceInCalendarDays(spanned.last, spanned.first) > 0;

// items: 화면 순서대로 정렬된 일정 (하루짜리끼리는 이 순서를 지킨다)
export function layoutWeeks<T>(weekStarts: Date[], items: Spanned<T>[]): WeekLanes<T>[] {
  const ordered = [...items].sort((a, b) => {
    const aSpans = spansDays(a);
    if (aSpans !== spansDays(b)) return aSpans ? -1 : 1;
    if (!aSpans) return 0;
    return a.first.getTime() - b.first.getTime() || b.last.getTime() - a.last.getTime();
  });
  return weekStarts.map((weekStart) => {
    const weekEnd = addDays(weekStart, 6);
    const taken: boolean[][] = [];
    const segments: Segment<T>[] = [];
    for (const spanned of ordered) {
      if (spanned.last < weekStart || spanned.first > weekEnd) continue;
      const start = Math.max(0, differenceInCalendarDays(spanned.first, weekStart));
      const end = Math.min(6, differenceInCalendarDays(spanned.last, weekStart));
      let lane = 0;
      while (taken[lane]?.slice(start, end + 1).some(Boolean)) lane++;
      (taken[lane] ??= Array<boolean>(7).fill(false)).fill(true, start, end + 1);
      segments.push({ ...spanned, lane, start, end });
    }
    return { start: weekStart, segments };
  });
}

// 칸에 lines줄이 들어갈 때 그릴 조각과 날마다 숨긴 개수
// 어떤 날이 넘치면 그날만 마지막 줄을 "+N"에 양보한다 (그 줄을 지나던 막대는 그날에서 끊긴다)
// moreRow[요일]: 그날 "+N"을 놓을 줄. rows: 이 주에서 실제로 쓰는 줄 수 ("+N" 포함)
export function visiblePieces<T>(week: WeekLanes<T>, lines: number): { pieces: LanePiece<T>[]; hidden: number[]; moreRow: number[]; rows: number } {
  const lastLane = Array<number>(7).fill(-1);
  for (const segment of week.segments) {
    for (let day = segment.start; day <= segment.end; day++) lastLane[day] = Math.max(lastLane[day], segment.lane);
  }
  const moreRow = lastLane.map((lane) => (lane < lines ? lines : lines - 1));
  const hidden = Array<number>(7).fill(0);
  const pieces: LanePiece<T>[] = [];
  for (const segment of week.segments) {
    const firstColumn = differenceInCalendarDays(segment.first, week.start);
    const lastColumn = differenceInCalendarDays(segment.last, week.start);
    let pieceStart = -1;
    for (let day = segment.start; day <= segment.end + 1; day++) {
      const visible = day <= segment.end && segment.lane < moreRow[day];
      if (day <= segment.end && !visible) hidden[day]++;
      if (visible && pieceStart < 0) pieceStart = day;
      if (!visible && pieceStart >= 0) {
        pieces.push({ ...segment, start: pieceStart, end: day - 1, joinLeft: firstColumn < pieceStart, joinRight: lastColumn > day - 1 });
        pieceStart = -1;
      }
    }
  }
  const rows = Math.max(0, ...lastLane.map((lane, day) => (hidden[day] > 0 ? moreRow[day] + 1 : lane + 1)));
  return { pieces, hidden, moreRow, rows };
}
