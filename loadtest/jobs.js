import http from 'k6/http';
import { check, sleep } from 'k6';

// MODE=fill   adds JOBS jobs as fast as 50 clients can
// MODE=steady adds 100 jobs per second for 40 seconds, like normal traffic
// MODE=demo   adds 15 one-second jobs per second for 5 minutes, to watch in Grafana
// KEY uses an existing API key instead of making an account in a temporary database
const API = __ENV.API || 'http://api:8080';
const MODES = {
  fill: {
    executor: 'shared-iterations',
    vus: 50,
    iterations: Number(__ENV.JOBS || 20000),
    maxDuration: '10m',
  },
  steady: {
    executor: 'constant-arrival-rate',
    rate: 100,
    timeUnit: '1s',
    duration: '40s',
    preAllocatedVUs: 50,
  },
  // Two workers can run 20 of these at once and one worker only 10, so the
  // queue grows when a worker is killed and shrinks when it comes back
  demo: {
    executor: 'constant-arrival-rate',
    rate: 15,
    timeUnit: '1s',
    duration: '5m',
    preAllocatedVUs: 20,
  },
};

export const options = {
  scenarios: { jobs: MODES[__ENV.MODE || 'fill'] },
  thresholds: { checks: ['rate==1'] }, // every single job must be accepted
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  setupTimeout: '2m',
};

const JSON_BODY = { 'Content-Type': 'application/json' };

/** Waits for the API, then finds or makes an API key. */
export function setup() {
  for (let i = 0; i < 90 && http.get(`${API}/readyz`).status !== 200; i++) {
    sleep(1);
  }
  if (__ENV.KEY) {
    return { key: __ENV.KEY };
  }
  http.get(`${API}/api/auth/me`); // sets the CSRF cookie
  const csrf = http.cookieJar().cookiesForURL(API)['XSRF-TOKEN'][0];
  const headers = { ...JSON_BODY, 'X-XSRF-TOKEN': csrf };
  const account = {
    email: `load${Date.now()}@example.com`,
    password: 'only-for-the-temporary-database',
    teamName: 'Load test',
  };
  http.post(`${API}/api/auth/signup`, JSON.stringify(account), { headers });
  const created = http.post(`${API}/api/team/keys`, JSON.stringify({ name: 'k6' }), { headers });
  return { key: created.json('secret') };
}

function nextJob() {
  if (__ENV.MODE !== 'demo') {
    // A job that does nothing, so the test measures Trackyard and not the work
    return { type: 'demo.sleep', payload: { seconds: 0 } };
  }
  return Math.random() < 0.1
    ? { type: 'demo.flaky', payload: { failures: 1 } }
    : { type: 'demo.sleep', payload: { seconds: 1 } };
}

export default function ({ key }) {
  const response = http.post(`${API}/api/jobs`, JSON.stringify(nextJob()), {
    headers: { ...JSON_BODY, Authorization: `Bearer ${key}` },
  });
  check(response, { 'job was added': (r) => r.status === 201 });
}
