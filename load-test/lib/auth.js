// 가입·로그인·탈퇴. 비밀번호 해시라 무거워서 kind:setup으로 기준값에서 뺀다 (auth 흐름의 로그인만 kind:auth)
import { req, send, expect } from './http.js';
import { ENV } from '../config/env.js';

export function signupReq(user, tags) {
  return req('POST', '/auth/signup', {
    body: { email: user.email, password: ENV.password, nickname: user.nickname },
    kind: 'setup', tags,
  });
}

export function loginReq(email, { kind = 'setup', tags, expected, name } = {}) {
  return req('POST', '/auth/login', { body: { email, password: ENV.password }, kind, tags, expected, name });
}

export function login(email, opts) {
  return send(loginReq(email, opts));
}

export function withdrawReq(accessToken, tags) {
  return req('DELETE', '/users/me', {
    token: accessToken, body: { password: ENV.password }, kind: 'setup', tags, expected: expect(409),
  });
}
