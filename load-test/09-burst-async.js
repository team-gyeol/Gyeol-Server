// 작업 폭주: 워커 처리량보다 빠르게 분석 요청을 쏟아붓고, 쌓인 작업이 비워지는 과정을 본다.
// 쿠버네티스(k8s/) 에서 워커 고정 vs KEDA 자동 확장 비교용. 실행: load-test/k8s-burst.sh
//
//   0s ~ BURST_DURATION  접수 BURST_RATE/s (워커 1개 처리량 약 5/s 의 3배) + 마이페이지 MYPAGE_RATE/s
//
// 접수 응답만 보고 상태 조회는 하지 않는다. "언제 끝났나" 는 서버 작업 기록(created_at/completed_at)으로 집계.
import http from 'k6/http';
import { sleep } from 'k6';
import { Counter, Trend } from 'k6/metrics';
import { BASE_URL, mintTokens, authHeaders } from './lib/config.js';

const IMAGE = open('./data/drone-small.jpg', 'b');
const WIREMOCK_URL = __ENV.WIREMOCK_URL || 'http://localhost:8091';
const BURST_RATE = Number(__ENV.BURST_RATE || 15);
const MYPAGE_RATE = Number(__ENV.MYPAGE_RATE || 5);
const BURST_DURATION = __ENV.BURST_DURATION || '60s';
const ML_DELAY_MS = 800;

const acceptResult = new Counter('accept_result');
const acceptDuration = new Trend('accept_duration', true);
const mypageDuration = new Trend('mypage_duration', true);

export const options = {
  scenarios: {
    burst: {
      executor: 'constant-arrival-rate',
      rate: BURST_RATE,
      timeUnit: '1s',
      duration: BURST_DURATION,
      preAllocatedVUs: 30,
      maxVUs: 300,
      exec: 'accept',
    },
    mypage: {
      executor: 'constant-arrival-rate',
      rate: MYPAGE_RATE,
      timeUnit: '1s',
      duration: BURST_DURATION,
      preAllocatedVUs: 10,
      maxVUs: 100,
      exec: 'mypage',
    },
  },
  thresholds: {
    'accept_result{outcome:accepted}': ['count>=0'],
    'accept_result{outcome:rejected}': ['count>=0'],
    'accept_result{outcome:error}': ['count>=0'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
};

export function setup() {
  http.post(`${WIREMOCK_URL}/__admin/settings`, JSON.stringify({ fixedDelay: ML_DELAY_MS }), {
    headers: { 'Content-Type': 'application/json' },
  });
  const tokens = mintTokens();
  for (let i = 0; i < 3; i++) {
    http.post(`${BASE_URL}/api/images/analyses`,
      { image: http.file(IMAGE, `warmup-${i}.jpg`, 'image/jpeg') },
      { headers: { Authorization: `Bearer ${tokens[0]}` } });
  }
  sleep(5);
  console.log(`BURST_START=${Date.now()}`);
  return { tokens };
}

export function accept(data) {
  const res = http.post(
    `${BASE_URL}/api/images/analyses`,
    { image: http.file(IMAGE, 'drone.jpg', 'image/jpeg') },
    { headers: authHeaders(data.tokens), timeout: '60s', tags: { name: 'accept' } }
  );
  const outcome = res.status === 202 ? 'accepted' : res.status === 503 ? 'rejected' : 'error';
  acceptResult.add(1, { outcome });
  acceptDuration.add(res.timings.duration);
}

export function mypage(data) {
  const res = http.get(`${BASE_URL}/api/mypage`, { headers: authHeaders(data.tokens), tags: { name: 'mypage' } });
  mypageDuration.add(res.timings.duration);
}

export function teardown() {
  console.log(`BURST_END=${Date.now()}`);
}
