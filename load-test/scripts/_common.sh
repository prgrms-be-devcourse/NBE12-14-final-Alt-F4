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
