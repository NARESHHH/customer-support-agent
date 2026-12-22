import http from 'k6/http';
import { check, sleep } from 'k6';
import { Counter } from 'k6/metrics';

const baseUrl = (__ENV.BASE_URL || 'http://host.docker.internal:8080').replace(/\/$/, '');
const password = __ENV.PASSWORD;
const profile = __ENV.PROFILE || 'smoke';
const smoke = profile === 'smoke';
const badStatusResponses = new Counter('bad_status_responses');
const degradedResponses = new Counter('degraded_responses');

if (!password) {
  throw new Error('Set PASSWORD to the development demo password.');
}

const scenarios = {
  steady: {
    executor: 'constant-arrival-rate',
    rate: smoke ? 2 : 17,
    timeUnit: '1m',
    duration: smoke ? '2m' : '10m',
    preAllocatedVUs: smoke ? 4 : 40,
    maxVUs: 300,
    gracefulStop: '90s',
    exec: 'supportSession',
  },
};

if (!smoke) {
  scenarios.peak = {
    executor: 'ramping-arrival-rate',
    startTime: '10m',
    startRate: 17,
    timeUnit: '1m',
    stages: [
      { target: 50, duration: '2m' },
      { target: 50, duration: '5m' },
      { target: 0, duration: '1m' },
    ],
    preAllocatedVUs: 80,
    maxVUs: 500,
    gracefulStop: '90s',
    exec: 'supportSession',
  };
}

export const options = {
  scenarios,
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{name:chat}': ['p(95)<6000', 'p(99)<8000'],
    'http_req_duration{name:login}': ['p(95)<500'],
    checks: ['rate>0.99'],
    bad_status_responses: ['count==0'],
    degraded_responses: ['count==0'],
  },
};

const questions = [
  'What plan am I on?',
  'How can I improve Wi-Fi coverage in my bedroom?',
  'How much is my current bill?',
  'Are there any service outages in my area?',
];

function newConversationId() {
  const prefix = `${Number(__VU).toString(16).padStart(4, '0')}${Number(__ITER).toString(16).padStart(8, '0')}`.slice(-12);
  const randomHex = (length) => Array.from(
    { length },
    () => Math.floor(Math.random() * 16).toString(16),
  ).join('');
  const variant = ['8', '9', 'a', 'b'][Math.floor(Math.random() * 4)];
  return `${prefix.slice(0, 8)}-${prefix.slice(8)}-4${randomHex(3)}-${variant}${randomHex(3)}-${randomHex(12)}`;
}

export function supportSession() {
  const userNumber = Math.floor(Math.random() * 200) + 1;
  const username = `loadtest-user-${String(userNumber).padStart(3, '0')}`;
  const login = http.post(
    `${baseUrl}/api/v1/auth/token`,
    JSON.stringify({ username, password }),
    {
      headers: { 'Content-Type': 'application/json' },
      tags: { name: 'login' },
    },
  );
  const loginOk = check(login, {
    'login succeeds': (response) => response.status === 200 && Boolean(response.json('accessToken')),
  });
  if (!loginOk) {
    if (login.status === 429 || login.status === 503) badStatusResponses.add(1);
    return;
  }

  const token = login.json('accessToken');
  const conversationId = newConversationId();
  const headers = {
    'Content-Type': 'application/json',
    Authorization: `Bearer ${token}`,
  };

  for (let index = 0; index < questions.length; index += 1) {
    const response = http.post(
      `${baseUrl}/api/v1/chat`,
      JSON.stringify({ conversationId, message: questions[index] }),
      { headers, tags: { name: 'chat' } },
    );
    if (response.status === 429 || response.status === 503) badStatusResponses.add(1);
    let body = {};
    try {
      body = response.json();
    } catch (_) {
      body = {};
    }
    if (body.degraded === true) degradedResponses.add(1);
    check(response, {
      'chat returns an answer': (result) => result.status === 200 && Boolean(body.answer),
      'chat is not degraded': () => body.degraded !== true,
    });
    if (index < questions.length - 1) {
      sleep(15 + Math.random() * 15);
    }
  }

  if (Math.random() < 0.25) {
    const deleted = http.del(`${baseUrl}/api/v1/chat/${conversationId}`, null, {
      headers,
      tags: { name: 'delete' },
    });
    check(deleted, {
      'conversation delete succeeds': (response) => response.status === 204 || response.status === 200,
    });
  }
}
