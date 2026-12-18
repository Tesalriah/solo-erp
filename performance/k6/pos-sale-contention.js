import exec from 'k6/execution';
import http from 'k6/http';
import { Counter, Rate } from 'k6/metrics';

const root = 'http://pos-backend:8080';
const sales = root + '/api/v1/sales';
const sku = 'D13-TS-001';
const rejected = new Counter('t20_stock_rejections');
const conflicts = new Counter('t20_key_conflicts');
const replayed = new Counter('t20_payment_replays');
const failures = new Rate('t20_system_failures');

export const options = {
  scenarios: { t20: { executor: 'per-vu-iterations', vus: 12, iterations: 1, maxDuration: '60s' } },
  systemTags: ['name', 'method', 'status', 'scenario', 'error_code', 'expected_response'],
  thresholds: {
    iterations: ['count==12'],
    t20_stock_rejections: ['count==7'],
    t20_key_conflicts: ['count==5'],
    t20_payment_replays: ['count==5'],
    t20_system_failures: ['rate==0'],
  },
};

function body(response) {
  try { return response.json(); } catch { return {}; }
}

export function setup() {
  const csrfUrl = root + '/api/v1/auth/csrf';
  const before = body(http.get(csrfUrl, { tags: { name: 'csrf' } })).token;
  const login = http.post(root + '/api/v1/auth/sessions', JSON.stringify({
    loginId: 'd13-t20-staff', password: __ENV.T20_STAFF_SECRET,
  }), { headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': before }, tags: { name: 'login' } });
  if (login.status !== 200) throw new Error('POS 로그인 실패 HTTP ' + login.status);
  const token = body(http.get(csrfUrl, { tags: { name: 'csrf' } })).token;
  const session = http.cookieJar().cookiesForURL(root).SOLOERP_POS_SESSION;
  if (!token || !session?.length) throw new Error('POS 인증 쿠키 또는 CSRF 토큰 누락');
  return { token, session: session[0] };
}

function request(auth, key, name) {
  return {
    cookies: { SOLOERP_POS_SESSION: auth.session },
    headers: { 'Content-Type': 'application/json', 'X-CSRF-Token': auth.token, 'Idempotency-Key': key },
    tags: { name },
    timeout: '10s',
    responseCallback: http.expectedStatuses(201, 409),
  };
}

// 한 매장의 마지막 재고를 두고 고유 주문이 경쟁한다. 승인된 주문에만 재전송을 시도한다.
export default function verify(auth) {
  const id = 'D13-T20-' + (exec.scenario.iterationInTest + 1);
  const qty = quantity => JSON.stringify({
    clientSaleId: id, terminalId: 'D13-STORE-1-T1', items: [{ skuId: sku, quantity }],
  });
  const created = http.post(sales, qty(1), request(auth, id, 'create-sale'));
  const sale = body(created);
  if (created.status === 409 && sale.code === 'RESERVATION_REJECTED') {
    rejected.add(1);
    failures.add(false);
    return;
  }
  const validSale = created.status === 201 && sale.clientSaleId === id && typeof sale.saleId === 'string';
  failures.add(!validSale);
  if (!validSale) return;

  const retry = http.post(sales, qty(1), request(auth, id, 'same-sale'));
  failures.add(retry.status !== 201 || body(retry).saleId !== sale.saleId);
  const changed = http.post(sales, qty(2), request(auth, id, 'conflicting-sale'));
  const expectedConflict = changed.status === 409 && body(changed).code === 'IDEMPOTENCY_CONFLICT';
  failures.add(!expectedConflict);
  if (expectedConflict) conflicts.add(1);

  const pay = sales + '/' + sale.saleId + '/payments';
  const payload = JSON.stringify({ clientPaymentId: 'PAY-' + id });
  const attempts = http.batch([
    ['POST', pay, payload, request(auth, 'PAY-' + id, 'duplicate-payment')],
    ['POST', pay, payload, request(auth, 'PAY-' + id, 'duplicate-payment')],
  ]);
  const payments = attempts.map(body);
  const validPayments = attempts.every(resp => resp.status === 201) && payments.every(p =>
    p.status === 'SUCCEEDED' && p.clientPaymentId === 'PAY-' + id && p.amount === '2500'
    && typeof p.paymentId === 'string' && p.paymentId === payments[0].paymentId);
  failures.add(!validPayments);
  if (validPayments) replayed.add(1);
}

export function handleSummary(data) {
  return { '/results/summary.json': JSON.stringify(data, null, 2) + '\n' };
}
