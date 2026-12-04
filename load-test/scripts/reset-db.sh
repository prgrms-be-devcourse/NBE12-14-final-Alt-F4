#!/usr/bin/env bash
# k6 전용 MySQL 볼륨만 지우고 다시 만든다. 탈퇴로 안 지워지는 데이터(회원 줄, 이력, 채팅, 멱등성 키 등)를 비운다
#   사용법: scripts/reset-db.sh [--yes] [ref]
#   Prometheus·Grafana 볼륨은 남는다 (docker compose down -v를 쓰지 않는다)
source "$(dirname "$0")/_common.sh"

YES=0
[[ "${1:-}" == "--yes" ]] && { YES=1; shift; }
REF="${1:-origin/develop}"
VOLUME=live-calendar-k6_mysql_data

if [[ $YES -ne 1 ]]; then
  read -r -p "k6 전용 DB 볼륨($VOLUME)을 지웁니다. 계속할까요? [y/N] " answer
  [[ "$answer" == "y" || "$answer" == "Y" ]] || { info "취소"; exit 0; }
fi
load_env

"$LT_DIR/scripts/backend.sh" stop
compose stop mysql
compose rm -f mysql
docker volume rm "$VOLUME" >/dev/null 2>&1 && info "볼륨 삭제: $VOLUME" || info "볼륨이 없어서 건너뜀: $VOLUME"
compose up -d --wait mysql
"$LT_DIR/scripts/backend.sh" start "$REF"
