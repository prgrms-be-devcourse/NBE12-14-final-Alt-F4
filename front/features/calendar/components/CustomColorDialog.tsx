"use client";

import { Pipette } from "lucide-react";
import { useState } from "react";
import { createPortal } from "react-dom";
import { HexColorInput, HexColorPicker } from "react-colorful";
import { Button } from "@/shared/ui/Button";
import { borderClass, inputClass } from "@/shared/ui/fields";
import { IconButton } from "@/shared/ui/IconButton";
import { Modal } from "@/shared/ui/Modal";
import { inkOf, tintOf } from "../color";

type Props = { initial: string; onSave: (color: string) => void; onClose: () => void };

// 화면의 색을 찍는 브라우저 기능 (크롬·엣지만 있다. 없으면 버튼을 숨긴다)
type EyeDropperConstructor = new () => { open: () => Promise<{ sRGBHex: string }> };
function eyeDropper(): EyeDropperConstructor | null {
  return "EyeDropper" in window ? (window as unknown as { EyeDropper: EyeDropperConstructor }).EyeDropper : null;
}

// 맞춤 색 선택: 채도·밝기 사각형, 색상 막대, 16진수, 스포이트. 저장을 눌러야 바뀐다
// 만들기 창·설정 폼 안에서 열리므로 문서 끝에 그린다 (바깥 폼과 섞이면 16진수 칸의 Enter가 바깥 폼을 제출한다)
export function CustomColorDialog({ initial, onSave, onClose }: Props) {
  const [draft, setDraft] = useState(initial);
  const [EyeDropper] = useState(eyeDropper);

  async function pickFromScreen() {
    if (!EyeDropper) return;
    try {
      const result = await new EyeDropper().open();
      setDraft(result.sRGBHex.toLowerCase());
    } catch {
      // Esc로 그만두면 아무것도 바꾸지 않는다
    }
  }

  // 문서 끝에 그려도 React 이벤트는 그린 자리(부모 컴포넌트)로 올라간다
  // 키 이벤트를 여기서 멈춰서, 예를 들어 카테고리 수정 줄의 Esc(수정 취소)가 이 창의 Esc와 함께 실행되지 않게 한다
  return createPortal(
    <div onKeyDown={(event) => event.stopPropagation()}>
      <Modal title="맞춤 색 선택" width="sm" onClose={onClose}>
        <div className="flex flex-col gap-4">
          <p className="text-sm leading-6 text-zinc-600">일정 막대의 바탕과 글자 색은 고른 색에 맞춰 자동으로 정해져요.</p>
          {/* 사각형·막대 모양은 globals.css의 .color-picker */}
          <div className="color-picker">
            <HexColorPicker color={draft} onChange={(color) => setDraft(color.toLowerCase())} />
          </div>
          <div className="flex items-center gap-2.5">
            <span aria-hidden className="block h-9 w-9 shrink-0 rounded-full shadow-[inset_0_0_0_1px_rgba(0,0,0,0.08)]" style={{ backgroundColor: draft }} />
            {/* 서버는 #rrggbb만 받는다. 라이브러리는 #abc 같은 3자리도 맞다고 넘기므로:
                치는 동안에는 6자리일 때만 반영하고(3자리를 바로 늘리면 치는 도중 칸 글자가 바뀐다), 칸을 벗어날 때 3자리면 6자리로 늘려 반영한다 */}
            <HexColorInput
              prefixed
              aria-label="16진수 색"
              color={draft}
              onChange={(color) => {
                if (/^#[0-9a-f]{6}$/i.test(color)) setDraft(color.toLowerCase());
              }}
              onBlur={(event) => {
                const digits = event.target.value.replace(/[^0-9a-f]/gi, "");
                if (digits.length === 3) setDraft(`#${[...digits].map((digit) => digit + digit).join("")}`.toLowerCase());
              }}
              className={`${inputClass} ${borderClass()} w-0 min-w-0 flex-1 font-mono`}
            />
            {EyeDropper && (
              // 창 오른쪽 끝이라 말풍선은 왼쪽에 (아래로 펼치면 창 밖으로 넘쳐 가로 스크롤 막대가 생긴다)
              <IconButton label="화면에서 색 찍기" tooltipSide="left" onClick={() => void pickFromScreen()} className="border border-line-strong">
                <Pipette className="h-4 w-4" aria-hidden />
              </IconButton>
            )}
          </div>
          {/* 미리보기: 달력의 일정 막대와 같은 옅은 바탕 + 진한 글자 */}
          <div className="flex items-center gap-2 text-[13px] text-zinc-600">
            미리보기
            <span className="flex h-7 items-center rounded-md px-2.5 text-xs font-semibold" style={{ backgroundColor: tintOf(draft), color: inkOf(draft) }}>
              팀 회의 오후 2시
            </span>
          </div>
          <div className="flex justify-end gap-2 pt-1">
            <Button type="button" variant="ghost" onClick={onClose}>
              취소
            </Button>
            <Button
              type="button"
              onClick={() => {
                onSave(draft);
                onClose();
              }}
            >
              저장
            </Button>
          </div>
        </div>
      </Modal>
    </div>,
    document.body,
  );
}
