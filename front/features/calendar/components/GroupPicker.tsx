"use client";

import { errorMessage } from "@/shared/api/errors";
import { useIdempotencyKey } from "@/shared/api/idempotency";
import { Button } from "@/shared/ui/Button";
import { Dropdown } from "@/shared/ui/Dropdown";
import { Spinner } from "@/shared/ui/Spinner";
import { TextField } from "@/shared/ui/TextField";
import { useCreateGroup, useGroups } from "../hooks";
import type { CalendarGroup } from "../types";

// 그룹 고르기: 방 만들기, 지정 초대 수락, 초대 링크 참여에서 같이 쓴다
// 그룹은 가입할 때 생기지 않아서 새 회원은 그룹이 없다 → 그때는 이름을 받아 확인을 누를 때 같이 만든다
// <form>·확인 버튼을 갖지 않는다 (쓰는 쪽 폼·창 안에 들어간다)

export type GroupChoice = { kind: "existing"; groupId: string } | { kind: "new"; name: string };

const DEFAULT_GROUP_NAME = "내 캘린더";
const GROUP_NAME_MAX_LENGTH = 100;

// 실제로 쓸 값 (렌더 중에 계산한다. effect로 기본값을 넣지 않는다)
// 고른 그룹이 있으면 그 그룹, 없거나 사라졌으면 첫 그룹, 그룹이 0개면 새 그룹
export function resolveGroupChoice(value: GroupChoice | null, groups: CalendarGroup[]): GroupChoice {
  if (groups.length === 0) return { kind: "new", name: value?.kind === "new" ? value.name : DEFAULT_GROUP_NAME };
  if (value?.kind === "existing" && groups.some((group) => group.id === value.groupId)) return value;
  return { kind: "existing", groupId: groups[0].id };
}

// 새 그룹 이름 검사 (보내기 전). 문제없으면 undefined
export function groupNameError(choice: GroupChoice): string | undefined {
  if (choice.kind !== "new") return undefined;
  return choice.name.trim() ? undefined : "그룹 이름을 입력해 주세요.";
}

// 확인을 누를 때 쓴다: 새 그룹이면 만들고, 만든 즉시 그 그룹으로 바꿔 둔다
// (다음 요청이 실패한 뒤 다시 눌러도 같은 이름 그룹을 또 만들지 않는다. 만든 그룹은 그대로 남는다)
export function useEnsureGroup() {
  const create = useCreateGroup();
  const idempotency = useIdempotencyKey();
  async function ensure(choice: GroupChoice, onChange: (value: GroupChoice) => void): Promise<string> {
    if (choice.kind === "existing") return choice.groupId;
    const name = choice.name.trim();
    const { id } = await create.mutateAsync({ name, idempotencyKey: idempotency.take(name) });
    idempotency.reset();
    onChange({ kind: "existing", groupId: id });
    return id;
  }
  return { ensure, pending: create.isPending, error: create.error, reset: create.reset };
}

type Props = {
  label: string;
  value: GroupChoice | null;
  onChange: (value: GroupChoice) => void;
  error?: string; // 새 그룹 이름 칸 오류
  disabled?: boolean;
};

export function GroupPicker({ label, value, onChange, error, disabled }: Props) {
  const groups = useGroups();

  if (groups.isPending) return <Spinner label="그룹을 불러오는 중" />;
  if (groups.isError) {
    return (
      <div role="alert" className="flex items-center gap-3 text-sm text-red-600">
        {errorMessage(groups.error)}
        <Button variant="secondary" size="sm" onClick={() => void groups.refetch()}>
          다시 시도
        </Button>
      </div>
    );
  }

  const choice = resolveGroupChoice(value, groups.data);
  if (choice.kind === "new") {
    return (
      <TextField
        label={label}
        name="newGroupName"
        value={choice.name}
        maxLength={GROUP_NAME_MAX_LENGTH}
        hint="아직 그룹이 없어요. 이 이름으로 새 그룹을 같이 만들어요."
        error={error}
        disabled={disabled}
        onChange={(event) => onChange({ kind: "new", name: event.target.value })}
      />
    );
  }

  return (
    <Dropdown
      label={label}
      value={choice.groupId}
      disabled={disabled}
      onChange={(groupId) => onChange({ kind: "existing", groupId })}
      options={groups.data.map((group) => ({ value: group.id, label: group.name }))}
    />
  );
}
