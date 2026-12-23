#!/usr/bin/env bash
# 쿠버네티스(kind) 위에서 작업 폭주(09-burst-async) 를 돌리고, 워커 수 / 쌓인 작업 / 처리 완료 시간을 기록한다.
#
#   ./load-test/k8s-burst.sh fixed1  k8s-fixed1   # 워커 1개 고정 (KEDA 일시정지)
#   ./load-test/k8s-burst.sh fixed4  k8s-fixed4   # 워커 4개 고정
#   ./load-test/k8s-burst.sh keda    k8s-keda     # KEDA 가 lag 보고 1~4개 조절
#
# 사전: ./k8s/lab.sh up
set -uo pipefail

MODE="${1:?모드: fixed1 | fixed4 | keda}"
NAME="${2:?결과 이름}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${ROOT}/load-test/results/${NAME}"
K="kubectl --context kind-gyeol -n gyeol"
TAIL_AFTER_DRAIN="${TAIL_AFTER_DRAIN:-240}"   # 다 비운 뒤에도 기록을 이어가는 시간 (축소 과정 관찰)
mkdir -p "${OUT}"

sql() { ${K} exec deploy/mysql -- mysql -ugyeol -pgyeol gyeol -N -e "$1" 2>/dev/null; }
workers() { ${K} get deploy gyeol-worker -o jsonpath='{.spec.replicas} {.status.readyReplicas}'; }

echo "▶ 모드 설정: ${MODE}"
case "${MODE}" in
  fixed*) ${K} annotate scaledobject gyeol-worker "autoscaling.keda.sh/paused-replicas=${MODE#fixed}" --overwrite ;;
  keda)   ${K} annotate scaledobject gyeol-worker autoscaling.keda.sh/paused-replicas- 2>/dev/null || true ;;
esac
want="${MODE#fixed}"; [ "${MODE}" = keda ] && want=1
for i in $(seq 1 100); do   # 최대 5분. 못 맞추면 멈춘 채 기다리지 않고 실패로 끝낸다
  [ "$(workers)" = "${want} ${want}" ] && break
  [ "${i}" = 100 ] && { echo "✘ 워커 ${want}개로 맞춰지지 않음: $(workers)"; exit 1; }
  sleep 3
done
echo "  워커 ${want}개 준비"

sql "delete from analysis_job"

echo "▶ 샘플링 시작 (5초 간격)"
SAMPLES="${OUT}/timeline.tsv"
printf 'ts\tworker_desired\tworker_ready\tapi_ready\tkeda_lag_avg\tpending\tprocessing\tcompleted\n' > "${SAMPLES}"
(
  while true; do
    read -r desired ready < <(workers)
    api=$(${K} get deploy gyeol-api -o jsonpath='{.status.readyReplicas}')
    lag=$(${K} get hpa keda-hpa-gyeol-worker -o jsonpath='{.status.currentMetrics[0].external.current.averageValue}' 2>/dev/null)
    counts=$(sql "select sum(status='PENDING'), sum(status='PROCESSING'), sum(status='COMPLETED') from analysis_job" | tr '\t' ' ')
    read -r p pr c <<< "${counts}"
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$(date +%s)" "${desired}" "${ready:-0}" "${api:-0}" "${lag:-}" "${p:-0}" "${pr:-0}" "${c:-0}" >> "${SAMPLES}"
    sleep 5
  done
) &
SAMPLER=$!
trap 'kill ${SAMPLER} 2>/dev/null' EXIT

echo "▶ k6"
(cd "${ROOT}/load-test" && BASE_URL=http://localhost:8090 WIREMOCK_URL=http://localhost:8091 \
  k6 run --summary-export "${OUT}/summary.json" 09-burst-async.js > "${OUT}/k6.txt" 2>&1)

echo "▶ 남은 작업이 모두 끝날 때까지 대기 (최대 15분)"
left=?
for _ in $(seq 1 180); do
  left=$(sql "select count(*) from analysis_job where status in ('PENDING','PROCESSING')")
  [ "${left}" = "0" ] && break
  sleep 5
done
[ "${left}" = "0" ] && echo "  다 비움. ${TAIL_AFTER_DRAIN}s 더 기록" || echo "  ✘ 15분 안에 못 비움(남은 ${left}건). ${TAIL_AFTER_DRAIN}s 더 기록"
sleep "${TAIL_AFTER_DRAIN}"

sql "select id, status, attempts, created_at, completed_at from analysis_job" > "${OUT}/jobs.tsv"
${K} get events --sort-by=.lastTimestamp 2>/dev/null | grep -E "gyeol-worker|gyeol-api|keda|OOM" | tail -40 > "${OUT}/events.txt"
{
  echo "모드: ${MODE}"
  echo "파티션 24, 워커 파드당 컨슈머 4, ML 지연 800ms, KEDA lagThreshold 50 / 최대 4"
  echo "kind 단일 노드, Docker 할당 CPU $(docker info --format '{{.NCPU}}') / 메모리 $(( $(docker info --format '{{.MemTotal}}') / 1024 / 1024 ))MB"
  echo "재시작 횟수(누적): $(${K} get pods -l 'app in (gyeol-api,gyeol-worker)' -o jsonpath='{range .items[*]}{.metadata.name}={.status.containerStatuses[0].restartCount}{" "}{end}')"
} > "${OUT}/env.txt"
echo "✔ 완료 → ${OUT}"
