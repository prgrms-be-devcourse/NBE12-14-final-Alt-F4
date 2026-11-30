import { CALENDAR_COLORS } from "@/features/calendar/color";
import { layoutDay, MIN_VISIBLE_MINUTES } from "@/features/event/lib/layoutDay";
import type { SharedEvent } from "./types";

// 조율방 달력의 사람별 색과 하루치 블록 배치 (순수 함수)

export const UNKNOWN_MEMBER_COLOR = "#a1a1aa"; // 방 상세가 오래돼 참여자 목록에 없는 사람

// 참여 순서(index)로 색을 정한다: 모두에게 같은 순서라 누가 보든 같은 색이다
// 처음 8명은 캘린더 기본 색 순서, 그 뒤는 황금각으로 돌려 같은 색이 다시 나오지 않게 한다
export function memberColor(index: number): string {
  if (index < 0) return UNKNOWN_MEMBER_COLOR;
  if (index < CALENDAR_COLORS.length) return CALENDAR_COLORS[index].value;
  return `hsl(${(index * 137.508) % 360}, 65%, 55%)`;
}

export const CROWD_LIMIT = 5; // 같은 시간에 이만큼 이상 겹치면 앞 3명만 그리고 나머지는 "+N"
const SHOWN_WHEN_CROWDED = 3;

export type DaySegment = { item: SharedEvent; key: string; start: number; end: number }; // 그날 0시부터의 벽시계 분

export type SharedBlock = {
  key: string;
  tag: string;
  mine: boolean;
  start: number;
  end: number;
  items: SharedEvent[]; // 남의 공유를 합친 블록이면 여러 개
  column: number;
  columns: number;
  span: number;
  more?: SharedEvent[]; // "+N" 블록이면 그 안에 묶은 공유
  moreCount?: number; // "+N"의 N (사람 수)
};

type Unplaced = Omit<SharedBlock, "column" | "columns" | "span">;

const visibleEnd = (block: { start: number; end: number }) => Math.max(block.end, block.start + MIN_VISIBLE_MINUTES);

// 하루치 배치
// - 남의 공유는 같은 사람끼리 이어서 겹치면 한 블록으로 합친다 (제목이 안 보여서 나눠도 더 알 수 있는 게 없다)
// - 내 공유는 합치지 않는다 (제목이 보이고, 줄마다 표시 방식·빼기를 한다)
// - 사람이 다르면 나란히 그린다. 같은 시간에 5명 이상이면 참여 순서로 앞 3명 + 넷째 열 "+N"
export function layoutSharedDay(segments: DaySegment[], orderOf: (tag: string) => number): SharedBlock[] {
  const blocks: Unplaced[] = [];
  const othersByTag = new Map<string, DaySegment[]>();
  for (const segment of segments) {
    if (segment.item.isMine) {
      blocks.push({ key: segment.key, tag: segment.item.tag, mine: true, start: segment.start, end: segment.end, items: [segment.item] });
    } else {
      othersByTag.set(segment.item.tag, [...(othersByTag.get(segment.item.tag) ?? []), segment]);
    }
  }
  for (const [tag, list] of othersByTag) {
    const sorted = [...list].sort((a, b) => a.start - b.start || b.end - a.end);
    let current: Unplaced | null = null;
    for (const segment of sorted) {
      if (current && segment.start < current.end) {
        current.end = Math.max(current.end, segment.end);
        current.items.push(segment.item);
        continue;
      }
      current = { key: `merged-${tag}-${segment.start}`, tag, mine: false, start: segment.start, end: segment.end, items: [segment.item] };
      blocks.push(current);
    }
  }

  // 이어서 겹치는 묶음마다 배치한다
  const sorted = blocks.sort((a, b) => a.start - b.start || b.end - a.end || a.key.localeCompare(b.key));
  const result: SharedBlock[] = [];
  let cluster: Unplaced[] = [];
  let clusterEnd = -1;
  const flush = () => {
    const people = [...new Set(cluster.map((block) => block.tag))].sort((a, b) => orderOf(a) - orderOf(b));
    if (people.length < CROWD_LIMIT) {
      // 시간이 같으면 참여 순서대로 왼쪽부터 (layoutDay는 시작·길이가 같으면 key로 정렬한다)
      const sortKey = (block: Unplaced) => `${String(orderOf(block.tag)).padStart(16, "0")}|${block.key}`;
      const placed = layoutDay(cluster.map((block) => ({ item: block, key: sortKey(block), start: block.start, end: block.end })));
      for (const segment of placed) result.push({ ...segment.item, column: segment.column, columns: segment.columns, span: segment.span });
      return;
    }
    const shown = people.slice(0, SHOWN_WHEN_CROWDED);
    const hidden = cluster.filter((block) => !shown.includes(block.tag));
    // 사람마다 한 열. 내 공유는 합치지 않아 겹칠 수 있으므로 그 사람 열 안에서 다시 나눈다
    // (열 수를 블록마다 정하므로, 사람 열 c칸 중 k번째 = 전체 4c칸 중 index·c + k번째)
    shown.forEach((tag, index) => {
      const own = cluster.filter((block) => block.tag === tag);
      for (const segment of layoutDay(own.map((block) => ({ item: block, key: block.key, start: block.start, end: block.end })))) {
        result.push({
          ...segment.item,
          column: index * segment.columns + segment.column,
          columns: (SHOWN_WHEN_CROWDED + 1) * segment.columns,
          span: segment.span,
        });
      }
    });
    result.push({
      key: `more-${hidden[0].key}`,
      tag: "",
      mine: false,
      start: Math.min(...hidden.map((block) => block.start)),
      end: Math.max(...hidden.map((block) => block.end)),
      items: [],
      column: SHOWN_WHEN_CROWDED,
      columns: SHOWN_WHEN_CROWDED + 1,
      span: 1,
      more: hidden.flatMap((block) => block.items),
      moreCount: people.length - SHOWN_WHEN_CROWDED,
    });
  };
  for (const block of sorted) {
    if (cluster.length > 0 && block.start >= clusterEnd) {
      flush();
      cluster = [];
      clusterEnd = -1;
    }
    cluster.push(block);
    clusterEnd = Math.max(clusterEnd, visibleEnd(block));
  }
  if (cluster.length > 0) flush();
  return result;
}
