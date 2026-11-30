// 판정 표식 파서·건수·결과 추출·도구 검사·체크 결론·실패 분류
// — CIR-05, 06, 14, 17, 23, 24, 25, 26, F2, F4, G1, G2
// CLI: node .github/ai-review/verdict.mjs conclude
//   입력 env: NONCE, EXECUTION_FILE(claude-code-action의 execution_file), DIFF_FILE(변경분, 읽을 수 없으면 incomplete_review),
//            GITHUB_WORKSPACE(없으면 cwd), GITHUB_OUTPUT(있으면 덧붙임)
//   출력: stdout과 GITHUB_OUTPUT에 `verdict=<PASS|BLOCK|UNKNOWN>`, `reason=<코드>`, `findings=<P1+P2>`, `questions=<P3>`
//   종료 코드: PASS일 때만 0. 이 종료 코드가 ai-review 체크의 결론이다.
//   incomplete_review면(DIAG-01~37) stderr에 `::warning::` 한 줄(범주별 개수)과 `evidence_<범주>=` 상세 줄,
//   $RUNNER_TEMP/ai-review-evidence.json에 진단 JSON. 쓰지 못하면(RUNNER_TEMP 없음 포함) `::warning::` 한 줄을 더 낸다(D4·D8).
//   진단은 판정·종료 코드·stdout·GITHUB_OUTPUT을 바꾸지 않는다.
import { appendFileSync, readFileSync, writeFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';
import { EVIDENCE_FILE, EVIDENCE_LIMIT, EVIDENCE_LISTS, evidenceLabels, filesFromDiff, showControl, unquoteGitPath } from './summary.mjs';

// 허용 도구 기준값은 여기 한 곳. 워크플로의 --allowedTools는 이 값과 같은 집합이어야 한다(workflow.test.mjs).
export const ALLOWED_TOOLS = ['Read', 'Grep', 'Glob', 'LS', 'mcp__github_inline_comment__create_inline_comment'];

// G2: init 도구 목록에 있기만 해도 판정 불가가 되는 도구
const FORBIDDEN_TOOLS = new Set(['Bash', 'Edit', 'Write', 'MultiEdit', 'NotebookEdit', 'WebFetch', 'WebSearch']);
const FORBIDDEN_MCP = /commit|push|merge|create_or_update|delete|approve/i;
// N1: 써도 되는 무해한 보조 도구. ToolSearch는 지연 로딩된 도구의 사용법만 불러온다.
// --allowedTools(ALLOWED_TOOLS)에는 넣지 않는다 — 권한이 필요 없고, 넣으면 ai-review.yml이 바뀐다.
const HELPER_TOOLS = ['ToolSearch'];

const unknown = (reason) => ({ verdict: 'UNKNOWN', reason });
const validNonce = (nonce) => typeof nonce === 'string' && nonce !== '' && nonce === nonce.trim();
const linesOf = (text) => String(text ?? '').split(/\r?\n/).map((l) => l.trim());

// 판정 줄: 앞뒤 공백을 뺀 줄 전체가 정확히 `VERDICT[<nonce>]: PASS` 또는 `VERDICT[<nonce>]: BLOCK`.
// nonce는 문자 그대로 비교한다. 꾸민 줄(굵게·백틱·인용)은 접두어가 맞지 않으므로 판정 줄이 아니다(F4).
export function parseVerdict(text, nonce) {
  if (!validNonce(nonce)) return unknown('missing_nonce');
  if (typeof text !== 'string' || text.trim() === '') return unknown('empty_output');
  const prefix = `VERDICT[${nonce}]`;
  const hits = linesOf(text).filter((l) => l.startsWith(prefix));
  if (hits.length === 0) return unknown('no_verdict');
  if (hits.length > 1) return unknown('multiple_verdicts');
  if (hits[0] === `${prefix}: PASS`) return { verdict: 'PASS', reason: '' };
  if (hits[0] === `${prefix}: BLOCK`) return { verdict: 'BLOCK', reason: '' };
  return unknown('invalid_value');
}

// G1: `P1[<nonce>]: <정수>`, `P2[<nonce>]: <정수>`. 판정 줄과 같은 엄격한 규칙. 문제가 있으면 그 항목은 undefined.
function countLine(text, tag, nonce) {
  if (!validNonce(nonce)) return undefined;
  const prefix = `${tag}[${nonce}]: `;
  const hits = linesOf(text).filter((l) => l.startsWith(`${tag}[${nonce}]`));
  if (hits.length !== 1 || !hits[0].startsWith(prefix)) return undefined;
  const value = hits[0].slice(prefix.length);
  if (!/^(0|[1-9]\d*)$/.test(value)) return undefined;
  const n = Number(value);
  return Number.isSafeInteger(n) ? n : undefined;
}

export function parseQuestionCount(text, nonce) {
  return countLine(text, 'P3', nonce);
}

// REVIEWED 줄 훑기 — 판정(parseReviewed)과 진단이 함께 쓴다.
// paths: 적힌 순서 그대로(중복 포함), malformed: 접두어는 맞지만 `: ` 뒤 경로가 없는 줄(DIAG-04),
// lookalike: 접두어가 안 맞는데 `REVIEWED[`가 든 줄 — 꾸민 줄·확인값 틀린 줄(C6). 줄 내용은 남기지 않는다.
function scanReviewed(text, nonce) {
  const prefix = validNonce(nonce) ? `REVIEWED[${nonce}]` : undefined;
  const scan = { nonceOk: prefix !== undefined, paths: [], malformed: 0, lookalike: 0 };
  for (const line of linesOf(text)) {
    if (prefix === undefined || !line.startsWith(prefix)) {
      if (line.includes('REVIEWED[')) scan.lookalike++;
      continue;
    }
    const path = line.startsWith(`${prefix}: `) ? line.slice(prefix.length + 2).trim() : '';
    if (path === '') scan.malformed++;
    else scan.paths.push(path);
  }
  return scan;
}
const acceptedPaths = ({ nonceOk, paths, malformed }) =>
  (nonceOk && malformed === 0 && new Set(paths).size === paths.length ? paths : undefined);

// STR-13: `REVIEWED[<nonce>]: <경로>` 줄들의 경로 목록. 형식 오류(빈 경로·`: ` 없음)나 중복이면 undefined.
export function parseReviewed(text, nonce) {
  return acceptedPaths(scanReviewed(text, nonce));
}

// 이름이 안 바뀐 블록의 헤더는 `diff --git a/<X> b/<X>`로 양쪽이 같다. 그 모양이면 절반을 경로로 본다 —
// 경로 안의 " b/"(예: `docs/a b/c.md`)를 경계로 오인하지 않는다(CodeRabbit #51). 아니면 undefined.
function samePathFromHeader(line) {
  const rest = String(line ?? '').slice('diff --git a/'.length);
  if (!line?.startsWith('diff --git a/') || (rest.length - 3) % 2 !== 0) return undefined;
  const half = rest.slice(0, (rest.length - 3) / 2);
  return half !== '' && rest === `${half} b/${half}` ? half : undefined;
}

// 변경분 블록마다 { path, skip(삭제·바이너리), renamedFrom(이름 바뀌기 전 경로) }. 이름 변경은 새 경로.
function diffEntries(diffText) {
  const blocks = String(diffText ?? '').split(/\r?\n/).reduce((acc, line) => {
    if (line.startsWith('diff --git ')) acc.push([line]);
    else if (acc.length) acc[acc.length - 1].push(line);
    return acc;
  }, []);
  const unq = (p) => (p.length >= 2 && p.startsWith('"') && p.endsWith('"') ? unquoteGitPath(p.slice(1, -1)) : p);
  return blocks.map((block) => {
    const rename = block.find((l) => l.startsWith('rename to '));
    const from = block.find((l) => l.startsWith('rename from '));
    const plus = block.find((l) => l.startsWith('+++ ') && l !== '+++ /dev/null');
    let path;
    if (rename) path = unq(rename.slice('rename to '.length));
    // 공백이 든 경로면 git이 헤더 끝에 구분용 탭을 붙인다(git diff.c). 탭을 떼고 나서 인용을 푼다.
    else if (plus) path = unq(plus.slice(4).replace(/\t$/, '')).replace(/^b\//, '');
    else path = samePathFromHeader(block[0]) ?? filesFromDiff(block[0])[0];
    return {
      path,
      skip: block.some((l) => l.startsWith('deleted file mode') || l === 'GIT binary patch' || (l.startsWith('Binary files ') && l.endsWith(' differ'))),
      renamedFrom: from ? unq(from.slice('rename from '.length)) : undefined,
    };
  });
}
const neededOf = (entries) => [...new Set(entries.filter((e) => !e.skip && e.path).map((e) => e.path))];

// STR-16: 검토해야 할 파일(삭제·바이너리 제외). 이름 변경은 새 경로.
export function filesNeedingReview(diffText) {
  return neededOf(diffEntries(diffText));
}

// D1: 변경분 파일 자체를 읽은 것은 .git 경로 시도로 세지 않는다(워크플로 Diff 스텝이 만드는 고정 경로).
const REVIEW_DIFF_PATH = '.git/ai-review-pr.diff';
// Read 경로 → { path }(작업 폴더 기준 상대 경로) | { outside: true }(폴더 밖·`..`·`.git`, C4) | {}(빈 경로·변경분 파일)
function locateRead(filePath, ws) {
  let p = filePath.replace(/\\/g, '/');
  if (p.startsWith('/') || /^[A-Za-z]:\//.test(p)) {
    if (ws === '' || !p.startsWith(`${ws}/`)) return { outside: true };
    p = p.slice(ws.length + 1);
  }
  while (p.startsWith('./')) p = p.slice(2);
  if (p === '' || p === REVIEW_DIFF_PATH) return {};
  if (p.split('/').includes('..') || p === '.git' || p.startsWith('.git/')) return { outside: true };
  return { path: p };
}

// 실행 기록의 Read 요청마다 { path | outside, status }. status: 같은 id의 tool_result가 is_error가 아니면 'ok',
// is_error면 'error', 결과가 없으면 'none'(D6). 판정(readFiles)과 진단이 함께 쓴다.
function readAttempts(executionJson, workspace) {
  const ws = String(workspace ?? '').replace(/\\/g, '/').replace(/\/+$/, '');
  const messages = parseMessages(executionJson) ?? [];
  const contentOf = (m) => (Array.isArray(m?.message?.content) ? m.message.content : []);
  const succeeded = new Set();
  const failed = new Set();
  for (const m of messages) {
    if (m?.type !== 'user') continue;
    for (const c of contentOf(m)) {
      if (c?.type === 'tool_result' && typeof c.tool_use_id === 'string') (c.is_error !== true ? succeeded : failed).add(c.tool_use_id);
    }
  }
  const attempts = [];
  for (const m of messages) {
    if (m?.type !== 'assistant') continue;
    for (const c of contentOf(m)) {
      if (c?.type !== 'tool_use' || c.name !== 'Read' || typeof c.input?.file_path !== 'string') continue;
      const id = typeof c.id === 'string' ? c.id : undefined;
      const status = succeeded.has(id) ? 'ok' : failed.has(id) ? 'error' : 'none';
      attempts.push({ ...locateRead(c.input.file_path, ws), status });
    }
  }
  return attempts;
}
const pathsWith = (attempts, status) => new Set(attempts.filter((a) => a.status === status && a.path !== undefined).map((a) => a.path));

// STR-15·17: 실행 기록에서 Read한 파일(작업 폴더 기준 상대 경로). 폴더 밖·.git 아래는 제외.
// 요청(tool_use)만으로는 인정하지 않는다 — 같은 id의 tool_result가 있고 is_error가 아닐 때만 읽은 것이다(CodeRabbit #51).
export function readFiles(executionJson, workspace) {
  return pathsWith(readAttempts(executionJson, workspace), 'ok');
}

// 증거 분석 한 번 — checkReviewEvidence(판정)와 diagnoseReviewEvidence(진단)가 같은 결과를 쓴다(DIAG-26).
// ok는 STR-14·15·18 규칙 그대로: 바뀐 파일 전부가 REVIEWED에 정확히 한 번씩 있고(그 밖의 경로 없음) 실제로 Read했는지.
function analyzeReviewEvidence({ text, nonce, diffText, executionJson, workspace } = {}) {
  if (typeof diffText !== 'string' || diffText.trim() === '') return { ok: false, diffUnreadable: true };
  const entries = diffEntries(diffText);
  const needed = neededOf(entries);
  const reviewed = scanReviewed(text, nonce);
  const attempts = readAttempts(executionJson, workspace);
  const listed = acceptedPaths(reviewed);
  const read = pathsWith(attempts, 'ok');
  const ok = Boolean(listed) && listed.length === needed.length && needed.every((f) => listed.includes(f)) && needed.every((f) => read.has(f));
  return { ok, diffUnreadable: false, nonce, entries, needed, reviewed, attempts, read };
}

// STR-14·15·18: 바뀐 파일 전부가 REVIEWED에 있고 실제로 Read했는지. 문제 없으면 null.
export function checkReviewEvidence(input = {}) {
  return analyzeReviewEvidence(input).ok ? null : unknown('incomplete_review');
}

// C2·D2: 변경분(바뀐 파일·삭제·바이너리·옛 이름) 어디에도 없는 AI 경로는 안전한 글자만이고 200자 이하(escape 전, 해석 2)일 때만 보인다.
// 확인값이 든 경로는 어디서 왔든 보이지 않는다(DIAG-20).
const SAFE_AI_PATH = /^[A-Za-z0-9_.\/@+ -]+$/;
const AI_PATH_MAX = 200;
const emptyList = () => ({ total: 0, items: [], hidden: 0 });

// 증거가 온전하면 null. checkReviewEvidence가 실패할 때만 진단(모양은 diag.test.mjs 머리말).
export function diagnoseReviewEvidence(input = {}) {
  const a = analyzeReviewEvidence(input);
  if (a.ok) return null;
  const diagnosis = {
    version: 1, reason: 'incomplete_review', diffUnreadable: a.diffUnreadable, noReviewedLines: false, malformed: 0, lookalike: 0,
    duplicate: emptyList(), missing: emptyList(), unlisted: emptyList(), notRequired: emptyList(), notRead: emptyList(), readFailed: emptyList(),
    outsideReads: 0,
  };
  if (a.diffUnreadable) return diagnosis; // DIAG-09: 변경분이 없으면 다른 범주는 셀 수 없다

  const inDiff = new Set(a.entries.flatMap((e) => [e.path, e.renamedFrom]).filter(Boolean));
  const skipped = new Set(a.entries.filter((e) => e.skip && e.path).map((e) => e.path));
  const renamedFrom = new Set(a.entries.map((e) => e.renamedFrom).filter(Boolean));
  const hasNonce = (p) => validNonce(a.nonce) && p.includes(a.nonce);
  const shown = (p) => !hasNonce(p) && (inDiff.has(p) || (p.length <= AI_PATH_MAX && SAFE_AI_PATH.test(p)));
  // D5: 보여 줄 수 없는 경로는 hidden, 보여 줄 수 있는 것 중 앞 20개가 items, 나머지는 "외 N개"(total에만 반영)
  const list = (items) => {
    const visible = items.filter((i) => shown(i.path));
    return { total: items.length, items: visible.slice(0, EVIDENCE_LIMIT), hidden: items.length - visible.length };
  };

  const { paths, malformed, lookalike } = a.reviewed;
  const times = new Map();
  for (const p of paths) times.set(p, (times.get(p) ?? 0) + 1);
  const listed = [...times.keys()]; // C5·D9: 처음 적힌 순서, 중복은 한 번만
  const needed = new Set(a.needed);
  const extra = listed.filter((p) => !needed.has(p));
  // 해석 1: Read 범주에는 REVIEWED에 적은 바뀐 파일만. 성공한 Read가 없고 실패한 결과가 있으면 실패, 그 밖은 기록 없음(D6).
  const failedRead = pathsWith(a.attempts, 'error');
  const unread = a.needed.filter((f) => times.has(f) && !a.read.has(f));
  return {
    ...diagnosis,
    noReviewedLines: paths.length + malformed === 0,
    malformed,
    lookalike,
    duplicate: list(listed.filter((p) => times.get(p) > 1).map((path) => ({ path, times: times.get(path) }))),
    missing: list(a.needed.filter((f) => !times.has(f)).map((path) => ({ path }))),
    unlisted: list(extra.filter((p) => !skipped.has(p)).map((path) => (renamedFrom.has(path) ? { path, renamedFrom: true } : { path }))),
    notRequired: list(extra.filter((p) => skipped.has(p)).map((path) => ({ path }))),
    notRead: list(unread.filter((f) => !failedRead.has(f)).map((path) => ({ path }))),
    readFailed: list(unread.filter((f) => failedRead.has(f)).map((path) => ({ path }))),
    outsideReads: a.attempts.filter((r) => r.outside).length,
  };
}

// ── 진단 로그(C11·F1·D7) ──
// 로그 escape 묶음: 원래 글자 하나 → 묶음 하나. 역슬래시를 먼저 \\로(D7), 제어 문자(C0·DEL·C1)는 \n·\r·\xNN 글자로(F1),
// %는 %25, `::`의 두 번째 :는 \x3a(GitHub 워크플로 명령 무력화). 자를 때 묶음 중간에서 끊지 않는다(D3).
const LOG_ESCAPED = /[\\\x00-\x1f\x7f-\x9f]/;
const LOG_MAX = 200;
function logPath(path) {
  const units = [];
  for (const ch of String(path)) {
    const prev = units[units.length - 1];
    units.push(ch === ':' && prev === ':' ? '\\x3a' : ch === '%' ? '%25' : LOG_ESCAPED.test(ch) ? showControl(ch) : ch);
  }
  let len = 0;
  let k = 0;
  while (k < units.length && len + units[k].length <= LOG_MAX) len += units[k++].length;
  return units.slice(0, k).join('') + (k < units.length ? '…' : '');
}

// `::warning::` 한 줄: 범주별 개수만(경로·줄 내용 없음).
function evidenceWarning(d) {
  const parts = [
    d.diffUnreadable && '변경분 파일을 읽을 수 없음',
    d.noReviewedLines && 'REVIEWED 줄 없음',
    d.malformed && `형식 오류 ${d.malformed}개`,
    d.lookalike && `비슷한 줄 ${d.lookalike}개`,
    ...EVIDENCE_LISTS.map(({ key, warn }) => d[key].total && `${warn} ${d[key].total}개`),
    d.outsideReads && `작업 폴더 밖·.git 경로 시도 ${d.outsideReads}건`,
  ].filter(Boolean);
  return `::warning::ai-review 검토 증거 부족: ${parts.join(', ')}`;
}

// `evidence_<범주>=` 상세 줄. 목록 범주는 보여 줄 경로마다 한 줄, 나머지는 `_more`·`_hidden` 개수 줄.
function evidenceLogLines(d) {
  const lines = [];
  if (d.diffUnreadable) lines.push('evidence_diff_unreadable=true');
  if (d.noReviewedLines) lines.push('evidence_no_reviewed_lines=true');
  if (d.malformed) lines.push(`evidence_malformed=${d.malformed}`);
  if (d.lookalike) lines.push(`evidence_lookalike=${d.lookalike}`);
  for (const { key, log } of EVIDENCE_LISTS) {
    const { total, items, hidden } = d[key];
    for (const item of items) lines.push(`evidence_${log}=${logPath(item.path)}${evidenceLabels(item)}${item.times ? ` (${item.times}번)` : ''}`);
    if (total - items.length - hidden) lines.push(`evidence_${log}_more=${total - items.length - hidden}`);
    if (hidden) lines.push(`evidence_${log}_hidden=${hidden}`);
  }
  if (d.outsideReads) lines.push(`evidence_outside_reads=${d.outsideReads}`);
  return lines;
}

// C9: $RUNNER_TEMP/ai-review-evidence.json. 저장소 안에는 쓰지 않는다(DIAG-37). 쓰지 못하면 그 이유(짧은 코드), 썼으면 null.
function writeEvidence(diagnosis, runnerTemp) {
  if (!runnerTemp) return 'RUNNER_TEMP 없음';
  try {
    writeFileSync(join(runnerTemp, EVIDENCE_FILE), `${JSON.stringify(diagnosis)}\n`);
    return null;
  } catch (e) {
    return /^[A-Z0-9_]{1,40}$/.test(e?.code ?? '') ? e.code : '쓰기 실패';
  }
}

// M5: incomplete_review의 어느 조건이 걸렸는지. 판정에는 쓰지 않는다.
// CLI 로그는 2026-11-30부터 diagnoseReviewEvidence(DIAG)가 맡고, 이 함수는 export로만 남는다.
export function evidenceGaps({ text, nonce, diffText, executionJson, workspace } = {}) {
  const needed = filesNeedingReview(diffText);
  const listed = parseReviewed(text, nonce);
  const read = readFiles(executionJson, workspace);
  return {
    needed: needed.length,
    reviewed_format_error: listed === undefined,
    missing_reviewed: needed.filter((f) => !listed?.includes(f)),
    extra_reviewed: (listed ?? []).filter((f) => !needed.includes(f)),
    not_read: needed.filter((f) => !read.has(f)),
  };
}

export function parseCounts(text, nonce) {
  const p1 = countLine(text, 'P1', nonce);
  const p2 = countLine(text, 'P2', nonce);
  return { p1, p2, total: p1 === undefined || p2 === undefined ? undefined : p1 + p2 };
}

function parseMessages(executionJson) {
  if (typeof executionJson !== 'string' || executionJson.trim() === '') return null;
  try {
    const messages = JSON.parse(executionJson);
    return Array.isArray(messages) ? messages : null;
  } catch {
    return null;
  }
}

const lastResultMessage = (messages) => messages.filter((m) => m?.type === 'result').pop();
const isSuccessResult = (m) => m?.subtype === 'success' && m.is_error !== true && typeof m.result === 'string';

// 마지막 result 메시지의 result만 쓴다(subtype이 success일 때만). 프롬프트·도구 결과·중간 글은 쓰지 않는다.
export function extractResultText(executionJson) {
  const messages = parseMessages(executionJson);
  if (!messages) return '';
  const last = lastResultMessage(messages);
  return isSuccessResult(last) ? last.result : '';
}

// G2: 쓴 도구(tool_use)는 모두 allowed 안에 있어야 하고, init 도구 목록에 금지 도구가 없어야 한다.
// 문제 없으면 null. 실행 기록을 읽을 수 없으면 확인할 수 없으므로 판정 불가.
export function checkTools(executionJson, allowed) {
  if (!parseMessages(executionJson)) return unknown('forbidden_tool');
  return forbiddenToolNames(executionJson, allowed).length ? unknown('forbidden_tool') : null;
}

// M1: 걸린 도구 이름(init의 금지 도구 + 허용 밖 tool_use), 처음 나온 순서·중복 없음. 로그용이라 이상한 이름은 <invalid>.
const SAFE_TOOL_NAME = /^[A-Za-z0-9_.-]{1,100}$/;
export function forbiddenToolNames(executionJson, allowed) {
  const messages = parseMessages(executionJson) ?? [];
  const permitted = new Set([...(Array.isArray(allowed) ? allowed : []), ...HELPER_TOOLS]);
  const isForbidden = (name) =>
    typeof name !== 'string' || FORBIDDEN_TOOLS.has(name) || (name.startsWith('mcp__') && FORBIDDEN_MCP.test(name));
  const hits = [];
  for (const m of messages) {
    if (m?.type === 'system' && m.subtype === 'init' && Array.isArray(m.tools)) hits.push(...m.tools.filter(isForbidden));
    if (m?.type === 'assistant') {
      const content = Array.isArray(m.message?.content) ? m.message.content : [];
      hits.push(...content.filter((c) => c?.type === 'tool_use' && !permitted.has(c.name)).map((c) => c.name));
    }
  }
  return [...new Set(hits.map((n) => (typeof n === 'string' && SAFE_TOOL_NAME.test(n) ? n : '<invalid>')))];
}

// F2: PASS는 "표식 PASS + P1 정수 0건"일 때만. P1이 1건 이상이면 BLOCK. 그 밖은 판정 불가.
// STR-03~06: P2도 1건 이상이면 BLOCK.
export function finalVerdict({ verdict, p1Count, p2Count } = {}) {
  if (verdict === 'BLOCK') return 'BLOCK';
  const ok = (n) => Number.isInteger(n) && n >= 0;
  if (verdict !== 'PASS' || !ok(p1Count) || !ok(p2Count)) return 'UNKNOWN';
  return p1Count === 0 && p2Count === 0 ? 'PASS' : 'BLOCK';
}

export function conclusionOf({ verdict, p1Count, p2Count } = {}) {
  return finalVerdict({ verdict, p1Count, p2Count }) === 'PASS' ? 'success' : 'failure';
}

// 아래 문구는 문서·관찰에서 가져온 가정값이다. 시범에서 실제 출력으로 바꾼다(테스트 변경 승인 절차).
const USAGE_LIMIT = /session limit|weekly limit|usage limit|spend limit|API Error: 429|rate_limit_error/i;
// O1: 실측(2026-11-15) — "Failed to authenticate. API Error: 401 …", 토큰에 줄바꿈이 있으면 "Invalid auth token · Fix external auth token …"
const AUTH_FAILED = /OAuth token (revoked|has expired)|does not have access to Claude Code|API Error: 401|authentication_error|Failed to authenticate|Invalid auth token|Fix external auth token/i;
const UPSTREAM = /API Error: 5\d\d|overloaded/i;

export function classifyFailure({ exitCode, stderr, timedOut } = {}) {
  const text = typeof stderr === 'string' ? stderr : '';
  if (timedOut === true) return 'timeout';
  if (exitCode === 0) return null;
  if (/error_max_turns/.test(text)) return 'timeout';
  if (USAGE_LIMIT.test(text)) return 'usage_limit';
  if (AUTH_FAILED.test(text)) return 'auth_failed';
  if (UPSTREAM.test(text)) return 'upstream_error';
  return 'unknown';
}

// conclude: 실행 기록에서 판정을 낸다. 어느 단계에서든 확인이 안 되면 판정 불가(PASS 아님).
export function conclude({ nonce, executionJson, diffText, workspace } = {}) {
  if (!validNonce(nonce)) return { ...unknown('missing_nonce'), findings: undefined };
  const messages = parseMessages(executionJson);
  if (!messages) return { ...unknown('empty_output'), findings: undefined };
  const toolProblem = checkTools(executionJson, ALLOWED_TOOLS);
  if (toolProblem) return { ...toolProblem, findings: undefined };
  const last = lastResultMessage(messages);
  if (!last) return { ...unknown('empty_output'), findings: undefined };
  if (!isSuccessResult(last)) {
    // O1: 구조화된 상태 코드가 401·403이면 문구와 상관없이 인증 실패.
    if (last.api_error_status === 401 || last.api_error_status === 403) return { ...unknown('auth_failed'), findings: undefined };
    // 실패한 result(error_max_turns, is_error 등)의 내용으로 이유를 분류한다.
    return { ...unknown(classifyFailure({ exitCode: 1, stderr: JSON.stringify(last), timedOut: false })), findings: undefined };
  }
  const text = extractResultText(executionJson);
  const parsed = parseVerdict(text, nonce);
  if (parsed.verdict === 'UNKNOWN') return { ...parsed, findings: undefined };
  const counts = parseCounts(text, nonce);
  // G1: 건수 줄도 판정 줄과 같은 엄격한 규칙 — 어느 한쪽이라도 읽지 못하면 판정 불가.
  const questions = parseQuestionCount(text, nonce);
  if (counts.total === undefined || questions === undefined) return { ...unknown('invalid_counts'), findings: undefined };
  // STR-14: 바뀐 파일을 모두 읽었다는 증거가 없으면 BLOCK 표식이어도 판정 불가.
  const evidence = checkReviewEvidence({ text, nonce, diffText, executionJson, workspace });
  if (evidence) return { ...evidence, findings: undefined };
  const verdict = finalVerdict({ verdict: parsed.verdict, p1Count: counts.p1, p2Count: counts.p2 });
  return { verdict, reason: verdict === 'UNKNOWN' ? 'invalid_counts' : '', findings: counts.total, questions };
}

function readExecutionFile(path) {
  if (typeof path !== 'string' || path === '') return '';
  try {
    return readFileSync(path, 'utf8');
  } catch {
    return '';
  }
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  if (process.argv[2] !== 'conclude') {
    process.stderr.write('usage: node verdict.mjs conclude\n');
    process.exit(2);
  }
  const env = process.env;
  const input = {
    nonce: env.NONCE,
    executionJson: readExecutionFile(env.EXECUTION_FILE),
    diffText: readExecutionFile(env.DIFF_FILE),
    workspace: env.GITHUB_WORKSPACE || process.cwd(),
  };
  const result = conclude(input);
  const lines = `verdict=${result.verdict}\nreason=${result.reason}\nfindings=${result.findings ?? ''}\nquestions=${result.questions ?? ''}\n`;
  process.stdout.write(lines);
  if (env.GITHUB_OUTPUT) appendFileSync(env.GITHUB_OUTPUT, lines);
  if (result.reason === 'forbidden_tool') {
    // M1: 실행 기록은 로그에 안 나오므로 걸린 도구 이름만 남긴다.
    const names = forbiddenToolNames(readExecutionFile(env.EXECUTION_FILE), ALLOWED_TOOLS);
    process.stderr.write(`::warning::forbidden_tools=${names.join(',') || '(실행 기록을 읽을 수 없음)'}\n`);
  }
  if (result.reason === 'incomplete_review') {
    // DIAG-01~37: conclude와 같은 입력(결과 글 포함)으로 진단한다. 판정 출력은 위에서 이미 끝났다.
    // M5의 evidence_gaps JSON 로그 줄은 이 진단으로 대체했다(2026-11-30, 재민 결정 A안). evidenceGaps() 함수는 남겨 둔다.
    const diagnosis = diagnoseReviewEvidence({ ...input, text: extractResultText(input.executionJson) });
    if (diagnosis) {
      const failure = writeEvidence(diagnosis, env.RUNNER_TEMP);
      const out = [evidenceWarning(diagnosis), ...evidenceLogLines(diagnosis)];
      // D4·D8: 기록 실패는 별도 경고 한 줄. 로그 상세 줄은 그대로 낸다.
      if (failure) out.push(`::warning::진단 기록을 남기지 못함($RUNNER_TEMP/${EVIDENCE_FILE}, ${failure})`);
      process.stderr.write(`${out.join('\n')}\n`);
    }
  }
  process.exit(result.verdict === 'PASS' ? 0 : 1);
}
