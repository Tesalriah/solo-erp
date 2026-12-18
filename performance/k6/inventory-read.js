import encoding from 'k6/encoding';
import exec from 'k6/execution';
import http from 'k6/http';
import { Counter, Rate } from 'k6/metrics';

const smoke = __ENV.D13_SMOKE === 'true';
const base = 'http://erp-backend:8080';
const failures = new Rate('d13_system_failure');
const measuredRequests = new Counter('d13_inventory_requests');
const plannedRequests = smoke ? 5 : 600;
const locations = ['D13-WH', 'D13-STORE-1', 'D13-STORE-2', 'D13-STORE-3'];

export const options = {
  scenarios: {
    inventory: {
      executor: 'constant-arrival-rate',
      rate: smoke ? 1 : 10,
      timeUnit: '1s',
      duration: smoke ? '5s' : '60s',
      preAllocatedVUs: smoke ? 2 : 10,
      maxVUs: smoke ? 4 : 30,
    },
  },
  systemTags: ['name', 'method', 'status', 'scenario', 'error_code', 'expected_response'],
  thresholds: {
    'http_req_duration{scenario:inventory}': ['p(95)<500'],
    d13_system_failure: ['rate<0.01'],
    dropped_iterations: ['count==0'],
    d13_inventory_requests: ["count==" + plannedRequests],
  },
};

// 토큰 발급은 측정 전에 한 번 실행하고 조회 시나리오의 지연에서 제외한다.
export function setup() {
  const basic = encoding.b64encode('d13-load-reader:' + __ENV.D13_READER_SECRET);
  const response = http.post(base + '/oauth2/token',
    { grant_type: 'client_credentials', scope: 'inventory:read' },
    { headers: { Authorization: 'Basic ' + basic }, tags: { name: 'service-token' } });
  if (response.status !== 200) {
    throw new Error('ERP 조회 토큰 발급에 실패했습니다. HTTP ' + response.status);
  }
  const token = response.json();
  if (!token.access_token || token.token_type !== 'Bearer') {
    throw new Error('ERP 토큰 계약을 확인해 주세요.');
  }
  return { token: token.access_token };
}

export default function inventoryRead({ token }) {
  const iteration = exec.scenario.iterationInTest;
  // 실행기가 종료 시각에 iteration을 한 번 더 시작하더라도 측정 요청 수는 유지한다.
  if (iteration >= plannedRequests) return;
  measuredRequests.add(1);
  const sku = 'D13-TS-' + String(1 + iteration % 300).padStart(3, '0');
  const location = locations[iteration % locations.length];
  const response = http.get(base + '/api/v1/inventories?size=1&locationId=' + location + '&skuId=' + sku, {
    headers: { Authorization: 'Bearer ' + token },
    tags: { name: 'inventory-read' },
    timeout: '3s',
  });
  let valid = false;
  if (response.status === 200) {
    try {
      const items = response.json().items;
      valid = Array.isArray(items) && items.length === 1 && items[0].skuId === sku
        && items[0].locationId === location && Number.isInteger(items[0].availableQuantity)
        && items[0].availableQuantity >= 0 && typeof items[0].reservationAvailable === 'boolean';
    } catch {
      valid = false;
    }
  }
  failures.add(!valid);
}

export function handleSummary(data) {
  return { '/results/summary.json': JSON.stringify(data, null, 2) + '\n' };
}
