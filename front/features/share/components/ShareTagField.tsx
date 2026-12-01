"use client";

import { X } from "lucide-react";
import { useState } from "react";
import { Button } from "@/shared/ui/Button";

type Props = { initialTags?: string[] };

export function ShareTagField({ initialTags = [] }: Props) {
  const [tags, setTags] = useState(initialTags);
  const [value, setValue] = useState("");
  const [error, setError] = useState<string | null>(null);

  function addTag() {
    const tag = value.trim();
    if (!tag) {
      setError("태그를 입력해 주세요.");
      return;
    }
    if (tag.length > 100) {
      setError("태그는 100자 이하로 입력해 주세요.");
      return;
    }
    if (tags.some((existing) => existing.toLocaleLowerCase() === tag.toLocaleLowerCase())) {
      setError("이미 추가한 태그예요.");
      return;
    }
    setTags((current) => [...current, tag]);
    setValue("");
    setError(null);
  }

  return (
    <div className="flex flex-col gap-2">
      <span className="text-[13px] font-medium text-zinc-700">태그</span>
      <div className="flex gap-2">
        <label className="sr-only" htmlFor="share-tag-input">태그 입력</label>
        <input
          id="share-tag-input"
          value={value}
          onChange={(event) => {
            setValue(event.currentTarget.value);
            setError(null);
          }}
          onKeyDown={(event) => {
            if (event.key === "Enter") {
              event.preventDefault();
              addTag();
            }
          }}
          maxLength={100}
          placeholder="태그 입력"
          className="h-9 min-w-0 flex-1 rounded-xl border border-line-strong bg-white px-3 text-sm outline-none focus:border-brand"
        />
        <Button type="button" variant="secondary" size="sm" onClick={addTag}>태그 추가</Button>
      </div>
      {error && <p role="alert" className="text-xs text-red-600">{error}</p>}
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
                  onClick={() => {
                    setTags((current) => current.filter((_item, itemIndex) => itemIndex !== index));
                    setError(null);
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
    </div>
  );
}
