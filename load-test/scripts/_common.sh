#!/usr/bin/env bash
# 스크립트 공통: 경로, .env 읽기, 포트·주소 상수. 직접 실행하지 않고 source 한다
set -euo pipefail

LT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REPO_DIR="$(cd "$LT_DIR/.." && pwd)"
RUN_DIR="$LT_DIR/.run"
BUILD_DIR="$LT_DIR/.build"
RESULTS_DIR="$LT_DIR/results"
K6_BIN="$LT_DIR/bin/k6"

BACKEND_PORT=18080
MYSQL_PORT=13307
PROMETHEUS_PORT=19090
GRAFANA_PORT=13000
BASE_URL="${BASE_URL:-http://localhost:$BACKEND_PORT}"
# 운영 smoke 대상 (run.sh --prod). 이 주소 하나만 허용한다 (readonly: .env가 바꾸려 하면 멈춘다)
readonly PROD_HOST=dev-api.livecalendar.cc
readonly PROD_BASE_URL="https://$PROD_HOST"

mkdir -p "$RUN_DIR" "$BUILD_DIR" "$RESULTS_DIR"

die() { echo "[오류] $*" >&2; exit 1; }
info() { echo "[k6] $*"; }

# .env의 값을 환경변수로 올린다 (값은 출력하지 않는다)
load_env() {
  [[ -f "$LT_DIR/.env" ]] || die "load-test/.env가 없습니다. .env.example을 복사해 채워 주세요"
  set -a
  # shellcheck disable=SC1091
  source "$LT_DIR/.env"
  set +a
}

require_env() {
  local name
  for name in "$@"; do
    [[ -n "${!name:-}" ]] || die "$name 값이 없습니다 (load-test/.env)"
  done
}

# 부하 대상은 로컬 격리 백엔드(18080)만 (D1). 운영 주소나 평소 개발 백엔드(8080)면 멈춘다
require_local_base_url() {
  case "$BASE_URL" in
    "http://localhost:$BACKEND_PORT"|"http://127.0.0.1:$BACKEND_PORT") ;;
    *) die "BASE_URL은 http://localhost:$BACKEND_PORT 또는 http://127.0.0.1:$BACKEND_PORT만 허용합니다: $BASE_URL" ;;
  esac
}

compose() { docker compose -f "$LT_DIR/docker-compose.yml" --env-file "$LT_DIR/.env" "$@"; }

backend_healthy() { curl -fsS -m 2 "$BASE_URL/actuator/health" >/dev/null 2>&1; }

# 운영 백엔드가 켜져 있는지. nginx가 /actuator를 막아 4xx가 와도 켜진 것으로 본다 (5xx·응답 없음은 꺼짐)
prod_reachable() {
  local code
  code="$(curl -sS -m 10 -o /dev/null -w '%{http_code}' "$PROD_BASE_URL/actuator/health" 2>/dev/null || true)"
  [[ "$code" =~ ^[234][0-9][0-9]$ ]]
}

# k6를 load-test 폴더에서 실행한다. 운영(PROD=1)과 운영 load 계획 예행연습(PLAN=1)이면 정해 둔 환경변수만 남긴다
#   셸·.env의 VUS, K6_VUS, K6_NO_TEARDOWN 같은 값이 운영 규모·정리를 바꾸지 못하게 (k6는 셸 환경변수를 __ENV로 받는다)
#   예행연습도 같은 조건으로 돌려야 운영 계획과 같다
#   k6 설정 파일(~/Library/Application Support/k6/config.json)의 vus·noTeardown도 먹지 않게 빈 설정 파일을 준다 (k6_run run ...일 때)
#   비밀번호는 argv에 넣지 않고 환경변수로 넘긴다
k6_run() {
  (
    if [[ "${PROD:-0}" -eq 1 || "${PLAN:-0}" -eq 1 ]]; then
      if [[ "${1:-}" == "run" ]]; then
        echo '{}' > "$RUN_DIR/k6-empty-config.json"
        set -- run -c "$RUN_DIR/k6-empty-config.json" "${@:2}"
      fi
      local v
      for v in $(compgen -e); do
        case "$v" in
          PATH|HOME|TMPDIR|USER|LOGNAME|LANG|LC_*|TERM|K6_USER_PASSWORD|K6_PROMETHEUS_RW_*|K6_FEATURES) ;;
          *) unset "$v" 2>/dev/null || true ;;
        esac
      done
    fi
    cd "$LT_DIR"
    K6_AUTO_EXTENSION_RESOLUTION=false exec "$K6_BIN" "$@"
  )
}
