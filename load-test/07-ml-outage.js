// ML 서버 장애 주입 — 서킷 브레이커 유무 비교용.
//
//   0s ~ 60s    정상      (ML 지연 800ms)
//   60s ~ 180s  장애      (ML 지연 FAULT_DELAY_MS, 기본 30초 — "응답은 하지만 사실상 멈춘" 상태)
//   180s ~ 300s 회복      (ML 지연 800ms 로 복구)
//
// 요청은 응답 속도와 무관하게 초당 고정 개수로 들어온다(constant-arrival-rate).
// 실제 사용자는 서버가 느려졌다고 덜 오지 않는다. VU 수를 고정하면(closed model) 서버가 느려질수록
// 요청이 덜 들어와 장애가 작아 보이므로, 장애 실험에서는 이 방식(open model)을 쓴다.
//
// 장애와 무관한 마이페이지 조회도 함께 흘려, ML 장애가 다른 API 로 번지는지 본다.
import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { BASE_URL, mintTokens, authHeaders, warmup } from './lib/config.js';

const IMAGE = open('./data/drone-small.jpg', 'b');
const WIREMOCK_URL = __ENV.WIREMOCK_URL || 'http://localhost:8081';
const ANALYZE_RATE = Number(__ENV.ANALYZE_RATE || 20);
const MYPAGE_RATE = Number(__ENV.MYPAGE_RATE || 10);
const FAULT_DELAY_MS = Number(__ENV.FAULT_DELAY_MS || 30000);
const NORMAL_DELAY_MS = 800;
const FAULT_START_S = 60;
const FAULT_END_S = 180;
const TOTAL = '5m';

const PHASES = ['normal', 'fault', 'recovery'];
const OUTCOMES = ['ok', 'rejected', 'error'];

// 구간(phase)별 결과 집계. 요청을 "보낸 시점" 의 구간으로 분류한다.
const analyzeResult = new Counter('analyze_result');
const analyzeDuration = new Trend('analyze_duration', true);
const mypageDuration = new Trend('mypage_duration', true);

const thresholds = {};
for (const phase of PHASES) {
  // 요약에 구간별 값이 나오게 하려고 거는 형식적인 기준(항상 통과)
  thresholds[`analyze_duration{phase:${phase}}`] = ['max>=0'];
  thresholds[`mypage_duration{phase:${phase}}`] = ['max>=0'];
  for (const outcome of OUTCOMES) {
    thresholds[`analyze_result{phase:${phase},outcome:${outcome}}`] = ['count>=0'];
  }
}

export const options = {
  scenarios: {
    analyze: {
      executor: 'constant-arrival-rate',
      rate: ANALYZE_RATE,
      timeUnit: '1s',
      duration: TOTAL,
      preAllocatedVUs: 100,
      // 보호 장치가 없으면 장애 중 요청이 쌓인다: 20 req/s × 응답 최대 60s ≈ 1,200
      maxVUs: 1500,
      exec: 'analyze',
    },
    mypage: {
      executor: 'constant-arrival-rate',
      rate: MYPAGE_RATE,
      timeUnit: '1s',
      duration: TOTAL,
      preAllocatedVUs: 20,
      maxVUs: 200,
      exec: 'mypage',
    },
    chaos: {
      executor: 'per-vu-iterations',
      vus: 1,
      iterations: 1,
      startTime: `${FAULT_START_S}s`,
      maxDuration: '3m',
      exec: 'chaos',
    },
  },
  thresholds,
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
};

function setMlDelay(ms) {
  http.post(`${WIREMOCK_URL}/__admin/settings`, JSON.stringify({ fixedDelay: ms }), {
    headers: { 'Content-Type': 'application/json' },
    tags: { name: 'chaos' },
  });
}

function currentPhase() {
  const elapsed = (Date.now() - exec.scenario.startTime) / 1000;
  if (elapsed < FAULT_START_S) return 'normal';
  if (elapsed < FAULT_END_S) return 'fault';
  return 'recovery';
}

export function setup() {
  setMlDelay(NORMAL_DELAY_MS);
  const tokens = mintTokens();
  warmup(tokens, IMAGE);
  return { tokens };
}

export function analyze(data) {
  const phase = currentPhase();
  const res = http.post(
    `${BASE_URL}/api/images/analyze`,
    { image: http.file(IMAGE, 'drone.jpg', 'image/jpeg') },
    { headers: authHeaders(data.tokens), timeout: '120s', tags: { name: 'analyze', phase } }
  );
  const outcome = res.status === 200 ? 'ok' : res.status === 503 ? 'rejected' : 'error';
  analyzeResult.add(1, { phase, outcome });
  analyzeDuration.add(res.timings.duration, { phase, outcome });
}

export function mypage(data) {
  const phase = currentPhase();
  const res = http.get(`${BASE_URL}/api/mypage`, {
    headers: authHeaders(data.tokens),
    tags: { name: 'mypage', phase },
  });
  mypageDuration.add(res.timings.duration, { phase });
}

export function chaos() {
  console.log(`FAULT_START=${Date.now()}`);
  setMlDelay(FAULT_DELAY_MS);
  sleep(FAULT_END_S - FAULT_START_S);
  setMlDelay(NORMAL_DELAY_MS);
  console.log(`FAULT_END=${Date.now()}`);
}

export function teardown() {
  setMlDelay(NORMAL_DELAY_MS);
}
