import exec from 'k6/execution';
import http from 'k6/http';
import { Rate } from 'k6/metrics';

const origin = 'http://pos-backend:8080';
const stockUrl = origin + '/api/v1/inventories/';
const failure = new Rate('t21_system_failure');
const rate = Number(__ENV.T21_RATE);
const warmup = Number(__ENV.T21_WARMUP_SECONDS);
const measurement = Number(__ENV.T21_MEASUREMENT_SECONDS);
const expected = JSON.parse(__ENV.T21_STOCK);

function arrivals(seconds, startTime) {
  return {
    executor: 'constant-arrival-rate', rate, timeUnit: '1s',
    duration: seconds + 's', startTime, gracefulStop: '5s',
    preAllocatedVUs: Math.max(10, rate), maxVUs: Math.max(20, 2 * rate),
  };
}

export const options = {
  scenarios: {
    warmup: arrivals(warmup, '0s'),
    measurement: arrivals(measurement, (warmup + 5) + 's'),
  },
  systemTags: ['name', 'method', 'status', 'scenario', 'error_code', 'expected_response'],
  summaryTrendStats: ['avg', 'med', 'p(50)', 'p(95)', 'p(99)'],
  thresholds: {
    'http_req_duration{scenario:measurement}': ['p(95)<1000'],
    'http_reqs{scenario:measurement}': ['count>=' + rate * measurement, 'count<=' + (rate * measurement + 1)],
    'dropped_iterations{scenario:measurement}': ['count==0'],
    't21_system_failure{scenario:measurement}': ['rate<0.01'],
    t21_system_failure: [{ threshold: 'rate<0.05', abortOnFail: true, delayAbortEval: '5s' }],
  },
};

export function setup() {
  const csrfUrl = origin + '/api/v1/auth/csrf';
  const csrf = http.get(csrfUrl, { tags: { name: 'csrf' }, timeout: '5s' });
  if (csrf.status !== 200) throw new Error('POS CSRF 요청 실패');
  const login = http.post(origin + '/api/v1/auth/sessions',
    JSON.stringify({ loginId: 'd13-t21-staff', password: __ENV.T21_STAFF_SECRET }),
    {
      headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': csrf.json('token') },
      tags: { name: 'login' },
      timeout: '5s',
    });
  const session = http.cookieJar().cookiesForURL(origin).SOLOERP_POS_SESSION;
  if (login.status !== 200 || !session?.length) throw new Error('POS 검수 로그인 실패 HTTP ' + login.status);
  return session[0];
}

// 같은 SKU 순서를 두 모드에 반복하고 MySQL에서 읽은 현재 매장 재고와 응답을 비교한다.
export default function verify(session) {
  const [sku, quantity, reservable] = expected[exec.scenario.iterationInTest % expected.length];
  const response = http.get(stockUrl + sku, {
    cookies: { SOLOERP_POS_SESSION: session },
    tags: { name: 'pos-inventory' },
    timeout: '5s',
  });
  let body;
  try { body = response.json(); } catch { body = null; }
  failure.add(response.status !== 200 || body?.skuId !== sku || body?.locationId !== 'D13-STORE-1'
    || body?.availableQuantity !== quantity || body?.reservationAvailable !== reservable);
}

export function handleSummary(data) {
  return { '/results/summary.json': JSON.stringify(data, null, 2) + '\n' };
}