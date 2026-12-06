"use client";

import { useId, useLayoutEffect, useRef, useState, type KeyboardEvent } from "react";
import { cn } from "@/shared/lib/cn";
import { popoverClass, popoverPanelClass, usePopover } from "./usePopover";

type Props = {
  value: string; // "HH:mm" (24시간)
  onChange: (value: string) => void;
  ariaLabel: string;
  id?: string;
  name?: string; // 주면 같은 값의 숨긴 입력을 그린다 (폼으로 보낼 때)
  className?: string; // 칸 모양과 폭은 쓰는 곳에서 붙인다
};

// 15분 단위 시간 목록: 00:00, 00:15, … 23:45
const SLOTS = Array.from({ length: 96 }, (_, index) => `${pad(Math.floor(index / 4))}:${pad((index % 4) * 15)}`);

// 시간 고르기 칸 (구글 캘린더처럼 15분 단위 목록에서 고르거나 직접 친다)
// - 브라우저 기본 시간 칸은 Safari에 목록이 없고, Chrome도 작은 시계 아이콘을 눌러야 목록이 뜬다
// - 클릭·↓로 목록을 연다. 지금 시간(없으면 바로 다음 칸)을 가운데에 두고 연다
// - 직접 친 글자는 Enter·칸 벗어나기에 시간으로 바꾼다. 못 알아들으면 원래 시간으로 돌아간다
// - 목록이 열려 있거나 치는 중이면 Enter를 막는다 (폼 안에서 저장되지 않게)
// - 한글 조합 중의 키는 아무것도 하지 않는다 ("오후 3시"를 칠 때)
export function TimeCombobox({ value, onChange, ariaLabel, id, name, className }: Props) {
  const baseId = useId();
  const inputId = id ?? `${baseId}-input`;
  const listId = `${baseId}-list`;
  const inputRef = useRef<HTMLInputElement>(null);
  const listRef = useRef<HTMLDivElement>(null);
  const [open, setOpen] = useState(false);
  const [draft, setDraft] = useState<string | null>(null); // 치는 중인 글자 (null이면 value를 보여 준다)
  const [active, setActive] = useState(0);
  const justOpenedRef = useRef(false);
  const popoverRef = usePopover({ open, anchorRef: inputRef, onClose: () => setOpen(false) });

  function openList(around = value) {
    justOpenedRef.current = true;
    setActive(nearestSlot(around));
    setOpen(true);
  }

  function choose(index: number) {
    const slot = SLOTS[index];
    setOpen(false);
    setDraft(null);
    if (slot && slot !== value) onChange(slot);
  }

  // 친 글자를 시간으로 바꾼다. 못 알아들으면 그대로 원래 시간
  function commit() {
    if (draft !== null) {
      const parsed = parseTimeInput(draft);
      if (parsed && parsed !== value) onChange(parsed);
    }
    setDraft(null);
    setOpen(false);
  }

  function handleKeyDown(event: KeyboardEvent<HTMLInputElement>) {
    if (event.nativeEvent.isComposing || event.keyCode === 229) return;
    if (event.key === "Tab") return commit();
    if (event.key === "Enter") {
      if (draft === null && !open) return;
      event.preventDefault();
      return draft === null ? choose(active) : commit();
    }
    if (event.key === "Escape") {
      if (!open && draft === null) return;
      event.preventDefault();
      event.stopPropagation();
      setDraft(null);
      setOpen(false);
      return;
    }
    if (event.key === "ArrowDown" || event.key === "ArrowUp") {
      event.preventDefault();
      if (!open) return openList();
      const delta = event.key === "ArrowDown" ? 1 : -1;
      setActive((previous) => Math.min(Math.max(previous + delta, 0), SLOTS.length - 1));
    }
  }

  // 목록 안에서만 스크롤한다 (scrollIntoView는 창의 스크롤 상자까지 움직여 목록이 닫힐 수 있다)
  // 막 열었으면 가리킨 시간을 가운데에, 그 뒤로는 보이는 만큼만 옮긴다
  useLayoutEffect(() => {
    if (!open) return;
    const list = listRef.current;
    const option = document.getElementById(`${baseId}-option-${active}`);
    if (!list || !option) return;
    if (justOpenedRef.current) {
      justOpenedRef.current = false;
      list.scrollTop = option.offsetTop - (list.clientHeight - option.offsetHeight) / 2;
    } else if (option.offsetTop < list.scrollTop) {
      list.scrollTop = option.offsetTop;
    } else if (option.offsetTop + option.offsetHeight > list.scrollTop + list.clientHeight) {
      list.scrollTop = option.offsetTop + option.offsetHeight - list.clientHeight;
    }
  }, [open, active, baseId]);

  return (
    <>
      <input
        ref={inputRef}
        id={inputId}
        role="combobox"
        aria-label={ariaLabel}
        aria-expanded={open}
        aria-controls={listId}
        aria-autocomplete="list"
        aria-activedescendant={open ? `${baseId}-option-${active}` : undefined}
        autoComplete="off"
        spellCheck={false}
        inputMode="text"
        value={draft ?? formatTimeLabel(value)}
        onFocus={(event) => event.currentTarget.select()}
        onClick={() => !open && openList()}
        onChange={(event) => {
          const text = event.target.value;
          setDraft(text);
          // 알아들을 수 있는 글자면 목록도 그 시간 근처로 옮긴다
          const parsed = parseTimeInput(text);
          if (!open) openList(parsed ?? value);
          else if (parsed) setActive(nearestSlot(parsed));
        }}
        onKeyDown={handleKeyDown}
        onBlur={commit}
        className={className}
      />
      {name && <input type="hidden" name={name} value={value} />}
      {open && (
        <div ref={popoverRef} popover="manual" className={popoverClass} onMouseDown={(event) => event.preventDefault()}>
          <div ref={listRef} id={listId} role="listbox" aria-label={ariaLabel} className={cn(popoverPanelClass, "relative")}>
            {SLOTS.map((slot, index) => (
              <div
                key={slot}
                id={`${baseId}-option-${index}`}
                role="option"
                aria-selected={slot === value}
                onMouseEnter={() => setActive(index)}
                onClick={() => choose(index)}
                className={cn(
                  "cursor-pointer whitespace-nowrap rounded-lg px-3 py-1.5",
                  index === active && "bg-brand-soft",
                  slot === value && "font-semibold text-brand",
                )}
              >
                {formatTimeLabel(slot)}
              </div>
            ))}
          </div>
        </div>
      )}
    </>
  );
}

