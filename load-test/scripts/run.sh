#!/usr/bin/env bash
# 부하 테스트 한 번 실행: 사전 확인 → 실행 ID·meta → k6(준비·실행·정리) → 요약·결과 저장
#   사용법: scripts/run.sh --flow auth|calendar|event|share|sync|chat|notification|combined --type smoke|load|stress|spike|soak
#                          [--only 흐름,흐름] [--no-prom] [--prod] [--prod-plan] [-e KEY=VALUE ...]
#   --only: combined에서 일부 흐름만 돌린다 (디버그용, 예: --only sync,notification)
#   soak: combined만. load 규모로 SOAK_SEC초(기본 2700 = 45분) 돌린다
#   --prod: 운영(PROD_BASE_URL)에 단독 흐름 smoke, 또는 운영 load 계획(--flow combined --type load, 48명)만 보낸다
#           -e·--only는 못 쓰고, 실행 전에 호스트 이름을 직접 입력해 확인한다
#   --prod-plan: 운영 계획을 로컬 백엔드에 그대로 돌려 본다 (예행연습, --flow combined --type load 또는 stress, -e·--only 없이)
source "$(dirname "$0")/_common.sh"
# .env는 맨 먼저 읽는다 (.env에 FLOW·PROD 같은 이름이 있어도 아래 인자 처리가 덮어쓰게)
load_env

FLOW="" TYPE="" ONLY="" PROM=1 PROD=0 PLAN=0 EXTRA=()
while [[ $# -gt 0 ]]; do
  case "$1" in
    --flow) FLOW="$2"; shift 2 ;;
    --type) TYPE="$2"; shift 2 ;;
    --only) ONLY="$2"; shift 2 ;;
    --no-prom) PROM=0; shift ;;
    --prod) PROD=1; shift ;;
    --prod-plan) PLAN=1; shift ;;
    -e)
      case "$2" in BASE_URL=*|RUN_ID=*|TEST_TYPE=*|ONLY=*|PROD_LOAD_PLAN=*) die "-e로 $2를 바꿀 수 없습니다 (run.sh가 정한다)" ;; esac
      EXTRA+=("$2"); shift 2 ;;
    *) die "알 수 없는 인자: $1" ;;
  esac
done
[[ -n "$FLOW" && -n "$TYPE" ]] || die "사용법: $0 --flow <흐름> --type <smoke|load|stress|spike|soak> [--only 흐름,흐름] [--no-prom] [--prod] [--prod-plan] [-e KEY=VALUE]"
case "$TYPE" in smoke|load|stress|spike|soak) ;; *) die "부하 유형은 smoke·load·stress·spike·soak: $TYPE" ;; esac
# soak는 combined만 (단독 흐름은 토큰 갱신·SSE 재연결이 combined 기준으로만 맞춰져 있다)
[[ "$TYPE" != "soak" || "$FLOW" == "combined" ]] || die "soak는 combined에서만 돌립니다 (--flow combined --type soak, 일부만은 --only)"
SOAK=""
for kv in "${EXTRA[@]+"${EXTRA[@]}"}"; do
  if [[ "$kv" == SOAK_SEC=* ]]; then SOAK="${kv#SOAK_SEC=}"; fi
