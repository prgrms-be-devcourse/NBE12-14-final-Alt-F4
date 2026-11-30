"use client";

import { Check, Copy } from "lucide-react";
import { useEffect, useRef, useState } from "react";
import { cn } from "@/shared/lib/cn";
import { buttonClass } from "./Button";

const MESSAGE_MS = 1_500;

// 글자를 클립보드에 넣는다. 권한이 없거나 브라우저가 막으면 false
export async function copyText(text: string): Promise<boolean> {
  try {
    await navigator.clipboard.writeText(text);
    return true;
  } catch {
    return false;
  }
}

// 복사하고 결과 문구를 1.5초 동안 들고 있는다 (복사 버튼과 메뉴의 "내 태그 복사"가 같이 쓴다)
export function useCopyMessage(copiedMessage = "복사했어요") {
  const [message, setMessage] = useState<{ ok: boolean; text: string } | null>(null);
  const timer = useRef<ReturnType<typeof setTimeout> | null>(null);

  useEffect(
    () => () => {
      if (timer.current) clearTimeout(timer.current);
    },
    [],
  );

  async function copy(text: string) {
    const ok = await copyText(text);
    if (timer.current) clearTimeout(timer.current);
    setMessage({ ok, text: ok ? copiedMessage : "복사하지 못했어요" });
    timer.current = setTimeout(() => setMessage(null), MESSAGE_MS);
  }

  return { message, copy };
}

type Props = {
  text: string | (() => string); // 복사할 값 (주소처럼 브라우저에서만 만들 수 있는 값은 함수로 넘겨 누를 때 만든다)
  label?: string; // 버튼 글자
  className?: string;
};

// 테두리 작은 버튼. 누르면 잠깐 "복사했어요"로 바뀌고, 화면 읽기 프로그램에도 알린다
export function CopyButton({ text, label = "복사", className }: Props) {
  const { message, copy } = useCopyMessage();
  return (
    <>
      <button type="button" onClick={() => void copy(typeof text === "function" ? text() : text)} className={cn(buttonClass("secondary", "sm"), className)}>
        {message?.ok ? <Check className="h-3.5 w-3.5 text-green-700" aria-hidden /> : <Copy className="h-3.5 w-3.5" aria-hidden />}
        {message ? message.text : label}
      </button>
      <span role="status" className="sr-only">
        {message?.text ?? ""}
      </span>
    </>
  );
}
