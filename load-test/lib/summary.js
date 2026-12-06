// 결과 저장: results/{실행 ID}.json(전체 데이터), .summary.txt(한국어 요약). 요약은 stdout에도 낸다
import { ENV } from '../config/env.js';

const KINDS = ['read', 'write', 'auth', 'probe', 'verify', 'setup', 'token'];

function val(data, key, stat) {
  const m = data.metrics[key];
  return m && m.values ? m.values[stat] : undefined;
}

function ms(v) {
  return v === undefined ? '-' : `${v.toFixed(1)}ms`;
}

function pct(v) {
  return v === undefined ? '-' : `${(v * 100).toFixed(2)}%`;
}

function thresholdLines(data) {
  const lines = [];
  for (const [key, m] of Object.entries(data.metrics)) {
    if (!m.thresholds) continue;
    for (const [expr, t] of Object.entries(m.thresholds)) {
      if (/>=0$/.test(expr)) continue; // 요약용으로 건 항상 통과 기준값은 빼고 보여 준다
      lines.push(`  ${t.ok ? '통과' : '실패'}  ${key}  ${expr}`);
    }
  }
  return lines;
}

export function koreanSummary(data, extraLines = []) {
  const lines = [];
  lines.push('');
  lines.push('━━━━━━━━ k6 결과 요약 ━━━━━━━━');
  lines.push(`실행 ID   ${ENV.runId}`);
  lines.push(`부하 유형 ${ENV.testType}`);
  lines.push(`시간      ${(data.state.testRunDurationMs / 1000).toFixed(0)}초`);
  lines.push(`최대 VU   ${val(data, 'vus_max', 'max') ?? '-'}`);
  lines.push(`요청 수   ${val(data, 'http_reqs', 'count') ?? 0} (${(val(data, 'http_reqs', 'rate') ?? 0).toFixed(1)}/초)`);
  lines.push(`check     ${pct(val(data, 'checks', 'rate'))} 통과 (실패 ${val(data, 'checks', 'fails') ?? 0}건)`);
  lines.push('');
  lines.push('kind별      실패율     p95        p99        요청 수');
  for (const k of KINDS) {
    const count = val(data, `http_req_duration{kind:${k}}`, 'count');
    if (!count) continue;
    lines.push(
      `  ${k.padEnd(8)}  ${pct(val(data, `http_req_failed{kind:${k}}`, 'rate')).padEnd(9)}  ` +
        `${ms(val(data, `http_req_duration{kind:${k}}`, 'p(95)')).padEnd(9)}  ` +
        `${ms(val(data, `http_req_duration{kind:${k}}`, 'p(99)')).padEnd(9)}  ${count}`,
    );
  }
  lines.push(...extraLines);
  const th = thresholdLines(data);
  if (th.length) {
    lines.push('');
    lines.push('기준값');
    lines.push(...th);
  }
  lines.push('━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━');
  lines.push('');
  return lines.join('\n');
}

export function conflictLines(data) {
  const codes = ['EVENT_VERSION_CONFLICT', 'CONCURRENT_UPDATE_CONFLICT', 'IDEMPOTENCY_REQUEST_IN_PROGRESS', 'OTHER'];
  const parts = codes.map((c) => `${c} ${val(data, `event_conflict{code:${c}}`, 'count') ?? 0}`);
  return ['', `동시 수정 409   ${parts.join(', ')}`, `성공이 1개가 아닌 묶음 ${val(data, 'event_concurrent_unexpected', 'count') ?? 0}`];
}

export function cleanupLines(data) {
  return ['', `정리   완료 ${val(data, 'cleanup_done', 'count') ?? 0}, 실패 ${val(data, 'cleanup_failed', 'count') ?? 0}`];
}

export function writeSummary(data, extraLines = []) {
  const text = koreanSummary(data, [...extraLines, ...cleanupLines(data)]);
  const base = `results/${ENV.runId}`;
  // setup_data에는 사용자마다 액세스 토큰이 들어 있어 파일에 남기지 않는다
  const { setup_data: _omit, ...rest } = data;
  return {
    stdout: text,
    [`${base}.summary.txt`]: text,
    [`${base}.json`]: JSON.stringify(rest, null, 2),
  };
}
