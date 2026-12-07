# Live Calendar k6 부하 테스트

REST API와 실시간 통신(캘린더 동기화·채팅 STOMP, 알림 SSE)에 실제 사용자 흐름대로 부하를 준다.
결과는 Prometheus에 모아서 Grafana에서 백엔드 지표와 같은 시간축으로 본다.

- 지금 들어 있는 것
  - PR 1: 실행 골격, REST 흐름 4개(auth·calendar·event·share), smoke·load 프로필
  - PR 2a: 캘린더 동기화 STOMP 흐름(sync)과 smoke 전용 probe
  - PR 2b: 조율방 채팅 STOMP 흐름(chat)과 smoke 전용 probe
  - PR 3: 일정 알림 SSE 흐름(notification)과 smoke 전용 켜고 끄기 확인
  - PR 4a: 모든 흐름을 한 번에 돌리는 combined, stress·spike 프로필
  - PR 4b: Grafana 대시보드 3개, README 정리
  - 기준값 조정: 지연 기준값을 smoke·load(회귀 잡기)와 stress·spike(한계 보기) 두 단계로
  - soak: combined를 load 규모로 45분. 토큰 갱신, SSE 30분 재연결, 서버 지표 비교
  - 운영 smoke: `run.sh --prod`(단독 흐름 smoke, 직접 확인), 운영 Grafana에 가져올 서버 대시보드
  - 운영 load: 팀 합의(2026-12-07)로 운영에 합계 48명 combined load 하나만 허용 (`--prod --flow combined --type load`), 자동 중단
  - 운영 한계: 같은 계획을 8단계로 늘려 384명까지 (`--prod --flow combined --type stress`), 지연 한계를 넘어도 자동 중단
- 남은 것: k6 결과를 운영 Prometheus에 보내기 (EC2 접근 권한이 있어야 한다)

