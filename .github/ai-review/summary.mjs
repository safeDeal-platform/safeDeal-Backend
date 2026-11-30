// 요약 댓글 — CIR-05, 06, 10, 11, 13, 14, 15, 23, 24, 26, 27, 32, 34, 36, 39, F1, G2, G4, G6
// CLI:
//   node .github/ai-review/summary.mjs build
//     입력 env: VERDICT, VERDICT_REASON, FINDINGS, QUESTIONS(verdict.mjs conclude 출력), GATE_REASON, HEAD_SHA, DIFF_FILE,
//              RUNNER_TEMP(VERDICT_REASON=incomplete_review면 $RUNNER_TEMP/ai-review-evidence.json 진단을 읽는다. 없거나 깨졌으면 무시)
//     출력: 요약 글(markdown)을 stdout에
//   node .github/ai-review/summary.mjs comment
//     입력 env: BODY_FILE, PR_NUMBER, GITHUB_TOKEN, GITHUB_REPOSITORY, GITHUB_API_URL, GITHUB_EVENT_PATH
//     표식이 있는 github-actions[bot] 요약 댓글 1개를 수정하고, 없으면 새로 단다(CIR-32).
//     PR의 현재 head가 이번 실행 SHA(이벤트 파일의 pull_request.head.sha)와 다르면
//     (옛 커밋 Re-run 등) 댓글을 건드리지 않고 실패한다(CIR-42·L1).
//     실패하면 종료 코드 1(판정은 이미 $GITHUB_STEP_SUMMARY에 있다, CIR-27).
import { existsSync, readFileSync } from 'node:fs';
import { join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

export const SUMMARY_MARKER = '<!-- ai-review-summary -->';
const SUMMARY_AUTHOR = 'github-actions[bot]';

// 판정 불가 이유별 문구. BLOCK·판정 불가 요약에는 "PASS" 글자를 쓰지 않는다.
const REASON_LABELS = {
  fork: '외부 PR은 처리하지 않음', // CIR-15
  author_not_allowed: '허용된 작성자가 아님', // CIR-39
  actor_not_allowed: '커밋한 사람이 허용 목록에 없음', // F1
  empty_diff: '리뷰할 변경 없음', // CIR-11
  too_large: '범위 초과', // CIR-10
  invalid_diff_stats: '변경 정보 이상', // G6
  usage_limit: '사용 한도', // CIR-23
  auth_failed: '인증 실패', // CIR-24
  timeout: '시간/턴 초과', // CIR-14
  no_verdict: '판정 표식 없음', // CIR-26
  multiple_verdicts: '판정 표식 중복', // CIR-26
  invalid_value: '판정 표식 형식 오류', // CIR-26
  // 아래는 CASES.md에 문구가 없어 구현에서 정했다(사람 검토 필요).
  upstream_error: '서비스 오류', // CIR-25
  empty_output: '실행 결과 없음', // CIR-26
  missing_nonce: '판정 확인값 없음', // CIR-26
  forbidden_tool: '허용되지 않은 도구 사용', // G2
  invalid_counts: '지적 수 표식 오류', // G1
  incomplete_review: '검토 증거 부족', // STR-14
};
const UNKNOWN_LABEL = '알 수 없는 오류';

// G4: gate가 거른 이유가 있으면 그것을 쓴다.
export function pickReason({ gateReason, verdictReason } = {}) {
  if (typeof gateReason === 'string' && gateReason !== '') return gateReason;
  if (typeof verdictReason === 'string' && verdictReason !== '') return verdictReason;
  return 'unknown';
}

const shortSha = (sha) => (typeof sha === 'string' && /^[0-9a-f]{7,40}$/i.test(sha) ? sha.slice(0, 7) : '알 수 없음');
// M2: 제어 문자는 지우지 않고 escape로 보여 준다(a<줄바꿈>b.md와 ab.md 구분).
// 역슬래시를 먼저 \\로 바꿔야 실제 줄바꿈(\n 표시)과 "역슬래시+n" 글자(\\n 표시)가 구분된다.
const CONTROL_ESCAPES = { '\\': '\\\\', '\n': '\\n', '\r': '\\r', '\t': '\\t' };
// verdict.mjs의 로그 escape(C11·D7)도 같은 표기를 쓴다.
export const showControl = (ch) => CONTROL_ESCAPES[ch] ?? `\\x${ch.charCodeAt(0).toString(16).padStart(2, '0')}`;
// 코드 칸 escape 묶음: 원래 글자 하나 → 화면 글자 묶음 하나(역슬래시는 \\, 제어 문자는 \n·\xNN 등).
const CODE_ESCAPED = /[\\\x00-\x1f\x7f]/;
const codeUnit = (ch) => (CODE_ESCAPED.test(ch) ? showControl(ch) : ch);
// M3: 백틱은 지우지 않고, 내용의 가장 긴 백틱 연속보다 한 개 긴 구분자로 감싼다.
// 백틱이나 공백으로 시작·끝나면 앞뒤 공백(CommonMark가 코드 스팬 양끝 공백을 한 칸씩 지우므로).
const code = (s) => {
  const text = Array.from(String(s), codeUnit).join('');
  const longest = Math.max(0, ...(text.match(/`+/g) ?? []).map((run) => run.length));
  const fence = '`'.repeat(longest + 1);
  const pad = /^[ `]|[ `]$/.test(text) ? ' ' : '';
  return `${fence}${pad}${text}${pad}${fence}`;
};
const isCount = (n) => Number.isInteger(n) && n >= 0;

// D3: 코드 칸 전체(구분자 백틱·양끝 공백 포함)가 200자를 넘으면 escape 묶음을 자르지 않는 가장 긴 앞부분만 칸에 넣고
// 칸 바로 뒤에 "…". 앞부분이 길어질 때 양끝 공백이 생겼다 없어졌다 하므로 끝까지 한 번 훑으며 맞는 가장 긴 길이를 고른다.
const CODE_MAX = 200;
function clippedCode(s) {
  const chars = Array.from(String(s));
  let fits = 0;
  let len = 0;
  let run = 0;
  let longest = 0;
  let first;
  chars.forEach((ch, k) => {
    const unit = codeUnit(ch);
    len += unit.length;
    run = unit === '`' ? run + 1 : 0;
    longest = Math.max(longest, run);
    first ??= unit[0];
    const pad = /[ `]/.test(first) || /[ `]/.test(unit[unit.length - 1]) ? 2 : 0;
    if (2 * (longest + 1) + pad + len <= CODE_MAX) fits = k + 1;
  });
  return fits === chars.length ? code(s) : `${code(chars.slice(0, fits).join(''))}…`;
}

// ── 검토 증거 진단(DIAG-01~37): verdict.mjs conclude가 쓰고 요약이 읽는다 ──
export const EVIDENCE_FILE = 'ai-review-evidence.json'; // C9: $RUNNER_TEMP 아래
export const EVIDENCE_LIMIT = 20; // C3·D5: 범주마다 보여 주는 경로 수
// 목록 범주. 순서는 로그 경고·상세 줄·댓글이 모두 같다(DIAG-10).
// key: 진단 JSON 이름, log: `evidence_<log>=` 줄 이름, warn: `::warning::` 줄 이름, title: 댓글 제목
export const EVIDENCE_LISTS = [
  { key: 'duplicate', log: 'duplicate', warn: '중복', title: '두 번 적힌 경로' },
  { key: 'missing', log: 'missing', warn: 'REVIEWED에 없는 바뀐 파일', title: 'REVIEWED 줄에 없는 바뀐 파일' },
  { key: 'unlisted', log: 'unlisted', warn: '변경분에 없는 경로', title: '변경분에 없는 경로' },
  { key: 'notRequired', log: 'not_required', warn: '안 적어도 되는 파일', title: '삭제·바이너리라 안 적어도 되는 파일' },
  { key: 'notRead', log: 'not_read', warn: 'Read 기록 없음', title: 'REVIEWED에 적었지만 Read 기록 없음' },
  { key: 'readFailed', log: 'read_failed', warn: 'Read 실패', title: 'Read가 실패함' },
];
// 경로 뒤 이름표(로그·댓글 같은 글자). C10: 앞뒤 공백(해석 4: 변경분 쪽 경로에서만 생긴다)이 있다고 보이게만 한다 —
// 판정 규칙은 그대로. C7: 이름 바뀌기 전 경로. 횟수 이름표 "(n번)"은 로그와 댓글의 띄어쓰기가 달라 각자 붙인다.
export const evidenceLabels = (item) =>
  `${item.path !== item.path.trim() ? ' (앞뒤 공백)' : ''}${item.renamedFrom ? ' (이름 바뀌기 전 경로)' : ''}`;

// DIAG-29: 파일이 깨졌거나 모양이 틀리면 진단을 쓰지 않는다. 항목 수 상한도 본다(댓글 길이 보호).
const isEvidenceItem = (i) => typeof i?.path === 'string' && i.path !== ''
  && (i.times === undefined || (Number.isInteger(i.times) && i.times > 1)) && (i.renamedFrom === undefined || i.renamedFrom === true);
const isEvidenceList = (l) => typeof l === 'object' && l !== null && isCount(l.total) && isCount(l.hidden) && Array.isArray(l.items)
  && l.items.length <= EVIDENCE_LIMIT && l.items.length + l.hidden <= l.total && l.items.every(isEvidenceItem);
function isEvidence(e) {
  return typeof e === 'object' && e !== null && e.version === 1 && e.reason === 'incomplete_review'
    && typeof e.diffUnreadable === 'boolean' && typeof e.noReviewedLines === 'boolean'
    && [e.malformed, e.lookalike, e.outsideReads].every(isCount)
    && EVIDENCE_LISTS.every(({ key }) => isEvidenceList(e[key]));
}

// 경로는 모두 코드 칸 안(C8·DIAG-22), 칸 밖 글자는 이 함수가 정한 고정 문구와 숫자뿐.
const evidenceItem = (item) => `- ${clippedCode(item.path)}${evidenceLabels(item)}${item.times ? `(${item.times}번)` : ''}`;

function evidenceBlocks(e) {
  const out = [];
  if (e.diffUnreadable) out.push('변경분 파일을 읽을 수 없어 바뀐 파일 목록을 만들 수 없음');
  if (e.noReviewedLines) out.push('REVIEWED 줄이 하나도 없음');
  if (e.malformed) out.push(`형식이 틀린 REVIEWED 줄 ${e.malformed}개`);
  if (e.lookalike) out.push(`모양은 비슷하지만 인정되지 않은 줄 ${e.lookalike}개`);
  for (const { key, title } of EVIDENCE_LISTS) {
    const { total, items, hidden } = e[key];
    if (total === 0) continue;
    const more = total - items.length - hidden; // D5: total = items + hidden + 외
    out.push([
      `${title}(${total}개):`,
      ...items.map(evidenceItem),
      ...(more ? [`- 외 ${more}개`] : []),
      ...(hidden ? [`- 표시 안 함 ${hidden}개(변경분에 없고 안전하지 않은 경로)`] : []),
    ].join('\n'));
  }
  if (e.outsideReads) out.push(`작업 폴더 밖·.git 경로 시도 ${e.outsideReads}건`);
  return out;
}

export function buildSummary({ verdict, reason, sha, reviewedFiles, findingCount, questionCount, resolved, evidence } = {}) {
  const files = Array.isArray(reviewedFiles) ? reviewedFiles : [];
  const done = Array.isArray(resolved) ? resolved : [];
  const out = [SUMMARY_MARKER, '## ai-review', `기준 SHA: ${shortSha(sha)}`];

  if (verdict === 'PASS' || verdict === 'BLOCK') {
    out.push(`판정: ${verdict}`);
    out.push(`지적 수: ${isCount(findingCount) ? findingCount : '알 수 없음'}`);
    out.push(`질문(P3): ${isCount(questionCount) ? `${questionCount}건` : '알 수 없음'}`);
    out.push(files.length ? `검토 범위(${files.length}개 파일):\n${files.map((f) => `- ${code(f)}`).join('\n')}` : '검토 범위: 없음');
  } else {
    // 판정 불가(Q4): 일부만 보았거나 보지 못했으므로 검토 범위를 확인된 것으로 적지 않는다.
    out.push(`판정 불가: ${REASON_LABELS[reason] ?? UNKNOWN_LABEL}`);
    out.push('검토 범위: 확인되지 않음');
    // DIAG-30: 진단은 검토 증거 부족일 때만 보여 준다.
    if (reason === 'incomplete_review' && isEvidence(evidence)) out.push(...evidenceBlocks(evidence));
  }

  if (done.length) out.push(`해결됨:\n${done.map((r) => `- ${String(r).replace(/[\r\n]+/g, ' ')}`).join('\n')}`);
  return `${out.join('\n\n')}\n`;
}

// CIR-32: GITHUB_TOKEN으로 단(작성자 github-actions[bot]) 표식 댓글 중 가장 먼저 단 것의 id. 없으면 null.
export function findSummaryComment(comments) {
  if (!Array.isArray(comments)) return null;
  const found = comments.find(
    (c) => c?.user?.login === SUMMARY_AUTHOR && typeof c.body === 'string' && c.body.startsWith(SUMMARY_MARKER),
  );
  return found ? found.id : null;
}

// CIR-41: git이 C 방식으로 인용한 경로("..." 안의 \NNN 8진수 바이트, \t, \", \\ 등)를 실제 경로로 되돌린다.
const ESCAPES = { a: 7, b: 8, t: 9, n: 10, v: 11, f: 12, r: 13, '"': 34, '\\': 92 };
export function unquoteGitPath(s) {
  const bytes = [];
  for (let i = 0; i < s.length; i++) {
    if (s[i] !== '\\') {
      bytes.push(...Buffer.from(s[i], 'utf8'));
    } else if (/^[0-7]{3}$/.test(s.slice(i + 1, i + 4))) {
      bytes.push(parseInt(s.slice(i + 1, i + 4), 8));
      i += 3;
    } else {
      const c = s[++i] ?? '';
      bytes.push(...(c in ESCAPES ? [ESCAPES[c]] : Buffer.from(c, 'utf8')));
    }
  }
  return Buffer.from(bytes).toString('utf8');
}

// 변경분 파일(git diff 출력)의 `diff --git a/<경로> b/<경로>` 줄에서 바뀐 파일 경로(b쪽)를 읽는다.
export function filesFromDiff(diffText) {
  const files = [];
  for (const line of String(diffText ?? '').split(/\r?\n/)) {
    const quoted = line.match(/^diff --git .* "b\/((?:[^"\\]|\\.)*)"$/);
    const path = quoted ? unquoteGitPath(quoted[1]) : line.match(/^diff --git "?a\/.*?"? b\/(.*)$/)?.[1];
    if (path && !files.includes(path)) files.push(path);
  }
  return files;
}

// CIR-42: 이번 실행 SHA와 PR 현재 head가 둘 다 온전한 SHA이고 같을 때만 최신 실행이다. 확인할 수 없으면 오래된 실행으로 본다.
const FULL_SHA = /^[0-9a-f]{40}$/;

// CIR-42·L1: GitHub가 넣어 주는 이벤트 JSON에서 이번 실행의 PR head SHA를 읽는다. 읽을 수 없으면 undefined.
export function runShaFromEvent(eventText) {
  try {
    const sha = JSON.parse(eventText)?.pull_request?.head?.sha;
    return typeof sha === 'string' ? sha : undefined;
  } catch {
    return undefined;
  }
}
export function isStaleHead({ runSha, currentHeadSha } = {}) {
  return !(FULL_SHA.test(runSha ?? '') && FULL_SHA.test(currentHeadSha ?? '') && runSha === currentHeadSha);
}

// DIAG-29: 진단 파일이 없거나 JSON이 아니면 undefined(요약은 "검토 증거 부족"만 쓰고 계속한다).
function readEvidence(runnerTemp) {
  if (!runnerTemp) return undefined;
  try {
    return JSON.parse(readFileSync(join(runnerTemp, EVIDENCE_FILE), 'utf8'));
  } catch {
    return undefined;
  }
}

function buildFromEnv(env) {
  const gateReason = env.GATE_REASON ?? '';
  // gate가 걸렀으면 Claude를 부르지 않았으므로 판정은 판정 불가다.
  const verdict = gateReason === '' && (env.VERDICT === 'PASS' || env.VERDICT === 'BLOCK') ? env.VERDICT : 'UNKNOWN';
  const findings = /^(0|[1-9]\d*)$/.test(env.FINDINGS ?? '') ? Number(env.FINDINGS) : undefined;
  const questions = /^(0|[1-9]\d*)$/.test(env.QUESTIONS ?? '') ? Number(env.QUESTIONS) : undefined;
  const diffFile = env.DIFF_FILE || '.git/ai-review-pr.diff';
  const reviewedFiles = existsSync(diffFile) ? filesFromDiff(readFileSync(diffFile, 'utf8')) : [];
  return buildSummary({
    verdict,
    reason: pickReason({ gateReason, verdictReason: env.VERDICT_REASON }),
    sha: env.HEAD_SHA,
    reviewedFiles,
    findingCount: findings,
    questionCount: questions,
    resolved: [],
    // DIAG-30: 판정 이유가 다르면 진단 파일을 읽지 않는다.
    evidence: env.VERDICT_REASON === 'incomplete_review' ? readEvidence(env.RUNNER_TEMP) : undefined,
  });
}

async function github(env, method, path, body) {
  const res = await fetch(`${env.GITHUB_API_URL || 'https://api.github.com'}${path}`, {
    method,
    headers: {
      Accept: 'application/vnd.github+json',
      Authorization: `Bearer ${env.GITHUB_TOKEN}`,
      'X-GitHub-Api-Version': '2022-11-28',
      ...(body ? { 'Content-Type': 'application/json' } : {}),
    },
    body: body ? JSON.stringify(body) : undefined,
  });
  if (!res.ok) throw new Error(`${method} ${path} → HTTP ${res.status}`);
  return res.json();
}

async function upsertComment(env) {
  const repo = env.GITHUB_REPOSITORY;
  const pr = env.PR_NUMBER;
  if (!env.GITHUB_TOKEN || !/^[\w.-]+\/[\w.-]+$/.test(repo ?? '') || !/^[1-9]\d*$/.test(pr ?? '')) {
    throw new Error('GITHUB_TOKEN·GITHUB_REPOSITORY·PR_NUMBER가 필요하다');
  }
  const runSha = env.GITHUB_EVENT_PATH && existsSync(env.GITHUB_EVENT_PATH)
    ? runShaFromEvent(readFileSync(env.GITHUB_EVENT_PATH, 'utf8'))
    : undefined;
  const current = await github(env, 'GET', `/repos/${repo}/pulls/${pr}`);
  if (isStaleHead({ runSha, currentHeadSha: current?.head?.sha })) {
    throw new Error(`오래된 실행이라 요약 댓글을 고치지 않는다(실행 ${runSha ?? '?'}, 현재 head ${current?.head?.sha ?? '?'})`);
  }
  const body = readFileSync(env.BODY_FILE, 'utf8');
  const comments = [];
  for (let page = 1; ; page++) {
    const batch = await github(env, 'GET', `/repos/${repo}/issues/${pr}/comments?per_page=100&page=${page}`);
    comments.push(...batch);
    if (batch.length < 100) break;
  }
  const id = findSummaryComment(comments);
  if (id === null) await github(env, 'POST', `/repos/${repo}/issues/${pr}/comments`, { body });
  else await github(env, 'PATCH', `/repos/${repo}/issues/comments/${id}`, { body });
  process.stdout.write(id === null ? '요약 댓글을 새로 달았다\n' : `요약 댓글 ${id}을 수정했다\n`);
}

if (process.argv[1] && resolve(process.argv[1]) === fileURLToPath(import.meta.url)) {
  const mode = process.argv[2];
  if (mode === 'build') {
    process.stdout.write(buildFromEnv(process.env));
  } else if (mode === 'comment') {
    upsertComment(process.env).catch((e) => {
      process.stderr.write(`::error::요약 댓글 등록 실패: ${e.message}\n`);
      process.exit(1);
    });
  } else {
    process.stderr.write('usage: node summary.mjs build|comment\n');
    process.exit(2);
  }
}
