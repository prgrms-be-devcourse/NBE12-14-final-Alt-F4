"use client";

import { format } from "date-fns";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import { GroupPicker, groupNameError, resolveGroupChoice, useEnsureGroup, type GroupChoice } from "@/features/calendar/components/GroupPicker";
import { useGroups } from "@/features/calendar/hooks";
import { errorMessage, fieldError, hasCode } from "@/shared/api/errors";
import { Button, buttonClass } from "@/shared/ui/Button";
import { cardClass } from "@/shared/ui/card";
import { Spinner } from "@/shared/ui/Spinner";
import { borderClass, inputClass } from "@/shared/ui/fields";
import { TextField } from "@/shared/ui/TextField";
import { TimeCombobox } from "@/shared/ui/TimeCombobox";
import { TimezoneCombobox } from "@/shared/ui/TimezoneCombobox";
import { browserTimeZone } from "@/shared/lib/date";
import { useCreateRoom } from "../hooks";

type LocalErrors = { name?: string; endDate?: string; groupName?: string };

// /rooms/new: 이름, 날짜 범위, 매일 시간대, 공통 캘린더를 넣을 내 그룹 (그룹이 없으면 같이 만든다)
export function RoomCreateScreen() {
  const router = useRouter();
  const groups = useGroups();
  const mutation = useCreateRoom();
  const ensureGroup = useEnsureGroup();
  const [today] = useState(() => format(new Date(), "yyyy-MM-dd"));
  const [startDate, setStartDate] = useState(today);
  // 끝 없음: 끝 날짜를 보내지 않는다 (언제 끝날지 모르는 스터디 방처럼 계속 조율)
  const [openEnded, setOpenEnded] = useState(false);
  const [timezone, setTimezone] = useState(browserTimeZone);
  const [dailyStartTime, setDailyStartTime] = useState("09:00");
  const [dailyEndTime, setDailyEndTime] = useState("18:00");
  const [localErrors, setLocalErrors] = useState<LocalErrors>({});
  const [groupChoice, setGroupChoice] = useState<GroupChoice | null>(null);

  async function handleSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!groups.data) return;
    const form = new FormData(event.currentTarget);
    const endDate = String(form.get("endDate") ?? "");
    const request = {
      name: String(form.get("name") ?? "").trim(),
      startDate: String(form.get("startDate") ?? ""),
      ...(!openEnded && { endDate }),
      dailyStartTime: String(form.get("dailyStartTime") ?? ""),
      dailyEndTime: String(form.get("dailyEndTime") ?? ""),
      timezone: String(form.get("timezone") ?? "").trim(),
    };
    const choice = resolveGroupChoice(groupChoice, groups.data);
    const errors: LocalErrors = {
      ...(!request.name && { name: "방 이름을 입력해 주세요." }),
      ...(!openEnded && !endDate && { endDate: "끝 날짜를 고르거나 \"끝 날짜 없음\"을 켜 주세요." }),
      ...(!openEnded && endDate && endDate < request.startDate && { endDate: "끝 날짜는 시작 날짜와 같거나 뒤여야 해요." }),
      groupName: groupNameError(choice),
    };
    setLocalErrors(errors);
    mutation.reset();
    ensureGroup.reset();
    // 칸 검사를 먼저 통과해야 그룹을 만든다 (방 이름이 비었는데 그룹만 생기지 않게)
    if (errors.name || errors.endDate || errors.groupName) return;
    let groupId: number;
    try {
      groupId = await ensureGroup.ensure(choice, setGroupChoice);
    } catch {
      return; // 오류는 ensureGroup.error로 보인다
    }
    // 뒤로 가기를 눌렀을 때 채워진 만들기 화면으로 돌아오지 않게 replace
    mutation.mutate({ ...request, groupId }, { onSuccess: (room) => router.replace(`/rooms/${room.id}`) });
  }

  if (groups.isPending) return <Spinner fullScreen />;
  if (groups.isError) {
    return (
      <main className="flex flex-col items-center gap-3 px-4 py-24 text-center">
        <p className="text-sm text-zinc-600">{errorMessage(groups.error)}</p>
        <Button variant="secondary" onClick={() => void groups.refetch()}>
          다시 시도
        </Button>
      </main>
    );
  }

  // 기간 오류(INVALID_ROOM_PERIOD)는 칸별 오류 없이 code로 온다 → 끝 날짜 칸 아래
  // 방 이름(name) 오류는 방 만들기 응답에서만, 그룹 이름(name) 오류는 그룹 만들기 응답에서만 읽는다
  const periodError = hasCode(mutation.error, "INVALID_ROOM_PERIOD") ? errorMessage(mutation.error) : undefined;
  const nameError = localErrors.name ?? fieldError(mutation.error, "name");
  const endDateError = localErrors.endDate ?? periodError;
  const timezoneError = fieldError(mutation.error, "timezone");
  const groupError = localErrors.groupName ?? fieldError(ensureGroup.error, "name");
  const commonError =
    mutation.isError && !nameError && !endDateError && !timezoneError
      ? errorMessage(mutation.error)
      : ensureGroup.error && !groupError
        ? errorMessage(ensureGroup.error)
        : null;
  const busy = ensureGroup.pending || mutation.isPending;

  return (
    <main className="mx-auto flex w-full max-w-lg flex-col gap-4 px-4 py-8">
      <h1 className="text-[22px] font-semibold">새 조율방 만들기</h1>
      <form noValidate onSubmit={(event) => void handleSubmit(event)} className={`${cardClass} flex flex-col gap-4`}>
        <TextField
          label="방 이름"
          name="name"
          maxLength={100}
          error={nameError}
          onChange={() => setLocalErrors((previous) => ({ ...previous, name: undefined }))}
        />
        <div className="grid grid-cols-2 gap-2">
          <TextField
            label="시작 날짜"
            name="startDate"
            type="date"
            max="9999-12-31"
            value={startDate}
            onChange={(event) => setStartDate(event.target.value)}
          />
          <TextField
            label="끝 날짜 (포함)"
            name="endDate"
            type="date"
            min={startDate}
            max="9999-12-31"
            defaultValue={today}
            disabled={openEnded}
            error={openEnded ? undefined : endDateError}
            onChange={() => setLocalErrors((previous) => ({ ...previous, endDate: undefined }))}
          />
          <label className="col-start-2 -mt-1 flex items-center gap-2 text-[13px] text-zinc-700">
            <input
              type="checkbox"
              checked={openEnded}
              onChange={(event) => {
                setOpenEnded(event.target.checked);
                setLocalErrors((previous) => ({ ...previous, endDate: undefined }));
              }}
              className="h-4 w-4 accent-brand"
            />
            끝 날짜 없음 (계속 조율)
          </label>
          <DailyTimeField label="매일 시작" name="dailyStartTime" value={dailyStartTime} onChange={setDailyStartTime} />
          <DailyTimeField label="매일 끝" name="dailyEndTime" value={dailyEndTime} onChange={setDailyEndTime} />
        </div>
        <p className="text-xs text-muted">끝 시간이 시작보다 이르거나 같으면 다음 날로 넘어가요 (같으면 24시간).</p>
        <TimezoneCombobox label="시간대" name="timezone" value={timezone} onChange={setTimezone} error={timezoneError} />
        <GroupPicker
          label="공통 캘린더를 넣을 내 그룹"
          value={groupChoice}
          error={groupError}
          disabled={busy}
          onChange={(value) => {
            setGroupChoice(value);
            setLocalErrors((previous) => ({ ...previous, groupName: undefined }));
          }}
        />
        {commonError && (
          <p role="alert" className="text-sm text-red-600">
            {commonError}
          </p>
        )}
        <div className="flex justify-end gap-2">
          <Link href="/rooms" className={buttonClass("ghost")}>
            취소
          </Link>
          <Button type="submit" disabled={busy}>
            {busy ? "만드는 중…" : "만들기"}
          </Button>
        </div>
      </form>
    </main>
  );
}

// 라벨 + 시간 고르기 칸 (고른 값은 숨긴 입력으로 폼에 실린다)
function DailyTimeField({ label, name, value, onChange }: { label: string; name: string; value: string; onChange: (value: string) => void }) {
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={name} className="text-[13px] font-medium text-zinc-700">
        {label}
      </label>
      <TimeCombobox id={name} name={name} ariaLabel={label} value={value} onChange={onChange} className={`${inputClass} ${borderClass()} w-full`} />
    </div>
  );
}
