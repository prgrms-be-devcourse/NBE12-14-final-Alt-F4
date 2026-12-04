#!/usr/bin/env bash
# 로컬 격리 백엔드(18080)를 띄운다. 지금 레포 작업 트리가 아니라 git ref(기본 origin/develop)를 따로 풀어서 빌드한다
#   사용법: scripts/backend.sh start|stop|status|logs [ref]
source "$(dirname "$0")/_common.sh"

PID_FILE="$RUN_DIR/backend.pid"
SHA_FILE="$RUN_DIR/backend.sha"
LOG_FILE="$RUN_DIR/backend.log"

# PID 파일의 번호가 살아 있고, 그 프로세스가 .build의 jar를 실행 중일 때만 우리 백엔드로 본다
# (재부팅 뒤 남은 PID 파일의 번호를 다른 프로세스가 쓰고 있을 수 있다)
running_pid() {
  [[ -f "$PID_FILE" ]] || return 1
  local pid; pid="$(cat "$PID_FILE")"
  if kill -0 "$pid" 2>/dev/null && ps -o command= -p "$pid" 2>/dev/null | grep -qF "$BUILD_DIR/"; then
    echo "$pid"
    return 0
  fi
  rm -f "$PID_FILE"
  return 1
}

java25_home() {
  /usr/libexec/java_home -v 25 2>/dev/null || die "Java 25가 필요합니다 (back/build.gradle.kts toolchain 25). 예: brew install --cask temurin@25"
}

find_jar() {
  ls "$1"/back/build/libs/*.jar 2>/dev/null | grep -v -- '-plain' | head -1 || true
}

# 결과는 전역 JAR에 담는다. $(...) 안에서 부르면 bash가 set -e를 꺼서 빌드 실패에도 멈추지 않는다
build_jar() {
  local ref="$1" sha dir java_home
  git -C "$REPO_DIR" fetch origin --quiet || info "git fetch 실패, 로컬에 있는 ref로 진행"
  sha="$(git -C "$REPO_DIR" rev-parse --verify "$ref^{commit}")" || die "ref를 찾을 수 없습니다: $ref"
  dir="$BUILD_DIR/$sha"
  JAR="$(find_jar "$dir")"
  if [[ -z "$JAR" ]]; then
    info "빌드: $ref ($sha)"
    java_home="$(java25_home)"
    rm -rf "$dir"
    mkdir -p "$dir"
    git -C "$REPO_DIR" archive "$sha" back | tar -x -C "$dir"
    (cd "$dir/back" && JAVA_HOME="$java_home" ./gradlew bootJar -x test --quiet) || die "백엔드 빌드 실패 ($sha)"
    JAR="$(find_jar "$dir")"
    [[ -n "$JAR" ]] || die "빌드했지만 jar를 찾지 못했습니다: $dir/back/build/libs"
  fi
  echo "$sha" > "$SHA_FILE"
}

start() {
  local ref="${1:-origin/develop}" java_home
  if pid="$(running_pid)"; then info "이미 실행 중 (pid $pid, $(cat "$SHA_FILE"))"; return 0; fi
  lsof -nP -iTCP:"$BACKEND_PORT" -sTCP:LISTEN >/dev/null 2>&1 && die "$BACKEND_PORT 포트를 다른 프로세스가 쓰고 있습니다"
  load_env
  require_env K6_DB_PASSWORD K6_JWT_SECRET
  java_home="$(java25_home)"
  build_jar "$ref"

  info "시작: $(basename "$JAR") ($(cat "$SHA_FILE")), 로그 $LOG_FILE"
  # 가짜 AWS 자격증명: S3 설정이 기본 자격증명 체인을 쓰므로, 막지 않으면 이 Mac의 실제 자격증명으로 버킷에 붙는다
  # SQL 로그·서버 p95 설정은 환경변수 이름으로는 안 먹어서 명령줄 인자로 넘긴다 (운영과 다른 점, README)
  env -u AWS_PROFILE \
    SPRING_PROFILES_ACTIVE=local \
    SPRING_DATASOURCE_URL="jdbc:mysql://localhost:$MYSQL_PORT/live-calendar-db?serverTimezone=UTC&characterEncoding=UTF-8" \
    DB_USERNAME=root DB_PASSWORD="$K6_DB_PASSWORD" \
    JWT_SECRET="$K6_JWT_SECRET" \
    AWS_ACCESS_KEY_ID=k6-dummy AWS_SECRET_ACCESS_KEY=k6-dummy \
    AWS_CONFIG_FILE=/dev/null AWS_SHARED_CREDENTIALS_FILE=/dev/null AWS_EC2_METADATA_DISABLED=true \
    nohup "$java_home/bin/java" -jar "$JAR" \
      --server.port="$BACKEND_PORT" \
      --logging.level.org.hibernate.SQL=info \
      --management.metrics.distribution.percentiles-histogram.http.server.requests=true \
      --server.tomcat.mbeanregistry.enabled=true \
      > "$LOG_FILE" 2>&1 &
  echo $! > "$PID_FILE"

  for _ in $(seq 1 90); do
    backend_healthy && { info "준비됨: $BASE_URL (pid $(cat "$PID_FILE"))"; return 0; }
    running_pid >/dev/null || { tail -40 "$LOG_FILE"; die "백엔드가 시작하다 멈췄습니다"; }
    sleep 2
  done
  die "3분 안에 /actuator/health가 응답하지 않았습니다 ($LOG_FILE)"
}

stop() {
  local pid
  if pid="$(running_pid)"; then
    kill "$pid"
    for _ in $(seq 1 30); do kill -0 "$pid" 2>/dev/null || break; sleep 1; done
    kill -0 "$pid" 2>/dev/null && kill -9 "$pid"
    info "중지 (pid $pid)"
  else
    info "실행 중이 아님"
  fi
  rm -f "$PID_FILE"
}

status() {
  if pid="$(running_pid)"; then
    info "실행 중: pid $pid, 커밋 $(cat "$SHA_FILE" 2>/dev/null), health $(backend_healthy && echo UP || echo DOWN)"
  else
    info "실행 중이 아님"; return 1
  fi
}

case "${1:-}" in
  start) start "${2:-}" ;;
  stop) stop ;;
  status) status ;;
  logs) tail -n 100 -f "$LOG_FILE" ;;
  *) echo "사용법: $0 start|stop|status|logs [ref]"; exit 1 ;;
esac
