"use client";

import { useId, useState, type ReactNode } from "react";
import { ChevronDown } from "lucide-react";
import { colorOf } from "@/features/calendar/color";
import type { CalendarGroup } from "@/features/calendar/types";

export type ShareListRow = {
  id: string;
  calendarId: string | null;
  categoryId: string | null;
  title: string;
  period: string;
  badge?: string;
  locked?: boolean;
};

type Selection = {
  selected: ReadonlySet<string>;
  busy: boolean;
  onToggle: (ids: string[], checked: boolean) => void;
};

function GroupCheck({ rows, label, selected, busy, onToggle }: Selection & { rows: ShareListRow[]; label: string }) {
  const selectable = rows.filter(row => !row.locked);
  const checked = rows.filter(row => row.locked || selected.has(row.id)).length;
  return (
    <input type="checkbox" aria-label={label} className="h-4 w-4 shrink-0 accent-brand"
      checked={checked === rows.length} disabled={busy || !selectable.length}
      ref={node => { if (node) node.indeterminate = checked > 0 && checked < rows.length; }}
      onChange={e => onToggle(selectable.map(row => row.id), e.target.checked)} />
  );
}

function Group({ name, color, calendar, rows, children, ...selection }: Selection & {
  name: string; color?: string | null; calendar?: boolean; rows: ShareListRow[]; children: ReactNode;
}) {
  const [open, setOpen] = useState(true);
  const id = useId();
  return (
    <section>
      <div className={calendar ? "flex items-center gap-3 rounded-lg bg-field px-3" : "ml-3 flex items-center gap-3 border-b border-line px-3"}>
        <GroupCheck {...selection} rows={rows} label={name + " 전체 선택"} />
        <button type="button" aria-expanded={open} aria-controls={id} onClick={() => setOpen(!open)}
          className="flex min-h-10 min-w-0 flex-1 items-center gap-2 text-left">
          <span aria-hidden className={calendar ? "h-3 w-3 shrink-0 rounded-sm" : "h-2 w-2 shrink-0 rounded-full"}
            style={{ backgroundColor: color ?? "#94a3b8" }} />
          <span className={calendar ? "truncate text-sm font-semibold" : "truncate text-sm font-medium"}>{name}</span>
          <span className="ml-auto shrink-0 text-xs tabular-nums text-muted">{rows.length}개</span>
          <ChevronDown size={15} className={open ? "text-muted" : "-rotate-90 text-muted"} />
        </button>
      </div>
      <div id={id} hidden={!open}>{children}</div>
    </section>
  );
}

function grouped(rows: ShareListRow[], field: "calendarId" | "categoryId") {
  const map = new Map<string | null, ShareListRow[]>();
  for (const row of rows) {
    const key = row[field];
    const group = map.get(key);
    if (group) group.push(row);
    else map.set(key, [row]);
  }
  return map;
}

export function ShareEventList({ groups, rows, ...selection }: Selection & { groups: CalendarGroup[]; rows: ShareListRow[] }) {
  const calendars = groups.flatMap(group => group.calendars);
  const byCalendar = grouped(rows, "calendarId");
  const calendarIds = new Set([...calendars.map(calendar => calendar.id), ...byCalendar.keys()]);
  return (
    <>
      <label className="flex items-center gap-3 px-3 text-sm font-medium">
        <GroupCheck {...selection} rows={rows} label="불러온 일정 전체 선택" />
        불러온 일정 전체 선택 <span className="ml-auto text-xs text-muted">{rows.length}개</span>
      </label>
      <div className="max-h-[45vh] space-y-3 overflow-y-auto">
        {[...calendarIds].map(calendarId => {
          const items = byCalendar.get(calendarId);
          if (!items) return null;
          const calendar = calendars.find(item => item.id === calendarId);
          const byCategory = grouped(items, "categoryId");
          const categoryIds = new Set([...(calendar?.categories ?? []).map(category => category.id), ...byCategory.keys()]);
          return (
            <Group key={calendarId ?? "unknown"} calendar name={calendar?.name ?? "기타 캘린더"}
              color={colorOf(calendar?.color)} rows={items} {...selection}>
              {[...categoryIds].map(categoryId => {
                const entries = byCategory.get(categoryId);
                if (!entries) return null;
                const category = calendar?.categories.find(item => item.id === categoryId);
                return (
                  <Group key={categoryId ?? "none"} name={category?.name ?? (categoryId == null ? "미분류" : "기타 카테고리")}
                    color={category?.color} rows={entries} {...selection}>
                    <ul className="ml-6 divide-y divide-line border-l border-line">
                      {entries.map(row => (
                        <li key={row.id}>
                          <label className="flex items-center gap-3 px-3 py-2 has-checked:bg-brand-soft/40">
                            <input type="checkbox" checked={!!row.locked || selection.selected.has(row.id)}
                              disabled={selection.busy || row.locked} className="h-4 w-4 shrink-0 accent-brand"
                              onChange={e => selection.onToggle([row.id], e.target.checked)} />
                            <span className="min-w-0 flex-1"><span className="block break-words text-sm">{row.title}</span>
                              <span className="block text-xs text-muted">{row.period}</span></span>
                            {row.badge && <span className="max-w-24 shrink-0 rounded-md bg-field px-2 py-1 text-xs text-muted">{row.badge}</span>}
                          </label>
                        </li>
                      ))}
                    </ul>
                  </Group>
                );
              })}
            </Group>
          );
        })}
      </div>
    </>
  );
}
