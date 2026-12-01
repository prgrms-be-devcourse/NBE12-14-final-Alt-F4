"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ImagePlus } from "lucide-react";
import Link from "next/link";
import { useState, type FormEvent } from "react";
import type { CalendarSummary } from "@/features/calendar/types";
import { errorMessage, fieldError } from "@/shared/api/errors";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { CheckboxField, ErrorText, TextareaField } from "@/shared/ui/fields";
import { CopyButton } from "@/shared/ui/CopyButton";
import { TextField } from "@/shared/ui/TextField";
import { createShare } from "../api";
import { shareQueryKeys } from "../hooks";
import { readShareTags, shareTagLengthError } from "../tags";
import { ShareTagField } from "./ShareTagField";

type Props = { calendarId: number; ownedCalendars: CalendarSummary[]; onCreated?: () => void; compact?: boolean };

type FormErrors = { title?: string; calendarIds?: string; image?: string; tags?: string };

// 공유 페이지 만들기: 내가 OWNER인 캘린더를 묶어서 등록한다 (이 캘린더는 기본으로 체크)
export function ShareCreateSection({ calendarId, ownedCalendars, onCreated, compact = false }: Props) {
  const queryClient = useQueryClient();
  const mutation = useMutation({
    mutationFn: ({ body, image }: { body: Parameters<typeof createShare>[0]; image?: File }) => createShare(body, image),
    onSuccess: (_response, { body }) => {
      void queryClient.invalidateQueries({ queryKey: shareQueryKeys.myLists });
      void queryClient.invalidateQueries({ queryKey: shareQueryKeys.tags });
      if (body.isPublic) void queryClient.invalidateQueries({ queryKey: shareQueryKeys.lists });
    },
  });
  const [errors, setErrors] = useState<FormErrors>({});
  const [created, setCreated] = useState<{ shareId: string; isPublic: boolean } | null>(null);
  const [imageName, setImageName] = useState("");
  const [tagFieldKey, setTagFieldKey] = useState(0);

  function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const formElement = event.currentTarget;
    const form = new FormData(formElement);
    const title = String(form.get("title") ?? "").trim();
    const calendarIds = form.getAll("calendarIds").map(Number);
    const tags = readShareTags(form);
    const selectedImage = form.get("image");
    const image = selectedImage instanceof File && selectedImage.size > 0 ? selectedImage : undefined;
    const isAllowedImage = image && ["image/jpeg", "image/png", "image/webp"].includes(image.type);
    const nextErrors: FormErrors = {
      ...(!title && { title: "제목을 입력해 주세요." }),
      ...(calendarIds.length === 0 && { calendarIds: "캘린더를 하나 이상 골라 주세요." }),
      ...(image && !isAllowedImage && { image: "JPEG, PNG, WebP 이미지 파일만 올릴 수 있어요." }),
      ...(image && image.size > 5 * 1024 * 1024 && { image: "이미지는 5MB 이하로 올려 주세요." }),
      tags: shareTagLengthError(tags),
    };
    setErrors(nextErrors);
    if (nextErrors.title || nextErrors.calendarIds || nextErrors.image || nextErrors.tags) {
      mutation.reset();
      return;
    }
    const isPublic = form.get("isPublic") === "on";
    mutation.mutate(
      {
        body: {
          title,
          content: String(form.get("content") ?? "").trim() || null,
          calendarIds,
          isPublic,
          tags,
        },
        image,
      },
      {
        onSuccess: ({ shareId }) => {
          // 다시 누르면 새 공유 페이지가 하나 더 생기므로 폼을 비운다 (공개 여부는 비우기 전에 읽어 둔다)
          formElement.reset();
          setImageName("");
          setErrors({});
          setTagFieldKey((key) => key + 1);
          setCreated({ shareId, isPublic });
          onCreated?.();
        },
      },
    );
  }

  const titleError = errors.title ?? fieldError(mutation.error, "title");
  const calendarIdsError = errors.calendarIds ?? fieldError(mutation.error, "calendarIds");
  const tagsError = errors.tags ?? fieldError(mutation.error, "tags");
  const commonError = mutation.isError && !titleError && !calendarIdsError && !errors.image && !tagsError ? errorMessage(mutation.error) : null;

  return (
    <section className={compact ? "flex flex-col gap-3" : `${cardClass} flex flex-col gap-3`}>
      {!compact && <h2 className="text-base font-semibold">공유 페이지 만들기</h2>}
      {!compact && <p className="text-xs text-muted">내가 만든(OWNER) 캘린더를 묶어 공유 페이지로 등록해요. 공개하면 둘러보기에 보이고, 다른 사람이 구독할 수 있어요.</p>}
      <form noValidate onSubmit={handleSubmit} className={compact ? "flex flex-col gap-4" : "flex flex-col gap-3"}>
        <TextField label="제목" name="title" maxLength={255} error={titleError} onChange={() => setErrors((previous) => ({ ...previous, title: undefined }))} />
        <TextareaField label="설명" name="content" />
        <CheckboxField label="공개 (둘러보기에 보임)" name="isPublic" />
        <fieldset className="flex flex-col gap-1" aria-describedby={calendarIdsError ? "share-calendars-error" : undefined}>
          <legend className="text-[13px] font-medium text-zinc-700">묶을 캘린더</legend>
          {ownedCalendars.map((calendar) => (
            <CheckboxField
              key={calendar.id}
              id={`share-calendar-${calendar.id}`}
              name="calendarIds"
              value={calendar.id}
              label={calendar.name}
              defaultChecked={calendar.id === calendarId}
              onChange={() => setErrors((previous) => ({ ...previous, calendarIds: undefined }))}
            />
          ))}
          <ErrorText id="share-calendars-error" error={calendarIdsError} />
        </fieldset>
        <ShareTagField
          key={tagFieldKey}
          error={tagsError}
          disabled={mutation.isPending}
          onChange={() => setErrors((previous) => ({ ...previous, tags: undefined }))}
        />
        <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">
          대표 이미지 (선택)
          <input
            type="file"
            name="image"
            accept="image/jpeg,image/png,image/webp"
            className="peer sr-only"
            onChange={(event) => {
              setImageName(event.currentTarget.files?.[0]?.name ?? "");
              setErrors((previous) => ({ ...previous, image: undefined }));
            }}
            aria-describedby={errors.image ? "share-image-error" : undefined}
          />
          <span className="flex items-center gap-3 rounded-xl focus-within:ring-[3px] focus-within:ring-brand/30">
            <span className={`${buttonClass("secondary", "sm")} pointer-events-none peer-focus-visible:ring-[3px] peer-focus-visible:ring-brand/30`}>
              <ImagePlus className="h-4 w-4" aria-hidden />
              이미지 선택
            </span>
            <span className="min-w-0 truncate text-xs font-normal text-muted">{imageName || "선택된 이미지 없음"}</span>
          </span>
          <span className="text-xs font-normal text-muted">JPEG, PNG, WebP · 최대 5MB</span>
          {errors.image && <span id="share-image-error" className="text-sm font-normal text-red-600">{errors.image}</span>}
        </label>
        {commonError && (
          <p role="alert" className="text-sm text-red-600">
            {commonError}
          </p>
        )}
        {created && (
          // 비공개 공유는 주소로 열어도 보이지 않아서(404) 링크를 두지 않는다
          // 상태 알림은 문구에만 둔다 (복사 버튼이 자기 상태 알림을 따로 가진다)
          <div className="flex flex-wrap items-center gap-2 text-sm text-green-700">
            <span role="status">공유 페이지를 만들었어요.</span>
            {created.isPublic && (
              <>
                <Link href={`/shares/${created.shareId}`} className="font-semibold underline underline-offset-2">
                  공유 페이지 보기
                </Link>
                <CopyButton text={() => `${window.location.origin}/shares/${created.shareId}`} label="주소 복사" />
              </>
            )}
          </div>
        )}
        <div className="flex justify-end border-t border-line pt-4">
          <Button type="submit" variant="secondary" disabled={mutation.isPending}>
            {mutation.isPending ? "만드는 중…" : created ? "하나 더 만들기" : "공유 페이지 만들기"}
          </Button>
        </div>
      </form>
    </section>
  );
}
