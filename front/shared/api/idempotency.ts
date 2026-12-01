"use client";

import { useRef } from "react";

// 서버의 멱등성 키 헤더 이름. 같은 키로 다시 보낸 요청은 서버가 실행하지 않고 첫 응답을 돌려준다
export const IDEMPOTENCY_HEADER = "Idempotency-Key";

// 같은 요청을 다시 보낼 때(응답 유실 뒤 재시도) 같은 키를 쓰게 한다
// - take(request): 보낼 요청(메서드·경로·본문 등)이 직전과 같으면 같은 키, 달라지면 새 키
// - reset(): 성공하면 비운다. 그다음 같은 내용을 다시 누르면 새 요청으로 처리된다
// 내용을 고쳐 다시 보내면 새 키라서, 서버가 "같은 키에 다른 요청"(422)으로 막지 않는다
export function useIdempotencyKey() {
  const ref = useRef<{ request: string; key: string } | null>(null);
  return {
    take(request: unknown): string {
      const signature = JSON.stringify(request);
      if (ref.current?.request !== signature) ref.current = { request: signature, key: crypto.randomUUID() };
      return ref.current.key;
    },
    reset() {
      ref.current = null;
    },
  };
}
