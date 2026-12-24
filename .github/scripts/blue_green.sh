#!/usr/bin/env bash
# Cloud Run 블루그린 배포.
#   블루 = 지금 사용자 요청을 받는 버전,  그린 = 새 버전
#
#   blue_green.sh deploy              그린을 요청 없이 띄움 → 확인 → 요청을 한 번에 전환
#   blue_green.sh rollback <리비전>    요청을 이전 버전으로 되돌림 (이미지를 다시 만들지 않는다)
set -euo pipefail

: "${SERVICE_NAME:?}" "${REGION:?}" "${PROJECT_ID:?}"
SUMMARY="${GITHUB_STEP_SUMMARY:-/dev/null}"
RETRY_WAIT="${RETRY_WAIT:-10}"
TAG=candidate

# GitHub 비밀값 끝에 줄바꿈이 섞여 저장된 경우가 있다. 그대로 넘기면 Cloud Run 이 없는 계정으로 보고 거절한다.
trim() {
  local name value
  for name in "$@"; do
    value="${!name:-}"
    value="${value#"${value%%[![:space:]]*}"}"
    value="${value%"${value##*[![:space:]]}"}"
    printf -v "$name" '%s' "$value"
  done
}
trim SERVICE_NAME REGION PROJECT_ID IMAGE SERVICE_ACCOUNT_EMAIL CLOUD_SQL_CONNECTION_NAME DB_NAME GCS_BUCKET_NAME FASTAPI_URL FRONTEND_URL

# 이 스크립트가 만든 리비전 이름. 이름이 다른 옛 버전에는 인증 없이 토큰을 발급하는 API 가 있어 되돌리지 않는다.
SAFE="^${SERVICE_NAME}-bg-"

say() { echo "$*"; echo "$*" >> "$SUMMARY"; }
fail() { say "❌ $*"; exit 1; }
run() { gcloud run "$@" --region "$REGION" --project "$PROJECT_ID" --quiet; }
describe() { run services describe "$SERVICE_NAME" --format=json; }
switch_to() { run services update-traffic "$SERVICE_NAME" --to-revisions "$1=100"; }

status_of() { curl -s -o /dev/null -m 30 -w '%{http_code}' "$1" || true; }

# 주소의 앱이 정상인지: DB 까지 연결됐고, 인증이 걸려 있고, 개발용 토큰 API 가 닫혀 있는가
check() {
  local url=$1 tries=$2 health=000 private=000 dev=000 i
  for ((i = 1; i <= tries; i++)); do
    health=$(status_of "$url/actuator/health")
    if [[ $health == 200 ]]; then
      private=$(status_of "$url/api/mypage")
      dev=$(status_of "$url/api/token/1")
      if [[ $private == 403 && $dev == 404 ]]; then return 0; fi
    fi
    if ((i < tries)); then sleep "$RETRY_WAIT"; fi
  done
  say "확인 실패: 상태 $health (200이어야 함) / 로그인 없는 조회 $private (403) / 개발용 토큰 API $dev (404)"
  return 1
}

deploy() {
  : "${IMAGE:?}" "${REVISION_SUFFIX:?}" "${SERVICE_ACCOUNT_EMAIL:?}" "${CLOUD_SQL_CONNECTION_NAME:?}"
  : "${DB_NAME:?}" "${GCS_BUCKET_NAME:?}" "${FASTAPI_URL:?}" "${FRONTEND_URL:?}"
  local service blue green green_url service_url
  service=$(describe)
  blue=$(jq -r '[.status.traffic[] | select((.percent // 0) > 0)] | max_by(.percent) | .revisionName' <<< "$service")
  service_url=$(jq -r '.status.url' <<< "$service")
  green="${SERVICE_NAME}-bg-${REVISION_SUFFIX}"
  say "블루(지금): $blue / 그린(새 버전): $green"

  # 실패해도 임시 주소는 남기지 않는다
  trap 'run services update-traffic "$SERVICE_NAME" --remove-tags "$TAG" >/dev/null 2>&1 || true' EXIT

  # 앱이 뜨고 상태 확인(DB 포함)에 답해야 배포 성공으로 본다. 최대 240초.
  run deploy "$SERVICE_NAME" \
    --image "$IMAGE" \
    --no-traffic --tag "$TAG" --revision-suffix "bg-${REVISION_SUFFIX}" \
    --startup-probe "httpGet.path=/actuator/health,httpGet.port=8080,periodSeconds=10,timeoutSeconds=5,failureThreshold=24" \
    --platform managed --allow-unauthenticated \
    --memory 1Gi --cpu 1 --timeout 300 \
    --max-instances 1 \
    --service-account "$SERVICE_ACCOUNT_EMAIL" \
    --set-cloudsql-instances "$CLOUD_SQL_CONNECTION_NAME" \
    --set-secrets "DB_PASSWORD=db-password:latest,JWT_SECRET=jwt-secret:latest,GOOGLE_CLIENT_ID=google-client-id:latest,GOOGLE_CLIENT_SECRET=google-client-secret:latest,KAKAO_CLIENT_ID=kakao-client-id:latest,KAKAO_CLIENT_SECRET=kakao-client-secret:latest" \
    --set-env-vars "SPRING_PROFILES_ACTIVE=prod,CLOUD_SQL_CONNECTION_NAME=${CLOUD_SQL_CONNECTION_NAME},DB_NAME=${DB_NAME},PROJECT_ID=${PROJECT_ID},GCS_BUCKET_NAME=${GCS_BUCKET_NAME},fastapi.server.url=${FASTAPI_URL},FRONTEND_URL=${FRONTEND_URL}" \
    || fail "그린이 뜨지 못했습니다. 사용자 요청은 블루에 그대로 있습니다."

  green_url=$(describe | jq -r --arg t "$TAG" '.status.traffic[] | select(.tag == $t) | .url')
  [[ $green_url == https://* ]] || fail "그린의 확인용 주소를 찾지 못했습니다. 사용자 요청은 블루에 그대로 있습니다."
  check "$green_url" 6 || fail "그린이 확인을 통과하지 못했습니다. 사용자 요청은 블루에 그대로 있습니다."

  switch_to "$green"
  if ! check "$service_url" 3; then
    [[ $blue =~ $SAFE ]] || fail "전환 뒤 확인에 실패했습니다. 블루가 되돌릴 수 없는 옛 버전이라 그린을 유지합니다. 직접 확인해 주세요."
    switch_to "$blue"
    fail "전환 뒤 확인에 실패해 블루($blue)로 되돌렸습니다."
  fi

  say "✅ 전환 완료: $green"
  if [[ $blue =~ $SAFE ]]; then say "되돌리려면 이 배포를 다시 실행하면서 리비전에 \`$blue\` 를 넣으세요."; fi
}

rollback() {
  local target=$1 service_url
  [[ $target =~ ${SAFE}[a-z0-9-]+$ ]] || fail "블루그린 배포로 만든 버전으로만 되돌릴 수 있습니다: $target"
  switch_to "$target"
  service_url=$(describe | jq -r '.status.url')
  check "$service_url" 3 || fail "$target 로 전환했지만 확인에 실패했습니다. 직접 확인해 주세요."
  say "✅ 되돌리기 완료: $target"
}

case "${1:-}" in
  deploy) deploy ;;
  rollback) rollback "${2:?되돌릴 리비전 이름이 필요합니다}" ;;
  *) sed -n '2,7p' "$0"; exit 2 ;;
esac
