#!/usr/bin/env bash
# 실행 하나가 만든 사용자를 수동으로 정리한다 (setup이 도중에 죽어 teardown이 안 돈 경우)
#   사용법: scripts/cleanup.sh <실행 ID>
source "$(dirname "$0")/_common.sh"

RUN_ID="${1:-}"
[[ -n "$RUN_ID" ]] || die "사용법: $0 <실행 ID>"
META="$RESULTS_DIR/$RUN_ID.meta.json"
[[ -f "$META" ]] || die "meta 파일이 없습니다: $META"
load_env
require_env K6_USER_PASSWORD
require_local_base_url
backend_healthy || die "백엔드가 응답하지 않습니다 ($BASE_URL)"

(cd "$LT_DIR" && K6_AUTO_EXTENSION_RESOLUTION=false "$K6_BIN" run \
  -e META_FILE="../results/$RUN_ID.meta.json" -e BASE_URL="$BASE_URL" \
  scenarios/cleanup.js)