done
[[ -z "$SOAK" || "$SOAK" =~ ^[1-9][0-9]*$ ]] || die "SOAK_SEC는 1 이상의 정수(초)로 줍니다: $SOAK"
if [[ $PROD -eq 1 ]]; then
  # 운영은 단독 흐름 smoke 규모 또는 운영 load 계획(config/env.js PROD_LOAD_PLAN) 그대로만
  #   VU·시간을 바꾸는 -e·--only도 막는다 (셸 환경변수는 k6_run이 지운다). meta를 쓰기 전에 멈춘다
  [[ $PLAN -eq 0 ]] || die "--prod-plan은 로컬 예행연습용입니다. 운영은 --prod --flow combined --type load 또는 stress"
  [[ -z "$ONLY" ]] || die "운영(--prod)에서는 --only를 쓰지 않습니다"
  [[ ${#EXTRA[@]} -eq 0 ]] || die "운영(--prod)에서는 -e를 쓰지 않습니다 (규모·시간을 바꾸지 않게)"
  if [[ "$FLOW" == "combined" ]]; then
    [[ "$TYPE" == "load" || "$TYPE" == "stress" ]] || die "운영 combined는 운영 계획(--type load 또는 stress)만 돌립니다: $TYPE"
    PLAN=1
  else
    [[ "$TYPE" == "smoke" ]] || die "운영 단독 흐름은 smoke만 돌립니다: $TYPE (운영 load는 --flow combined --type load)"
  fi
elif [[ $PLAN -eq 1 ]]; then
  [[ "$FLOW" == "combined" && ( "$TYPE" == "load" || "$TYPE" == "stress" ) ]] || die "--prod-plan은 --flow combined --type load 또는 stress와 같이 씁니다"
  [[ -z "$ONLY" && ${#EXTRA[@]} -eq 0 ]] || die "--prod-plan에는 --only·-e를 같이 쓰지 않습니다 (운영 계획과 같게)"
fi
# 운영 load 계획은 키 하나로 켠다 (규모 값은 config/env.js 한 곳에만 있다)
[[ $PLAN -eq 0 ]] || EXTRA+=("PROD_LOAD_PLAN=1")
# 운영 한계 계획은 단계별 결과를 Prometheus(시간대별)로 본다 (요약은 전체 누적뿐)
[[ $PLAN -eq 0 || "$TYPE" != "stress" || $PROM -eq 1 ]] || die "운영 한계 계획(stress)은 단계별 결과를 보려고 Prometheus를 씁니다. --no-prom 없이, docker start로 컨테이너를 켜고 실행하세요"
if [[ -n "$ONLY" ]]; then
  [[ "$FLOW" == "combined" ]] || die "--only는 combined에서만 씁니다"
  EXTRA+=("ONLY=$ONLY")
fi
SCRIPT="scenarios/$FLOW.js"
[[ -f "$LT_DIR/$SCRIPT" && "$FLOW" != "cleanup" ]] || die "흐름 파일이 없습니다: $SCRIPT"

# ── 사전 확인 ──
require_env K6_USER_PASSWORD
[[ -x "$K6_BIN" ]] || die "bin/k6가 없습니다. scripts/build-k6.sh를 먼저 실행하세요"
port_open() { nc -z -G 2 127.0.0.1 "$1" >/dev/null 2>&1; }
# 로컬 Prometheus는 운영이어도 먼저 본다 (호스트 이름을 입력한 뒤에 멈추지 않게)
if [[ $PROM -eq 1 ]]; then
  curl -fsS -m 2 "http://localhost:$PROMETHEUS_PORT/-/ready" >/dev/null || die "Prometheus($PROMETHEUS_PORT)가 없습니다. docker compose up 또는 --no-prom"
  port_open "$GRAFANA_PORT" || info "주의: Grafana($GRAFANA_PORT)가 없습니다. 결과는 Prometheus에만 쌓입니다"
fi
if [[ $PROD -eq 1 ]]; then
  BASE_URL="$PROD_BASE_URL"  # .env를 읽은 뒤에 정한다 (.env의 BASE_URL이 덮어쓰지 못하게)
  # 사람이 터미널에서 호스트 이름을 직접 입력해야 시작한다 (입력 전에는 운영에 요청을 보내지 않는다)
  [[ -t 0 ]] || die "운영(--prod)은 터미널에서 직접 실행합니다 (입력이 터미널이 아닙니다)"
  if [[ $PLAN -eq 1 && "$TYPE" == "stress" ]]; then
    info "운영 $BASE_URL 에 운영 한계 계획(combined, 48명 → 384명 8단계, 단계마다 60초, 준비·정리 포함 약 15분)을 보냅니다"
    info "실행 전 확인: ① 팀 공지(사이트가 느려지거나 에러가 날 수 있음) ② 배포 담당이 서버 CPU·메모리·DB를 같이 봄 ③ Cloudflare가 이 IP를 막지 않는지 ④ 운영 Grafana k6-server-prod 열기"
    info "실패율 5% 이상, STOMP 오류 10건, 지연 p95 한계(조회 0.5초, 쓰기 0.8초, 실시간 1초)를 넘으면 k6가 스스로 멈춥니다(60초 뒤 판정 시작). 언제든 Ctrl-C로 멈출 수 있습니다"
  elif [[ $PLAN -eq 1 ]]; then
    info "운영 $BASE_URL 에 운영 load 계획(combined, 7개 흐름 합계 48명, 준비·정리 포함 약 10분)을 보냅니다"
    info "실행 전 확인: ① nginx 수정 뒤 notification smoke 통과 ② Cloudflare가 이 IP를 막지 않는지 ③ 팀에 시간 공지 ④ 운영 Grafana k6-server-prod 열기"
    info "실패율 5% 이상(k6 시작부터 60초 뒤 판정 시작) 또는 STOMP 오류 10건이면 k6가 스스로 멈춥니다. 언제든 Ctrl-C로 멈출 수 있습니다"
  else
    info "운영 $BASE_URL 에 $FLOW smoke를 보냅니다. 팀에 부하량·시간·중단 방법(Ctrl-C)을 알렸는지 확인하세요"
  fi
  info "k6 계정(k6-…@loadtest.example)은 끝나면 탈퇴로 정리합니다. 남으면 scripts/cleanup.sh <실행 ID>"
  read -r -p "[k6] 진행하려면 호스트 이름($PROD_HOST)을 입력하세요: " ANSWER || ANSWER=""
  [[ "$ANSWER" == "$PROD_HOST" ]] || die "취소했습니다"
  prod_reachable || die "운영 백엔드가 응답하지 않습니다 ($BASE_URL, 5xx 또는 응답 없음). 서버가 켜져 있는지 확인하세요"
else
  require_local_base_url
  /usr/libexec/java_home -v 25 >/dev/null 2>&1 || die "Java 25가 없습니다 (백엔드 실행에 필요)"
  docker info >/dev/null 2>&1 || die "Docker가 실행 중이 아닙니다"
  port_open "$MYSQL_PORT" || die "k6 MySQL($MYSQL_PORT)이 없습니다. load-test 폴더에서 docker compose --env-file .env up -d --wait"
  backend_healthy || die "백엔드가 응답하지 않습니다 ($BASE_URL/actuator/health). scripts/backend.sh start"
fi

RUN_ID="$(uuidgen | tr 'A-Z' 'a-z')"
SHORT="${RUN_ID:0:8}"
BACKEND_SHA="$(cat "$RUN_DIR/backend.sha" 2>/dev/null || echo unknown)"
[[ $PROD -eq 0 ]] || BACKEND_SHA=prod
META="$RESULTS_DIR/$RUN_ID.meta.json"
HOST_CSV="$RESULTS_DIR/$RUN_ID.host.csv"
LOG="$RESULTS_DIR/$RUN_ID.log"

# 흐름별 사용자 수는 profiles.js로 계산해 meta에 적는다 (기본값이 나중에 바뀌어도 cleanup.sh가 그대로 찾게)
E_COUNT=(-e FLOW="$FLOW" -e TEST_TYPE="$TYPE")
for kv in "${EXTRA[@]+"${EXTRA[@]}"}"; do E_COUNT+=(-e "$kv"); done
COUNTS="$(k6_run run -q --summary-mode disabled --log-format raw \
  "${E_COUNT[@]}" config/user-counts.js 2>&1 | sed -n 's/^USER_COUNTS //p' | tail -1)"
[[ -n "$COUNTS" ]] || die "흐름별 사용자 수를 계산하지 못했습니다 (config/user-counts.js)"

# meta는 k6 시작 전에 쓴다 (setup이 도중에 죽어도 cleanup.sh가 사용자를 찾을 수 있게)
python3 - "$META" "$RUN_ID" "$SHORT" "$FLOW" "$TYPE" "$BACKEND_SHA" "$BASE_URL" "$COUNTS" "${EXTRA[@]+"${EXTRA[@]}"}" <<'PY'
import json, sys, datetime
path, run_id, short, flow, typ, sha, base_url, counts, *extra = sys.argv[1:]
json.dump({
    "runId": run_id, "short": short, "flow": flow, "type": typ, "backendSha": sha, "baseUrl": base_url,
    "userCounts": json.loads(counts),
    "overrides": dict(e.split("=", 1) for e in extra),
    "emailPattern": f"k6-{short}-<흐름 코드><번호>@loadtest.example",
    "startedAt": datetime.datetime.now(datetime.timezone.utc).isoformat(),
}, open(path, "w"), ensure_ascii=False, indent=2)
PY

TOTAL_USERS="$(python3 -c 'import json, sys; print(sum(json.loads(sys.argv[1]).values()))' "$COUNTS")"
info "실행 ID $RUN_ID (흐름 $FLOW, 유형 $TYPE, 백엔드 ${BACKEND_SHA:0:7}, 사용자 ${TOTAL_USERS}명$([[ $PLAN -eq 1 ]] && echo ", 운영 $([[ $TYPE == stress ]] && echo 한계 || echo load) 계획"))"
info "ulimit -n: $(ulimit -n), launchctl maxfiles: $(launchctl limit maxfiles 2>/dev/null | awk '{print $2, $3}')"
if [[ "$TYPE" == "soak" ]]; then
  info "soak: 약 $(( (${SOAK:-2700} + 300) / 60 ))분 걸립니다 (준비·드레인·정리 포함, 시작 $(date +%H:%M)). 부하 평균: $(sysctl -n vm.loadavg)"
fi

# ── 5초마다 k6·백엔드 자원 기록 ──
BACKEND_PID="$(cat "$RUN_DIR/backend.pid" 2>/dev/null || true)"
[[ $PROD -eq 0 ]] || BACKEND_PID=""  # 운영이면 로컬 백엔드 자원은 기록하지 않는다
echo "time,k6_cpu,k6_rss_kb,backend_cpu,backend_rss_kb,backend_open_files,cores" > "$HOST_CSV"
CORES="$(sysctl -n hw.ncpu)"
(
  while sleep 5; do
    k6pid="$(pgrep -f "$K6_BIN run" | head -1 || true)"
    k6s="$( [[ -n "$k6pid" ]] && ps -o %cpu=,rss= -p "$k6pid" | awk '{print $1","$2}' || echo ",")"
    bes="$( [[ -n "$BACKEND_PID" ]] && ps -o %cpu=,rss= -p "$BACKEND_PID" | awk '{print $1","$2}' || echo ",")"
    files="$( [[ -n "$BACKEND_PID" ]] && lsof -p "$BACKEND_PID" 2>/dev/null | wc -l | tr -d ' ' || echo "")"
    echo "$(date -u +%FT%TZ),$k6s,$bes,$files,$CORES" >> "$HOST_CSV"
  done
) &
SAMPLER=$!
trap 'kill $SAMPLER 2>/dev/null || true' EXIT

# ── k6 실행 ──
OUT_ARGS=()
if [[ $PROM -eq 1 ]]; then
  OUT_ARGS=(-o experimental-prometheus-rw)
  export K6_PROMETHEUS_RW_SERVER_URL="http://localhost:$PROMETHEUS_PORT/api/v1/write"
  export K6_FEATURES=native-histograms
  export K6_PROMETHEUS_RW_STALE_MARKERS=true
fi
E_ARGS=(-e RUN_ID="$RUN_ID" -e TEST_TYPE="$TYPE" -e BASE_URL="$BASE_URL")
for kv in "${EXTRA[@]+"${EXTRA[@]}"}"; do E_ARGS+=(-e "$kv"); done

# Ctrl-C를 받아도 run.sh는 k6가 끝날 때까지 기다렸다가 안내를 출력한다 (핸들러라서 k6는 그대로 SIGINT를 받는다)
trap 'info "중단 요청을 받았습니다. k6 정리를 기다립니다"' INT
set +e
k6_run run "${OUT_ARGS[@]+"${OUT_ARGS[@]}"}" \
  --tag testid="$RUN_ID" "${E_ARGS[@]}" "$SCRIPT" 2>&1 | tee -i "$LOG"
CODE=${PIPESTATUS[0]}
# tee -i: Ctrl-C에 tee가 같이 죽으면 k6가 SIGPIPE로 끝나 teardown(탈퇴)과 요약 저장을 못 한다
set -e

case $CODE in
  0) info "끝: 기준값 통과" ;;
  99)
    # 자동 중단(운영 load 계획의 abortOnFail)과 정리 실패는 99로 끝나도 따로 알린다
    if grep -q -i -E 'abortOnFail|stopping test prematurely' "$LOG"; then
      info "자동 중단: 실패율 또는 STOMP 오류가 기준을 넘어 k6가 멈췄습니다. 정리 확인 → scripts/cleanup.sh $RUN_ID (이미 정리된 계정은 건너뜀)"
    elif grep -q -E '^정리 +완료 [0-9]+, 실패 [1-9]' "$RESULTS_DIR/$RUN_ID.summary.txt" 2>/dev/null; then
      info "끝: 정리하지 못한 계정이 있습니다 → scripts/cleanup.sh $RUN_ID"
    else
      info "끝: 기준값을 넘었습니다 (결과는 유효, 요약 확인)"
    fi ;;
  100) info "실패: setup 시간 초과. 정리가 안 됐을 수 있습니다 → scripts/cleanup.sh $RUN_ID" ;;
  101) info "실패: teardown 시간 초과. 정리가 덜 됐을 수 있습니다 → scripts/cleanup.sh $RUN_ID" ;;
  105) info "중단: 외부 신호(Ctrl-C 등). 정리가 안 됐을 수 있습니다 → scripts/cleanup.sh $RUN_ID" ;;
  107) info "실패: 스크립트 오류(준비 단계 실패 포함). 정리가 안 됐을 수 있습니다 → scripts/cleanup.sh $RUN_ID" ;;
  *) info "실패: k6 종료 코드 $CODE. 정리가 안 됐을 수 있습니다 → scripts/cleanup.sh $RUN_ID" ;;
esac
info "결과: results/$RUN_ID.json, 요약 results/$RUN_ID.summary.txt, 로그 results/$RUN_ID.log, 자원 results/$RUN_ID.host.csv"
awk -F, -v c="$CORES" 'NR>1 && $2!="" { if ($2/c > 80) hot++ } END { if (hot) print "[k6] 주의: k6 CPU가 코어 수 대비 80%를 넘은 표본 " hot "개 → 결과를 믿기 어렵습니다" }' "$HOST_CSV"
# k6 메모리 최대 (soak처럼 긴 실행에서 받은 메시지 배열이 커진다). 4GB를 넘으면 알린다
awk -F, 'NR>1 && $3!="" { if ($3 > m) m = $3 } END { if (m) printf "[k6] 메모리 최대 %.0fMB%s\n", m/1024, (m > 4194304 ? " → 주의: 4GB를 넘었습니다" : "") }' "$HOST_CSV"
exit $CODE