function pad(value: number) {
  return String(value).padStart(2, "0");
}

// "21:05" → "오후 9:05", "00:30" → "오전 12:30"
export function formatTimeLabel(value: string) {
  const [hour, minute] = value.split(":").map(Number);
  if (!Number.isInteger(hour) || !Number.isInteger(minute)) return value;
  return `${hour < 12 ? "오전" : "오후"} ${hour % 12 === 0 ? 12 : hour % 12}:${pad(minute)}`;
}

// 그 시간과 같거나 바로 다음인 15분 칸 (23:45를 넘으면 마지막 칸)
function nearestSlot(value: string) {
  const index = SLOTS.findIndex((slot) => slot >= value);
  return index === -1 ? SLOTS.length - 1 : index;
}

// 직접 친 글자를 "HH:mm"으로 바꾼다. 못 알아들으면 null
// "9" "9:30" "930" "0930" "21:15" "오후 3시" "오후 3시 30분" "3pm"
export function parseTimeInput(text: string): string | null {
  const lower = text.trim().toLowerCase();
  const pm = /오후|p\.?m\.?/.test(lower);
  const am = /오전|a\.?m\.?/.test(lower);
  if (pm && am) return null;
  const digits = lower
    .replace(/오전|오후|a\.?m\.?|p\.?m\.?/g, "")
    .replace(/\s*시\s*/g, ":")
    .replace(/\s*분/g, "")
    .replace(/\s+/g, "");

  let hour: number;
  let minute: number;
  const colon = digits.match(/^(\d{1,2})(?::(\d{1,2})?)?$/);
  if (colon) {
    hour = Number(colon[1]);
    minute = colon[2] ? Number(colon[2]) : 0;
  } else if (/^\d{3,4}$/.test(digits)) {
    hour = Number(digits.slice(0, -2));
    minute = Number(digits.slice(-2));
  } else {
    return null;
  }

  if (minute > 59) return null;
  if (pm || am) {
    if (hour < 1 || hour > 12) return null;
    hour = (hour % 12) + (pm ? 12 : 0);
  } else if (hour > 23) {
    return null;
  }
  return `${pad(hour)}:${pad(minute)}`;
}
