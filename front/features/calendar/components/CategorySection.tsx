"use client";

import { Eye, EyeOff } from "lucide-react";
import { useRef, useState, type FormEvent } from "react";
import { errorMessage, saveErrorMessage } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { useIdempotencyKey } from "@/shared/api/idempotency";
import { Button } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { fieldBaseClass } from "@/shared/ui/fields";
import { colorOf, DEFAULT_COLOR } from "../color";
import { useChangeCategoryVisibility, useCreateCategory, useDeleteCategory, useUpdateCategory } from "../hooks";
import type { CategorySummary } from "../types";
import { ColorPicker } from "./ColorPicker";

type Props = { calendarId: string; categories: CategorySummary[]; editable: boolean };

const nameInputClass = cn(fieldBaseClass, "h-9 min-w-0 flex-1 border-transparent");

// 캘린더의 카테고리 (이 캘린더를 쓰는 모든 사람이 같은 카테고리를 본다). 편집은 OWNER·EDITOR
// 숨기기(눈 아이콘)는 내 화면에만 적용되어 편집 권한이 없어도 쓸 수 있다
export function CategorySection({ calendarId, categories, editable }: Props) {
  const create = useCreateCategory();
  const idempotency = useIdempotencyKey();
  const [nameError, setNameError] = useState<string | null>(null);
  const [color, setColor] = useState(DEFAULT_COLOR);

  function handleCreate(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    const name = String(form.get("name") ?? "").trim();
    if (!name) {
      create.reset();
      setNameError("이름을 입력해 주세요.");
      return;
    }
    const request = { calendarId, name, color };
    // 성공하면 키를 버린다: 같은 칸에서 같은 이름을 또 만들면 새 키로 보낸다
    create.mutate(
      { ...request, idempotencyKey: idempotency.take(request) },
      {
        onSuccess: () => {
          idempotency.reset();
          formElement.reset();
          setColor(DEFAULT_COLOR);
        },
      },
    );
  }

  const error = nameError ?? (create.isError ? saveErrorMessage(create.error) : null);

  return (
    <section className={`${cardClass} flex flex-col gap-3`}>
      <div className="flex flex-col gap-1">
        <h2 className="text-base font-semibold">카테고리</h2>
        {categories.length > 0 && <p className="text-xs text-muted">눈 아이콘으로 그 카테고리 일정을 내 화면에서만 숨겨요.</p>}
      </div>
      {categories.length === 0 && <p className="text-sm text-muted">카테고리가 없어요.</p>}
      <ul className="flex flex-col gap-1">
        {categories.map((category) => (
          <CategoryRow key={category.id} category={category} editable={editable} />
        ))}
      </ul>
      {editable && (
        // 색 고르기는 이름 줄 아래에 (만들기 창과 같은 색 8개 + 직접 고르기)
        <form noValidate onSubmit={handleCreate} className="flex flex-col gap-2">
          <div className="flex items-center gap-2">
            <input
              name="name"
              maxLength={100}
              placeholder="새 카테고리 이름"
              aria-label="새 카테고리 이름"
              onChange={() => setNameError(null)}
              className={nameInputClass}
            />
            <Button type="submit" variant="secondary" disabled={create.isPending}>
              추가
            </Button>
          </div>
          <ColorPicker label="새 카테고리 색" value={color} onChange={setColor} />
        </form>
      )}
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
    </section>
  );
}

