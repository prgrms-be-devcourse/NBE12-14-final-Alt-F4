#!/usr/bin/env bash
# 실행 하나가 만든 사용자를 수동으로 정리한다 (setup이 도중에 죽어 teardown이 안 돈 경우)
#   사용법: scripts/cleanup.sh <실행 ID>
source "$(dirname "$0")/_common.sh"
# .env는 맨 먼저 읽는다 (.env에 PROD 같은 이름이 있어도 아래에서 덮어쓰게)
load_env

RUN_ID="${1:-}"
[[ -n "$RUN_ID" ]] || die "사용법: $0 <실행 ID>"
META="$RESULTS_DIR/$RUN_ID.meta.json"
[[ -f "$META" ]] || die "meta 파일이 없습니다: $META"
require_env K6_USER_PASSWORD
# 운영 smoke(run.sh --prod)가 만든 사용자는 운영에서 정리한다
#   단독 흐름 smoke meta(사용자 30명 이하)만 받고, run.sh처럼 사람이 호스트 이름을 입력해야 시작한다
PROD=0 E_PROD=()
META_BASE="$(python3 -c 'import json, sys; print(json.load(open(sys.argv[1])).get("baseUrl", ""))' "$META")"
if [[ "$META_BASE" == "$PROD_BASE_URL" ]]; then
  PROD=1 BASE_URL="$PROD_BASE_URL" E_PROD=(-e TEST_TYPE=smoke)
  python3 - "$META" <<'PY' || die "운영 정리는 단독 흐름 smoke meta(사용자 30명 이하)만 받습니다: $META"
import json, sys
m = json.load(open(sys.argv[1]))
counts = m.get("userCounts") or {}
ok = m.get("type") == "smoke" and m.get("flow") != "combined" and counts and sum(counts.values()) <= 30
sys.exit(0 if ok else 1)
PY
  [[ -t 0 ]] || die "운영 정리는 터미널에서 직접 실행합니다 (입력이 터미널이 아닙니다)"
  read -r -p "[k6] 운영에서 실행 $RUN_ID 의 k6 계정을 정리합니다. 진행하려면 호스트 이름($PROD_HOST)을 입력하세요: " ANSWER || ANSWER=""
  [[ "$ANSWER" == "$PROD_HOST" ]] || die "취소했습니다"
  prod_reachable || die "운영 백엔드가 응답하지 않습니다 ($BASE_URL, 5xx 또는 응답 없음)"
else
  require_local_base_url
  backend_healthy || die "백엔드가 응답하지 않습니다 ($BASE_URL)"
fi

k6_run run -e META_FILE="../results/$RUN_ID.meta.json" -e BASE_URL="$BASE_URL" \
  "${E_PROD[@]+"${E_PROD[@]}"}" scenarios/cleanup.js