## 목차
- [주의](#주의)
- [구조](#구조)
- [처음 한 번](#처음-한-번)
- [실행](#실행): [흐름별 내용](#흐름별-내용), [통합 (combined)](#통합-combined), [stress·spike](#stressspike), [soak](#soak)
- [결과 보기](#결과-보기): [기준값](#기준값-d5), [Prometheus](#prometheus-httplocalhost19090), [Grafana](#grafana-httplocalhost13000), [대시보드 보는 법](#대시보드-보는-법), [실행끼리 비교하는 법](#실행끼리-비교하는-법)
- [정리](#정리)
- [운영 smoke](#운영-smoke): [운영 Grafana에 대시보드 넣기](#운영-grafana에-대시보드-넣기-한-번), [실행](#운영-smoke-실행)
- [운영 load (48명)](#운영-load-48명)
- [운영 한계 (stress, 48명 → 384명)](#운영-한계-stress-48명--384명)
- [버전과 확장](#버전과-확장) (Prometheus remote write deprecated, OpenTelemetry 대안)
- [로컬 백엔드가 운영과 다른 점](#로컬-백엔드가-운영과-다른-점)
- [같은 Mac의 한계](#같은-mac의-한계)
- [자주 나는 오류](#자주-나는-오류)
- [확인 기록](#확인-기록)

## 주의
- **부하는 로컬 격리 환경에서만 준다.** 운영 서버(EC2 한 대)에 부하를 주면 실제 사용자에게 그대로 간다
  - `run.sh`와 k6 스크립트는 `BASE_URL`이 `http://localhost:18080`·`http://127.0.0.1:18080`이 아니면 멈춘다 (평소 개발 백엔드 8080도 막는다)
  - 예외는 두 가지다. [운영 smoke](#운영-smoke)(단독 흐름 smoke)와 [운영 load](#운영-load-48명)(코드에 고정한 48명 계획 하나, 같은 계획의 [운영 한계](#운영-한계-stress-48명--384명) stress). 둘 다 `--prod`로, 사람이 터미널에서 확인해야 시작한다
- 기존 로컬 환경(8080·3000·3306·9090)과 레포 루트 `docker-compose.yml`·`monitoring/`은 건드리지 않는다
  - 이 폴더는 포트 18080(백엔드)·13307(MySQL)·19090(Prometheus)·13000(Grafana)을 쓴다
  - compose 프로젝트 이름은 `live-calendar-k6`이다
- 테스트 전용 백엔드 API는 없다. 실제 API로 만들고, 탈퇴와 k6 전용 DB 볼륨 삭제로 정리한다
- 운영 Grafana에는 대시보드를 새 폴더로만 넣는다 (기존 것 덮어쓰기 금지). 운영 Prometheus에 붙을 때는 SSH 터널로만 붙는다

## 구조
```
load-test/
  docker-compose.yml     MySQL 8.0.46, Prometheus v3.16.0, Grafana 12.4.16 (버전 고정)
  monitoring/            Prometheus 수집 설정, Grafana 데이터 소스(uid k6prom)·대시보드 3개(provisioning)
                         grafana/prod/: 운영 Grafana에 손으로 가져올 서버 대시보드 (로컬 Grafana는 읽지 않는다)
  config/env.js          BASE_URL, RUN_ID, 비밀번호 등 실행 값
  config/profiles.js     부하 유형별 규모·기준값, 흐름별 사용자 수
  config/user-counts.js  run.sh가 meta에 적을 흐름별 사용자 수를 계산 (요청 없음)
  lib/                   http(요청·태그), auth, data(준비·정리), metrics, summary, stomp(STOMP 클라이언트), sync-probe, chat-probe, notif-probe
  scenarios/             auth, calendar, event, share, sync, chat, notification, cleanup. 각 파일은 prepare(sizes)·run·cleanup(data)을 export한다
  scripts/               build-k6, backend, run, cleanup, reset-db
  bin/ .build/ .run/ results/ .env   커밋하지 않음
```

## 처음 한 번
**아래 명령은 모두 `load-test` 폴더에서 실행한다.** 특히 `docker compose`를 레포 루트에서 치면 루트 `docker-compose.yml`(3306·9090·3000)이 움직인다.
```bash
cd load-test
```

1. `.env`를 만든다. 값은 모두 로컬 전용이다
   ```bash
   cp .env.example .env
   ```
   - `K6_USER_PASSWORD`는 회원가입 규칙을 따른다 (8~64자, 영문·숫자·특수문자 각 1개 이상, 공백 없음)
   - `K6_JWT_SECRET`은 32바이트 이상
2. k6를 빌드한다 (Go 설치 필요 없음, Docker 필요)
   ```bash
   scripts/build-k6.sh
   ```
3. MySQL·Prometheus·Grafana를 띄운다
   ```bash
   docker compose --env-file .env up -d --wait
   ```
4. 백엔드를 띄운다 (Java 25 필요)
   ```bash
   scripts/backend.sh start
   ```
   - 지금 작업 트리가 아니라 `origin/develop`(또는 넘긴 ref)을 `.build/<커밋>`에 따로 풀어서 빌드한다
   - 다른 커밋을 시험하려면 `scripts/backend.sh stop` 뒤 `scripts/backend.sh start <ref>`
   - `status`, `logs`, `stop`도 있다

## 실행
```bash
scripts/run.sh --flow event --type smoke
```
- `--flow`: `auth`, `calendar`, `event`, `share`, `sync`, `chat`, `notification`, `combined`(모두 한 번에, 아래 "통합")
- `--type`: `smoke`(VU 2, 1분), `load`(30초 동안 VU 20까지, 5분 유지, 30초 동안 줄임), `stress`·`spike`(아래 "stress·spike")
- `--only 흐름,흐름`: combined에서 일부 흐름만 돌린다 (디버그용)
- `-e KEY=VALUE`로 덮어쓴다: `VUS`, `DURATION`, `THINK_SEC`(기본 1), `NOTIF_DRAIN_SEC`(정리 전 대기, 기본 5)
  - `BASE_URL`, `RUN_ID`, `TEST_TYPE`은 run.sh가 정하므로 `-e`로 바꿀 수 없다
- 중간에 멈추려면 Ctrl-C를 한 번 누른다. k6가 teardown(탈퇴)과 요약 저장까지 하고 끝난다
- `--no-prom`: Prometheus 없이 돌린다

한 번 실행하면 다음 순서로 돈다.
1. 사전 확인: `bin/k6`, Java 25, Docker, MySQL(13307), 백엔드 health, Prometheus(Grafana는 없으면 경고만), `K6_USER_PASSWORD`, BASE_URL
2. 실행 ID(UUID)를 만들고 `results/{실행 ID}.meta.json`을 먼저 쓴다. 흐름별 사용자 수도 적는다 (프로필 기본값이 나중에 바뀌어도 `cleanup.sh`가 그대로 찾게)
3. k6 setup: 가입 → 로그인 → 그룹 만들기 → (event만) 캘린더 만들기·초대 링크·수락
4. 부하 실행
5. teardown: 사용자마다 다시 로그인해서 탈퇴한다 (401이면 이미 정리됨, 409면 최대 3번 다시)

### 흐름별 내용
| 흐름 | 한 반복 |
|---|---|
| auth | 로그인(`kind:auth`) → `GET /users/me`. 첫 반복만 토큰 없는 요청 401 |
| calendar | 그룹 목록 → 캘린더 만들기 → 상세 → 수정 → 초대 링크(EDITOR) → 다른 사용자 수락 → 알림 끄기 → 삭제 → 404 |
| event | 만들기 → 상세 → 기간 조회(±1일) → 수정 → 같은 version 동시 수정 5개(1개 성공, 4개 409) → 삭제 → 404. 첫 반복만 401·403 |
| share | 캘린더 만들기 → 공개 공유 → 공유 상세(로그인 없이) → 다른 사용자 구독 → 탐색 홈 → 공유·캘린더 삭제 |

- event는 두 명(OWNER·EDITOR)이 캘린더 하나를 같이 쓰고, 관계 없는 사용자 1명이 403을 확인한다
- share는 일정을 쓰지 않는 별도 캘린더에서 한다. 이미지 업로드는 하지 않는다 (실제 S3)

### 캘린더 동기화 (sync)
- VU 하나가 캘린더 하나를 통째로 맡는다: 쓰는 사용자 A1(OWNER)·A2(EDITOR), 받는 사용자 B·C(EDITOR)
  - 네 명 모두 `ws://localhost:18080/ws`에 STOMP로 연결해 `/topic/calendars/{id}`를 구독한다
  - A1·A2가 번갈아 `WRITE_MS`마다 일정을 만들기·수정·삭제한다 (살아 있는 일정 3개를 돌려 가며)
  - B의 첫 연결은 신호를 받을 때마다 `GET /events/{id}`로 다시 불러온다 (프론트와 같은 흐름)
  - 여러 캘린더 동시는 VU 수로 늘린다
- 신호가 HTTP 응답보다 먼저 올 수 있어서, 받은 신호를 시각과 함께 쌓아 두고 쓰기가 끝난 뒤 3초 유예 후 한 번에 대조한다
  - eventId마다 "성공한 쓰기 수 = 받은 신호 수"인지 연결마다 센다 (만들기·수정·삭제 모두 `EVENTS_CHANGED`라 종류로는 못 나눈다)
  - 누락 `sync_missing`, 중복 `sync_dup`, 다른 캘린더·모르는 일정의 신호 `sync_unexpected`
  - 결과를 모르는 쓰기(응답 없음·5xx·대조 때까지 응답 안 옴)는 `sync_writes_unknown`으로 세고 그 일정은 대조에서 뺀다
    - 결과를 모르는 만들기는 eventId를 몰라서, 그때 기록에 없는 일정의 신호는 `sync_signals_unattributed`로 따로 센다 (기준값 없음)
  - 수정이 200이 아니면 그 일정은 version을 모르게 되니 돌림에서 뺀다
  - 연결마다 오류는 한 번만 센다 (`stomp_errors`)
  - 지연 `sync_signal_latency` = 신호 받은 시각 − 쓰기 시작 시각. k번째 신호를 k번째 성공 쓰기와 짝짓는다. `role` 태그(writer·listener)로 나눈다
- 연결을 들고 있는 VU는 `sleep`·동기 `http`를 쓰지 않는다 (`setInterval`, `http.asyncRequest`). `per-vu-iterations` 1번 안에서 시간 루프를 돈다
- 구독을 보낸 뒤 `SUBSCRIBE_SETTLE_MS`(기본 1000) 기다렸다가 쓰기 시작한다. 서버가 RECEIPT를 보내지 않아서다
- 덮어쓰기: `VUS`, `HOLD_SEC`(쓰기 시간), `WRITE_MS`(VU마다 쓰기 간격), `LISTENER_CONN_PER_VU`(B의 연결을 더 연다. 사용자를 늘리지 않고 연결 수만 늘리는 시험)
  - smoke: VU 1(연결 4개), 30초, 2초마다 + probe
  - load: VU 30(연결 120개), 5분, VU마다 3초마다 (전체 약 10건/초)

### probe (sync smoke에서만)
부하 시나리오에는 넣지 않고 한 번만 확인한다 (D7).
- 토큰 없는 CONNECT → STOMP ERROR 프레임 뒤 1002로 닫힘
- Origin: 허용(`http://localhost:3000`) → 연결, 다른 곳 → 핸드셰이크 실패, 없음 → 연결
- 관계 없는 사용자의 구독 → 신호 0개 (서버가 오류 없이 구독만 버린다)
- `/topic/...`으로 직접 SEND → 전달 안 됨
- 하트비트를 선언하고 보내지 않으면 서버가 끊는 시간 기록
- RECEIPT가 오는지 기록 (판정하지 않음)

### 조율방 채팅 (chat)
- VU 하나가 방 하나를 맡는다. 참여자(smoke 3명, load 4명) 모두 STOMP로 `/topic/rooms/{방 코드}`를 구독하고, 돌아가며 `POST /rooms/{방 코드}/messages`로 보낸다
  - setup: 방장이 방을 만들고 초대 링크 하나를 발급, 나머지가 수락. 사용자마다 `GET /users/me`의 `tag`를 받아 둔다
  - 내용 `{실행 ID}|{VU}|{순번}|{보낸 시각 ms}`, `clientMessageId`는 메시지마다 UUID
  - 같은 `clientMessageId`로 다시 보내면 서버가 신호를 다시 보내지 않으므로 다시 보내지 않는다
- 메시지가 HTTP 응답보다 먼저 올 수 있어서(커밋 뒤 요청 스레드에서 보냄), 보내기 전에 기록하고 쌓아 둔 메시지를 마감 + 3초 뒤 `clientMessageId`로 대조한다
  - 누락 `chat_missing`, 중복 `chat_dup`, 보내지 않았거나 실패한 메시지·다른 방 메시지 `chat_unexpected`, 내용·`senderTag` 불일치 `chat_corrupt`
  - 지연 `chat_delivery_latency` = 받은 시각 − 보낸 시각. `role` 태그(보낸 사람 sender·받는 사람 receiver)로 나눈다
  - 결과를 모르는 보내기(응답 없음·5xx·대조 때까지 응답 안 옴)는 `chat_sends_unknown`으로 세고 그 메시지는 대조에서 뺀다
  - `type=CHAT_MESSAGE`만 센다. 다른 방 신호는 `chat_other_signals`(참여가 setup에서 끝나서 부하 중에는 0)
- 덮어쓰기: `VUS`(방 수), `MEMBERS`(방마다 인원), `HOLD_SEC`(보내는 시간), `MSG_MS`(방마다 보내기 간격)
  - smoke: VU 1(3명), 30초, 1초마다 + probe
  - load: VU 20(방 20개 × 4명 = 연결 80개), 5분, 방마다 1초마다 (전체 약 20건/초)
- 결과를 읽을 때
  - 서버는 보낼 때마다 방 줄을 잠가서 같은 방의 채팅은 하나씩 처리한다 → 처리량은 방 수를 늘려야 오른다. 지연에는 HTTP 처리 시간도 들어간다
  - 방 주소로 보낼 때 구독 세션마다 참여자인지 DB에서 다시 확인한다 (메시지 1개 × 세션 N개 = 쿼리 N번). 커넥션 풀(10개)은 `hikaricp_connections_pending`으로 본다

### probe (chat smoke에서만)
별도 방(방장, 나갈 참여자)과 참여하지 않은 사용자로 한 번만 확인한다. "0개"가 당연히 통과하지 않게 같은 메시지를 받는 대조군을 함께 본다.
- 참여하지 않은 사용자의 구독 → 0개 (대조군: 방장·참여자는 받음)
- 재연결 뒤 이력 채우기: 참여자가 연결을 끊은 동안 보낸 3개가 `GET /rooms/{방 코드}/messages`에 모두 있음
- 방을 나간 뒤(`DELETE /rooms/{방 코드}/members/me`) 같은 연결로 0개 (대조군: 나가기 전에는 받음, 나간 뒤에도 방장은 받음)

### 일정 알림 (notification)
- 그룹마다 캘린더 하나: 쓰는 사용자 W(OWNER), 알림 켠 사용자, 끈 사용자. 끈 사용자는 쓰기 전에 `PATCH /calendars/{id}/notification {false}`로 끈다
- 받는 VU(`receive`): 사용자마다 `GET /notifications/stream` SSE 하나를 준비 + 쓰기 + 드레인 동안 연다
  - `sse.open`은 닫힐 때까지 VU를 막는다 (그동안 타이머도 안 돈다). 마감은 `timeout`(`"40s"` 같은 문자열)으로 걸고, 마감은 `error` 핸들러로 온다 → 거기서 `close()`를 한 번만 부른다
  - 판정은 `sse.open`의 반환값(`status`, `error`)을 먼저 본다
    - 연결 실패는 핸들러를 붙이기 전에 끝나서 반환값으로만 알 수 있다
    - 401은 `open` 핸들러가 불리고(열림으로 셈) 본문이 "unknown event" 오류로 `error` 핸들러에도 오지만, 반환값 `status`가 200이 아니라 연결 실패(connect)로 센다
  - 서버는 놓친 알림을 다시 보내지 않는다 → `connected` 이벤트를 쓰기 시작 전에 받아야 하고, 그 뒤 저장된 알림만 대조한다
  - 닫은 뒤 같은 VU가 `GET /notifications`(`kind:verify`)로 이번 실행의 알림을 모아 대조한다
    - 누락 `notif_missing`, 중복 `notif_dup`, 끈 사용자·본인(smoke)·다른 실행 알림 `notif_unexpected{reason}`
    - 닫기 1초(`NOTIF_CLOSE_MARGIN_MS`) 전 이후 저장된 것은 `notif_pending_at_close`로 따로 센다 (누락 아님. 기준값은 0)
    - 대조용 목록을 못 가져오면 `notif_verify_failed`, `createdAt`을 못 읽은 알림은 `notif_unparsed`로 센다 (둘 다 기준값 0)
  - SSE 오류 `sse_errors{reason}`: 연결 실패(connect), 스트림 오류(stream), 쓰기 시작 뒤 연결(late_connect), 마감 전 종료(early_close)
- 쓰는 VU(`write`): 준비 시간 뒤 일정한 속도로 W가 일정 하나를 만들기 → 수정 → 삭제 (그룹마다 `NOTIF_WRITE_EVERY_SEC`초에 3건)
  - 만들기·수정 제목 끝에 `{실행 ID}|{순번}|{보낸 시각}` → 지연 `notif_latency` = SSE 받은 시각 − 보낸 시각
  - 삭제 알림의 제목은 삭제 전 제목이라 지연은 만들기·수정만 잰다. `type`, `phase`(쓰기 시간 앞·뒤 절반) 태그
- 덮어쓰기: `NOTIF_GROUPS`, `NOTIF_ON_PER_GROUP`, `NOTIF_OFF_PER_GROUP`, `NOTIF_WARMUP_SEC`, `NOTIF_HOLD_SEC`, `NOTIF_WRITE_EVERY_SEC`, `NOTIF_RECV_DRAIN_SEC`(SSE 마감 전 드레인, 기본 10), `NOTIF_CLOSE_MARGIN_MS`(닫기 직전 이만큼 안에 저장된 알림은 누락이 아니라 미전달로 셈, 기본 1000)
  - 알림 흐름만 `NOTIF_` 접두어를 쓴다 (combined에서 sync·chat의 `HOLD_SEC` 등과 섞이지 않게)
  - smoke: 그룹 1개(켬 2, 끔 1) + 본인 SSE, 준비 10초, 쓰기 30초 + 켜고 끄기 확인
  - load: 그룹 5개 × (켬 20 + 끔 2) = SSE 110개, 준비 15초, 쓰기 5분, 전체 약 5건/초
- 결과를 읽을 때
  - 아웃박스 워커는 끝나고 2초 쉰 뒤 최대 100건을 하나씩 처리한다 → 지연에 0~2초 대기가 늘 들어간다. 모든 흐름의 일정 쓰기가 한 줄로 들어간다
  - `phase:late` p95가 `early`보다 크게 늘면 아웃박스가 밀리는 것이다
  - 요약의 "저장 / 기대"는 켠 사용자에게 저장된 알림 수와 성공 쓰기 × 켠 사용자 수

### 켜고 끄기 확인 (notification smoke에서만)
REST 단일 VU, 사용자 A(캘린더 둘의 OWNER)와 C(둘 다 EDITOR)로 확인한다.
- A가 cal1에 쓰면 C에게 알림이 온다 → C가 cal1만 끈다 → A가 cal1·cal2에 쓴다
- cal2 알림이 올 때까지 기다린 뒤 cal1 새 알림 0개 (워커가 아웃박스를 id 순서로 하나씩 처리해서 cal2가 왔으면 cal1도 처리가 끝났다)

### 통합 (combined)
모든 흐름을 한 번에 돌려 서로 영향을 본다. 흐름마다 사용자·캘린더·방을 따로 준비하고, probe는 돌리지 않는다.
```bash
scripts/run.sh --flow combined --type load
scripts/run.sh --flow combined --type smoke --only sync,notification
```
- 규모

| 흐름 | smoke | load |
|---|---|---|
| auth·calendar·share | 각 VU 1 | 각 VU 5 |
| event | VU 1 | VU 1 (일정 쓰기를 늘리지 않으려고) |
| sync | 캘린더 1개(연결 4), 9초마다 쓰기 | 캘린더 30개(연결 120), 캘린더마다 9초에 한 번 쓰기 |
| chat | 방 1개 × 3명 | 방 20개 × 4명 |
| notification | 그룹 1개(켬 2, 끔 1) + 본인 SSE | 그룹 5개 × 22명 = SSE 110개 |

  - load: 사용자 약 330명, 연결 약 310개, 일정 쓰기 약 12건/초(event 약 3.6 + sync 약 3.3 + 알림 5)
  - sync 쓰기 간격(단독 3초)을 9초로 늘린 것은 일정 쓰기를 알림 지연 기준값 한도 안에 두려고. `SYNC_WRITE_MS`로 바꾼다
- 알림 지연 기준값(p95 < 3초)은 모든 흐름의 일정 쓰기 합(가장 많을 때)이 초당 12건 이하일 때만 건다. 요약 첫 줄에 계획 값과 걸렸는지가 나온다
  - 추정: sync 캘린더 수 × 1000 / `WRITE_MS` + 알림 그룹 × 3 / `NOTIF_WRITE_EVERY_SEC` + event VU × 4 / (`THINK_SEC` + 0.1)
- 덮어쓰기는 흐름 접두어를 붙인다 (접두어 없는 `VUS`·`HOLD_SEC` 등을 넘기면 멈춘다)
  - `REST_VUS`(auth·calendar·share 각각), `EVENT_VUS`, `REST_DURATION`
  - `SYNC_VUS`, `SYNC_HOLD_SEC`, `SYNC_WRITE_MS`, `SYNC_LISTENER_CONN_PER_VU`
  - `CHAT_VUS`, `CHAT_MEMBERS`, `CHAT_HOLD_SEC`, `CHAT_MSG_MS`
  - `NOTIF_*` (알림 흐름과 같다)
- REST 흐름은 VU 번호로 사용자를 고르는데, combined에서는 VU 번호가 모든 흐름에 섞여 있어 VU 몇 개가 같은 사용자를 함께 쓸 수 있다 (기능은 그대로, 사용자별 부하만 고르지 않다)
- 정리: 모든 흐름 사용자를 합쳐 한 번에 탈퇴시킨다. setup이 중간에 실패하면 앞 흐름 사용자까지 정리한다. meta의 사용자 수도 같은 계획으로 적어서 `cleanup.sh`가 그대로 찾는다

### stress·spike
연결 흐름(sync·chat·SSE)은 단계마다 시나리오를 따로 두고, 시나리오 env로 유지 시간·그룹 시작 번호를 넘긴다. 단독 흐름과 combined 모두 된다.
- stress: load 규모에서 1배 → 2배 → 3배, 단계마다 `STAGE_SEC`초(기본 120)
  - sync·chat은 단계마다 새 캘린더·방을 더 열고, 모두 마지막 단계 끝에 같이 닫는다 (대조 시점이 같다)
  - SSE는 같은 사용자가 연결을 하나씩 더 연다 (서버는 사용자마다 연결 여러 개를 받는다). 늦게 연 연결은 연결된 뒤 저장된 알림만 대조한다
  - REST는 VU를 30초에 걸쳐 단계마다 늘린다. combined의 event와 알림 쓰기는 늘리지 않는다
  - 알림 수신 드레인 30초, 정리 전 대기 30초 (`NOTIF_RECV_DRAIN_SEC`, `NOTIF_DRAIN_SEC`로 바꿀 수 있다)
  - combined: 사용자 약 760명, 연결 최대 약 930개(sync 360 + chat 240 + SSE 330). sync 쓰기가 같이 늘어 일정 쓰기가 최대 약 19건/초라 알림 지연 기준값은 빠진다
- spike: load 규모로 120초 돈 뒤, sync 캘린더 2배분(연결 +240)과 SSE 연결 2배분(+220)을 10초에 걸쳐 열어 `SPIKE_SEC`초(기본 120) 유지하고 닫는다. 그 뒤 120초 더 돈다
  - chat·REST는 늘리지 않는다
  - 시간축으로 지연·연결 오류·회복을 보려고 sync·chat·알림 지연은 받는 순간 기록한다 (누락·중복은 지금처럼 마감 뒤 대조)
- stress·spike에서는 `HOLD_SEC`·`NOTIF_HOLD_SEC`·`DURATION`(combined는 `SYNC_HOLD_SEC` 등)을 받지 않고 `STAGE_SEC`·`SPIKE_SEC`로 시간을 정한다 (넘기면 시작할 때 멈춘다)
- stress의 단계 SSE 연결은 닫는 때를 단계마다 5초씩 엇갈린다 (대조용 조회가 한꺼번에 몰리지 않게). 끈 사용자·본인·"저장 / 기대"의 저장 알림은 기본 연결에서만 센다
- spike 추가 SSE 연결은 쓰기 도중에 닫혀서, 닫기 직전 5초 안에 저장됐는데 못 받은 알림은 대조에서 뺀다 (저장 → 커밋 → SSE 사이에 닫힌 것)
- chat 지연은 보내기 응답(201)이 온 메시지만 기록한다. 응답보다 먼저 받은 메시지는 응답을 기다렸다가 기록한다

### soak
```bash
scripts/backend.sh stop && scripts/backend.sh start   # 처음·끝 지표를 깨끗하게 비교하려고 먼저 다시 시작
scripts/run.sh --flow combined --type soak             # 약 50분 (유지 45분 + 준비·드레인·정리)
```
- combined만 된다. load 규모 그대로 시간만 `SOAK_SEC`초(기본 2700 = 45분)로 늘린다. 단독 흐름은 run.sh가 막는다
  - 시간 덮어쓰기(`REST_DURATION`·`SYNC_HOLD_SEC`·`CHAT_HOLD_SEC`·`NOTIF_HOLD_SEC`)는 받지 않는다 (넘기면 시작할 때 멈춘다)
  - 기준값은 load와 같다 (회귀 단계, 일정 쓰기 약 12건/초라 알림 지연 3초도 걸림) + 토큰 재발급·다시 로그인 실패 0
  - 알림 수신 드레인·정리 전 대기 30초, 정리 제한 시간 20분 (켠 사용자마다 알림이 수천 개라 탈퇴가 무겁다)
- 30분 경계에서 보는 것
  - 액세스 토큰은 30분(+ 서버 시계 오차 60초)이면 만료된다. `lib/token.js`가 만료 시간의 80%(24분) + 0~60초에 갱신한다
    - 사용자를 VU 하나만 쓰는 흐름(sync 캘린더, chat 방, 알림 받는 VU)은 setup에서 받은 리프레시로 `POST /auth/refresh` (회전 확인)
    - 이웃 VU와 사용자를 같이 쓰는 흐름(calendar·share·event, 알림 쓰는 VU)은 VU마다 다시 로그인한다. 같은 리프레시를 30초 넘게 간격을 두고 두 번 쓰면 서버가 그 사용자의 토큰을 모두 폐기한다
    - 쿠키는 직접 넘긴다 (k6 쿠키 저장소는 iteration마다 비워지고, VU 하나가 사용자 여럿을 써서 덮어쓴다)
    - sync·chat은 연결을 들고 있어 비동기로 갱신한다 (동기 http로 30초 넘게 막히면 서버가 하트비트가 끊겼다고 닫는다)
    - 로그인·재발급은 `kind:token`으로 따로 센다 (기준값 없음)
  - STOMP는 CONNECT 때만 토큰을 본다. 처음 연결을 끝까지 유지해서 토큰이 만료된 뒤에도 신호·채팅을 받는지 본다 (채팅 보내기는 REST라 새 토큰)
  - 알림 SSE는 서버가 연결 30분에 닫는다 (오류 없이 끝남). 새 토큰으로 바로 다시 연결하고, 끊긴 틈에 저장된 알림은 서버가 다시 보내지 않으므로 누락이 아니라 "틈에 저장돼 못 받음"으로 따로 센다 (기록만)
    - 대조는 연결 구간마다 한다. 연결 구간 안에 저장된 알림은 모두 받아야 한다
    - 서버가 30분에 닫은 구간은 쓰기 도중에 닫혀서, 닫기 직전 5초 안에 저장된 알림은 전달 중이었을 수 있어 틈으로 센다
    - 닫는 때를 VU마다 0~27초 엇갈린다 (닫은 뒤 대조용 조회가 한꺼번에 몰리지 않게)
- 짧은 확인 (30분을 기다리지 않고 같은 코드 경로를 돈다)
  ```bash
  scripts/run.sh --flow combined --type soak -e SOAK_SEC=300 -e REFRESH_AFTER_SEC=60 -e NOTIF_RECONNECT_SEC=120
  ```
  - `REFRESH_AFTER_SEC`: 이 초마다 갱신, `NOTIF_RECONNECT_SEC`: 이 초마다 SSE를 직접 닫고 다시 연결
  - 직접 닫은 연결은 서버가 다음 전송 때까지 끊긴 것을 몰라서, 닫은 뒤 31초(하트비트 30초 + 1초)까지 저장된 알림은 틈으로 본다
- 서버 지표 비교: 시작 5~10분과 끝나기 직전 5분 (처음 5분은 로그인·JVM 예열·연결 수립이 섞인다). Prometheus에서 시간 범위를 바꿔 가며 본다
  ```promql
  min_over_time(sum(jvm_memory_used_bytes{id="G1 Old Gen"})[5m:15s])   # Old Gen 바닥값
  max_over_time(jvm_threads_live_threads[5m])
  max_over_time(process_files_open_files[5m])
  max_over_time(hikaricp_connections_pending[5m])
  max_over_time(tomcat_connections_current_connections[5m])
  max_over_time(tomcat_threads_busy_threads[5m])
  ```
  - 힙이 새는지는 끝난 뒤 전체 GC로 확인한다: `jcmd "$(cat .run/backend.pid)" GC.run` 다음 `jcmd "$(cat .run/backend.pid)" GC.heap_info`의 used (`jcmd`는 Java 25의 `bin`에 있다)
    - 45분 동안 old 영역 GC가 한 번도 안 돌 수 있어서 `jvm_gc_live_data_size_bytes`(GC 뒤 힙)는 처음 값에서 갱신되지 않을 수 있다. Old Gen 바닥값은 아직 치우지 않은 객체도 포함한다
  - 알림 아웃박스 대기열: `select status, count(*) from notification_outbox group by status` (처음·끝)
  - Hikari는 커넥션을 30분마다 바꾼다 (maxLifetime 기본값). 30분쯤 커넥션 수가 흔들리는 것은 정상
- 실행 중에 도는 예약 작업 (KST): 멱등성 키 정리 매시 10분(24시간 지난 키), 휴지통 정리 13:00, 리프레시 토큰 정리 13:30 → 13:00~13:40은 피하고 매시 10분은 결과를 볼 때 감안

## 결과 보기
- 끝나면 한국어 요약이 나온다: kind별 실패율·p95·p99, 동시 수정 409 code별 수, 정리 결과, 기준값 통과 여부
- `results/{실행 ID}.summary.txt`: 요약
- `results/{실행 ID}.json`: 전체 데이터 (setup 데이터는 액세스 토큰이 있어서 뺀다)
- `results/{실행 ID}.log`: k6 출력
- `results/{실행 ID}.host.csv`: 5초마다 k6·백엔드 %cpu·RSS, 백엔드 열린 파일 수
- k6 종료 코드
  - 0 통과, 99 기준값 넘음 (결과는 유효. 정리 실패와 운영 load 자동 중단도 99로 끝난다. 이때 run.sh가 따로 알리고 `cleanup.sh`를 안내한다)
  - 100 setup 시간 초과, 101 teardown 시간 초과, 105 외부 중단(신호), 107 스크립트 오류(준비 실패 포함)
  - 0·99가 아니면 정리가 안 됐을 수 있으니 `cleanup.sh`를 돌린다

### 기준값 (D5)
- 양수 태그로 거른 값에만 건다
  - 가입·로그인·탈퇴(`kind:setup`)와 auth 흐름 로그인(`kind:auth`)은 비밀번호 해시라 무거워서 뺀다
  - 기대한 401·403·404(`kind:probe`)도 뺀다
  - 결과 대조용 대량 조회(`kind:verify`, 알림 흐름의 `GET /notifications` 등)도 뺀다
  - soak의 토큰 갱신(`kind:token`, 재발급·다시 로그인)도 뺀다
- `http_req_failed{kind:read}`, `{kind:write}` < 1%. 동시 수정의 409는 기대값이라 실패에서 뺀다
- 지연 기준값(p95)은 부하 유형에 따라 두 단계다 (`config/profiles.js`의 `LATENCY_LIMITS`)

| 지표 | smoke·load·soak (회귀 잡기) | stress·spike (한계 보기) |
|---|---|---|
| `http_req_duration{kind:read}` | 200ms | 500ms |
| `http_req_duration{kind:write}` | 300ms | 800ms |
| `sync_signal_latency` | 500ms | 1초 |
| `chat_delivery_latency` | 500ms | 1초 |
| `notif_latency` | 3초 | 3초 |

  - `notif_latency`는 두 단계 모두 일정 쓰기 합이 초당 12건 이하일 때만 건다 (아래 notification)
  - smoke·load는 느려지는 변경을 실패로 잡으려고 조였다. PR 1~4의 load 실행(조용한 Mac) p95 read 17~28ms, write 21~61ms, sync 26~147ms, chat 97~147ms의 최대값 기준으로 read 약 7배, write 약 5배, sync·chat 약 3.4배
  - stress·spike는 사용자가 느끼는 한계(조회 0.5초, 쓰기 0.8초, 실시간 1초)다. 측정: read 26~85ms, write 34~127ms, sync 129~743ms, chat 153~609ms
  - 알림은 아웃박스 워커가 한 번 돌고 2초 쉬어서 p95 2초가 바닥이다 (측정 2.1~2.55초). 그래서 두 단계로 나누지 않는다
  - 처음(D5 초기값)에는 모든 유형이 500·800ms, 실시간 1초였다 (2026-12-04 조정)
- `cleanup_failed` == 0: 정리하지 못한 사용자가 있으면 실패
- soak: `token_refresh_failed` == 0 (토큰 재발급·다시 로그인 실패), 알림 SSE 다시 연결 실패(`sse_errors{reason:reconnect}`)도 `sse_errors`에 들어간다
- sync: `sync_signal_latency` p95 (위 표), `sync_missing`·`sync_dup`·`sync_unexpected`·`stomp_errors` == 0
- chat: `chat_delivery_latency` p95 (위 표), `chat_missing`·`chat_dup`·`chat_unexpected`·`chat_corrupt`·`stomp_errors` == 0
- notification: `notif_missing`·`notif_dup`·`notif_unexpected`·`sse_errors` == 0, `notif_latency` p95 < 3초
  - 대조가 제대로 됐는지: `notif_expected` > 0 (아웃박스가 멈춰 하나도 대조되지 않으면 실패), `notif_pending_at_close`·`notif_verify_failed`·`notif_unparsed` == 0, `http_req_failed{kind:verify}` == 0
  - 지연 기준값은 모든 흐름의 일정 쓰기 합이 초당 12건 이하인 프로필에서만 건다 (넘으면 `phase`로 적체를 본다)
  - 처음에는 20건이었다. combined load(약 18.6건/초)에서 지연이 계속 늘어(앞 절반 p95 6.6초 → 뒤 절반 13.9초) 이 환경의 아웃박스 처리량을 약 15건/초로 보고 12건으로 낮췄다 (2026-12-04)
  - 12건/초는 처리량 경계에 가깝다. Mac에서 다른 앱이 CPU를 많이 쓰면(부하 평균 약 7) combined load에서도 적체로 실패한다 (아래 "기준값 조정" 기록)
- sync·chat·notification 공통: `checks{scenario:probe}` == 100%. probe check가 하나라도 실패하면 실패. probe가 없는 load에서는 표본이 없어 판정하지 않는다
  - chat probe는 중간에 멈추면 실패 check(`probe 끝까지 실행`)를 남긴다 (남은 check가 기록되지 않아 그냥 통과하는 것을 막음)
- 검증 Counter(`stomp_errors`, `stomp_conn_closed`, `sync_missing` 등)는 시작할 때 0을 넣어 Prometheus 시계열을 먼저 만든다
- `>=0` 꼴 기준값은 요약에 하위 지표를 보이려고 둔 것이라 판정에 쓰지 않는다

### Prometheus (http://localhost:19090)
k6는 remote write로 보내고 지연은 native histogram이다 (`K6_FEATURES=native-histograms`, run.sh가 넣는다). 실행끼리는 `testid` 라벨로 나눈다.

```promql
# 쓰기 p95 (30초 창)
histogram_quantile(0.95, sum(rate(k6_http_req_duration_seconds{testid="<실행 ID>", kind="write"}[30s])))
# 초당 요청 수
sum(rate(k6_http_reqs_total{testid="<실행 ID>"}[30s]))
# 동시 수정 409 code별 (누적 값, 아래 참고)
sum by (code) (max_over_time(k6_event_conflict_total{testid="<실행 ID>"}[1h]))
# 열려 있는 STOMP 연결 수 (Graph 탭)
sum(max_over_time(k6_stomp_conn_opened_total{testid="<실행 ID>"}[1h])) - sum(max_over_time(k6_stomp_conn_closed_total{testid="<실행 ID>"}[1h]))
# 동기화 신호 지연 p95 (role별)
histogram_quantile(0.95, sum by (role) (rate(k6_sync_signal_latency_seconds{testid="<실행 ID>"}[30s])))
# 채팅 전달 지연 p95 (role별)
histogram_quantile(0.95, sum by (role) (rate(k6_chat_delivery_latency_seconds{testid="<실행 ID>"}[30s])))
# 알림 지연 p95 (type별)
histogram_quantile(0.95, sum by (type) (rate(k6_notif_latency_seconds{testid="<실행 ID>"}[1m])))
# 열려 있는 SSE 연결 수 (Graph 탭)
sum(max_over_time(k6_sse_conn_opened_total{testid="<실행 ID>"}[1h])) - sum(max_over_time(k6_sse_conn_closed_total{testid="<실행 ID>"}[1h]))
```

- Counter 누적 값은 `max_over_time(...[창])`으로 본다
  - 실행이 끝나면 stale marker로 시계열이 닫혀 "지금" 시점에서는 값이 없다
  - k6는 그 사이 값이 바뀐 Counter만 보내서, 5분 넘게 그대로인 시계열(예: 처음에 연 연결 수)은 중간에 끊긴다
  - 창은 평가 시점에서 그 시계열의 마지막 표본까지 닿아야 한다. 위 `[1h]`는 실행 직후용이라, 시간이 지나면 창을 늘리거나 평가 시점을 실행 끝으로 옮긴다

- k6 지표 이름: `k6_` 접두어
  - Counter는 `_total`: `k6_http_reqs_total`, `k6_event_conflict_total`
  - Rate는 `_rate`: `k6_http_req_failed_rate`, `k6_checks_rate`
  - 시간 Trend는 `_seconds` native histogram: `k6_http_req_duration_seconds`. 라벨 `k6_feature_native_histograms`가 붙는다
- 라벨: `testid`, `flow`, `kind`, `name`, `method`, `status`, `expected_response`, `error_code`, `scenario`, `group`, `check`, 흐름별 `role`·`reason`·`type`·`phase`·`step`·`code`
  - `url`은 빼서 시계열이 늘지 않게 했다
- 흐름별 주요 지표 (전체 목록은 Prometheus에서 `{__name__=~"k6_.*"}`)
  - sync: `k6_stomp_conn_opened_total`·`_closed_total`, `k6_stomp_errors_total`, `k6_sync_signal_latency_seconds`(native histogram), `k6_sync_writes_ok_total`·`_writes_unknown_total`, `k6_sync_signals_expected_total`·`_received_total`, `k6_sync_missing_total`·`_dup_total`·`_unexpected_total`·`_not_subscribed_total`, k6 기본 `k6_ws_sessions_total`·`k6_ws_msgs_received_total`
  - chat: `k6_chat_delivery_latency_seconds`(native histogram), `k6_chat_sends_ok_total`·`_sends_unknown_total`, `k6_chat_messages_expected_total`·`_received_total`, `k6_chat_missing_total`·`_dup_total`·`_unexpected_total`·`_corrupt_total`·`_not_subscribed_total`
  - notification: `k6_notif_latency_seconds`(native histogram), `k6_notif_writes_ok_total`, `k6_notif_expected_total`·`_received_total`·`_stored_total`, `k6_notif_missing_total`·`_dup_total`·`_unexpected_total`·`_pending_at_close_total`·`_verify_failed_total`·`_unparsed_total`, `k6_sse_conn_opened_total`·`_closed_total`, `k6_sse_errors_total`, xk6-sse 기본 `k6_sse_event_total`
- 백엔드 지표: `/actuator/prometheus`를 5초마다 수집한다 (job `live-calendar-k6-backend`)
  - `http_server_requests_seconds_bucket`, `jvm_memory_used_bytes`, `jvm_gc_pause_seconds_*`, `process_cpu_usage`
  - `hikaricp_connections_active`·`_pending`·`_max`(10)
  - `tomcat_threads_busy_threads`·`_config_max_threads`(200), `tomcat_connections_current_connections`·`_config_max_connections`(8192)

### Grafana (http://localhost:13000)
- 익명 Viewer로 볼 수 있다. admin 비밀번호는 `.env`의 `K6_GRAFANA_PASSWORD`
- 데이터 소스 `k6-prometheus`(uid `k6prom`)와 대시보드 3개가 provisioning으로 들어 있다 ("k6 부하 테스트" 폴더)
  - JSON: `monitoring/grafana/provisioning/dashboards/json/`. 화면에서는 저장할 수 없고, 파일을 고치면 10초 안에 반영된다
  - provider(`monitoring/grafana/provisioning/dashboards/k6.yml`)를 처음 넣었거나 바꿨으면 Grafana를 재시작한다 (`load-test` 폴더에서)
  ```bash
  docker compose --env-file .env restart grafana
  ```

### 대시보드 보는 법
- 맨 위 "실행 ID"에서 run.sh가 출력한 실행 ID를 하나 고르고, 시간 범위를 그 실행 시간대로 맞춘다
  - 목록에는 고른 시간 범위 안에 있었던 실행만 나온다. 실행 ID는 무작위라 이름 순서와 실행 순서가 다르다

| 대시보드 | 보는 것 |
|---|---|
| k6 기본 | VU, 요청 수·실패, p95, 요청 이름별 표, check. "흐름"으로 거른다 |
| k6 실시간 (sync·chat·SSE) | 흐름마다 열린 연결, 처리량, 지연 p95, 대조(누락·중복·엉뚱한 것), 오류. 알림 줄에는 받으면 안 되는 알림 수(`reason`별: 끈 사용자, 본인, 다른 실행) |
| k6 서버와 함께 보기 | VU·k6 요청·연결 수 옆에 서버 요청 수·p95, CPU, 힙·논힙, GC, DB 커넥션 풀, Tomcat 스레드·연결 |

- 읽을 때 주의
  - k6 기본의 HTTP 지표는 기준값과 같이 `kind=read|write`만 본다. 요청 이름별 표는 SSE 연결 유지 시간(`kind=sse`)만 빼고 setup·auth·verify·probe도 보인다
  - stat과 요청 이름별 표는 실행 처음부터 시간 범위 끝까지의 누적이다 (k6 요약과 같은 값). 범위 안에 표본이 없는 시계열은 6시간 창으로 채운다
  - 대조 stat은 마감 뒤에 더해져 실행이 끝나야 채워진다
  - 처리량의 "받은 …"은 받는 순간 기록되는 지연 표본 수다 (sync는 성공한 쓰기와 짝지은 신호, chat은 201이 온 메시지, 알림은 켠 사용자의 생성·수정 알림)
  - 서버 지표에는 실행 ID가 없어 시간 범위로만 맞춘다. 다른 실행과 겹치지 않게 한 번에 하나씩 돌린다
  - 서버 p95는 SSE 스트림·`/error`(SSE 비동기 종료, 연결 유지 시간이 p95를 덮음)와 `/ws`(웹소켓 업그레이드)·`/actuator`(지표 수집)를 뺀 값이다
  - 서버 "진행 중 요청"은 서버가 아직 끝내지 않은 요청 수다. 서버 지표가 uri를 몰라 SSE만 따로 셀 수 없다 (대부분 SSE)
- k6 기본은 grafana.com 대시보드 [18030](https://grafana.com/grafana/dashboards/18030) "k6 Prometheus (Native Histograms)" rev 8(2023-10-06)을 바탕으로 고쳤다
  - 원본 레포: [grafana/xk6-output-prometheus-remote](https://github.com/grafana/xk6-output-prometheus-remote) (AGPL-3.0, 보관됨)
  - 고친 것
    - 변수: 데이터 소스 `k6prom` 고정, 실행 ID 하나만 고름, "흐름" 변수 추가·adhoc 필터 삭제, 분위수 기본 0.95
    - 거르기: HTTP 지표는 `kind=read|write`, 요청 표는 `kind!="sse"` (제목 "Requests by URL" → "Requests by name")
    - 계산: `irate` → `rate` (수십 ms 간격으로 붙은 표본을 초당 수백 건으로 읽어 Peak RPS가 약 8배로 나옴), Peak RPS는 최댓값, Transfer Rate는 `avg` → `sum`·초당 바이트, checks·실패율의 `round(…, 0.1)` 삭제 (96%가 100%로 보임)
    - 누적: stat과 요청 표는 즉시 쿼리로 실행 전체를 한 번에 계산, 요청 실패 stat은 실패가 없으면 0 (`or vector(0)`)
    - 원본 오류: "HTTP Latency Stats"의 성공·오류 선을 `http_req_waiting`에서 `http_req_duration`으로
    - 그 밖에: 화면에서 고칠 수 없게(provisioning), 영어 안내 패널 삭제, 문서 링크를 grafana.com/docs로

### 실행끼리 비교하는 법
- 대시보드에서는 실행 ID를 하나씩 바꿔 가며 각 실행 시간대로 본다
  - 실행마다 시간대가 달라 한 화면에 겹쳐 볼 수 없다
- 숫자 비교는 `results/{실행 ID}.summary.txt`(kind별 p95·p99, 대조 결과, 기준값)와 `host.csv`(k6·백엔드 CPU·메모리)로 한다
- Prometheus에서는 위 쿼리의 `testid`만 바꾼다. 보존 기간은 기본 15일이다

## 정리
- **수동 정리**: setup이 도중에 실패하면 teardown이 돌지 않는다. meta 파일로 사용자를 찾아 같은 판정으로 정리한다
  ```bash
  scripts/cleanup.sh <실행 ID>
  ```
- **DB 비우기**: 탈퇴로 지워지지 않는 것은 k6 전용 MySQL 볼륨을 지워서 비운다
  - 남는 것: 회원 줄, 이력·아웃박스, 태그, 멱등성 키 등
  ```bash
  scripts/reset-db.sh
  ```
  - 백엔드 중지 → MySQL 컨테이너·`live-calendar-k6_mysql_data` 볼륨 삭제 → 다시 올림 → 백엔드 재시작(Flyway)
  - Prometheus·Grafana 볼륨은 남는다. `docker compose down -v`는 쓰지 않는다
- 모두 내리기 (`load-test` 폴더에서)
  ```bash
  scripts/backend.sh stop
  ```
  ```bash
  docker compose --env-file .env down
  ```

## 운영 smoke
운영(`https://dev-api.livecalendar.cc`)에는 단독 흐름 smoke를 보낸다. 운영 서버가 작은 부하에 어떻게 반응하는지 보는 용도다. 한계를 찾는 부하(stress·spike·soak)와 단독 흐름 load는 로컬에서만 돌린다. 운영 combined는 [운영 load](#운영-load-48명) 계획(load, stress)만 받는다

### 운영 Grafana에 대시보드 넣기 (한 번)
- 파일: `monitoring/grafana/prod/k6-server-prod.json`
  - 로컬 "k6 서버와 함께 보기"에서 서버 패널만 남겼다. 운영 Prometheus에는 k6 지표가 없어서 k6 줄은 뺐다
  - k6 쪽 결과(사용자 입장 응답 시간·실패·지연)는 로컬 Grafana(13000)와 `results/`에서 본다
  - 데이터 소스와 백엔드 job은 대시보드 위 변수에서 고른다 (운영 수집 설정이 레포 밖이라 이름을 모른다)
- 넣는 법: `https://dev-api.livecalendar.cc/grafana` → Dashboards → New → Import → JSON 파일 올리기
  - 폴더는 "k6 부하 테스트"를 새로 만들어 고른다. 기존 대시보드는 건드리지 않는다
  - Editor 이상 권한이 필요하다
  - Grafana 12.4.16에서만 확인했다. 운영 Grafana가 9.x 이하로 오래됐으면 job 변수 쿼리를 못 읽을 수 있다. 그때는 변수 편집에서 `label_values(jvm_memory_used_bytes, job)`을 다시 넣는다
- 비어 있을 수 있는 패널 (운영 백엔드 설정이 로컬과 달라서)
  - 응답 시간 p95: `http.server.requests` 히스토그램이 기본값으로 꺼져 있다. 같은 패널의 평균·최대 줄로 본다
  - Tomcat 스레드·연결: `server.tomcat.mbeanregistry.enabled`가 꺼져 있으면(기본값) 지표가 없다. 로컬은 `backend.sh`가 켠다
- 다시 만들 때: 로컬 `k6-server.json`을 고친 뒤 같은 변환(k6 줄 빼기, `job`·데이터 소스를 변수로, 평균·최대 줄 추가)을 한다

### 운영 smoke 실행
1. 팀에 미리 알린다: 흐름, 부하량, 시간, 중단 방법(Ctrl-C), 만든 계정은 탈퇴로 정리
   - REST 흐름(auth·calendar·event·share): VU 2, 1분
   - sync는 probe의 하트비트 확인(75초) 때문에 약 2분, chat·notification은 연결 유지 30초 + 준비·정리
2. 로컬 Prometheus·Grafana를 켜 둔다 (k6 결과를 받는다). 끄고 돌리려면 `--no-prom`
3. 사람이 적은 시간에 터미널에서 직접 실행한다 (`load-test` 폴더에서). 흐름은 하나씩, auth부터
   ```bash
   scripts/run.sh --flow auth --type smoke --prod
   ```
   - 호스트 이름(`dev-api.livecalendar.cc`)을 입력해야 시작한다. 입력이 터미널이 아니면 멈춘다 (실수로 스크립트에서 돌리지 않게. pty를 만드는 도구로는 넘길 수 있으니 보안 장치는 아니다)
   - 입력하기 전에는 운영에 요청을 보내지 않는다. 입력한 뒤 `/actuator/health`로 서버가 켜져 있는지 본다 (nginx가 막아 4xx가 와도 켜진 것으로 본다. 5xx·응답 없음이면 멈춘다)
4. 보는 곳: k6 결과는 로컬 Grafana와 `results/`, 서버 쪽은 운영 Grafana의 "k6 부하 테스트 · 서버 (운영)"을 같은 시간대로
5. 끝나면 요약의 정리 결과(`cleanup_failed` 0)를 본다. 남으면 `scripts/cleanup.sh <실행 ID>`
   - meta의 `baseUrl`을 보고 운영에서 정리한다. 이때도 호스트 이름을 입력해야 하고, 단독 흐름 smoke meta(사용자 30명 이하)와 운영 계획 meta(load 48명, stress 279명)만 받는다

- 막는 것
  - `--prod`는 단독 흐름 smoke와 `--flow combined --type load·stress`(운영 계획)만 받는다. 단독 흐름 load·stress, spike·soak, `-e`, `--only`는 거절한다
  - 셸·`.env`의 환경변수(`VUS`, `K6_VUS`, `K6_NO_TEARDOWN` 등)도 규모·정리를 바꿀 수 있어서, 운영이면 k6를 정해 둔 환경변수만 남기고 실행한다 (`_common.sh`의 `k6_run`)
    - k6 설정 파일(`~/Library/Application Support/k6/config.json`)의 `vus`·`noTeardown`도 먹지 않게 빈 설정 파일(`-c`)을 준다
    - readonly로 export된 변수나 export된 셸 함수는 지우지 못한다. 그때는 아래 env.js 검사가 멈추니 새 터미널에서 실행한다
  - k6 스크립트(`config/env.js`)도 운영 주소는 `TEST_TYPE=smoke`가 명시돼 있을 때만 받고, 규모·k6 옵션 값이 `__ENV`에 있으면 멈춘다. 예외로 `combined.js`만 `TEST_TYPE=load·stress` + `PROD_LOAD_PLAN=1`을 받는다 (다른 흐름 스크립트는 운영 계획을 거절한다)
  - 주소는 `_common.sh`의 `PROD_BASE_URL` 하나만 받는다 (readonly)
    - `.env`는 스크립트 맨 앞에서 읽는다. `.env`에 `BASE_URL`·`PROD` 같은 이름이 있어도 인자 처리가 덮어쓰고, 운영 상수를 바꾸려 하면 멈춘다
- 알아 둘 것
  - 응답 시간에 인터넷 왕복이 더해져 로컬 기준값(read p95 200ms 등)을 넘을 수 있다. 넘어도 결과는 유효하다 (종료 코드 99). 운영 load 계획은 한계 단계 기준값(read 500·write 800·실시간 1000ms)을 쓴다
  - share 흐름은 공개 공유(`isPublic`, 태그 `k6`)를 만든다. 실행하는 동안 실제 사용자의 공개 목록에 보일 수 있고, 탈퇴로 지워진다
  - 운영 DB에는 탈퇴한 k6 회원 줄, 이력·아웃박스, 멱등성 키가 남는다 (로컬처럼 볼륨을 지울 수 없다). 이메일이 `k6-…@loadtest.example`이라 구분된다
  - 실시간 흐름(sync·chat·notification)은 운영 nginx를 거친다. 로컬에서 통과하고 운영에서만 실패하면 nginx의 웹소켓 업그레이드·SSE 버퍼링·타임아웃 설정부터 본다
    - sync probe는 운영이면 허용 Origin을 운영 프론트(`https://dev.livecalendar.cc`)로 바꿔 확인한다
    - 하트비트를 멈췄을 때 끊기는 시간은 nginx 읽기 타임아웃이 더 짧으면 그 값으로 나온다
  - k6 결과까지 운영 Grafana 한 화면에서 보려면 운영 Prometheus에 remote write 수신을 켜고 SSH 터널로만 붙어야 한다. EC2 접근 권한이 필요하다

## 운영 load (48명)
팀·배포 담당자 합의(2026-12-07)로 운영에 한 번에 약 50명을 보내 본다. 규모는 코드에 고정한 계획 하나만 쓴다 (`config/env.js`의 `PROD_LOAD_PLAN`)

| 흐름 | 규모 | 사용자 |
|---|---|---|
| auth·calendar·share | 각 VU 3 | 9 |
| event | VU 1 (combined 기본) | 3 |
| sync | 캘린더 3개 × 4명 | 12 |
| chat | 방 3개 × 4명 | 12 |
| notification | 캘린더 1개 (쓰는 1 + 켠 10 + 끈 1) | 12 |
| 합계 | | 48 |

- 일정 쓰기 최대 약 5건/초 (알림 지연 기준값 한도 12건/초 안). 쓰기 구간 5분, 준비·정리까지 약 8~10분
- 계획은 `PROD_LOAD_PLAN=1` 키 하나로 켠다. run.sh가 넣고, 같이 온 규모·시간 덮어쓰기는 거부한다. 계획 사용자 수가 48명이 아니면 멈춘다 (profiles.js 기본값이 바뀐 경우)
- 지연 기준값은 한계 단계(read 500, write 800, sync·chat 1000ms), 알림 3초 그대로
- 자동 중단 (`abortOnFail`): 조회·쓰기 누적 실패율 5% 이상, STOMP 연결 오류 10건 이상. 첫 판정은 k6 시작(준비 포함)부터 60초 뒤이고, 그 뒤 약 2초마다 시작부터 누적한 값으로 판정해 한 번만 넘어도 멈춘다
  - 멈춰도 teardown(탈퇴 정리)과 요약은 돈다 (k6 v2.3.0 확인, 종료 코드 99)
  - SSE 오류는 연결이 끝날 때 한꺼번에 세어져 중단 기준에 넣지 않는다. 실행 전 notification smoke로 확인한다
  - 멈추면 run.sh가 `scripts/cleanup.sh <실행 ID>`를 안내한다. 이미 정리된 계정은 건너뛴다

### 실행 전 확인
1. 운영 nginx의 알림 SSE 설정이 `/v1/notifications/stream`에도 있고, 운영 notification smoke가 통과했다
2. 운영 앞단 Cloudflare가 이 IP를 막지 않는다 (배포 담당자에게 요청 수 제한 규칙·Bot Fight Mode 확인). 시작할 때 가입·로그인이 흐름마다 동시에 최대 12건씩 나간다
3. 팀에 시간(약 10분)을 알렸고, 그 시간에 시연·다른 테스트가 없다
4. 운영 Grafana "k6 부하 테스트 · 서버 (운영)"을 열어 둔다 (CPU·메모리·DB 연결)

### 실행
```bash
# 로컬 예행연습 (같은 계획을 로컬 백엔드에, 예행연습이라 운영에는 보내지 않는다)
scripts/run.sh --flow combined --type load --prod-plan
# 운영 (호스트 이름을 직접 입력해야 시작한다)
scripts/run.sh --flow combined --type load --prod
```
- `--prod-plan`·`--prod`에는 `-e`·`--only`를 쓸 수 없다. 둘 다 셸·`.env`의 환경변수와 k6 설정 파일을 비우고 돌린다 (운영 계획과 같게)
- combined가 진입 스크립트일 때만 운영 load를 받는다: `combined.js`가 맨 먼저 `_combined-entry.js`를 import해 표시한다 (흐름 모듈이 import될 때 `assertEnv()`를 부르므로). 흐름 모듈 import를 그보다 위에 두면 운영 load·예행연습이 막힌다
- 이상하면 언제든 Ctrl-C (정리까지 기다린다). 남은 계정은 `scripts/cleanup.sh <실행 ID>`
- 결과 분석: 요약의 kind별 p95·실패율, 동기화·채팅 누락·지연, 알림 지연 앞·뒤 절반(phase. 뒤가 크게 늘면 아웃박스 적체), 운영 Grafana의 서버 지표

## 운영 한계 (stress, 48명 → 384명)
팀 합의(2026-12-07)로 운영 서버가 몇 명까지 버티는지 본다. 같은 계획(`PROD_LOAD_PLAN=1`)을 `--type stress`로 돌린다. 단계 수·시간은 `config/env.js`의 `PROD_STRESS`에 고정한다

- 위 48명 규모를 단계마다 1배씩 더한다: 48 → 96 → 144 → … → 384명 (8단계, 단계마다 60초, 연결은 마지막 단계 끝까지 유지)
  - REST(auth·calendar·share)는 VU를 3 → 24로 늘린다. event는 쓰기를 늘리지 않으려고 VU 1 그대로 (combined stress 기본)
  - sync·chat은 단계마다 새 캘린더·방 3개씩, 알림은 같은 사용자가 SSE를 단계마다 하나씩 더 연다
  - 준비하는 계정은 마지막 단계 기준 279명 (`PROD_STRESS_USERS`). 계정 수가 다르면 시작 전에 멈춘다
- 자동 중단: 운영 load의 실패율 5%·STOMP 오류 10건에 더해, 지연 p95가 한계 단계(조회 500, 쓰기 800, 동기화·채팅 1000ms)를 넘으면 멈춘다
  - 누적 p95라 조금 늦게 반응하지만, 단계마다 요청이 늘어 넘은 단계 안에서 멈춘다. 멈춘 시각으로 몇 단계에서 넘었는지 본다
- 요약은 전체 누적이라 단계별 값은 로컬 Prometheus(시간대별)로 본다. 그래서 `--no-prom`을 받지 않는다 (실행 전 `docker start`로 k6 컨테이너를 켠다)
- 준비·정리 포함 약 15분. 실행 전 확인은 운영 load와 같고, 배포 담당이 서버 CPU·메모리·DB를 같이 본다

```bash
# 로컬 예행연습
scripts/run.sh --flow combined --type stress --prod-plan
# 운영
scripts/run.sh --flow combined --type stress --prod
```

## 버전과 확장
- k6 **v2.3.0** + xk6-sse **v0.2.0**을 `grafana/xk6:1.5.1` Docker 이미지로 빌드한다 (`scripts/build-k6.sh`)
  - xk6-sse: https://github.com/phymbert/xk6-sse, 태그 v0.2.0 = 커밋 `6f12f6a6cd8cd7e0f6d1797dc31880ad89561284`
    - Grafana가 감사하지 않은 커뮤니티 확장이다
    - 빌드한 모듈 캐시의 Origin 해시로 커밋을 확인했다
  - k6 v2.4.0은 쓰지 않는다. xk6-sse와 맞지 않는다 (xk6-sse issue #90 `Object has no member 'on'`)
  - 실행할 때 `K6_AUTO_EXTENSION_RESOLUTION=false` (스크립트가 넣는다)
- `experimental-prometheus-rw` 출력은 k6 v2.4.0에서 deprecated(v3에서 제거)다
  - v2.3.0에서는 그대로 쓴다
  - 나중에 옮길 곳은 OpenTelemetry 출력(`-o opentelemetry`)이다
- 원격 jslib(jslib.k6.io)은 import하지 않는다 (실행 중 코드 내려받기)

## 로컬 백엔드가 운영과 다른 점
- `SPRING_PROFILES_ACTIVE=local`이고, DB는 13307 k6 전용 MySQL이다
- 명령줄 인자 (환경변수로는 대소문자 때문에 먹지 않는다)
  - `--logging.level.org.hibernate.SQL=info`: 로컬 프로필이 모든 SQL을 debug로 찍는 것을 끈다
  - `--management.metrics.distribution.percentiles-histogram.http.server.requests=true`: 서버 p95용 버킷
  - `--server.tomcat.mbeanregistry.enabled=true`: Tomcat 스레드 지표
- 가짜 AWS 자격증명(`k6-dummy`), `AWS_PROFILE` 해제, 설정 파일 `/dev/null`
  - S3 설정이 기본 자격증명 체인을 써서, 막지 않으면 이 Mac의 실제 자격증명으로 버킷에 붙는다
- 기본 한도: Hikari 커넥션 10개, Tomcat 스레드 200, 최대 연결 8192 (설정 없음)
  - 결과를 해석할 때 적는다

## 같은 Mac의 한계
- k6와 백엔드·MySQL이 CPU·메모리를 나눠 쓴다. 절대값보다 실행끼리 비교하는 데 쓴다
- `host.csv`에서 k6 %cpu ÷ 코어 수가 80%를 넘으면 결과를 믿지 않는다 (run.sh가 끝에 알려 준다)
- 임시 포트 약 16,000개, 파일 수 한도가 있다. 실행 전에 `ulimit -n`, `launchctl limit maxfiles`를 출력한다
- 사용자는 1,000명 이하로 둔다. setup 데이터가 VU마다 복사된다
- 화상 회의 같은 다른 앱이 CPU를 많이 쓰면 알림 아웃박스가 밀린다. `uptime` 부하 평균을 같이 적고, 알림 지연을 비교할 때는 비슷한 상태끼리 본다

## 자주 나는 오류
| 증상 | 원인·대응 |
|---|---|
| `load-test/.env가 없습니다` | `.env.example`을 복사해 채운다 |
| `백엔드가 응답하지 않습니다` | `scripts/backend.sh start`. 실패하면 `.run/backend.log` |
| `Java 25가 필요합니다` | `brew install --cask temurin@25` |
| `18080 포트를 다른 프로세스가 쓰고 있습니다` | `lsof -nP -iTCP:18080 -sTCP:LISTEN`으로 확인 |
| setup에서 `가입 실패 … 409 DUPLICATE_EMAIL` | 같은 실행 ID를 다시 쓴 경우. run.sh로 실행하면 매번 새 ID |
| 종료 코드 105 또는 setup 오류 | `scripts/cleanup.sh <실행 ID>` |
| `RUN_ID가 없습니다` | `bin/k6 run`을 직접 부르지 말고 `scripts/run.sh`로 실행한다 |
| `BASE_URL은 http://localhost:18080 … 만 허용합니다` | 셸에 다른 `BASE_URL`이 남아 있다. `unset BASE_URL` |
| `combined에는 흐름 접두어를 붙인 덮어쓰기를 씁니다` | combined에 `-e VUS=…` 같은 단독 흐름 이름을 넘겼다. `SYNC_VUS`처럼 접두어를 붙인다 |
| `backend.sh status`가 "실행 중이 아님"인데 18080이 쓰이고 있다 | 다른 방법으로 띄운 백엔드다. PID 파일은 `.build`의 jar를 실행하는 프로세스만 우리 것으로 본다 |
| Grafana에 "k6 부하 테스트" 폴더가 없다 | provider를 넣은 뒤 재시작하지 않았다. `docker compose --env-file .env restart grafana` |
| 대시보드 패널이 비어 있다 (No data) | 실행 ID를 고르지 않았거나 시간 범위가 그 실행 시간대가 아니다. 대조 stat은 실행이 끝난 뒤 채워진다 |

## 확인 기록

### smoke에서 확인한 것 (PR 1, 2026-12-04, develop `764d027`)
- 4개 흐름 smoke(20초): check 100%, 실패 0%, 정리 실패 0
- event load(VU 20, 30초 유지): 약 127 요청/초
  - 쓰기 p95 37ms, 조회 p95 17ms
  - 동시 수정 5개 묶음은 매번 성공 1개, 나머지 409는 모두 `EVENT_VERSION_CONFLICT`
- Prometheus에 k6 지표가 remote write로 들어오고, `k6_http_req_duration_seconds`가 native histogram으로 저장된다
  - `histogram_quantile` p95가 k6 요약과 맞는다
- `cleanup.sh`를 이미 정리된 실행에 다시 돌리면 "이미 정리됨"으로 끝난다

### smoke에서 확인한 것 (PR 2a, 2026-12-04, develop `764d027`)
- sync smoke: 성공 쓰기 14 × 연결 4 = 신호 56개 모두 받음, 누락·중복 0, 지연 p95 25ms
- sync load(VU 30, 연결 120개, 40초): 성공 쓰기 390, 신호 1,560개 모두 받음, 지연 p95 61ms, 쓰기 p95 60ms
- 연결만 늘리기(VU 3 × B 연결 20개 더, 72연결): 신호 432개 모두 받음
- probe
  - 토큰 없는 CONNECT: ERROR 프레임 `message:토큰이 없습니다.` 뒤 1002로 닫힘. k6는 이때 `error` 이벤트(`websocket: close 1002`)도 낸다
  - 다른 Origin: `websocket: bad handshake` (업그레이드 거부), 허용 Origin·Origin 없음: 연결됨
  - 관계 없는 사용자의 구독: 신호 0개. `/topic` 직접 SEND: 전달 안 됨
  - **SUBSCRIBE RECEIPT: 허용된 구독·거부된 구독 모두 안 옴** (Spring 단순 브로커) → 구독 뒤 1초 기다리는 방식
  - 하트비트(10초)를 선언하고 안 보내면 약 30초 뒤 서버가 닫음
  - 서버가 보낸 바이너리 프레임: 0
  - `occurredAt` 형식: `2026-12-04T03:40:59.949128Z` (마이크로초 6자리) → 소수점 아래 3자리로 잘라 읽는다
- 내가 연결을 닫을 때도 k6가 `error` 이벤트를 내서, 직접 닫은 연결의 오류는 세지 않는다

### smoke에서 확인한 것 (PR 2b, 2026-12-04, develop `764d027`)
- chat smoke: 성공 보내기 29 × 연결 3 = 메시지 87개 모두 받음, 누락·중복·불일치 0, 지연 p95 44ms
- chat load(VU 20, 방 20개 × 4명 = 연결 80개, 40초): 성공 보내기 780, 메시지 3,120개 모두 받음, 지연 p95 97ms, 보내기 p95 45ms
  - DB 커넥션 대기(`hikaricp_connections_pending`) 최대 0, 사용 중 최대 5
- probe
  - 참여하지 않은 사용자의 구독: 0개 (같은 메시지를 방장·참여자는 받음)
  - 재연결 뒤 이력: 끊긴 동안 보낸 3개 모두 있음 (이력은 최신순, 채팅만 저장)
  - 나가기 204 뒤 같은 연결로 0개. 서버가 구독을 끊지 않고 메시지마다 참여자인지 확인해 거른다. 나가면 방장 쪽에 `MEMBERS_CHANGED`가 온다
- 정리: 방장·참여자를 함께 탈퇴시켜도 실패 0 (방장 탈퇴 = 방 삭제)

### smoke에서 확인한 것 (PR 3, 2026-12-04, develop `764d027` 백엔드)
- notification smoke: 성공 쓰기 33, 저장 66 = 기대 66, SSE로 66개 모두 받음, 누락·중복 0, 끈 사용자·본인 수신 0, 지연 p95 1.9초
- notification load(그룹 5개, SSE 110개, 쓰기 60초, 약 5건/초): 저장 6,000 = 기대 6,000, 모두 받음, 지연 p95 2.2초 (앞 절반 2.3초, 뒤 절반 2.2초 → 적체 없음)
  - DB 커넥션 대기 최대 0, Tomcat 바쁜 스레드 최대 6
  - 받는 VU 110개가 동시에 닫혀 대조용 `GET /notifications`가 한꺼번에 몰리면 p95 약 0.6초 → `kind:verify`로 조회 기준값에서 뺐다
- 켜고 끄기 확인: 켬 → 약 1.7초 뒤 도착, cal1만 끈 뒤 cal2는 약 2.1초 뒤 도착, cal1 새 알림 0개
- xk6-sse v0.2.0
  - 이벤트 필드 `id`, `name`, `data`, `comment` (SSE `id` = 알림 id를 check로 확인). 하트비트는 이름이 빈 주석 이벤트로 온다 (확장 소스 기준)
  - `sse.open` 반환값 `status`(200), `error`(정상이면 빈 문자열)
  - `timeout` 마감은 `error` 핸들러로 오고, 거기서 `close()`를 부르면 `open`이 끝난다
- 알림 목록 `GET /notifications`: `content`, `last` 등 Page JSON. `createdAt`은 마이크로초 6자리라 소수점 3자리로 잘라 읽는다

### PR 4 결과 (2026-12-04, develop `764d027` 백엔드)
- 단독 흐름 smoke 7개 회귀 통과 (지연을 받는 순간 기록하도록 바꾼 뒤에도 sync p95 31ms, chat 26ms, 알림 2.0초)
- combined smoke: 7개 흐름 모두 누락·중복 0, 사용자 20명 정리
- combined load (유지 60초)
  - 처음(sync 3초마다 쓰기, 일정 쓰기 약 18.6건/초): 알림 지연 p95 13.6초 (앞 절반 6.6초 → 뒤 절반 13.9초), 대조 시점에 저장 5,880 / 기대 6,060 → 아웃박스 적체
    - 같은 동안 DB 커넥션 대기 최대 2 → 커넥션 풀이 아니라 워커 하나가 순서대로 처리하는 속도가 한계로 보인다 (추정, 서버에 아웃박스 지표가 없음)
    - 지연이 늘어나는 속도로 계산한 처리량은 약 15건/초 → 알림 지연 기준값 한도를 20건에서 12건으로 낮추고 combined sync를 9초마다 쓰기로 바꿨다
  - 바꾼 뒤(약 12.0건/초): 기준값 모두 통과. 알림 6,060개 모두 받음, 지연 p95 2.1초 (앞·뒤 절반 2.1초), sync 720/720, chat 4,720/4,720
- combined stress (`STAGE_SEC=60`, sync 3초마다 쓰기일 때): 연결 최대 sync 360 + chat 240 + SSE 330, 오류 0
  - sync·chat·알림 누락·중복 0, sync 지연 p95 743ms, chat 609ms. 알림 지연은 적체로 p95 87초 (기준값 빠짐)
  - 대조용 `GET /notifications`(`kind:verify`) p95 약 3초
- combined spike (`SPIKE_SEC=60`)
  - 처음(sync 3초마다 쓰기): 급증 뒤에도 sync p95 178ms, chat 194ms, 연결 오류 0. 알림 적체(p95 118초) 속에 쓰기 도중 닫힌 급증 연결에서 미전달 41건 → `notif_pending_at_close` 실패
  - 급증 연결은 닫기 직전 5초 안에 저장된 알림을 대조에서 빼도록 고친 뒤(sync 9초마다 쓰기, 급증 때 약 18.6건/초): 기준값 모두 통과. sync 5,400/5,400 p95 129ms, chat 23,920/23,920 p95 153ms, 알림 대조 34,571개 모두 받음, 미전달 0
  - 급증 동안 sync 쓰기도 3배라 아웃박스 적체가 남는다 (알림 지연 p95 50초, 앞 절반 25초 → 뒤 절반 53초, 대조 시점 저장 25,600 / 기대 30,000)
- notification 단독 stress (`STAGE_SEC=60`, SSE 110 → 330): 저장 18,060 = 기대 18,060, 대조 36,457 모두 받음, 지연 p95 2.2초 → SSE 연결 수만 늘리면 적체가 없다 (적체는 일정 쓰기 속도 탓)
- 같은 Mac 한계 (§13): 실행 중 최대값

| 실행 | Tomcat 연결 (한도 8,192) | 바쁜 스레드 (한도 200) | DB 커넥션 대기 (풀 10) | 백엔드 열린 파일 (한도 1,048,576) |
|---|---|---|---|---|
| combined load (처음) | 423 | 12 | 2 | 447 |
| combined stress | 1,158 | 87 | 80 | 1,182 |
| combined spike | 934 | 105 | 98 | 958 |

  - stress·spike에서 DB 커넥션 풀(10개)이 포화된다. Tomcat 연결·열린 파일은 한도까지 여유가 크다
  - k6 메모리 최대 약 2.0GB(stress), k6 CPU는 코어 수 대비 80% 아래

### PR 4b 대시보드 (2026-12-04, develop `764d027` 백엔드)
- 대시보드 3개가 provisioning으로 들어가고, combined smoke와 PR 4의 combined spike(`3c135c0d…`)로 모든 패널 쿼리를 Grafana에서 실행해 값을 확인했다
  - 실행 전체 범위와 실행 뒤쪽 2분·3.5분으로 좁힌 범위 모두에서 대조 값과 연결 수가 맞다
  - 비는 것은 실패·드롭이 있을 때만 생기는 시계열뿐 (요청 오류 선, dropped iterations)
  - 대조: smoke sync 12/12, chat 87/87, 알림 66/66, spike sync 5,400/5,400, chat 23,920/23,920, 알림 34,571/34,571
  - k6 기본: HTTP requests 34,674 (read 8,694 + write 25,980), 요청 p95 32.6ms, Peak RPS 125/초 = 요약과 같음
- 열린 연결 수를 `sum(opened) - sum(closed)`로 그리면 spike 끝에 -120까지 내려갔다
  - k6가 값이 바뀐 Counter만 보내서 처음에 연 연결 수 시계열이 5분 뒤 끊긴다 → 고정 창 `max_over_time(...[6h])`로 바꿈 (시간 범위 창으로 두면 범위를 좁혔을 때 다시 음수)
- 18030 원본의 `irate`로는 Peak RPS가 1,030/초로 나왔다 (`rate`로는 125/초). k6 표본이 수십 ms 간격으로 붙어 들어오는 때가 있다
- 서버 `http_server_requests_active_seconds`는 `uri`가 `UNKNOWN` 하나라 SSE만 따로 셀 수 없다

### 기준값 조정 (2026-12-04, develop `764d027` 백엔드)
- k6 inspect: smoke·load는 read 200ms, write 300ms, sync·chat 500ms, stress·spike는 500·800ms, 1초 (시나리오 8개 × 유형 4개). 알림 3초와 combined stress·spike에서 알림 지연이 빠지는 것은 그대로
- 단독 smoke 7개 모두 통과
  - read p95 4.9~34.7ms, write 19.3~85.3ms, sync 신호 97ms, chat 전달 107ms, 알림 2.0초
  - sync·chat은 PR 4 때 smoke(12~45ms)보다 2~4배 높다. 아래 combined load와 같은 Mac 부하 속에서 돌렸다
- combined load (유지 60초, 일정 쓰기 약 12.0건/초) 2회: 바꾼 기준값 4개는 모두 통과, 알림 지연(3초, 바꾸지 않음)은 2회 모두 실패
  - read 13.6~26.7ms, write 29.1~46.8ms, sync 216~273ms, chat 147~260ms
  - 알림 지연 p95 9.1초(앞 절반 7.7초 → 뒤 절반 9.2초), 5.1초(3.5초 → 5.4초). 누락·중복 0, 기대한 알림 모두 받음 (6,060개, 6,000개)
  - 이때 Mac에서 화상 회의 앱이 돌아 `uptime` 부하 평균 약 6.5~7.2(코어 10개, 실행 때 직접 본 값으로 결과 파일에는 없음)
  - DB 커넥션 대기 최대(Prometheus): 1회차 10(풀 포화), 2회차 0 → 커넥션 대기가 없던 2회차도 실패
  - PR 4 때 같은 설정은 알림 p95 2.1초로 통과 → 아웃박스 처리량(약 15건/초 추정)이 Mac 부하로 12건/초 아래로 떨어진 것으로 본다 (추정, 서버에 아웃박스 지표가 없음)
  - sync·chat도 PR 4 때(최대 147ms)보다 높지만 500ms 안이다

### soak (2026-12-04, develop `441a2f7` 백엔드)
- `764d027` 뒤 develop 변경은 Swagger 설정·JaCoCo뿐 (런타임 동작 같음)
- 회귀: 단독 smoke 7개, combined smoke 모두 통과. soak가 아니면 토큰 줄이 나오지 않고 setup 토큰을 그대로 쓴다
- combined load (기본 유지 5분, 화상 회의 앱 끈 뒤): 기준값 모두 통과. 알림 30,060개 모두 받음, 지연 p95 2.1초 (앞·뒤 절반 2.1초) → 기준값 조정 때 실패는 Mac 부하 탓으로 본 것과 맞다
- 짧은 soak (`SOAK_SEC=300 REFRESH_AFTER_SEC=60 NOTIF_RECONNECT_SEC=120`): 기준값 모두 통과
  - 토큰 재발급 1,130, 다시 로그인 145, 실패 0. SSE 직접 닫고 다시 연결 264, 다시 연결 실패 0, 누락 0
- 독립 검토 반영 뒤(soak 알림 지연 앞·뒤 절반, 서버 30분 구간 끝 5초, 중복 세기 범위, 재연결 대기, `SOAK_SEC` 검사) notification·combined smoke와 짧은 soak 다시 통과
  - 짧은 soak 앞 절반 p95 2.03초, 뒤 절반 2.12초 (이제 유지 시간 기준으로 나뉨). 틈에 저장돼 못 받음 3 (직접 닫은 뒤 31초 안, 기록만)
- soak 45분 (`5bd16cc2…`, 18:39~19:27 KST, 시작 때 부하 평균 약 13 → 실행 중 약 6): 기준값 모두 통과
  - 요청 346,698 (121.9/초), read p95 19.3ms, write 27.1ms, sync 신호 84ms, chat 전달 92ms, 알림 2.1초 (앞 절반 2.10초, 뒤 절반 2.09초 → 적체 없음)
    - 이 실행 때는 받는 VU가 soak 유지 시간을 300초로 잘못 알아 요약의 앞·뒤 절반이 첫 150초 / 나머지로 나뉘었다 (고침). 위 값은 Prometheus `histogram_quantile(0.95, sum(increase(k6_notif_latency_seconds{testid=…}[1350s])))`로 다시 계산한 것. 5분 창으로 봐도 45분 내내 2.08~2.11초
  - sync 35,880/35,880, chat 215,760/215,760, 알림 저장 270,000 = 기대 270,000, 대조 269,888 모두 받음. 누락·중복 0
  - 토큰: 재발급 310(sync 120 + chat 80 + 알림 받는 사용자 110, 사용자마다 24분쯤 한 번), 다시 로그인 31, 실패 0
  - STOMP 200개는 처음 연결을 45분 유지 (토큰 만료 뒤에도 신호·채팅 받음), 오류 0
  - SSE는 30분에 서버가 110개 모두 닫았고 바로 다시 연결 (다시 연결 실패 0, 틈에 저장돼 못 받음 0)
    - 같은 때 연결해서 110개가 19:09:30~19:10:00 30초 안에 몰려 다시 연결했다. 운영 사용자는 연결 시각이 흩어져 있어 덜 몰린다
  - 정리 333명 완료, 남은 사용자 0. 실행 전체 약 48분
- 서버 지표: 시작 5~10분 대 끝나기 직전 5분 (5분 창 최대)

| 지표 | 5~10분 | 마지막 5분 |
|---|---|---|
| 스레드 | 183 | 187 |
| 백엔드 열린 파일 | 424 | 423 |
| Tomcat 연결 | 400 | 399 |
| Tomcat 바쁜 스레드 | 21 | 14 |
| DB 커넥션 대기 | 16 | 3 |
| G1 Old Gen 사용량 (5분 창 최소) | 163MB | 179MB |
| 백엔드 RSS (host.csv) | 830MB(처음) | 850MB(끝) |

  - 실행 중에는 minor GC(618회)만 돌고 old 영역 GC가 없어서 `jvm_gc_live_data_size_bytes`는 163MB에서 갱신되지 않았다 → 끝난 뒤 `jcmd <백엔드 pid> GC.run`으로 전체 GC를 돌리니 힙 148MB → 45분 동안 힙이 새지 않았다
  - DB 커넥션 대기는 1분 단위로 보면 대부분 0이고 잠깐 튄다: 18:49 16 (원인 못 찾음, 백엔드 경고 없음), 19:09 11 (SSE 110개 다시 연결 + 19:10 멱등성 키 정리와 겹침). 1분 안에 0으로 돌아옴
  - 알림 아웃박스: 실행 전 COMPLETED 40,961 → 실행 뒤 73,675 (PENDING 0). 45분에 약 3.3만 행이 늘고 지우는 작업이 없다 (`event_histories`도 같이 73,675) → 팀 공지 후보
  - k6 메모리 최대 2.4GB, k6 CPU는 코어 수 대비 80% 아래
- 백엔드 로그: 경고는 일정 삭제가 겹칠 때 나는 `Row changed or deleted by another request` 17건뿐 (이전 실행에도 있던 것)
- 같이 고친 것: k6 STOMP DISCONNECT 프레임이 헤더 없을 때 빈 줄이 하나 더 들어가 서버가 `DISCONNECT shouldn't have a payload`로 거절했다 (그 전까지 백엔드 로그에 5,638건). 고친 뒤 0건

### 운영 smoke 준비 (2026-12-04, develop `316682b`)
- 운영 서버가 꺼져 있어 운영에는 요청을 보내지 않았다. 아래는 모두 로컬에서 확인한 것
- `run.sh --prod` 거절: load·soak, combined(`--only` 포함), `-e VUS=5`, 입력이 터미널이 아님, 호스트 이름 틀림·입력 없음(EOF). 모두 운영에 요청을 보내기 전에 멈추고 meta도 만들지 않음
- 환경변수: 셸에 `K6_VUS=200`이 있으면 로컬 k6는 정말 200 VU로 돈다 (그래서 막는다). `k6_run` 운영 모드에서는 `PATH`·`HOME`·`K6_USER_PASSWORD` 등 정해 둔 키만 남고 1 VU로 돈다
- `config/env.js`: 운영은 `TEST_TYPE=smoke`가 명시될 때만 허용 (없음·load 거절). 운영 smoke에 `-e VUS=9`가 오거나 셸 환경이 그대로면 거절. 로컬 18080은 그대로 허용
- `cleanup.sh` 운영 경로 (가짜 meta): load·combined·사용자 31명 meta 거절, 입력이 터미널이 아님·호스트 이름 틀림 거절
- k6 설정 파일: 가짜 HOME에 `{"vus":50,"noTeardown":true}`를 두면 로컬은 teardown이 빠지고, 운영 모드(`-c` 빈 설정)는 teardown이 돈다
- readonly 운영 상수를 바꾸면 멈춤. 깨끗한 환경에서 k6로 `combined.js`를 운영 주소로 직접 실행하면 init에서 멈춤
- 회귀 (고친 뒤 다시): 로컬 auth·combined smoke 통과, cleanup 정상
- 회귀: 로컬 auth·sync smoke 통과 (sync probe는 로컬에서 그대로 `localhost:3000`으로 연결), meta에 `baseUrl` 기록. 같은 실행 ID로 `cleanup.sh` 로컬 경로 확인
- 운영 대시보드: 로컬 Grafana 12.4.16에 가져오기 API(화면의 Import와 같은 API)로 넣어 확인한 뒤 지움
  - 데이터 소스·job 변수가 자동으로 잡히고, 20개 쿼리가 모두 값을 돌려줌 (로컬은 히스토그램·Tomcat 지표를 켜서 p95·Tomcat도 나옴)