function CategoryRow({ category, editable }: { category: CategorySummary; editable: boolean }) {
  const [editing, setEditing] = useState(false);
  const [confirming, setConfirming] = useState(false);
  const [nameError, setNameError] = useState<string | null>(null);
  const [color, setColor] = useState(() => colorOf(category.color));
  const update = useUpdateCategory();
  const remove = useDeleteCategory();
  const visibility = useChangeCategoryVisibility();
  // 수정을 끝내면 "수정" 버튼으로 포커스를 돌려준다
  const returnFocus = useRef(false);

  function finishEditing() {
    returnFocus.current = true;
    update.reset();
    setNameError(null);
    setEditing(false);
  }

  function handleSave(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    const name = String(form.get("name") ?? "").trim();
    if (!name) {
      update.reset();
      setNameError("이름을 입력해 주세요.");
      return;
    }
    update.mutate({ id: category.id, name, color }, { onSuccess: finishEditing });
  }

  if (editing) {
    const error = nameError ?? (update.isError ? errorMessage(update.error) : null);
    return (
      <li className="flex flex-col gap-1">
        <form
          noValidate
          onSubmit={handleSave}
          onKeyDown={(event) => {
            if (event.key === "Escape" && !event.nativeEvent.isComposing) finishEditing();
          }}
          className="flex flex-col gap-2 rounded-lg bg-zinc-50 p-2"
        >
          <div className="flex items-center gap-2">
            <input
              name="name"
              defaultValue={category.name}
              maxLength={100}
              aria-label="카테고리 이름"
              autoFocus
              onChange={() => setNameError(null)}
              className={nameInputClass}
            />
            <Button type="submit" disabled={update.isPending}>
              저장
            </Button>
            <Button variant="ghost" onClick={finishEditing}>
              취소
            </Button>
          </div>
          <ColorPicker label={`${category.name} 색`} value={color} onChange={setColor} />
        </form>
        {error && (
          <p role="alert" className="text-xs text-red-600">
            {error}
          </p>
        )}
      </li>
    );
  }

  return (
    <li className="flex flex-col">
      <div className="flex items-center gap-2 rounded-md px-1 py-1 hover:bg-zinc-50">
        <span className={cn("h-3 w-3 rounded-full", !category.isVisible && "opacity-35")} style={{ backgroundColor: colorOf(category.color) }} />
        <span className={cn("flex-1 text-sm", !category.isVisible && "text-zinc-400")}>{category.name}</span>
        {!category.isVisible && <span className="text-xs text-muted">숨김</span>}
        <button
          type="button"
          aria-pressed={!category.isVisible}
          aria-label={`${category.name} 숨기기`}
          title={category.isVisible ? "내 화면에서 숨기기" : "다시 보이기"}
          onClick={() => visibility.mutate({ id: category.id, isVisible: !category.isVisible })}
          className={cn(
            "flex h-8 w-8 items-center justify-center rounded-full outline-none focus-visible:ring-[3px] focus-visible:ring-brand/30",
            category.isVisible ? "text-zinc-500 hover:bg-zinc-100" : "bg-brand-soft text-brand-ink",
          )}
        >
          {category.isVisible ? <Eye className="h-4 w-4" aria-hidden /> : <EyeOff className="h-4 w-4" aria-hidden />}
        </button>
        {editable && (
          <>
            <Button
              variant="ghost"
              onClick={() => {
                // 취소했다 다시 열거나 다른 곳에서 색이 바뀌었으면 지금 색에서 시작한다
                setColor(colorOf(category.color));
                setEditing(true);
              }}
              ref={(button) => {
                if (button && returnFocus.current) {
                  returnFocus.current = false;
                  button.focus();
                }
              }}
            >
              수정
            </Button>
            <Button variant="ghost" onClick={() => setConfirming(true)}>
              삭제
            </Button>
          </>
        )}
      </div>
      {visibility.isError && (
        <p role="alert" className="px-1 text-xs text-red-600">
          {errorMessage(visibility.error)}
        </p>
      )}
      {confirming && (
        <ConfirmDialog
          title="카테고리 삭제"
          message={`'${category.name}' 카테고리를 삭제할까요? 이 카테고리를 단 일정은 남고 카테고리만 비워져요.`}
          confirmLabel="삭제"
          danger
          pending={remove.isPending}
          error={remove.isError ? errorMessage(remove.error) : null}
          onConfirm={() => remove.mutate(category.id, { onSuccess: () => setConfirming(false) })}
          onClose={() => {
            remove.reset();
            setConfirming(false);
          }}
        />
      )}
    </li>
  );
}
