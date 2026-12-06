// REST 호출 공통. 요청마다 name 태그로 경로를 묶고(id를 라벨에 넣지 않음), kind 태그로 기준값을 나눈다
import http from 'k6/http';
import { ENV } from '../config/env.js';

// 기대한 4xx를 실패에서 뺀다 (예: 동시 수정 409, 삭제 뒤 404)
export function expect(...codes) {
  return http.expectedStatuses({ min: 200, max: 399 }, ...codes);
}

function qs(query) {
  return Object.entries(query)
    .filter(([, v]) => v !== undefined && v !== null)
    .map(([k, v]) => `${encodeURIComponent(k)}=${encodeURIComponent(v)}`)
    .join('&');
}

// [method, url, body, params] 모양. http.request와 http.batch에 같이 쓴다
// cookies: k6 쿠키 형식 (예: { refresh_token: { value, replace: true } }). VU 쿠키 저장소는 iteration마다 비워지고 사용자끼리 섞여서 직접 넘긴다
export function req(method, path, { token, body, kind, name, idem, expected, query, tags, cookies } = {}) {
  const headers = { Accept: 'application/json' };
  if (body !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = `Bearer ${token}`;
  if (idem) headers['Idempotency-Key'] = crypto.randomUUID();
  const params = { headers, tags: { name: name || `${method} ${path}`, kind: kind || 'read', ...tags } };
  if (expected) params.responseCallback = expected;
  if (cookies) params.cookies = cookies;
  const url = `${ENV.baseUrl}/api/v1${path}${query ? `?${qs(query)}` : ''}`;
  return [method, url, body === undefined ? null : JSON.stringify(body), params];
}

export function send([method, url, body, params]) {
  return http.request(method, url, body, params);
}

// 연결을 들고 있는 VU에서 쓴다 (동기 http는 이벤트 루프를 멈춘다)
export function sendAsync([method, url, body, params]) {
  return http.asyncRequest(method, url, body, params);
}

export function api(method, path, opts) {
  return send(req(method, path, opts));
}

export function batch(requests) {
  return http.batch(requests);
}

export function json(res, path) {
  try {
    return path ? res.json(path) : res.json();
  } catch (e) {
    return undefined;
  }
}

// ProblemDetail의 code 속성 (GlobalExceptionHandler)
export function errorCode(res) {
  return json(res, 'code') || '';
}
