"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { ChevronLeft, ChevronRight, ImagePlus, Pencil, Plus, RotateCcw, Save, Search } from "lucide-react";
import Link from "next/link";
import { useMe } from "@/features/auth/hooks";
import { errorMessage } from "@/shared/api/errors";
import { Button } from "@/shared/ui/Button";
import { Modal } from "@/shared/ui/Modal";
import { Spinner } from "@/shared/ui/Spinner";
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { updateExploreHome } from "../api";
import { shareQueryKeys, useExploreHome, usePublicShares, useShare } from "../hooks";
import { useExploreRail } from "../lib/useExploreRail";
import type { ExploreHomeCategory, ExploreHomeUpdateRequest, ShareSummary } from "../types";

type DraftCategory = Omit<ExploreHomeCategory, "id"> & { id: number | null; localKey: string };

function normalized(categories: DraftCategory[]): DraftCategory[] {
  return categories.map((category, index) => ({ ...category, displayOrder: index + 1 }));
}

function clampOrder(order: number, maximum: number) {
  if (!Number.isFinite(order)) return maximum;
  return Math.max(1, Math.min(Math.trunc(order), Math.max(1, maximum)));
}

function insertAtOrder<T>(items: T[], item: T, order: number): T[] {
  const next = [...items];
  next.splice(clampOrder(order, items.length + 1) - 1, 0, item);
  return next;
}

function moveAtOrder<T>(items: T[], from: number, order: number): T[] {
  const next = [...items];
  const [item] = next.splice(from, 1);
  if (item === undefined) return items;
  next.splice(clampOrder(order, next.length + 1) - 1, 0, item);
  return next;
}

export function ExploreHomeAdminScreen() {
  const me = useMe();
  const home = useExploreHome();
  const queryClient = useQueryClient();
  const [draft, setDraft] = useState<DraftCategory[]>([]);
  const [dirty, setDirty] = useState(false);
  const [createOpen, setCreateOpen] = useState(false);
  const [editingKey, setEditingKey] = useState<string | null>(null);
  const nextKey = useRef(0);
  const save = useMutation({
    mutationFn: updateExploreHome,
    onSuccess: (result) => {
      queryClient.setQueryData(shareQueryKeys.exploreHome(), result);
      setDraft(result.categories.map((category) => ({ ...category, localKey: String(category.id) })));
      setDirty(false);
    },
  });

  useEffect(() => {
    if (home.data && !dirty) {
      setDraft(home.data.categories.map((category) => ({ ...category, localKey: String(category.id) })));
    }
  }, [home.data, dirty]);

  if (me.isPending || home.isPending) return <Spinner />;
  if (me.isError || !me.data?.isAdmin) {
    return <main className="mx-auto flex w-full max-w-5xl flex-col gap-3 px-4 py-10 sm:px-8"><h1 className="text-2xl font-semibold">관리</h1><p role="alert" className="text-sm text-zinc-700">관리자만 이용할 수 있어요.</p></main>;
  }
  if (home.isError) {
    return <main className="mx-auto flex w-full max-w-5xl flex-col gap-3 px-4 py-10 sm:px-8"><h1 className="text-2xl font-semibold">관리</h1><p role="alert" className="text-sm text-zinc-700">탐색 홈 정보를 불러오지 못했어요. {errorMessage(home.error)}</p><Button variant="secondary" onClick={() => void home.refetch()}>다시 시도</Button></main>;
  }

  function addCategory(categoryName: string, order: number) {
    const newCategory: DraftCategory = {
      id: null,
      localKey: `new-${++nextKey.current}`,
      displayOrder: 0,
      categoryName,
      shareIds: [],
    };
    setDraft((items) => normalized(insertAtOrder(items, newCategory, order)));
    setDirty(true);
    setCreateOpen(false);
  }

  function saveCategory(category: DraftCategory, order: number) {
    setDraft((items) => {
      const from = items.findIndex((item) => item.localKey === category.localKey);
      const reordered = moveAtOrder(items, from, order).map((item) => item.localKey === category.localKey ? category : item);
      return normalized(reordered);
    });
    setDirty(true);
    setEditingKey(null);
  }

  function deleteCategory(localKey: string) {
    setDraft((items) => normalized(items.filter((item) => item.localKey !== localKey)));
    setDirty(true);
    setEditingKey(null);
  }

  async function revertChanges() {
    const result = await home.refetch();
    if (result.data) {
      setDraft(result.data.categories.map((category) => ({ ...category, localKey: String(category.id) })));
      setDirty(false);
      save.reset();
    }
  }

  function submitChanges() {
    const body: ExploreHomeUpdateRequest = {
      categories: normalized(draft).map(({ id, displayOrder, categoryName, shareIds }) => ({
        id: Number.isInteger(id) ? id : null,
        displayOrder,
        categoryName,
        shareIds,
      })),
    };
    save.mutate(body);
  }

  const editingCategory = draft.find((category) => category.localKey === editingKey) ?? null;
  return (
    <main className="mx-auto flex w-full max-w-[1600px] flex-col gap-7 px-4 py-7 sm:px-8 sm:py-9">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <div><h1 className="text-[22px] font-semibold sm:text-[26px]">탐색 홈 관리</h1><p className="mt-1 text-sm text-muted">카테고리와 공유 페이지 구성을 편집해요.</p></div>
        <div className="flex flex-wrap gap-2">
          <Button variant="secondary" onClick={() => setCreateOpen(true)}><Plus className="h-4 w-4" aria-hidden />카테고리 추가</Button>
          <Button variant="secondary" disabled={!dirty || save.isPending} onClick={() => void revertChanges()}><RotateCcw className="h-4 w-4" aria-hidden />되돌리기</Button>
          <Button disabled={!dirty || save.isPending} onClick={submitChanges}><Save className="h-4 w-4" aria-hidden />{save.isPending ? "저장 중…" : "탐색 홈 저장"}</Button>
        </div>
      </header>
      {save.isError && <p role="alert" className="text-sm text-red-600">저장하지 못했어요. {errorMessage(save.error)}</p>}
      {draft.length === 0 ? <p className="rounded-card bg-white p-8 text-center text-sm text-muted shadow-card">등록된 카테고리가 없어요. 카테고리를 추가해 주세요.</p> : (
        <div className="flex flex-col gap-8">
          {normalized(draft).map((category) => (
            <AdminCategoryPreview key={category.localKey} category={category} onEdit={() => setEditingKey(category.localKey)} />
          ))}
        </div>
      )}
      {createOpen && <CategoryCreateDialog lastOrder={draft.length ? Math.max(...draft.map((item) => item.displayOrder)) : 0} onCreate={addCategory} onClose={() => setCreateOpen(false)} />}
      {editingCategory && <CategoryEditDialog key={editingCategory.localKey} category={editingCategory} categoryCount={draft.length} onSave={saveCategory} onDelete={() => deleteCategory(editingCategory.localKey)} onClose={() => setEditingKey(null)} />}
    </main>
  );
}

