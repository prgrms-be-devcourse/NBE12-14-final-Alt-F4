import type { QueryClient } from "@tanstack/react-query";

// 공유 일정·빈 시간은 원본 일정·캘린더·이용 관계로 정해진다. 내가 바꾼 것이 어느 방에 보이는지 화면은 몰라서 모든 방을 무효화한다
// 열려 있는 방 화면만 다시 받고 나머지는 다음에 열 때 받는다
// 일정·캘린더 훅도 부르므로 다른 기능 파일을 import하지 않는다 (room/hooks에 두면 event/hooks와 순환 import가 되어 빌드가 깨진다)
export async function invalidateRoomShares(queryClient: QueryClient): Promise<void> {
  await Promise.all([["room", "shared-events"], ["room", "free-times"]].map(queryKey => queryClient.invalidateQueries({ queryKey })));
}
