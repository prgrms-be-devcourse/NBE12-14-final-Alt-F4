#!/usr/bin/env bash
# k6 v2.3.0 + xk6-sse v0.2.0을 grafana/xk6 Docker 이미지로 빌드한다 (D3). Go 설치가 필요 없다
#   xk6-sse v0.2.0 = 커밋 6f12f6a6cd8cd7e0f6d1797dc31880ad89561284 (Grafana가 감사하지 않은 커뮤니티 확장)
#   k6 v2.4.0은 xk6-sse와 맞지 않는다 (xk6-sse issue #90)
source "$(dirname "$0")/_common.sh"

K6_VERSION=v2.3.0
XK6_IMAGE=grafana/xk6:1.5.1
SSE_MODULE=github.com/phymbert/xk6-sse@v0.2.0

case "$(uname -m)" in
  arm64|aarch64) ARCH=arm64 ;;
  x86_64) ARCH=amd64 ;;
  *) die "지원하지 않는 CPU: $(uname -m)" ;;
esac

mkdir -p "$LT_DIR/bin" "$BUILD_DIR/go"
info "빌드: k6 $K6_VERSION + $SSE_MODULE (darwin/$ARCH)"
docker run --rm -u "$(id -u):$(id -g)" \
  -v "$LT_DIR:/xk6" -w /xk6 \
  -e GOCACHE=/xk6/.build/go/cache -e GOMODCACHE=/xk6/.build/go/mod -e GOPATH=/xk6/.build/go \
  "$XK6_IMAGE" \
  build "$K6_VERSION" --os darwin --arch "$ARCH" \
  --with "$SSE_MODULE" --output bin/k6

info "확인:"
K6_AUTO_EXTENSION_RESOLUTION=false "$K6_BIN" version
"$K6_BIN" version 2>&1 | grep -q "xk6-sse" || die "bin/k6에 xk6-sse가 없습니다"
