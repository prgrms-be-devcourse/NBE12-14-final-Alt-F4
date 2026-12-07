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
# 운영(run.sh --prod)이 만든 사용자는 운영에서 정리한다
#   단독 흐름 smoke meta(사용자 30명 이하)와 운영 계획 meta(combined, PROD_LOAD_PLAN=1, load 48명·stress 279명)만 받는다
#   run.sh처럼 사람이 호스트 이름을 입력해야 시작한다
#   정리 스크립트(cleanup.js)는 규모 없이 meta의 사용자 목록만 쓰므로 load meta도 TEST_TYPE=smoke로 assertEnv를 지난다
PROD=0 E_PROD=()
META_BASE="$(python3 -c 'import json, sys; print(json.load(open(sys.argv[1])).get("baseUrl", ""))' "$META")"
if [[ "$META_BASE" == "$PROD_BASE_URL" ]]; then
  PROD=1 BASE_URL="$PROD_BASE_URL" E_PROD=(-e TEST_TYPE=smoke)
  python3 - "$META" <<'PY' || die "운영 정리는 단독 흐름 smoke meta(사용자 30명 이하)와 운영 계획 meta(load 48명, stress 279명)만 받습니다: $META"
import json, sys
m = json.load(open(sys.argv[1]))
counts = m.get("userCounts") or {}
total = sum(counts.values()) if counts else 0
smoke = m.get("type") == "smoke" and m.get("flow") != "combined" and counts and total <= 30
# 48·279: config/env.js PROD_LOAD_USERS·PROD_STRESS_USERS와 같게
prod_load = (m.get("flow") == "combined" and m.get("overrides") == {"PROD_LOAD_PLAN": "1"}
             and {"load": 48, "stress": 279}.get(m.get("type")) == total)
sys.exit(0 if smoke or prod_load else 1)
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
