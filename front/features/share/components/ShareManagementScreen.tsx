"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { ImagePlus, Search, Share2 } from "lucide-react";
import { usePathname, useRouter, useSearchParams } from "next/navigation";
import { useState, type FormEvent } from "react";
import { isOwner } from "@/features/calendar/permissions";
import { useGroups } from "@/features/calendar/hooks";
import type { CalendarSummary } from "@/features/calendar/types";
import { errorMessage } from "@/shared/api/errors";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { ErrorText } from "@/shared/ui/fields";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { TextField } from "@/shared/ui/TextField";
import { ConfirmDialog } from "@/shared/ui/ConfirmDialog";
import { deleteShare, deleteShareImage, updateShare } from "../api";
import { shareQueryKeys, useMyShares } from "../hooks";
import { readShareTags, shareTagLengthError } from "../tags";
import type { MyShare, ShareUpdateRequest } from "../types";
import { ShareCreateSection } from "./ShareCreateSection";
import { ShareTagField } from "./ShareTagField";

const MAX_IMAGE_SIZE = 5 * 1024 * 1024;
const ALLOWED_IMAGE_TYPES = ["image/jpeg", "image/png", "image/webp"];

// /my-shares: 내가 만든 공유 페이지를 찾고 수정한다
export function ShareManagementScreen() {
  const router = useRouter();
  const pathname = usePathname();
  const searchParams = useSearchParams();
  const keyword = (searchParams.get("q") ?? "").trim();
  const shares = useMyShares(keyword);
  const groups = useGroups();
  const queryClient = useQueryClient();
  const [selected, setSelected] = useState<MyShare | null>(null);
  const [createOpen, setCreateOpen] = useState(false);
  const [deleteConfirmOpen, setDeleteConfirmOpen] = useState(false);
  const ownedCalendars = (groups.data ?? []).flatMap((group) => group.calendars).filter((calendar) => isOwner(calendar.role));
  const update = useMutation({
    mutationFn: ({ shareId, body, image }: { shareId: string; body: ShareUpdateRequest; image?: File }) => updateShare(shareId, body, image),
    onSuccess: async () => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: shareQueryKeys.myLists }),
        queryClient.invalidateQueries({ queryKey: shareQueryKeys.lists }),
        queryClient.invalidateQueries({ queryKey: shareQueryKeys.tags }),
        queryClient.invalidateQueries({ queryKey: ["share", "detail"] }),
        queryClient.invalidateQueries({ queryKey: ["share", "preview"] }),
      ]);
      setSelected(null);
    },
  });
  const removeImage = useMutation({
    mutationFn: deleteShareImage,
    onSuccess: async (_result, shareId) => {
      await Promise.all([
        queryClient.invalidateQueries({ queryKey: shareQueryKeys.myLists }),
        queryClient.invalidateQueries({ queryKey: shareQueryKeys.lists }),
        queryClient.invalidateQueries({ queryKey: shareQueryKeys.detail(shareId) }),
      ]);
      setSelected((share) => share?.shareId === shareId ? { ...share, imageUrl: null } : share);
    },
  });
  const removeShare = useMutation({
    mutationFn: deleteShare,
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: ["share"] });
      setDeleteConfirmOpen(false);
      setSelected(null);
    },
  });

  function closeEditor() {
    setSelected(null);
    setDeleteConfirmOpen(false);
    update.reset();
    removeImage.reset();
    removeShare.reset();
  }

  function handleSearch(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next = String(new FormData(event.currentTarget).get("q") ?? "").trim();
    router.push(next ? `${pathname}?q=${encodeURIComponent(next)}` : pathname);
  }

  return (
    <main className="mx-auto flex w-full max-w-7xl flex-col gap-6 px-4 py-6 sm:px-8 sm:py-8">
      <header className="grid grid-cols-1 items-center gap-3 sm:grid-cols-[1fr_minmax(16rem,32rem)_1fr]">
        <h1 className="text-[22px] font-semibold">내 공유 페이지</h1>
        <form role="search" onSubmit={handleSearch} className="flex min-w-0 gap-2 sm:justify-self-center sm:w-full">
          <label className="flex h-10 min-w-0 flex-1 items-center gap-2.5 rounded-xl bg-white px-3.5 shadow-[0_1px_2px_rgba(16,24,40,0.06),0_0_0_1px_var(--color-line)] focus-within:shadow-[0_0_0_2px_var(--color-brand)]">
            <Search className="h-[18px] w-[18px] shrink-0 text-muted" aria-hidden />
            <span className="sr-only">공유 페이지 검색어</span>
            <input key={keyword} type="search" name="q" defaultValue={keyword} placeholder="제목·설명·태그 검색" className="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-zinc-400" />
          </label>
          <Button type="submit" variant="secondary">검색</Button>
        </form>
        <Button onClick={() => setCreateOpen(true)} className="sm:justify-self-end">
          <Share2 className="h-4 w-4" aria-hidden />
          공유하기
        </Button>
      </header>

      {groups.isError && <p role="alert" className="text-sm text-red-600">캘린더 목록을 불러오지 못했어요. {errorMessage(groups.error)}</p>}
      {shares.isPending ? (
        <Spinner />
      ) : shares.isError ? (
        <div role="alert" className="flex items-center gap-3 text-sm text-red-600">
          {errorMessage(shares.error)}
          <Button variant="secondary" onClick={() => void shares.refetch()}>다시 불러오기</Button>
        </div>
      ) : shares.data.length === 0 ? (
        <div className={`${cardClass} py-12 text-center text-sm text-muted`}>
          {keyword ? "검색 결과가 없어요." : "아직 공유한 페이지가 없어요. 오른쪽 위에서 새 공유 페이지를 만들어 보세요."}
        </div>
      ) : (
        <ul className="grid gap-5 sm:grid-cols-2 lg:grid-cols-3">
          {shares.data.map((share) => (
            <li key={share.shareId}>
              <button type="button" onClick={() => setSelected(share)} className="group flex h-full w-full flex-col overflow-hidden rounded-card bg-white text-left shadow-card transition-shadow hover:shadow-raised focus-visible:outline-2 focus-visible:outline-brand">
                <span className="relative block aspect-[16/9] w-full overflow-hidden bg-zinc-100">
                  {share.imageUrl ? (
                    // Presigned S3 주소는 동적 호스트이므로 브라우저에서 직접 표시한다.
                    // eslint-disable-next-line @next/next/no-img-element
                    <img src={share.imageUrl} alt={`${share.title} 대표 이미지`} className="h-full w-full object-cover transition-transform group-hover:scale-[1.02]" />
                  ) : (
                    <span className="flex h-full items-center justify-center text-zinc-400"><ImagePlus className="h-8 w-8" aria-hidden /></span>
                  )}
                </span>
                <span className="flex min-h-36 flex-1 flex-col gap-2 p-5">
                  <span className="flex items-center justify-between gap-2">
                    <span className="line-clamp-1 text-base font-semibold">{share.title}</span>
                    <span className="shrink-0 rounded-full bg-zinc-100 px-2 py-1 text-[11px] text-zinc-600">{share.isPublic ? "공개" : "비공개"}</span>
                  </span>
                  <span className="line-clamp-3 whitespace-pre-wrap text-[13.5px] leading-[1.55] text-zinc-600">{share.content || "설명이 없습니다."}</span>
                  <span className="mt-auto pt-2 text-[13px] font-semibold text-brand">내용 보기 · 수정</span>
                </span>
              </button>
            </li>
          ))}
        </ul>
      )}

      {createOpen && (
        <Modal title="공유 페이지 등록" onClose={() => setCreateOpen(false)}>
          {ownedCalendars.length ? (
            <ShareCreateSection
              calendarId={ownedCalendars[0].id}
              ownedCalendars={ownedCalendars}
              compact
              onCreated={() => setCreateOpen(false)}
            />
          ) : (
            <p className="text-sm text-muted">공유하려면 내가 만든 캘린더가 필요해요.</p>
          )}
        </Modal>
      )}

      {selected && (
        <Modal title="공유 페이지 수정" onClose={closeEditor} busy={update.isPending || removeImage.isPending || removeShare.isPending}>
          <ShareEditor
            share={selected}
            ownedCalendars={ownedCalendars}
            saving={update.isPending}
            savingError={update.isError ? errorMessage(update.error) : null}
            deletingImage={removeImage.isPending}
            deletingError={removeImage.isError ? errorMessage(removeImage.error) : null}
            onSave={(body, image) => update.mutate({ shareId: selected.shareId, body, image })}
            onDeleteImage={() => removeImage.mutate(selected.shareId)}
            onRequestDelete={() => {
              removeShare.reset();
              setDeleteConfirmOpen(true);
            }}
            onClose={closeEditor}
          />
          {deleteConfirmOpen && (
            <ConfirmDialog
              title="공유 페이지 삭제"
              message="공유페이지를 삭제하시겠습니까?"
              confirmLabel="삭제"
              danger
              pending={removeShare.isPending}
              error={removeShare.isError ? errorMessage(removeShare.error) : null}
              onConfirm={() => removeShare.mutate(selected.shareId)}
              onClose={() => {
                setDeleteConfirmOpen(false);
                removeShare.reset();
              }}
            />
          )}
        </Modal>
      )}
    </main>
  );
}

