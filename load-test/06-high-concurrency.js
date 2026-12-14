// 고동시성 — 스레드 모델(플랫폼 스레드 200 / 400 / Virtual Thread) 비교용.
//
// 200 VU 스트레스에서는 ML 커넥션 풀(100)이 먼저 포화돼 스레드 모델 차이가 드러나지 않았다.
// 이 시나리오는 하류를 열어둔 상태(ML_MAX_CONNECTIONS=1000, WireMock 스레드 1000)에서
// 동시 요청 400 을 걸어 "요청 스레드 수" 자체가 병목이 되는 상황을 만든다.
import http from 'k6/http';
import { BASE_URL, mintTokens, authHeaders, checkAnalyzeResponse, warmup } from './lib/config.js';

const IMAGE = open('./data/drone-small.jpg', 'b');
const TARGET = Number(__ENV.TARGET_VUS || 400);

export const options = {
  scenarios: {
    high: {
      executor: 'ramping-vus',
      startVUs: 0,
      stages: [
        { duration: '1m', target: TARGET }, // 램프업
        { duration: '3m', target: TARGET }, // 정상 상태
        { duration: '30s', target: 0 },
      ],
      gracefulRampDown: '30s',
    },
  },
  thresholds: {
    // 참고용
    'http_req_duration{name:analyze}': ['p(95)<2000'],
    http_req_failed: ['rate<0.01'],
  },
  summaryTrendStats: ['avg', 'min', 'med', 'max', 'p(90)', 'p(95)', 'p(99)'],
};

export function setup() {
  const tokens = mintTokens();
  warmup(tokens, IMAGE);
  return { tokens };
}

export default function (data) {
  const res = http.post(
    `${BASE_URL}/api/images/analyze`,
    { image: http.file(IMAGE, 'drone-small.jpg', 'image/jpeg') },
    { headers: authHeaders(data.tokens), timeout: '120s', tags: { name: 'analyze' } }
  );
  checkAnalyzeResponse(res);
}
