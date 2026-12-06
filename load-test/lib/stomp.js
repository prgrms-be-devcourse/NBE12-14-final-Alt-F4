// k6/websockets 위의 최소 STOMP 1.2 클라이언트 (SockJS 없음). xk6-stomp는 TCP용이라 쓰지 않는다
// 연결을 들고 있는 VU 규칙: sleep·동기 http를 쓰지 않는다 (이벤트 루프가 멈추면 받은 시각이 늦게 찍힌다)
import { WebSocket } from 'k6/websockets';
import { Counter } from 'k6/metrics';
import { ENV } from '../config/env.js';

export const connOpened = new Counter('stomp_conn_opened');
export const connClosed = new Counter('stomp_conn_closed');
// 기대하지 않은 ERROR 프레임·연결 오류·예상 밖 종료 (기대 0)
export const stompErrors = new Counter('stomp_errors');
// 서버가 보낸 바이너리 프레임 수 (STOMP는 텍스트라 기대 0)
export const binaryFrames = new Counter('stomp_binary_frames');

const HEARTBEAT_MS = 10000;

// D5: Counter는 첫 값이 들어와야 Prometheus 시계열이 생긴다. 0으로 먼저 만든다
function touchCounters(tags) {
  connClosed.add(0, tags);
  stompErrors.add(0, tags);
  binaryFrames.add(0, tags);
}

export function wsUrl() {
  return `${ENV.baseUrl.replace(/^http/, 'ws')}/ws`;
}

function escapeHeader(v) {
  return String(v).replace(/\\/g, '\\\\').replace(/\r/g, '\\r').replace(/\n/g, '\\n').replace(/:/g, '\\c');
}

function unescapeHeader(v) {
  return v.replace(/\\(.)/g, (_, c) => ({ r: '\r', n: '\n', c: ':', '\\': '\\' }[c] || c));
}

// STOMP 1.2: CONNECT·CONNECTED 프레임의 헤더는 이스케이프하지 않는다
export function frame(command, headers = {}, body = '') {
  const raw = command === 'CONNECT';
  // 헤더 줄마다 \n, 그 뒤 빈 줄 하나 (헤더가 없을 때 빈 줄이 둘이 되면 서버가 DISCONNECT 본문으로 읽고 거절한다)
  const lines = Object.entries(headers).map(([k, v]) => `${k}:${raw ? v : escapeHeader(v)}\n`);
  return `${command}\n${lines.join('')}\n${body}\0`;
}

// 한 메시지에 여러 프레임이 올 수 있다. \0으로 나누고, \n만 있는 조각(하트비트)은 버린다
export function parseFrames(data) {
  const frames = [];
  for (const raw of data.split('\0')) {
    const chunk = raw.replace(/^[\r\n]+/, '');
    if (!chunk) continue;
    const sep = chunk.indexOf('\n\n');
    const head = sep >= 0 ? chunk.slice(0, sep) : chunk;
    const body = sep >= 0 ? chunk.slice(sep + 2) : '';
    const [rawCommand, ...headerLines] = head.split('\n');
    const command = rawCommand.trim();
    const headers = {};
    for (const line of headerLines) {
      const i = line.indexOf(':');
      const v = line.slice(i + 1);
      // STOMP 1.2: 같은 헤더가 여러 번 오면 첫 값이 이긴다
      if (i > 0 && !(line.slice(0, i) in headers)) headers[line.slice(0, i)] = command === 'CONNECTED' ? v : unescapeHeader(v);
    }
    frames.push({ command, headers, body });
  }
  return frames;
}

/**
 * STOMP 연결 하나.
 * opts: token, role(태그), origin, sendHeartbeat(기본 true), tags,
 *       onConnected(), onMessage(frame, receivedAt), onError(frame), onClose(event), expectError(기본 false)
 */
export class StompConnection {
  constructor(opts) {
    this.opts = { sendHeartbeat: true, expectError: false, ...opts };
    this.tags = { role: this.opts.role || 'listener', ...(this.opts.tags || {}) };
    this.opened = false;
    this.connected = false;
    this.closed = false;
    this.closedByMe = false;
    this.receipts = {};
    this.errors = [];
    this.heartbeatTimer = null;
    this.nextId = 0;
    this.errorCounted = false;
  }