function ShareEditor({
  share,
  ownedCalendars,
  saving,
  savingError,
  deletingImage,
  deletingError,
  onSave,
  onDeleteImage,
  onRequestDelete,
  onClose,
}: {
  share: MyShare;
  ownedCalendars: CalendarSummary[];
  saving: boolean;
  savingError: string | null;
  deletingImage: boolean;
  deletingError: string | null;
  onSave: (body: ShareUpdateRequest, image?: File) => void;
  onDeleteImage: () => void;
  onRequestDelete: () => void;
  onClose: () => void;
}) {
  const [imageError, setImageError] = useState<string | null>(null);
  const [imageName, setImageName] = useState("");
  const [tagError, setTagError] = useState<string | undefined>();
  const [calendarError, setCalendarError] = useState<string | undefined>();
  const linkedCalendarIds = new Set(share.calendars.map((calendar) => calendar.calendarId));
  const requiresCalendar = !share.isPublic && linkedCalendarIds.size === 0;
  const initialCalendarCount = ownedCalendars.filter((calendar) => linkedCalendarIds.has(calendar.id)).length;

  return (
    <form
      className="flex flex-col gap-4"
      onSubmit={(event) => {
        event.preventDefault();
        const form = new FormData(event.currentTarget);
        const calendarIds = form.getAll("calendarIds").map(String);
        if (requiresCalendar && calendarIds.length === 0) {
          setCalendarError("캘린더를 하나 이상 골라 주세요.");
          return;
        }
        setCalendarError(undefined);
        const title = String(form.get("title") ?? "").trim();
        const content = String(form.get("content") ?? "").trim() || null;
        const tags = readShareTags(form);
        const lengthError = shareTagLengthError(tags);
        setTagError(lengthError);
        if (lengthError) return;
        const imageFile = form.get("image");
        const image = imageFile instanceof File && imageFile.size > 0 ? imageFile : undefined;
        if (image && !ALLOWED_IMAGE_TYPES.includes(image.type)) {
          setImageError("JPEG, PNG, WebP 이미지 파일만 올릴 수 있어요.");
          return;
        }
        if (image && image.size > MAX_IMAGE_SIZE) {
          setImageError("이미지는 5MB 이하로 올려 주세요.");
          return;
        }
        setImageError(null);
        // 선택이 그대로면 기존 캘린더 연결과 표시 순서를 유지한다.
        const calendarSelectionChanged =
          calendarIds.length !== initialCalendarCount || calendarIds.some((id) => !linkedCalendarIds.has(id));
        onSave({
          title,
          content,
          isPublic: form.get("isPublic") === "on",
          tags,
          ...(calendarSelectionChanged ? { calendarIds } : {}),
        }, image);
      }}
    >
      {share.imageUrl && (
        <div className="overflow-hidden rounded-xl bg-zinc-100">
          {/* eslint-disable-next-line @next/next/no-img-element */}
          <img src={share.imageUrl} alt={`${share.title} 대표 이미지`} className="max-h-64 w-full object-cover" />
        </div>
      )}
      <TextField label="제목" name="title" maxLength={255} defaultValue={share.title} required />
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">
        설명
        <textarea name="content" defaultValue={share.content ?? ""} rows={4} className="rounded-xl border border-line-strong bg-white px-3 py-2.5 text-sm outline-none focus:border-brand" />
      </label>
      <label className="flex items-center gap-2 text-sm text-zinc-700">
        <input type="checkbox" name="isPublic" defaultChecked={share.isPublic} className="h-4 w-4 accent-brand" />
        공개 페이지로 표시
      </label>
      <fieldset className="flex flex-col gap-2" aria-describedby={calendarError ? "share-edit-calendars-error" : undefined}>
        <legend className="text-[13px] font-medium text-zinc-700">공유할 캘린더</legend>
        {ownedCalendars.length ? ownedCalendars.map((calendar) => (
          <label key={calendar.id} className="flex items-center gap-2 text-sm text-zinc-700">
            <input
              type="checkbox"
              name="calendarIds"
              value={calendar.id}
              defaultChecked={linkedCalendarIds.has(calendar.id)}
              onChange={() => setCalendarError(undefined)}
              className="h-4 w-4 accent-brand"
            />
            {calendar.name}
          </label>
        )) : (
          <p className="text-xs text-muted">
            {requiresCalendar ? "공유를 수정하려면 먼저 캘린더를 만들어 주세요." : "수정할 수 있는 내 캘린더가 없어요. 캘린더 연결은 현재 설정대로 유지됩니다."}
          </p>
        )}
        <ErrorText id="share-edit-calendars-error" error={calendarError} />
      </fieldset>
      <ShareTagField initialTags={share.tags} error={tagError} disabled={saving || deletingImage} onChange={() => setTagError(undefined)} />
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">
        대표 이미지 변경 (선택)
        <input
          type="file"
          name="image"
          accept="image/jpeg,image/png,image/webp"
          className="peer sr-only"
          onChange={(event) => {
            setImageName(event.currentTarget.files?.[0]?.name ?? "");
            setImageError(null);
          }}
        />
        <span className="flex items-center gap-3 rounded-xl focus-within:ring-[3px] focus-within:ring-brand/30">
          <span className={`${buttonClass("secondary", "sm")} pointer-events-none peer-focus-visible:ring-[3px] peer-focus-visible:ring-brand/30`}>
            <ImagePlus className="h-4 w-4" aria-hidden />
            이미지 선택
          </span>
          <span className="min-w-0 truncate text-xs font-normal text-muted">{imageName || "선택된 이미지 없음"}</span>
        </span>
        <span className="text-xs font-normal text-muted">JPEG, PNG, WebP · 최대 5MB</span>
      </label>
      {imageError && <p role="alert" className="text-sm text-red-600">{imageError}</p>}
      {savingError && <p role="alert" className="text-sm text-red-600">수정하지 못했어요. {savingError}</p>}
      {deletingError && <p role="alert" className="text-sm text-red-600">이미지를 삭제하지 못했어요. {deletingError}</p>}
      {share.imageUrl && (
        <Button type="button" variant="ghost" size="sm" className="self-start text-red-700" disabled={deletingImage || saving} onClick={onDeleteImage}>
          {deletingImage ? "이미지 삭제 중…" : "대표 이미지 삭제"}
        </Button>
      )}
      <div className="flex items-center justify-between gap-2 border-t border-line pt-4">
        <Button type="button" variant="danger" className="bg-red-600 text-white hover:bg-red-700 disabled:bg-red-300" onClick={onRequestDelete} disabled={saving || deletingImage}>삭제</Button>
        <div className="flex gap-2">
          <Button type="button" variant="ghost" onClick={onClose} disabled={saving || deletingImage}>취소</Button>
          <Button type="submit" disabled={saving || deletingImage}>{saving ? "저장 중…" : "저장"}</Button>
        </div>
      </div>
    </form>
  );
}
