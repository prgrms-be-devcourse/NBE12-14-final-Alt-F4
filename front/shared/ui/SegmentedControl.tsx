"use client";

import type { ReactNode } from "react";
import { cn } from "@/shared/lib/cn";

type Option<T extends string> = { value: T; label: ReactNode };

type Props<T extends string> = {
  label: string; // 묶음 이름 (스크린 리더)
  options: readonly Option<T>[];
  value: T;
  onChange: (value: T) => void;
  size?: "md" | "sm";
  disabled?: boolean;
  className?: string;
};

const sizeClass = { md: "h-7 px-3.5 text-[12.5px]", sm: "h-[26px] px-2.5 text-xs" };

// 둘 이상 중 하나를 고르는 둥근 토글. 흰 배경이 고른 칸으로 미끄러져 간다
// 칸은 모두 같은 폭이라(가장 긴 글자에 맞춘다) 배경은 칸 수로 나눈 폭만큼 옮기면 된다
export function SegmentedControl<T extends string>({ label, options, value, onChange, size = "md", disabled = false, className }: Props<T>) {
  const index = options.findIndex((option) => option.value === value);
  return (
    <div role="group" aria-label={label} className={cn("relative grid grid-flow-col auto-cols-fr rounded-full bg-field p-[3px]", className)}>
      {index >= 0 && (
        <span
          aria-hidden
          className="absolute inset-y-[3px] left-[3px] rounded-full bg-white shadow-card transition-transform duration-200 ease-out motion-reduce:transition-none"
          style={{ width: `calc((100% - 6px) / ${options.length})`, transform: `translateX(${index * 100}%)` }}
        />
      )}
      {options.map((option) => {
        const on = option.value === value;
        return (
          <button
            key={option.value}
            type="button"
            aria-pressed={on}
            disabled={disabled}
            onClick={() => !on && onChange(option.value)}
            className={cn(
              "relative whitespace-nowrap rounded-full outline-none transition-colors duration-200 focus-visible:ring-[3px] focus-visible:ring-brand/30",
              sizeClass[size],
              on ? "font-semibold text-foreground" : "font-medium text-zinc-600 hover:text-foreground",
            )}
          >
            {option.label}
          </button>
        );
      })}
    </div>
  );
}
