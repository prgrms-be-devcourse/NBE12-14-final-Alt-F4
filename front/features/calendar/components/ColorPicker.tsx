"use client";

import { Plus } from "lucide-react";
import { useId, useState } from "react";
import { cn } from "@/shared/lib/cn";
import { Tooltip } from "@/shared/ui/Tooltip";
import { CALENDAR_COLORS } from "../color";
import { CustomColorDialog } from "./CustomColorDialog";

type Props = { value: string; onChange: (color: string) => void; label?: string };

// 미리 정한 색 8개 + 직접 고르기. 미리 정한 색은 숨긴 radio라 방향키로 옮기고 Tab 한 번으로 빠져나간다
// 고른 표시는 색과 상관없는 링. 값은 늘 소문자 #rrggbb
export function ColorPicker({ value, onChange, label = "색" }: Props) {
  const name = useId();
  const current = value.toLowerCase();
  const isPreset = CALENDAR_COLORS.some((color) => color.value === current);
  const [customOpen, setCustomOpen] = useState(false);

  return (
    <fieldset className="flex flex-col gap-1">
      <legend className="mb-1 text-sm font-medium text-zinc-700">{label}</legend>
      <div className="flex flex-wrap items-center gap-2.5">
        {CALENDAR_COLORS.map((color) => (
          <Tooltip key={color.value} text={color.name}>
            {/* relative: 숨긴 radio(sr-only, absolute)가 동그라미 안에 있어야 눌렀을 때 포커스로 화면이 다른 곳으로 튀지 않는다 */}
            <label className="relative cursor-pointer">
              <input
                type="radio"
                name={name}
                value={color.value}
                checked={current === color.value}
                onChange={() => onChange(color.value)}
                aria-label={color.name}
                className="peer sr-only"
              />
              <span
                className="block h-7 w-7 rounded-full peer-checked:ring-2 peer-checked:ring-zinc-900 peer-checked:ring-offset-2 peer-focus-visible:outline-2 peer-focus-visible:outline-offset-4 peer-focus-visible:outline-brand"
                style={{ backgroundColor: color.value }}
              />
            </label>
          </Tooltip>
        ))}
        {/* 직접 고르기: 다른 색과 같은 동그라미. 고르기 전에는 "+", 고른 뒤에는 그 색으로 채운다. 누르면 맞춤 색 선택 창 */}
        <Tooltip text="직접 고르기">
          <button
            type="button"
            aria-label="직접 고르기"
            aria-pressed={!isPreset}
            onClick={() => setCustomOpen(true)}
            className={cn(
              "flex h-7 w-7 items-center justify-center rounded-full outline-none focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-brand",
              isPreset ? "border border-line-strong text-zinc-500 hover:bg-zinc-100 hover:text-zinc-800" : "ring-2 ring-zinc-900 ring-offset-2",
            )}
            style={isPreset ? undefined : { backgroundColor: current }}
          >
            {isPreset && <Plus className="h-4 w-4" aria-hidden />}
          </button>
        </Tooltip>
      </div>
      {customOpen && <CustomColorDialog initial={current} onSave={onChange} onClose={() => setCustomOpen(false)} />}
    </fieldset>
  );
}