  // 한 연결의 오류는 한 번만 센다 (ws error 뒤 close가 또 오는 경우 등)
  countError(reason) {
    if (this.opts.expectError || this.errorCounted) return;
    this.errorCounted = true;
    stompErrors.add(1, { ...this.tags, reason });
  }

  open() {
    const headers = {};
    if (this.opts.origin) headers.Origin = this.opts.origin;
    this.openedAt = Date.now();
    touchCounters(this.tags);
    this.ws = new WebSocket(wsUrl(), null, { headers, tags: this.tags });
    this.ws.onopen = () => {
      this.opened = true;
      connOpened.add(1, this.tags);
      const h = { 'accept-version': '1.2', host: 'localhost', 'heart-beat': `${HEARTBEAT_MS},${HEARTBEAT_MS}` };
      if (this.opts.token) h.Authorization = `Bearer ${this.opts.token}`;
      this.ws.send(frame('CONNECT', h));
    };
    this.ws.onmessage = (e) => this.handle(e.data);
    this.ws.onerror = (e) => {
      // 내가 닫을 때도 k6가 error 이벤트를 낸다 (close 1000 등). 그건 오류로 세지 않는다
      if (this.closedByMe) return;
      this.errors.push(String((e && e.error) || 'error'));
      this.countError('ws_error');
      if (this.opts.onError) this.opts.onError({ command: 'WS_ERROR', headers: { message: String((e && e.error) || '') } });
    };
    this.ws.onclose = (e) => {
      if (this.opened) connClosed.add(1, this.tags);
      this.stopHeartbeat();
      this.closed = true;
      this.closedAt = Date.now();
      if (!this.closedByMe) this.countError('unexpected_close');
      if (this.opts.onClose) this.opts.onClose(e);
    };
    return this;
  }

  handle(data) {
    const receivedAt = Date.now();
    if (typeof data !== 'string') {
      binaryFrames.add(1, this.tags);
      return;
    }
    for (const f of parseFrames(data)) {
      if (f.command === 'CONNECTED') {
        this.connected = true;
        this.connectedAt = receivedAt;
        this.startHeartbeat(f.headers['heart-beat']);
        if (this.opts.onConnected) this.opts.onConnected(f);
      } else if (f.command === 'MESSAGE') {
        if (this.opts.onMessage) this.opts.onMessage(f, receivedAt);
      } else if (f.command === 'RECEIPT') {
        const cb = this.receipts[f.headers['receipt-id']];
        if (cb) cb(receivedAt);
      } else if (f.command === 'ERROR') {
        this.errors.push(f.headers.message || f.body);
        this.countError('error_frame');
        if (this.opts.onError) this.opts.onError(f);
      }
    }
  }

  // 서버가 CONNECTED에 준 heart-beat(sx,sy)와 내 값으로 실제 보낼 간격을 정한다
  startHeartbeat(serverHb) {
    if (!this.opts.sendHeartbeat) return;
    const sy = Number(String(serverHb || '0,0').split(',')[1] || 0);
    if (!sy) return;
    const every = Math.max(HEARTBEAT_MS, sy);
    this.heartbeatTimer = setInterval(() => {
      if (!this.closed) this.ws.send('\n');
    }, every);
  }

  stopHeartbeat() {
    if (this.heartbeatTimer) clearInterval(this.heartbeatTimer);
    this.heartbeatTimer = null;
  }

  // receipt를 붙이면 onReceipt(받은 시각)를 부른다
  // 주의: 이 서버(Spring 단순 브로커)는 SUBSCRIBE에 RECEIPT를 보내지 않는다 (2026-12-04 smoke 확인). probe만 확인용으로 쓴다
  subscribe(destination, onReceipt) {
    const id = `sub-${this.nextId++}`;
    const headers = { id, destination };
    if (onReceipt) {
      const receipt = `r-${id}`;
      this.receipts[receipt] = onReceipt;
      headers.receipt = receipt;
    }
    this.ws.send(frame('SUBSCRIBE', headers));
    return id;
  }

  send(destination, body) {
    this.ws.send(frame('SEND', { destination, 'content-type': 'application/json' }, body));
  }

  close() {
    if (this.closed) return;
    this.closedByMe = true;
    this.stopHeartbeat();
    try {
      if (this.connected) this.ws.send(frame('DISCONNECT'));
    } catch (e) {
      // 이미 닫히는 중
    }
    this.ws.close();
  }
}
