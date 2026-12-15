#!/usr/bin/env bash
# kind 실습 클러스터 관리.
#
#   ./k8s/lab.sh up      # 클러스터 생성 + metrics-server + KEDA + 이미지 빌드/적재 + 배포 + 사용자 시딩
#   ./k8s/lab.sh build   # 코드 변경 후 이미지만 다시 빌드/적재하고 앱 파드 재시작
#   ./k8s/lab.sh status  # 파드 / HPA / ScaledObject 상태
#   ./k8s/lab.sh down    # 클러스터 삭제 (모든 데이터 삭제)
#
# 필요: docker, kind, kubectl, helm. 앱 API 는 localhost:8090, ML 스텁 관리 API 는 localhost:8091.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CLUSTER=gyeol
NS=gyeol
IMAGE=gyeol-backend:k8s
K="kubectl --context kind-${CLUSTER}"

build_image() {
  echo "▶ 이미지 빌드 (Jib → 로컬 Docker)"
  # 운영 이미지의 -Xmx512m 대신 컨테이너 메모리 한도 기준으로 힙을 잡는다 (limits 의 50%).
  # 60% 로 두었을 때 768Mi 한도에서 힙 462Mi + 힙 밖(메타스페이스 125Mi, 코드 캐시, 스레드 스택, GC 자료구조…)이
  # 한도를 넘어 폭주 중 OOMKilled 가 났다. 힙 밖에 한도의 절반은 남겨 둔다.
  (cd "${ROOT}" && ./gradlew jibDockerBuild -q \
      -Djib.to.image="${IMAGE}" \
      -Djib.container.jvmFlags=-XX:MaxRAMPercentage=50,-XX:+UseG1GC,-XX:+ExitOnOutOfMemoryError)
  echo "▶ 이미지를 kind 노드에 적재"
  kind load docker-image "${IMAGE}" --name "${CLUSTER}"
}

seed_users() {
  local count="${1:-50}"
  echo "▶ 테스트 사용자 ${count}명 시딩"
  until ${K} -n ${NS} exec deploy/mysql -- mysql -ugyeol -pgyeol gyeol -e "select 1 from users limit 1" >/dev/null 2>&1; do
    sleep 3   # 스키마는 앱이 처음 뜰 때 만든다(ddl-auto: update)
  done
  ${K} -n ${NS} exec deploy/mysql -- mysql -ugyeol -pgyeol gyeol -e "
    INSERT INTO users (user_id, email, name, role, oauth_id)
    WITH RECURSIVE s(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM s WHERE n < ${count})
    SELECT n, CONCAT('loadtest', n, '@example.com'), CONCAT('loadtest-user-', n), 'USER', CONCAT('loadtest-', n) FROM s
    ON DUPLICATE KEY UPDATE name = VALUES(name);" 2>&1 | grep -v Warning || true
}

case "${1:-}" in
  up)
    kind get clusters | grep -qx "${CLUSTER}" || kind create cluster --config "${ROOT}/k8s/kind-config.yaml"

    echo "▶ metrics-server (HPA 가 CPU 사용률을 읽는 곳)"
    helm repo add metrics-server https://kubernetes-sigs.github.io/metrics-server/ >/dev/null 2>&1 || true
    helm repo add kedacore https://kedacore.github.io/charts >/dev/null 2>&1 || true
    helm repo update >/dev/null
    # kind 의 kubelet 인증서는 자체 서명이라 검증을 끈다 (로컬 실습 한정)
    helm upgrade --install metrics-server metrics-server/metrics-server -n kube-system \
      --kube-context "kind-${CLUSTER}" --set 'args={--kubelet-insecure-tls}' --wait
    echo "▶ KEDA"
    helm upgrade --install keda kedacore/keda -n keda --create-namespace --kube-context "kind-${CLUSTER}" --wait

    build_image

    echo "▶ 의존 서비스"
    ${K} apply -f "${ROOT}/k8s/infra.yaml"
    ${K} -n ${NS} create configmap ml-mock-mappings --from-file="${ROOT}/load-test/mock/mappings" \
      --dry-run=client -o yaml | ${K} apply -f -
    # 비밀값은 매니페스트(깃)에 적지 않는다. 클러스터를 만들 때마다 새로 생성.
    ${K} -n ${NS} get secret gyeol-secrets >/dev/null 2>&1 || \
      ${K} -n ${NS} create secret generic gyeol-secrets --from-literal=JWT_SECRET="$(openssl rand -hex 32)"
    ${K} -n ${NS} rollout status deploy/mysql deploy/kafka deploy/redis deploy/ml-mock deploy/fake-gcs --timeout=300s

    echo "▶ 앱"
    ${K} apply -f "${ROOT}/k8s/app.yaml"
    ${K} -n ${NS} rollout status deploy/gyeol-api deploy/gyeol-worker --timeout=300s
    ${K} apply -f "${ROOT}/k8s/keda.yaml"
    seed_users 50
    echo "✔ 완료: curl localhost:8090/actuator/health"
    ;;
  build)
    build_image
    ${K} -n ${NS} rollout restart deploy/gyeol-api deploy/gyeol-worker
    ${K} -n ${NS} rollout status deploy/gyeol-api deploy/gyeol-worker --timeout=300s
    ;;
  status)
    ${K} -n ${NS} get pods -o wide
    ${K} -n ${NS} get hpa,scaledobject
    ${K} top pods -n ${NS} 2>/dev/null || true
    ;;
  down)
    kind delete cluster --name "${CLUSTER}"
    ;;
  *)
    sed -n '2,9p' "$0"; exit 1 ;;
esac
