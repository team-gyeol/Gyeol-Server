// 07-ml-outage 와 같은 장애를 비동기 분석 API 에 주입한다.
//
//   0s ~ 60s    정상      (ML 지연 800ms)
//   60s ~ 180s  장애      (ML 지연 FAULT_DELAY_MS, 기본 30초)
//   180s ~ 300s 회복
//
// 사용자 흐름: POST /api/images/analyses (202) → 1초 뒤 상태 조회 1회.
// "결과가 언제 나왔는가(접수 → 완료)" 는 클라이언트 폴링 간격에 흔들리지 않도록
// 서버 쪽 작업 기록(analysis_job.created_at / completed_at)으로 따로 집계한다.
import http from 'k6/http';
import exec from 'k6/execution';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { BASE_URL, mintTokens, authHeaders } from './lib/config.js';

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
const OUTCOMES = ['accepted', 'rejected', 'error'];

const acceptResult = new Counter('accept_result');
const acceptDuration = new Trend('accept_duration', true);
const statusDuration = new Trend('status_duration', true);
const mypageDuration = new Trend('mypage_duration', true);

const thresholds = {};
for (const phase of PHASES) {
  thresholds[`accept_duration{phase:${phase}}`] = ['max>=0'];
  thresholds[`status_duration{phase:${phase}}`] = ['max>=0'];
  thresholds[`mypage_duration{phase:${phase}}`] = ['max>=0'];
  for (const outcome of OUTCOMES) {
    thresholds[`accept_result{phase:${phase},outcome:${outcome}}`] = ['count>=0'];
  }
}

export const options = {
  scenarios: {
    analyze: {
      executor: 'constant-arrival-rate',
      rate: ANALYZE_RATE,
      timeUnit: '1s',
      duration: TOTAL,
      preAllocatedVUs: 50,
      maxVUs: 500,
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
  // 워밍업: 접수 경로와 워커를 한 번씩 돌려둔다
  for (let i = 0; i < 5; i++) {
    http.post(`${BASE_URL}/api/images/analyses`,
      { image: http.file(IMAGE, `warmup-${i}.jpg`, 'image/jpeg') },
      { headers: { Authorization: `Bearer ${tokens[0]}` } });
  }
  sleep(3);
  return { tokens };
}

export function analyze(data) {
  const phase = currentPhase();
  const headers = authHeaders(data.tokens);
  const res = http.post(
    `${BASE_URL}/api/images/analyses`,
    { image: http.file(IMAGE, 'drone.jpg', 'image/jpeg') },
    { headers, timeout: '120s', tags: { name: 'accept', phase } }
  );
  const outcome = res.status === 202 ? 'accepted' : res.status === 503 ? 'rejected' : 'error';
  acceptResult.add(1, { phase, outcome });
  acceptDuration.add(res.timings.duration, { phase });

  if (res.status === 202) {
    sleep(1);
    const st = http.get(`${BASE_URL}${res.json('statusUrl')}`, { headers, tags: { name: 'status', phase } });
    statusDuration.add(st.timings.duration, { phase });
  }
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