function AdminCategoryPreview({ category, onEdit }: { category: DraftCategory; onEdit: () => void }) {
  const { trackRef, canScrollLeft, canScrollRight, scrollByCards, handleWheel } = useExploreRail(category.shareIds.length, 290);
  return (
    <section className="flex flex-col gap-3">
      <div className="flex items-center gap-2"><h2 className="text-lg font-semibold">{category.categoryName}</h2><span className="text-xs text-muted">{category.displayOrder}</span><Button size="sm" variant="ghost" aria-label={`${category.categoryName} 수정`} onClick={onEdit}><Pencil className="h-4 w-4" aria-hidden />수정</Button></div>
      {category.shareIds.length === 0 ? <p className="text-sm text-muted">아직 추가한 공유 페이지가 없어요.</p> : (
        <div className="group/rail relative -my-3">
          <ul ref={trackRef} onWheel={handleWheel} className="flex snap-x snap-mandatory gap-5 overflow-x-auto scroll-smooth py-3 [&::-webkit-scrollbar]:hidden" style={{ scrollbarWidth: "none" }}>
            {category.shareIds.map((shareId) => <li key={shareId} className="w-[290px] shrink-0 snap-start"><ShareCardPreview shareId={shareId} /></li>)}
          </ul>
          {canScrollLeft &&
            <button type="button" aria-label={`${category.categoryName} 왼쪽 카드 보기`} onClick={() => scrollByCards(-1)} className="absolute left-0 top-1/2 z-10 flex h-10 w-10 -translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand"><ChevronLeft className="h-5 w-5" aria-hidden /></button>
          }
          {canScrollRight &&
            <button type="button" aria-label={`${category.categoryName} 오른쪽 카드 보기`} onClick={() => scrollByCards(1)} className="absolute right-0 top-1/2 z-10 flex h-10 w-10 translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand"><ChevronRight className="h-5 w-5" aria-hidden /></button>
          }
        </div>
      )}
    </section>
  );
}

