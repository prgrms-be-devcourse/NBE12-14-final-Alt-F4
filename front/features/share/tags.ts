export const MAX_SHARE_TAG_LENGTH = 100;

export function splitShareTagDraft(value: string): string[] {
  return value.split(",").map((tag) => tag.trim()).filter(Boolean);
}

export function distinctShareTags(tags: string[]): string[] {
  const names = new Set<string>();
  return tags.filter((tag) => {
    const name = tag.toLowerCase();
    if (names.has(name)) return false;
    names.add(name);
    return true;
  });
}

export function readShareTags(form: FormData): string[] {
  const selected = form.getAll("tags").map(String);
  const draft = splitShareTagDraft(String(form.get("tagDraft") ?? ""));
  return distinctShareTags([...selected, ...draft]);
}

export function shareTagLengthError(tags: string[]): string | undefined {
  return tags.some((tag) => tag.length > MAX_SHARE_TAG_LENGTH) ? "태그는 하나당 100자 이하로 입력해 주세요." : undefined;
}
