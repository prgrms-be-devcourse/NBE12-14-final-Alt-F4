"use client";

import { type FormEvent, useEffect, useMemo, useRef } from "react";
import { useMe } from "@/features/auth/hooks";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { cn } from "@/shared/lib/cn";
import { Button } from "@/shared/ui/Button";
import { borderClass, fieldBaseClass } from "@/shared/ui/fields";
import { usePendingMessages, useRoomMessages, useSendMessage } from "../hooks";

const MAX_LENGTH = 1000; // 서버 @Size(max = 1000)

// 조율방 채팅. 받기는 useRoomChannel(방 화면)이 방 주소로 받아 이 목록에 붙인다
export function RoomChatPanel({ roomId, text, setText }: { roomId: string; text: string; setText: (value: string) => void }) {
  const me = useMe();
  const messages = useRoomMessages(roomId);
  const send = useSendMessage(roomId);
  const pending = usePendingMessages(roomId).data;
  const listRef = useRef<HTMLUListElement>(null);

  // 서버는 최신순으로 준다. 오래된 것이 위, 최신이 아래가 되게 뒤집는다
  const items = useMemo(() => (messages.data?.pages.flat() ?? []).slice().reverse(), [messages.data]);
  const anchor = useRef<{ height: number; first: number } | null>(null);
  const oldestId = items[0]?.id;
  function loadOlder() {
    const list = listRef.current;
    if (!list || oldestId === undefined || !messages.hasNextPage || messages.isFetching) return;
    anchor.current = { height: list.scrollHeight, first: oldestId };
    void messages.fetchNextPage();
  }
  useEffect(() => {
    const list = listRef.current;
    if (list && anchor.current && oldestId !== anchor.current.first) {
      list.scrollTop += list.scrollHeight - anchor.current.height;
      anchor.current = null;
    }
  }, [oldestId]);
  const newestId = items.at(-1)?.id;

  // 새 메시지가 오면 맨 아래로 (이전 메시지를 더 불러올 때는 맨 아래 메시지가 그대로라 움직이지 않는다)
  useEffect(() => {
    const list = listRef.current;
    if (list) list.scrollTop = list.scrollHeight;
  }, [newestId, pending.length]);

  const error = send.error ? (fieldError(send.error, "content") ?? errorMessage(send.error)) : undefined;

  function submit(event: FormEvent) {
    event.preventDefault();
    if (!text.trim() || text.length > MAX_LENGTH || send.isPending) return;
    deliver({ content: text, clientMessageId: crypto.randomUUID() });
    setText("");
  }

  // 입력 규칙에 안 맞아 거절되면(400) 말풍선은 사라지므로 내용을 입력창으로 되돌려 고칠 수 있게 한다
  function deliver(message: { content: string; clientMessageId: string }) {
    send.mutate(message, { onError: error => { if (hasCode(error, "INVALID_INPUT")) setText(message.content); } });
  }

  return (
    <section aria-label="채팅 메시지" className="flex h-[calc(100dvh-5rem)] flex-col gap-3 lg:h-[calc(86dvh-5rem)]">
      <ul ref={listRef} onScroll={(event) => {
        if (event.currentTarget.scrollTop < 12) loadOlder();
      }} className="flex min-h-0 flex-1 flex-col gap-3 overflow-y-auto px-1">
        {messages.hasNextPage && (
          <li className="self-center">
            <Button variant="ghost" size="sm" disabled={messages.isFetchingNextPage} onClick={loadOlder}>
              이전 메시지 더 보기
            </Button>
          </li>
        )}
        {items.map((message) => {
          const mine = message.senderTag === me.data?.tag;
          return (
            <li key={message.id} className={cn("flex max-w-[80%] flex-col gap-0.5", mine ? "self-end items-end" : "self-start")}>
              {!mine && <span className="text-xs text-zinc-500">{message.nickname}</span>}
              <p className={cn("whitespace-pre-wrap [overflow-wrap:anywhere] rounded-2xl px-3 py-2 text-sm", mine ? "bg-brand text-white" : "bg-zinc-100")}>
                {message.content}
              </p>
              <time dateTime={message.createdAt} className="text-[11px] text-muted tabular-nums">
                {new Date(message.createdAt).toLocaleString("ko-KR", { month: "numeric", day: "numeric", hour: "2-digit", minute: "2-digit" })}
              </time>
            </li>
          );
        })}
        {pending.map(message => (
          <li key={message.clientMessageId} className="flex max-w-[80%] flex-col items-end gap-1 self-end">
            <p className="whitespace-pre-wrap [overflow-wrap:anywhere] rounded-2xl bg-brand/75 px-3 py-2 text-sm text-white">{message.content}</p>
            {message.status === "sending"
              ? <span role="status" className="text-xs text-muted">전송 중</span>
              : <button type="button" disabled={send.isPending} className="text-xs text-red-600 underline"
                  onClick={() => deliver({ content: message.content, clientMessageId: message.clientMessageId })}>
                  전송 실패 · 다시 보내기
                </button>}
          </li>
        ))}
        {messages.isSuccess && items.length === 0 && pending.length === 0 && <li className="m-auto text-sm text-muted">아직 대화가 없어요.</li>}
      </ul>
      {messages.isError && <p role="alert">{errorMessage(messages.error)}</p>}
      <form onSubmit={submit} className="flex items-end gap-2 border-t border-line pt-3">
        <textarea
          aria-label="메시지"
          rows={2}
          disabled={send.isPending}
          maxLength={MAX_LENGTH}
          value={text}
          onChange={(event) => setText(event.target.value)}
          // Enter로 보내고 Shift+Enter로 줄을 바꾼다 (한글 조합 중 Enter는 보내지 않는다)
          onKeyDown={(event) => {
            if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) submit(event);
          }}
          className={cn(fieldBaseClass, borderClass(error), "min-w-0 flex-1 resize-none py-2")}
        />
        <Button type="submit" disabled={!text.trim() || text.length > MAX_LENGTH || send.isPending}>
          보내기
        </Button>
      </form>
      {text.length > MAX_LENGTH && <p role="alert">메시지를 1000자 이내로 줄여 주세요.</p>}
      {error && <p role="alert" className="text-sm text-red-600">{error}</p>}
    </section>
  );
}