function ShareCardPreview({ shareId }: { shareId: string }) {
  const share = useShare(shareId);
  if (share.isPending) return <div className="overflow-hidden rounded-card bg-white shadow-card"><div className="aspect-[16/9] animate-pulse bg-zinc-100" /><div className="h-[68px] animate-pulse bg-white p-5"><div className="h-4 w-2/3 rounded bg-zinc-100" /></div></div>;
  if (share.isError) return <div role="status" className="flex aspect-[16/9] items-center justify-center rounded-card bg-zinc-100 p-5 text-center text-sm text-muted">공유 페이지 정보를 불러오지 못했어요.</div>;
  return <Link href={`/shares/${shareId}`} className="group flex flex-col overflow-hidden rounded-card bg-white shadow-card transition-shadow hover:shadow-raised"><span className="flex aspect-[16/9] items-center justify-center overflow-hidden bg-zinc-100"><ShareThumbnail imageUrl={share.data.imageUrl} title={share.data.title} /></span><span className="p-5 text-base font-semibold">{share.data.title}</span></Link>;
}

function CategoryCreateDialog({ lastOrder, onCreate, onClose }: { lastOrder: number; onCreate: (name: string, order: number) => void; onClose: () => void }) {
  const [error, setError] = useState("");
  return <Modal title="카테고리 추가" onClose={onClose}>
    <form className="flex flex-col gap-4" onSubmit={(event) => { event.preventDefault(); const form = new FormData(event.currentTarget); const name = String(form.get("name") ?? "").trim(); const rawOrder = Number(form.get("order")); if (!name) { setError("카테고리 이름을 입력해 주세요."); return; } onCreate(name, clampOrder(rawOrder, Math.max(1, lastOrder + 1))); }}>
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">카테고리 이름<input autoFocus data-autofocus name="name" maxLength={50} required className="h-10 rounded-xl border border-line-strong px-3 text-sm outline-none focus:border-brand" /></label>
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">보여질 순서<input name="order" type="number" min={1} defaultValue={Math.max(1, lastOrder + 1)} required className="h-10 rounded-xl border border-line-strong px-3 text-sm outline-none focus:border-brand" /></label>
      {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
      <div className="flex justify-end gap-2"><Button variant="ghost" onClick={onClose}>취소</Button><Button type="submit">생성</Button></div>
    </form>
  </Modal>;
}

function ShareThumbnail({ imageUrl, title, compact = false }: { imageUrl: string | null | undefined; title: string; compact?: boolean }) {
  if (!imageUrl) return <ImagePlus className={compact ? "h-5 w-5 text-zinc-400" : "h-8 w-8 text-zinc-400"} aria-hidden />;
  // eslint-disable-next-line @next/next/no-img-element
  return <img loading="lazy" src={imageUrl} alt={compact ? "" : `${title} 대표 이미지`} className="h-full w-full object-cover" />;
}

function CategoryEditDialog({ category, categoryCount, onSave, onDelete, onClose }: { category: DraftCategory; categoryCount: number; onSave: (category: DraftCategory, order: number) => void; onDelete: () => void; onClose: () => void }) {
  const [name, setName] = useState(category.categoryName);
  const [order, setOrder] = useState(String(category.displayOrder));
  const [shareIds, setShareIds] = useState(category.shareIds);
  const [pickerOpen, setPickerOpen] = useState(false);
  const [editingShareIndex, setEditingShareIndex] = useState<number | null>(null);
  const [error, setError] = useState("");
  const rail = useExploreRail(shareIds.length, 260);

  function selectShare(share: ShareSummary) {
    if (shareIds.includes(share.shareId)) { setError("이미 이 카테고리에 추가된 공유 페이지예요."); return; }
    setShareIds((ids) => [...ids, share.shareId]);
    setPickerOpen(false);
    setError("");
  }

  function saveShareEdit(index: number, shareId: string, targetOrder: number) {
    if (shareIds.some((id, current) => current !== index && id === shareId)) { setError("이미 이 카테고리에 추가된 공유 페이지예요."); return; }
    const reordered = moveAtOrder(shareIds, index, targetOrder);
    const targetIndex = clampOrder(targetOrder, shareIds.length) - 1;
    setShareIds(reordered.map((id, current) => current === targetIndex ? shareId : id));
    setEditingShareIndex(null);
    setError("");
  }

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const cleanName = name.trim();
    if (!cleanName) { setError("카테고리 이름을 입력해 주세요."); return; }
    if (new Set(shareIds).size !== shareIds.length) { setError("같은 공유 페이지를 중복해서 추가할 수 없어요."); return; }
    onSave({ ...category, categoryName: cleanName, shareIds }, clampOrder(Number(order), categoryCount));
  }

  return <Modal title="카테고리 수정" onClose={onClose}>
    <form className="flex flex-col gap-4" onSubmit={submit}>
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">카테고리 이름<input autoFocus data-autofocus value={name} maxLength={50} onChange={(event) => setName(event.target.value)} required className="h-10 rounded-xl border border-line-strong px-3 text-sm outline-none focus:border-brand" /></label>
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">보여질 순서<input value={order} type="number" min={1} max={Math.max(1, categoryCount)} onChange={(event) => setOrder(event.target.value)} required className="h-10 rounded-xl border border-line-strong px-3 text-sm outline-none focus:border-brand" /></label>
      <div className="flex items-center justify-between gap-2"><h3 className="text-sm font-semibold">카테고리 공유 페이지</h3><Button size="sm" variant="secondary" onClick={() => { setError(""); setPickerOpen(true); }}><Plus className="h-4 w-4" aria-hidden />공유페이지 추가</Button></div>
      {shareIds.length ? <div className="group/rail relative -my-3 min-w-0">
        <ul ref={rail.trackRef} onWheel={rail.handleWheel} className="flex w-full min-w-0 snap-x snap-mandatory gap-4 overflow-x-auto overscroll-x-contain scroll-smooth py-3 touch-pan-x [&::-webkit-scrollbar]:hidden" style={{ scrollbarWidth: "none" }}>
          {shareIds.map((shareId, index) => <li key={`${shareId}-${index}`} className="w-[260px] shrink-0 snap-start"><EditableShareCard shareId={shareId} order={index + 1} onEdit={() => setEditingShareIndex(index)} /></li>)}
        </ul>
        {rail.canScrollLeft &&
          <button type="button" aria-label="왼쪽 공유페이지 보기" onClick={() => rail.scrollByCards(-1)} className="absolute left-0 top-1/2 z-10 flex h-10 w-10 -translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand"><ChevronLeft className="h-5 w-5" aria-hidden /></button>
        }
        {rail.canScrollRight &&
          <button type="button" aria-label="오른쪽 공유페이지 보기" onClick={() => rail.scrollByCards(1)} className="absolute right-0 top-1/2 z-10 flex h-10 w-10 translate-x-1/2 -translate-y-1/2 items-center justify-center rounded-full bg-white/95 text-zinc-700 shadow-raised opacity-0 transition-opacity group-hover/rail:opacity-100 focus-visible:opacity-100 focus-visible:outline-2 focus-visible:outline-brand"><ChevronRight className="h-5 w-5" aria-hidden /></button>
        }
      </div> : <p className="rounded-xl bg-zinc-50 p-5 text-center text-sm text-muted">추가된 공유 페이지가 없어요.</p>}
      {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
      <div className="flex items-center justify-between gap-2 border-t border-line pt-4"><Button variant="danger" onClick={onDelete}>카테고리 삭제</Button><div className="flex gap-2"><Button variant="ghost" onClick={onClose}>취소</Button><Button type="submit">적용</Button></div></div>
    </form>
    {pickerOpen && <SharePickerDialog onSelect={selectShare} onClose={() => setPickerOpen(false)} />}
    {editingShareIndex !== null && shareIds[editingShareIndex] && <ShareItemEditDialog key={`${shareIds[editingShareIndex]}-${editingShareIndex}`} shareId={shareIds[editingShareIndex]} order={editingShareIndex + 1} count={shareIds.length} onSave={(shareId, targetOrder) => saveShareEdit(editingShareIndex, shareId, targetOrder)} onDelete={() => { setShareIds((ids) => ids.filter((_, index) => index !== editingShareIndex)); setEditingShareIndex(null); }} onClose={() => setEditingShareIndex(null)} />}
  </Modal>;
}

function EditableShareCard({ shareId, order, onEdit }: { shareId: string; order: number; onEdit: () => void }) {
  const share = useShare(shareId);
  return <div className="overflow-hidden rounded-card bg-white shadow-card">
    <div className="relative flex aspect-[16/9] items-center justify-center overflow-hidden bg-zinc-100"><ShareThumbnail imageUrl={share.data?.imageUrl} title={share.data?.title ?? "공유 페이지"} /></div>
    <div className="flex items-center justify-between gap-2 p-3"><span className="min-w-0"><span className="block text-[11px] text-muted">순서 {order}</span><span className="block truncate text-sm font-semibold">{share.data?.title ?? (share.isError ? "불러오지 못했어요" : "불러오는 중…")}</span></span><Button size="sm" variant="ghost" aria-label={`${share.data?.title ?? "공유페이지"} 수정`} onClick={onEdit}><Pencil className="h-4 w-4" aria-hidden />수정</Button></div>
  </div>;
}

function ShareItemEditDialog({ shareId: initialShareId, order, count, onSave, onDelete, onClose }: { shareId: string; order: number; count: number; onSave: (shareId: string, order: number) => void; onDelete: () => void; onClose: () => void }) {
  const [shareId, setShareId] = useState(initialShareId);
  const [targetOrder, setTargetOrder] = useState(String(order));
  const [pickerOpen, setPickerOpen] = useState(false);
  const [error, setError] = useState("");
  const share = useShare(shareId);
  return <Modal title="공유페이지 수정" onClose={onClose}>
    <div className="flex flex-col gap-4">
      <div className="overflow-hidden rounded-card bg-white shadow-card"><div className="flex aspect-[16/9] items-center justify-center overflow-hidden bg-zinc-100"><ShareThumbnail imageUrl={share.data?.imageUrl} title={share.data?.title ?? "공유 페이지"} /></div><p className="p-4 text-sm font-semibold">{share.data?.title ?? "공유 페이지"}</p></div>
      <label className="flex flex-col gap-1 text-[13px] font-medium text-zinc-700">보여질 순서<input type="number" min={1} max={count} value={targetOrder} onChange={(event) => setTargetOrder(event.target.value)} className="h-10 rounded-xl border border-line-strong px-3 text-sm outline-none focus:border-brand" /></label>
      <Button variant="secondary" onClick={() => { setError(""); setPickerOpen(true); }}><Search className="h-4 w-4" aria-hidden />공유페이지 변경</Button>
      {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
      <div className="flex items-center justify-between gap-2 border-t border-line pt-4"><Button variant="danger" onClick={onDelete}>카테고리에서 삭제</Button><div className="flex gap-2"><Button variant="ghost" onClick={onClose}>취소</Button><Button onClick={() => onSave(shareId, clampOrder(Number(targetOrder), count))}>적용</Button></div></div>
    </div>
    {pickerOpen && <SharePickerDialog onSelect={(selected) => { setShareId(selected.shareId); setPickerOpen(false); setError(""); }} onClose={() => setPickerOpen(false)} />}
  </Modal>;
}

function SharePickerDialog({ onSelect, onClose }: { onSelect: (share: ShareSummary) => void; onClose: () => void }) {
  const [input, setInput] = useState("");
  const [keyword, setKeyword] = useState("");
  const shares = usePublicShares(keyword, "", Boolean(keyword));
  return <Modal title="공유페이지 검색" onClose={onClose}>
    <form className="mb-4 flex gap-2" onSubmit={(event) => { event.preventDefault(); setKeyword(input.trim()); }}>
      <label className="flex h-10 min-w-0 flex-1 items-center gap-2 rounded-xl border border-line-strong px-3"><Search className="h-4 w-4 shrink-0 text-muted" aria-hidden /><span className="sr-only">공유페이지 검색어</span><input autoFocus data-autofocus value={input} onChange={(event) => setInput(event.target.value)} placeholder="제목이나 설명 검색" className="min-w-0 flex-1 bg-transparent text-sm outline-none" /></label>
      <Button type="submit" variant="secondary">검색</Button>
    </form>
    {!keyword ? <p className="py-8 text-center text-sm text-muted">검색어를 입력해 공개 공유 페이지를 찾아보세요.</p> : shares.isPending ? <Spinner /> : shares.isError ? <p role="alert" className="py-5 text-sm text-zinc-800">공유 페이지를 불러오지 못했어요.</p> : (
      <>
        <ul className="flex max-h-[55vh] flex-col gap-2 overflow-y-auto">{shares.data?.pages.flatMap((page) => page.content).map((share) => <li key={share.shareId}><button type="button" onClick={() => onSelect(share)} className="flex w-full items-center gap-3 rounded-xl p-2 text-left hover:bg-zinc-50 focus-visible:outline-2 focus-visible:outline-brand"><span className="flex h-14 w-20 shrink-0 items-center justify-center overflow-hidden rounded-lg bg-zinc-100"><ShareThumbnail imageUrl={share.imageUrl} title={share.title} compact /></span><span className="line-clamp-2 text-sm font-semibold">{share.title}</span></button></li>)}</ul>
        {shares.hasNextPage && <div className="flex justify-center pt-3"><Button variant="secondary" size="sm" disabled={shares.isFetchingNextPage} onClick={() => void shares.fetchNextPage()}>{shares.isFetchingNextPage ? "불러오는 중…" : "더 보기"}</Button></div>}
        {!shares.data?.pages.flatMap((page) => page.content).length && <p className="py-8 text-center text-sm text-muted">검색 결과가 없어요.</p>}
      </>
    )}
  </Modal>;
}
