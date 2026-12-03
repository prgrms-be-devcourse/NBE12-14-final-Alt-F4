"use client";

import { X } from "lucide-react";
import { useId, useRef, useState } from "react";
import { Button } from "@/shared/ui/Button";
import { useShareTagSuggestions } from "../hooks";
import { distinctShareTags, shareTagLengthError, splitShareTagDraft } from "../tags";

type Props = {
  initialTags?: string[];
  error?: string;
  disabled?: boolean;
  onChange?: () => void;
};

export function ShareTagField({ initialTags = [], error: formError, disabled, onChange }: Props) {
  const id = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const [tags, setTags] = useState(initialTags);
  const [value, setValue] = useState("");
  const [error, setError] = useState<string | null>(null);
  const lastComma = value.lastIndexOf(",");
  const names = new Set(tags.map((tag) => tag.toLowerCase()));
  const suggestions = useShareTagSuggestions(value.slice(lastComma + 1).trim())
    .filter((tag) => !names.has(tag.toLowerCase()));
  const visibleError = error ?? formError;

  function addTags(added: string[]) {
    if (!added.length) {
      setError("태그를 입력해 주세요.");
      return;
    }
    const lengthError = shareTagLengthError(added);
    if (lengthError) {
      setError(lengthError);
      return;
    }
    const next = distinctShareTags([...tags, ...added]);
    if (next.length === tags.length) {
      setError("이미 추가한 태그예요.");
      return;
    }
    setTags(next);
    setValue("");
    setError(null);
    onChange?.();
    inputRef.current?.focus();
  }

  return (
    <div className="flex flex-col gap-2">
      <label htmlFor={id} className="text-[13px] font-medium text-zinc-700">태그 (선택)</label>
      <div className="flex gap-2">
        <input
          id={id}
          name="tagDraft"
          ref={inputRef}
          value={value}
          disabled={disabled}
          aria-invalid={visibleError ? true : undefined}
          aria-describedby={visibleError ? `${id}-hint ${id}-error` : `${id}-hint`}
          onChange={(event) => {
            setValue(event.currentTarget.value);
            setError(null);
            onChange?.();
          }}
          onKeyDown={(event) => {
            if (event.key === "Enter" && !event.nativeEvent.isComposing) {
              event.preventDefault();
              addTags(splitShareTagDraft(value));
            }
          }}
          placeholder="축구, 해외리그"
          className="h-9 min-w-0 flex-1 rounded-xl border border-line-strong bg-white px-3 text-sm outline-none focus:border-brand"
        />
        <Button type="button" variant="secondary" size="sm" disabled={disabled} onClick={() => addTags(splitShareTagDraft(value))}>태그 추가</Button>
      </div>
      <p id={`${id}-hint`} className="text-xs text-muted">태그가 여러 개라면 쉼표로 구분해 주세요.</p>
      {visibleError && <p id={`${id}-error`} role="alert" className="text-xs text-red-600">{visibleError}</p>}
      {tags.length > 0 && (
        <ul className="flex flex-wrap gap-2" aria-label="추가한 태그">
          {tags.map((tag, index) => (
            <li key={`${tag}-${index}`}>
              <input type="hidden" name="tags" value={tag} />
              <span className="inline-flex items-center gap-1 rounded-full bg-brand-soft px-3 py-1 text-xs font-medium text-brand-ink">
                {tag}
                <button
                  type="button"
                  aria-label={`${tag} 태그 삭제`}
                  disabled={disabled}
                  onClick={() => {
                    setTags((current) => current.filter((_item, itemIndex) => itemIndex !== index));
                    setError(null);
                    onChange?.();
                    inputRef.current?.focus();
                  }}
                  className="flex h-4 w-4 items-center justify-center rounded-full hover:bg-brand/10 focus-visible:outline-2 focus-visible:outline-brand"
                >
                  <X className="h-3 w-3" aria-hidden />
                </button>
              </span>
            </li>
          ))}
        </ul>
      )}
      {suggestions.length > 0 && (
        <ul className="flex flex-wrap gap-1.5" aria-label="추천 태그">
          {suggestions.map((tag) => (
            <li key={tag}>
              <Button
                type="button"
                variant="secondary"
                size="sm"
                disabled={disabled}
                onClick={() => addTags([...splitShareTagDraft(value.slice(0, lastComma + 1)), tag])}
              >
                {tag}
              </Button>
            </li>
          ))}
        </ul>
      )}
    </div>
  );
}
