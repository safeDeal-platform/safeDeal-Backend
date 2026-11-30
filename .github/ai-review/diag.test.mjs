// 검토 증거 진단 — DIAG-01~37 (C1~C13, 테스트 리뷰 결정 F1~F3·D1~D9). CASES.md "검토 증거 진단" 섹션.
// incomplete_review로 끝날 때 어떤 파일이 왜 증거 부족인지 로그·진단 파일·요약 댓글에 남긴다. 판정은 바꾸지 않는다.
//
// 이 테스트가 정하는 인터페이스
//   verdict.mjs  diagnoseReviewEvidence({ text, nonce, diffText, executionJson, workspace }) → null | 진단
//                (checkReviewEvidence와 같은 입력. 증거가 온전하면 null, checkReviewEvidence가 실패할 때만 진단)
//   verdict.mjs conclude CLI  incomplete_review면 stderr에 `::warning::` 한 줄(범주별 개수) + `evidence_<범주>=…` 줄,
//                $RUNNER_TEMP/ai-review-evidence.json에 진단 JSON. 기록하지 못하면(RUNNER_TEMP 없음 포함) 파일 없이
//                "진단 기록을 남기지 못함" `::warning::` 한 줄을 더 낸다(D4·D8). stdout·GITHUB_OUTPUT은 기존 네 줄 그대로.
//   summary.mjs  buildSummary({ …, evidence: 진단 }) — reason이 incomplete_review일 때만 진단 목록을 보여 준다.
//   summary.mjs build CLI  VERDICT_REASON=incomplete_review면 $RUNNER_TEMP/ai-review-evidence.json을 읽는다.
//
// 진단 JSON 모양(목록 범주는 모두 { total, items, hidden }):
//   { version: 1, reason: 'incomplete_review', diffUnreadable, noReviewedLines, malformed, lookalike,
//     duplicate: { total, items: [{ path, times }], hidden }, missing, unlisted: { …, items: [{ path, renamedFrom? }] },
//     notRequired, notRead, readFailed, outsideReads }
//   total = 그 범주의 정확한 수 = items 수 + hidden + "외 N개"의 N (D5)
//   items = 보여 줄 수 있는 경로 중 앞 20개, hidden = 변경분 어디에도 없고 안전하지 않은 AI 경로 수(C2·D2·D5).
// 표시 길이(D3): 댓글 한 항목의 코드 칸은 escape 뒤 글자 + 구분자(백틱·양끝 공백)까지 200자 이하. 넘으면 escape 묶음을
//   자르지 않는 가장 긴 앞부분만 코드 칸에 넣고 칸 바로 뒤에 "…". 로그는 구분자가 없어 escape 뒤 200자 + "…".
import { test, after } from 'node:test';
import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import * as verdictApi from './verdict.mjs';
import * as summaryApi from './summary.mjs';

const N = 'a1b2c3d4'; // 테스트용 가짜 확인값
const WS = '/home/runner/work/repo/repo';
const SHA = '0123456789abcdef0123456789abcdef01234567';
const FOUR = 'verdict=UNKNOWN\nreason=incomplete_review\nfindings=\nquestions=\n';
const EVIDENCE_FILE = 'ai-review-evidence.json';
const none = { total: 0, items: [], hidden: 0 };

// ── 변경분 픽스처 (strict.test.mjs와 같은 모양) ──
const tab = (p) => (p.includes(' ') ? '\t' : ''); // git은 공백 경로의 ---/+++ 헤더 끝에 탭을 붙인다
const modified = (p) => `diff --git a/${p} b/${p}\nindex 1..2 100644\n--- a/${p}${tab(p)}\n+++ b/${p}${tab(p)}\n@@ -1 +1 @@\n-a\n+b`;
const added = (p) => `diff --git a/${p} b/${p}\nnew file mode 100644\nindex 0..2\n--- /dev/null\n+++ b/${p}\n@@ -0,0 +1 @@\n+b`;
const deleted = (p) => `diff --git a/${p} b/${p}\ndeleted file mode 100644\nindex 1..0\n--- a/${p}\n+++ /dev/null\n@@ -1 +0,0 @@\n-a`;
const binary = (p) => `diff --git a/${p} b/${p}\nnew file mode 100644\nindex 0..2\nBinary files /dev/null and b/${p} differ`;
const renamed = (from, to) => `diff --git a/${from} b/${to}\nsimilarity index 90%\nrename from ${from}\nrename to ${to}`;
// git의 C 방식 인용("…" 안의 \NNN·\n·\"·\\)으로 쓴 수정 블록
const gitQuote = (s) => [...Buffer.from(s, 'utf8')].map((b) => {
  const c = String.fromCharCode(b);
  if (c === '"' || c === '\\') return `\\${c}`;
  if (c === '\n') return '\\n';
  if (c === '\t') return '\\t';
  return b < 0x20 || b >= 0x7f ? `\\${b.toString(8).padStart(3, '0')}` : c;
}).join('');
const quotedModified = (p) => {
  const q = gitQuote(p);
  return `diff --git "a/${q}" "b/${q}"\nindex 1..2 100644\n--- "a/${q}"\n+++ "b/${q}"\n@@ -1 +1 @@\n-a\n+b`;
};
// core.quotePath 기본값의 git 출력: 이름 변경 헤더와 rename from/to 줄을 모두 인용한다.
// 예: rename from "src/\354\230\233.java"
const quotedRenamed = (from, to) => {
  const [f, t] = [gitQuote(from), gitQuote(to)];
  return `diff --git "a/${f}" "b/${t}"\nsimilarity index 90%\nrename from "${f}"\nrename to "${t}"`;
};
const diffOf = (...blocks) => blocks.join('\n');
const DIFF = diffOf(modified('src/A.java'), added('src/ATest.java'), deleted('src/Old.java'));

// ── 실행 기록 픽스처 ──
let seq = 0;
const init = (tools) => ({ type: 'system', subtype: 'init', tools });
const readUse = (id, filePath) => ({ type: 'assistant', message: { content: [{ type: 'tool_use', id, name: 'Read', input: { file_path: filePath } }] } });
const toolResult = (id, { isError = false, content = '1\tcode' } = {}) => ({
  type: 'user', message: { content: [{ type: 'tool_result', tool_use_id: id, content: isError ? 'File does not exist.' : content, ...(isError ? { is_error: true } : {}) }] },
});
const read = (filePath, content) => { const id = `r${++seq}`; return [readUse(id, filePath), toolResult(id, { content })]; };
const failedRead = (filePath) => { const id = `r${++seq}`; return [readUse(id, filePath), toolResult(id, { isError: true })]; };
const unansweredRead = (filePath) => readUse(`r${++seq}`, filePath);
const grep = (path) => ({ type: 'assistant', message: { content: [{ type: 'tool_use', id: `g${++seq}`, name: 'Grep', input: { pattern: 'x', path } }] } });
const use = (name) => ({ type: 'assistant', message: { content: [{ type: 'tool_use', id: `u${++seq}`, name, input: {} }] } });
const result = (text) => ({ type: 'result', subtype: 'success', result: text });
const reviewed = (...paths) => paths.map((p) => `REVIEWED[${N}]: ${p}`);
const readBoth = () => [read(`${WS}/src/A.java`), read(`${WS}/src/ATest.java`)];

// 한 번의 리뷰 실행. lines = REVIEWED 등 결과 글 앞부분, verdict가 null이면 판정 줄을 쓰지 않는다.
function scenario({ diff = DIFF, lines = reviewed('src/A.java', 'src/ATest.java'), reads = readBoth(), tools = ['Read'], p1 = 0, verdict = 'PASS', summary = [] } = {}) {
  const text = [...summary, ...lines, `P1[${N}]: ${p1}`, `P2[${N}]: 0`, `P3[${N}]: 0`, ...(verdict ? [`VERDICT[${N}]: ${verdict}`] : [])].join('\n');
  const executionJson = JSON.stringify([init(tools), ...reads, result(text)].flat());
  return { text, nonce: N, diffText: diff, executionJson, workspace: WS };
}

function diagnose(input) {
  assert.equal(typeof verdictApi.diagnoseReviewEvidence, 'function', 'verdict.mjs가 diagnoseReviewEvidence를 내보내야 한다');
  return verdictApi.diagnoseReviewEvidence(input);
}

// ── CLI: conclude → (진단 파일) → summary build ──
const VERDICT_CLI = fileURLToPath(new URL('./verdict.mjs', import.meta.url));
const SUMMARY_CLI = fileURLToPath(new URL('./summary.mjs', import.meta.url));
const dir = mkdtempSync(join(tmpdir(), 'ai-review-diag-'));
after(() => rmSync(dir, { recursive: true, force: true }));

// DIAG-37: RUNNER_TEMP는 언제나 임시 폴더. 저장소 안에 진단 파일을 만들지 않는다.
function conclude(s, env = {}) {
  const sub = mkdtempSync(join(dir, 'run-'));
  const runnerTemp = join(sub, 'runner-temp');
  mkdirSync(runnerTemp);
  const diffPath = join(sub, 'pr.diff');
  const execPath = join(sub, 'exec.json');
  const output = join(sub, 'github-output.txt');
  writeFileSync(diffPath, s.diffText);
  writeFileSync(execPath, s.executionJson);
  writeFileSync(output, '');
  const r = spawnSync(process.execPath, [VERDICT_CLI, 'conclude'], {
    env: { PATH: process.env.PATH, NONCE: N, EXECUTION_FILE: execPath, DIFF_FILE: diffPath, GITHUB_WORKSPACE: WS, GITHUB_OUTPUT: output, RUNNER_TEMP: runnerTemp, ...env },
    encoding: 'utf8',
    cwd: sub,
  });
  const evidencePath = join(env.RUNNER_TEMP ?? runnerTemp, EVIDENCE_FILE);
  const evidenceRaw = existsSync(evidencePath) ? readFileSync(evidencePath, 'utf8') : null;
  return { status: r.status, out: r.stdout, err: r.stderr, output: readFileSync(output, 'utf8'), evidenceRaw, runnerTemp, diffPath, sub };
}
const outValue = (r, key) => r.out.match(new RegExp(`^${key}=(.*)$`, 'm'))?.[1] ?? '';

// F3: 댓글을 만들 때마다 확인값이 없는지 본다.
function summaryOf(r, env = {}) {
  const s = spawnSync(process.execPath, [SUMMARY_CLI, 'build'], {
    env: {
      PATH: process.env.PATH, VERDICT: outValue(r, 'verdict'), VERDICT_REASON: outValue(r, 'reason'), FINDINGS: outValue(r, 'findings'),
      QUESTIONS: outValue(r, 'questions'), GATE_REASON: '', HEAD_SHA: SHA, DIFF_FILE: r.diffPath, RUNNER_TEMP: r.runnerTemp, ...env,
    },
    encoding: 'utf8',
    cwd: r.sub,
  });
  assert.equal(s.status, 0, `summary build 실패: ${s.stderr}`);
  assert.ok(!s.stdout.includes(N), '댓글에 확인값이 보이면 안 된다');
  return s.stdout;
}

// F1: CR 단독도 줄 끝으로 본다(로그 화면은 CR에서 줄을 바꾼다).
const errLines = (r) => r.err.split(/\r\n|\r|\n/);
const warnings = (r) => errLines(r).filter((l) => l.startsWith('::warning::'));
const evidenceLines = (r, cat) => errLines(r).filter((l) => l.startsWith(cat ? `evidence_${cat}=` : 'evidence_'));
// 요약 댓글은 빈 줄로 구역을 나눈다. heading으로 시작하는 구역 하나를 돌려준다.
const block = (comment, heading) => (comment.split('\n\n').find((b) => b.startsWith(heading)) ?? '').replace(/\n+$/, '');
const item = (path) => `- \`${path}\``; // 백틱·앞뒤 공백 없는 경로의 목록 줄
const outsideCode = (comment) => comment.replace(/(`+)[\s\S]*?\1/g, '');
const itemLines = (b) => b.split('\n').filter((l) => l.startsWith('- `'));
const moreOf = (b) => Number(b.match(/외 (\d+)개/)?.[1] ?? 0);

// 진단이 실제로 나왔다는 공통 확인: 판정은 그대로, 경고 줄 수, 진단 파일, 확인값 누출 없음(F3).
function assertDiagnosed(r, { warningCount = 1, file = true } = {}) {
  assert.equal(r.out, FOUR, '판정 출력은 정확히 기존 네 줄');
  assert.equal(r.output, FOUR, 'GITHUB_OUTPUT도 정확히 기존 네 줄');
  assert.equal(r.status, 1);
  assert.equal(warnings(r).length, warningCount, `::warning:: ${warningCount}줄이어야 한다\n${r.err}`);
  if (file) assert.ok(r.evidenceRaw, `$RUNNER_TEMP/${EVIDENCE_FILE}이 있어야 한다`);
  else assert.equal(r.evidenceRaw, null);
  assert.ok(!r.err.includes(N), '로그에 확인값이 보이면 안 된다');
  assert.ok(!(r.evidenceRaw ?? '').includes(N), '진단 파일에 확인값이 있으면 안 된다');
}

// ── DIAG-01~13 범주별 진단 ──

test('DIAG-01 REVIEWED에 A만 적으면 ATest가 "REVIEWED에 없는 바뀐 파일"로 로그·파일·댓글에 나온다', () => {
  const s = scenario({ lines: reviewed('src/A.java') });
  const r = conclude(s);
  assertDiagnosed(r);
  assert.match(warnings(r)[0], /REVIEWED에 없는 바뀐 파일 1개/);
  assert.deepEqual(evidenceLines(r, 'missing'), ['evidence_missing=src/ATest.java']);
  assert.deepEqual(JSON.parse(r.evidenceRaw), diagnose(s), '진단 파일 = diagnoseReviewEvidence 결과');
  const c = summaryOf(r);
  assert.match(c, /판정 불가: 검토 증거 부족/);
  assert.match(c, /검토 범위: 확인되지 않음/);
  assert.equal(block(c, 'REVIEWED 줄에 없는 바뀐 파일(1개):'), `REVIEWED 줄에 없는 바뀐 파일(1개):\n${item('src/ATest.java')}`);
});

test('DIAG-01 buildSummary는 evidence를 받아 범주별 목록을 쓴다', () => {
  const evidence = diagnose(scenario({ lines: reviewed('src/A.java') }));
  const c = summaryApi.buildSummary({ verdict: 'UNKNOWN', reason: 'incomplete_review', sha: SHA, evidence, resolved: [] });
  assert.equal(block(c, 'REVIEWED 줄에 없는 바뀐 파일(1개):'), `REVIEWED 줄에 없는 바뀐 파일(1개):\n${item('src/ATest.java')}`);
});

test('DIAG-02 변경분에 없는 경로(안전한 글자)는 그대로 보여 준다', () => {
  const r = conclude(scenario({ lines: reviewed('src/A.java', 'src/ATest.java', 'src/Ghost.java') }));
  assertDiagnosed(r);
  assert.match(warnings(r)[0], /변경분에 없는 경로 1개/);
  assert.deepEqual(evidenceLines(r, 'unlisted'), ['evidence_unlisted=src/Ghost.java']);
  assert.equal(block(summaryOf(r), '변경분에 없는 경로(1개):'), `변경분에 없는 경로(1개):\n${item('src/Ghost.java')}`);
});

test('DIAG-02·C2 안전하지 않은 글자·200자 넘는 AI 경로는 개수만 센다', () => {
  const long = `src/${'g'.repeat(197)}`; // 201자, 안전한 글자
  const s = scenario({ lines: reviewed('src/A.java', 'src/ATest.java', 'src/<b>.java', 'src/x;y.java', long) });
  const d = diagnose(s);
  assert.deepEqual(d.unlisted, { total: 3, items: [], hidden: 3 });
  const r = conclude(s);
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.match(block(c, '변경분에 없는 경로(3개):'), /표시 안 함 3개/);
  for (const text of [r.err, r.evidenceRaw, c]) {
    assert.ok(!text.includes('<b>') && !text.includes('x;y') && !text.includes(long), text);
  }
});

test('DIAG-02·C2 경계: AI 경로 200자는 보이고 201자는 숨긴다. 공백·+는 안전, 한글은 숨긴다', () => {
  const p200 = `src/${'h'.repeat(196)}`;
  const p201 = `src/${'k'.repeat(197)}`;
  const s = scenario({ lines: reviewed('src/A.java', 'src/ATest.java', p200, p201, 'src/my file.java', 'src/a+b.java', 'src/유령.java') });
  assert.deepEqual(diagnose(s).unlisted, { total: 5, items: [{ path: p200 }, { path: 'src/my file.java' }, { path: 'src/a+b.java' }], hidden: 2 });
  const r = conclude(s);
  assertDiagnosed(r);
  // 해석 2(승인 2026-11-27): 200자 AI 경로는 숨기지 않는다. 로그는 그대로, 댓글은 D3로 198자 + "…"
  assert.deepEqual(evidenceLines(r, 'unlisted'), [p200, 'src/my file.java', 'src/a+b.java'].map((p) => `evidence_unlisted=${p}`));
  const b = block(summaryOf(r), '변경분에 없는 경로(5개):');
  assert.ok(b.includes(item('src/my file.java')) && b.includes(item('src/a+b.java')), b);
  assert.ok(b.includes('- `' + p200.slice(0, 198) + '`…'), b);
  assert.ok(!b.includes('k'.repeat(197)) && !b.includes('유령'), b);
  assert.match(b, /표시 안 함 2개/);
});

test('DIAG-02·D5 위험한 경로는 전부 hidden, 안전한 경로 앞 20개가 items, 나머지는 "외 N개"', () => {
  const safe = Array.from({ length: 25 }, (_, i) => `src/S${String(i).padStart(2, '0')}.java`);
  const risky = Array.from({ length: 5 }, (_, i) => `src/<r${i}>.java`);
  const lines = reviewed('src/A.java', 'src/ATest.java', ...risky.slice(0, 2), ...safe, ...risky.slice(2));
  const d = diagnose(scenario({ lines }));
  assert.deepEqual(d.unlisted, { total: 30, items: safe.slice(0, 20).map((path) => ({ path })), hidden: 5 });
  const r = conclude(scenario({ lines }));
  assertDiagnosed(r);
  const b = block(summaryOf(r), '변경분에 없는 경로(30개):');
  assert.equal(itemLines(b).length, 20);
  assert.equal(moreOf(b), 5);
  assert.match(b, /표시 안 함 5개/);
  assert.equal(itemLines(b).length + 5 + moreOf(b), 30, 'total = items + hidden + 외');
});

test('DIAG-03 두 번 적힌 경로는 횟수와 함께 한 번만, 빠진 파일로 다시 적지 않는다', () => {
  const s = scenario({ lines: reviewed('src/A.java', 'src/A.java', 'src/ATest.java') });
  assert.deepEqual(diagnose(s).duplicate, { total: 1, items: [{ path: 'src/A.java', times: 2 }], hidden: 0 });
  assert.deepEqual(diagnose(s).missing, none);
  const r = conclude(s);
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'duplicate'), ['evidence_duplicate=src/A.java (2번)']);
  const c = summaryOf(r);
  assert.equal(block(c, '두 번 적힌 경로(1개):'), '두 번 적힌 경로(1개):\n- `src/A.java`(2번)');
  assert.doesNotMatch(c, /REVIEWED 줄에 없는 바뀐 파일/);
});

test('DIAG-03·D2 변경분 경로와 글자가 같으면 안전하지 않은 글자여도 보여 준다(한글 바뀐 파일 중복, 한글 옛 이름)', () => {
  const diff = diffOf(DIFF, quotedModified('docs/한글.md'), quotedRenamed('src/옛.java', 'src/새.java'));
  const s = scenario({ diff, lines: reviewed('src/A.java', 'src/ATest.java', 'docs/한글.md', 'docs/한글.md', 'src/옛.java'), reads: [...readBoth(), read(`${WS}/docs/한글.md`)] });
  const d = diagnose(s);
  assert.deepEqual(d.duplicate, { total: 1, items: [{ path: 'docs/한글.md', times: 2 }], hidden: 0 });
  assert.deepEqual(d.unlisted, { total: 1, items: [{ path: 'src/옛.java', renamedFrom: true }], hidden: 0 });
  const r = conclude(s);
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.equal(block(c, '두 번 적힌 경로(1개):'), '두 번 적힌 경로(1개):\n- `docs/한글.md`(2번)');
  assert.equal(block(c, '변경분에 없는 경로(1개):'), '변경분에 없는 경로(1개):\n- `src/옛.java` (이름 바뀌기 전 경로)');
});

test('DIAG-03·D9 지어낸 경로를 두 번 적으면 "두 번 적힌 경로"와 "변경분에 없는 경로"(1개) 양쪽에 나온다', () => {
  const s = scenario({ lines: reviewed('src/A.java', 'src/ATest.java', 'src/Ghost.java', 'src/Ghost.java', 'src/<x>.java', 'src/<x>.java') });
  const d = diagnose(s);
  assert.deepEqual(d.duplicate, { total: 2, items: [{ path: 'src/Ghost.java', times: 2 }], hidden: 1 });
  assert.deepEqual(d.unlisted, { total: 2, items: [{ path: 'src/Ghost.java' }], hidden: 1 });
  const r = conclude(s);
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'unlisted'), ['evidence_unlisted=src/Ghost.java']);
  const c = summaryOf(r);
  assert.match(block(c, '두 번 적힌 경로(2개):'), /`src\/Ghost\.java`\(2번\)/);
  assert.match(block(c, '변경분에 없는 경로(2개):'), /`src\/Ghost\.java`/);
});

test('DIAG-04 형식이 틀린 REVIEWED 줄은 개수만, 줄 내용은 어디에도 안 나온다', () => {
  const s = scenario({ lines: [`REVIEWED[${N}]:src/Malformed.java`, `REVIEWED[${N}]: `] });
  const d = diagnose(s);
  assert.equal(d.malformed, 2);
  assert.deepEqual(d.missing.items.map((i) => i.path), ['src/A.java', 'src/ATest.java']);
  const r = conclude(s);
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.match(c, /형식이 틀린 REVIEWED 줄 2개/);
  assert.match(block(c, 'REVIEWED 줄에 없는 바뀐 파일(2개):'), /src\/A\.java[\s\S]*src\/ATest\.java/);
  for (const text of [r.err, r.evidenceRaw, c]) assert.ok(!text.includes('Malformed'), text);
});

test('DIAG-05 REVIEWED 줄이 없고 꾸민 줄·확인값 틀린 줄만 있으면 "하나도 없음" + 전부 빠짐 + 비슷한 줄 개수', () => {
  const s = scenario({ lines: [`- REVIEWED[${N}]: src/A.java`, 'REVIEWED[wrong]: src/ATest.java'] });
  const d = diagnose(s);
  assert.equal(d.noReviewedLines, true);
  assert.equal(d.lookalike, 2);
  assert.equal(d.missing.total, 2);
  const r = conclude(s);
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.match(c, /REVIEWED 줄이 하나도 없음/);
  assert.match(c, /모양은 비슷하지만 인정되지 않은 줄 2개/);
  assert.match(block(c, 'REVIEWED 줄에 없는 바뀐 파일(2개):'), /src\/A\.java[\s\S]*src\/ATest\.java/);
  for (const text of [r.err, r.evidenceRaw, c]) assert.ok(!text.includes('wrong'), '틀린 확인값·그 줄 내용은 안 보인다');
});

test('DIAG-05·C6 꾸민 모양(* · 1. · ** · 백틱 · -)은 모두 비슷한 줄로 센다', () => {
  const decorated = [`* REVIEWED[${N}]: src/A.java`, `1. REVIEWED[${N}]: src/A.java`, `**REVIEWED[${N}]: src/A.java**`, `\`REVIEWED[${N}]: src/A.java\``, `- REVIEWED[${N}]: src/ATest.java`];
  const d = diagnose(scenario({ lines: decorated }));
  assert.equal(d.noReviewedLines, true);
  assert.equal(d.lookalike, 5);
  assert.equal(d.missing.total, 2);
  assert.ok(!JSON.stringify(d).includes(N));
});

test('DIAG-05·C6 정상 줄과 꾸민 줄이 섞이면 "하나도 없음"이 아니고 꾸민 줄만 센다', () => {
  const d = diagnose(scenario({ lines: [...reviewed('src/A.java'), `- REVIEWED[${N}]: src/ATest.java`] }));
  assert.equal(d.noReviewedLines, false);
  assert.equal(d.lookalike, 1);
  assert.deepEqual(d.missing, { total: 1, items: [{ path: 'src/ATest.java' }], hidden: 0 });
});

test('DIAG-06 REVIEWED에 적었지만 Grep만 한 파일은 "Read 기록 없음"', () => {
  const r = conclude(scenario({ reads: [read(`${WS}/src/A.java`), grep(`${WS}/src/ATest.java`)] }));
  assertDiagnosed(r);
  assert.match(warnings(r)[0], /Read 기록 없음 1개/);
  assert.deepEqual(evidenceLines(r, 'not_read'), ['evidence_not_read=src/ATest.java']);
  assert.equal(block(summaryOf(r), 'REVIEWED에 적었지만 Read 기록 없음(1개):'), `REVIEWED에 적었지만 Read 기록 없음(1개):\n${item('src/ATest.java')}`);
});

test('DIAG-06·D6 결과(tool_result)가 없는 Read 요청은 "Read 기록 없음"이고 Read 실패가 아니다', () => {
  const d = diagnose(scenario({ reads: [read(`${WS}/src/A.java`), unansweredRead(`${WS}/src/ATest.java`)] }));
  assert.deepEqual(d.notRead, { total: 1, items: [{ path: 'src/ATest.java' }], hidden: 0 });
  assert.deepEqual(d.readFailed, none);
});

test('DIAG-07 Read가 실패한 파일은 "Read가 실패함"이고 "Read 기록 없음"에는 안 나온다', () => {
  const r = conclude(scenario({ reads: [read(`${WS}/src/A.java`), failedRead(`${WS}/src/ATest.java`)] }));
  assertDiagnosed(r);
  assert.match(warnings(r)[0], /Read 실패 1개/);
  assert.deepEqual(evidenceLines(r, 'read_failed'), ['evidence_read_failed=src/ATest.java']);
  const c = summaryOf(r);
  assert.equal(block(c, 'Read가 실패함(1개):'), `Read가 실패함(1개):\n${item('src/ATest.java')}`);
  assert.doesNotMatch(c, /Read 기록 없음/);
});

test('DIAG-07 실패한 뒤 다시 읽어 성공한 파일은 Read 실패로 세지 않는다', () => {
  const s = scenario({
    lines: reviewed('src/A.java', 'src/ATest.java', 'src/Ghost.java'), // 진단이 나오게 하는 다른 문제
    reads: [read(`${WS}/src/A.java`), failedRead(`${WS}/src/ATest.java`), read(`${WS}/src/ATest.java`)],
  });
  const d = diagnose(s);
  assert.deepEqual(d.readFailed, none);
  assert.deepEqual(d.notRead, none);
  assert.equal(d.unlisted.total, 1);
});

test('DIAG-08 작업 폴더 밖·..·.git으로만 Read하면 "Read 기록 없음" + 시도 건수(경로는 안 보임), 변경분 파일 Read는 세지 않음(D1)', () => {
  const reads = [
    read('/etc/passwd'), read(`${WS}/../other/src/A.java`), read(`${WS}/.git/HEAD`), read('../src/A.java'),
    read(`${WS}/.git/ai-review-pr.diff`), read('.git/ai-review-pr.diff'), // D1: 변경분 파일은 시도로 세지 않는다
    read(`${WS}/src/ATest.java`),
  ];
  const s = scenario({ reads });
  assert.equal(diagnose(s).outsideReads, 4);
  const r = conclude(s);
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'not_read'), ['evidence_not_read=src/A.java']);
  assert.deepEqual(evidenceLines(r, 'outside_reads'), ['evidence_outside_reads=4']);
  const c = summaryOf(r);
  assert.equal(block(c, 'REVIEWED에 적었지만 Read 기록 없음(1개):'), `REVIEWED에 적었지만 Read 기록 없음(1개):\n${item('src/A.java')}`);
  assert.match(c, /작업 폴더 밖·\.git 경로 시도 4건/);
  for (const text of [r.err, r.evidenceRaw, c]) assert.ok(!text.includes('passwd') && !text.includes('other/') && !text.includes('HEAD'), text);
});

test('DIAG-09 변경분 파일을 읽을 수 없으면 그 사실 한 줄, 다른 범주는 모두 0', () => {
  const s = scenario();
  assert.deepEqual(diagnose({ ...s, diffText: '' }), {
    version: 1, reason: 'incomplete_review', diffUnreadable: true, noReviewedLines: false, malformed: 0, lookalike: 0,
    duplicate: none, missing: none, unlisted: none, notRequired: none, notRead: none, readFailed: none, outsideReads: 0,
  });
  const r = conclude(s, { DIFF_FILE: join(dir, 'missing.diff') });
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.match(c, /^변경분 파일을 읽을 수 없어 바뀐 파일 목록을 만들 수 없음$/m);
  assert.doesNotMatch(c, /REVIEWED 줄에 없는 바뀐 파일/);
  assert.doesNotMatch(c, /변경분에 없는 경로/);
});

test('DIAG-10 여러 문제가 함께면 범주마다 따로, 정해진 순서로, 경고는 한 줄', () => {
  const diff = diffOf(DIFF, modified('src/B.java'), modified('src/C.java'));
  const lines = [`REVIEWED[${N}]:bad`, `- REVIEWED[${N}]: src/X.java`, ...reviewed('src/A.java', 'src/A.java', 'src/Ghost.java', 'src/Old.java', 'src/B.java', 'src/C.java')];
  const s = scenario({ diff, lines, reads: [read(`${WS}/src/A.java`), failedRead(`${WS}/src/C.java`), read('/etc/passwd')] });
  assert.deepEqual(diagnose(s), {
    version: 1,
    reason: 'incomplete_review',
    diffUnreadable: false,
    noReviewedLines: false,
    malformed: 1,
    lookalike: 1,
    duplicate: { total: 1, items: [{ path: 'src/A.java', times: 2 }], hidden: 0 },
    missing: { total: 1, items: [{ path: 'src/ATest.java' }], hidden: 0 },
    unlisted: { total: 1, items: [{ path: 'src/Ghost.java' }], hidden: 0 },
    notRequired: { total: 1, items: [{ path: 'src/Old.java' }], hidden: 0 },
    notRead: { total: 1, items: [{ path: 'src/B.java' }], hidden: 0 },
    readFailed: { total: 1, items: [{ path: 'src/C.java' }], hidden: 0 },
    outsideReads: 1,
  });
  const r = conclude(s);
  assertDiagnosed(r);
  const w = warnings(r)[0];
  const order = ['형식 오류 1개', '중복 1개', 'REVIEWED에 없는 바뀐 파일 1개', '변경분에 없는 경로 1개', 'Read 기록 없음 1개', 'Read 실패 1개'];
  const at = order.map((t) => w.indexOf(t));
  assert.ok(at.every((i) => i >= 0), `경고 줄에 범주별 개수가 모두 있어야 한다: ${w}`);
  assert.deepEqual([...at].sort((a, b) => a - b), at, '경고 줄 순서');
  for (const t of ['안 적어도 되는 파일 1개', '비슷한 줄 1개', '시도 1건']) assert.ok(w.includes(t), `경고 줄에 "${t}": ${w}`);
  const c = summaryOf(r);
  const headings = ['형식이 틀린 REVIEWED 줄 1개', '두 번 적힌 경로(1개):', 'REVIEWED 줄에 없는 바뀐 파일(1개):', '변경분에 없는 경로(1개):', 'REVIEWED에 적었지만 Read 기록 없음(1개):', 'Read가 실패함(1개):'];
  const pos = headings.map((h) => c.indexOf(h));
  assert.ok(pos.every((i) => i >= 0), c);
  assert.deepEqual([...pos].sort((a, b) => a - b), pos, '댓글 순서');
});

test('DIAG-11 삭제·바이너리 파일을 적으면 "안 적어도 되는 파일"로 따로 보여 준다', () => {
  const diff = diffOf(DIFF, binary('img/logo.png'));
  const s = scenario({ diff, lines: reviewed('src/A.java', 'src/ATest.java', 'src/Old.java', 'img/logo.png') });
  assert.deepEqual(diagnose(s).notRequired, { total: 2, items: [{ path: 'src/Old.java' }, { path: 'img/logo.png' }], hidden: 0 });
  assert.equal(diagnose(s).unlisted.total, 0);
  const r = conclude(s);
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'not_required'), ['evidence_not_required=src/Old.java', 'evidence_not_required=img/logo.png']);
  const c = summaryOf(r);
  assert.equal(block(c, '삭제·바이너리라 안 적어도 되는 파일(2개):'), `삭제·바이너리라 안 적어도 되는 파일(2개):\n${item('src/Old.java')}\n${item('img/logo.png')}`);
  assert.doesNotMatch(c, /변경분에 없는 경로/);
});

test('DIAG-12 이름 바뀐 파일의 옛 이름을 적으면 새 이름은 빠짐, 옛 이름은 "(이름 바뀌기 전 경로)"', () => {
  const s = scenario({ diff: renamed('a.java', 'b.java'), lines: reviewed('a.java'), reads: [read(`${WS}/a.java`)] });
  const d = diagnose(s);
  assert.deepEqual(d.missing.items, [{ path: 'b.java' }]);
  assert.deepEqual(d.unlisted.items, [{ path: 'a.java', renamedFrom: true }]);
  const r = conclude(s);
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'unlisted'), ['evidence_unlisted=a.java (이름 바뀌기 전 경로)']);
  const c = summaryOf(r);
  assert.equal(block(c, 'REVIEWED 줄에 없는 바뀐 파일(1개):'), `REVIEWED 줄에 없는 바뀐 파일(1개):\n${item('b.java')}`);
  assert.equal(block(c, '변경분에 없는 경로(1개):'), `변경분에 없는 경로(1개):\n${item('a.java')} (이름 바뀌기 전 경로)`);
});

test('DIAG-13 b/·./·절대 경로로 적으면 바뀐 파일은 빠짐, AI가 쓴 경로는 그대로', () => {
  const written = ['b/src/A.java', './src/A.java', `${WS}/src/A.java`];
  const s = scenario({ lines: reviewed(...written, 'src/ATest.java') });
  const d = diagnose(s);
  assert.deepEqual(d.missing.items, [{ path: 'src/A.java' }]);
  assert.deepEqual(d.unlisted.items, written.map((path) => ({ path })));
  const r = conclude(s);
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'unlisted'), written.map((p) => `evidence_unlisted=${p}`));
  const c = summaryOf(r);
  assert.equal(block(c, '변경분에 없는 경로(3개):'), `변경분에 없는 경로(3개):\n${written.map(item).join('\n')}`);
});

// ── DIAG-14·15 상한 (C3·D3) ──

test('DIAG-14 범주마다 20개까지 보여 주고 나머지는 "외 N개", 합계는 정확', () => {
  const files = Array.from({ length: 50 }, (_, i) => `src/F${String(i).padStart(2, '0')}.java`);
  const ghosts = Array.from({ length: 200 }, (_, i) => `src/G${String(i).padStart(3, '0')}.java`);
  const s = scenario({ diff: diffOf(...files.map(modified)), lines: reviewed(...ghosts), reads: [] });
  const d = diagnose(s);
  assert.equal(d.missing.total, 50);
  assert.deepEqual(d.missing.items, files.slice(0, 20).map((path) => ({ path })));
  assert.equal(d.unlisted.total, 200);
  assert.equal(d.unlisted.items.length, 20);
  const r = conclude(s);
  assertDiagnosed(r);
  assert.match(warnings(r)[0], /REVIEWED에 없는 바뀐 파일 50개/);
  assert.match(warnings(r)[0], /변경분에 없는 경로 200개/);
  assert.equal(evidenceLines(r, 'missing').length, 20);
  const c = summaryOf(r);
  const missing = block(c, 'REVIEWED 줄에 없는 바뀐 파일(50개):');
  assert.equal(itemLines(missing).length, 20);
  assert.match(missing, /외 30개/);
  assert.match(block(c, '변경분에 없는 경로(200개):'), /외 180개/);
});

test('DIAG-15 1000자 경로: 로그는 escape 뒤 200자 + "…", 댓글은 구분자 포함 200자 코드 칸 + "…"(D3)', () => {
  const long = `src/${'x'.repeat(996)}`;
  const r = conclude(scenario({ diff: diffOf(DIFF, modified(long)) }));
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'missing'), [`evidence_missing=${long.slice(0, 200)}…`]);
  const b = block(summaryOf(r), 'REVIEWED 줄에 없는 바뀐 파일(1개):');
  assert.equal(b, `REVIEWED 줄에 없는 바뀐 파일(1개):\n- \`${long.slice(0, 198)}\`…`); // 백틱 2개 + 198자 = 200자
});

test('DIAG-15·D3 경계: 코드 칸 200자(경로 198자)는 안 자르고, 201자(경로 199자)부터 자른다', () => {
  const fits = `src/${'y'.repeat(194)}`; // 198자 → 코드 칸 200자
  const over = `src/${'z'.repeat(195)}`; // 199자 → 코드 칸 201자
  const r = conclude(scenario({ diff: diffOf(DIFF, modified(fits), modified(over)) }));
  assertDiagnosed(r);
  const b = block(summaryOf(r), 'REVIEWED 줄에 없는 바뀐 파일(2개):');
  assert.deepEqual(itemLines(b), [item(fits), `- \`${over.slice(0, 198)}\`…`]);
});

test('DIAG-15·D3 로그 경계: escape 뒤 198·199·200자는 그대로, 201자는 앞 200자 + "…"', () => {
  const p = (n, ch) => `src/${ch.repeat(n - 4)}`;
  const paths = [p(198, 'a'), p(199, 'b'), p(200, 'c'), p(201, 'd')];
  const r = conclude(scenario({ diff: diffOf(DIFF, ...paths.map(modified)) }));
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'missing'), [
    `evidence_missing=${paths[0]}`, `evidence_missing=${paths[1]}`, `evidence_missing=${paths[2]}`, `evidence_missing=${paths[3].slice(0, 200)}…`,
  ]);
});

// 구분자가 늘 백틱 2개라고 가정해 198자에서 자르는 구현을 잡는다. 백틱이 많으면 구분자도 길어진다.
test('DIAG-15·D3 백틱 300개 경로: 구분자·양끝 공백을 포함한 코드 칸이 200자 이하이고 바로 뒤에 "…"', () => {
  const path = `a${'`'.repeat(300)}`;
  const r = conclude(scenario({ diff: diffOf(DIFF, modified(path)) }));
  assertDiagnosed(r);
  // 백틱 k개를 남기면 구분자 (k+1)×2 + 양끝 공백 2 + 'a' 1 + k = 3k+5 ≤ 200 → k = 65, 코드 칸 정확히 200자
  const fence = '`'.repeat(66);
  const span = `${fence} a${'`'.repeat(65)} ${fence}`;
  assert.equal(span.length, 200);
  const b = block(summaryOf(r), 'REVIEWED 줄에 없는 바뀐 파일(1개):');
  assert.deepEqual(itemLines(b), [`- ${span}…`]);
});

test('DIAG-15·D3 escape 묶음(\\x01) 중간에서 자르지 않는다', () => {
  const ctrl = '\x01'.repeat(200);
  const r = conclude(scenario({ diff: diffOf(DIFF, quotedModified(ctrl)) }));
  assertDiagnosed(r);
  const esc = String.raw`\x01`;
  assert.deepEqual(evidenceLines(r, 'missing'), [`evidence_missing=${esc.repeat(50)}…`]); // 4글자 × 50 = 200
  const b = block(summaryOf(r), 'REVIEWED 줄에 없는 바뀐 파일(1개):');
  assert.deepEqual(itemLines(b), [`- \`${esc.repeat(49)}\`…`]); // 2 + 4 × 49 = 198 ≤ 200
});

// ── DIAG-16~23 이상한 글자 (C10·C11) ──

test('DIAG-16 공백·한글·따옴표·백틱 경로는 댓글 코드 칸 안에, 로그에도 글자 그대로', () => {
  const diff = diffOf(DIFF, modified('docs/my file.md'), quotedModified('docs/한글.md'), quotedModified('docs/q"x.md'), modified('docs/a`b.md'));
  const r = conclude(scenario({ diff }));
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'missing'), ['docs/my file.md', 'docs/한글.md', 'docs/q"x.md', 'docs/a`b.md'].map((p) => `evidence_missing=${p}`));
  assert.equal(block(summaryOf(r), 'REVIEWED 줄에 없는 바뀐 파일(4개):'),
    'REVIEWED 줄에 없는 바뀐 파일(4개):\n- `docs/my file.md`\n- `docs/한글.md`\n- `docs/q"x.md`\n- ``docs/a`b.md``');
});

test('DIAG-17 앞이나 끝에 공백이 있는 경로는 공백이 있다고 보이게, 판정 규칙은 그대로', () => {
  const s = scenario({ diff: diffOf(modified('a.md '), modified(' a.md')), lines: reviewed('a.md'), reads: [read(`${WS}/a.md`)] });
  assert.notEqual(verdictApi.checkReviewEvidence(s), null, '판정 규칙은 그대로(공백이 다르면 다른 경로)');
  const r = conclude(s);
  assertDiagnosed(r);
  const lines = evidenceLines(r, 'missing');
  assert.equal(lines.length, 2, r.err);
  for (const l of lines) assert.match(l, /앞뒤 공백/);
  const missing = block(summaryOf(r), 'REVIEWED 줄에 없는 바뀐 파일(2개):');
  assert.ok(missing.includes('- ` a.md  `'), missing); // 끝 공백 — 코드 칸 양끝 공백 규칙(M3)
  assert.ok(missing.includes('- `  a.md `'), missing); // 앞 공백
  assert.equal(missing.split('\n').filter((l) => l.startsWith('- `') && /앞뒤 공백/.test(l)).length, 2, missing);
});

test('DIAG-18 줄바꿈·CR·::error::·::add-mask::·%0A 경로가 로그에 가짜 명령·실제 줄바꿈을 만들지 않는다', () => {
  const diff = diffOf(DIFF, quotedModified('a\nb.md'), modified('x::error::y.md'), modified('x::add-mask::y.md'), modified('p%0Aq.md'), quotedModified('x\r::warning::fake.md'));
  const r = conclude(scenario({ diff }));
  assertDiagnosed(r); // ::warning:: 줄은 진단 한 줄뿐
  assert.ok(!r.err.includes('\r'), '로그에 날것 CR이 있으면 안 된다');
  const lines = evidenceLines(r, 'missing');
  assert.equal(lines.length, 5, r.err);
  assert.ok(lines[0].includes(String.raw`a\nb.md`), lines[0]);
  assert.ok(lines[3].includes('p%250Aq.md'), lines[3]);
  assert.ok(lines[4].includes(String.raw`x\r`), lines[4]);
  assert.doesNotMatch(r.err, /%0A/);
  for (const cmd of ['::error::', '::add-mask::', '::warning::fake']) assert.ok(!r.err.includes(cmd), `${cmd}가 남아 있다`);
  for (const l of errLines(r)) assert.ok(l === '' || l.startsWith('::warning::') || l.startsWith('evidence_'), `예상하지 않은 로그 줄: ${l}`);
});

test('DIAG-18·D7 로그는 역슬래시를 먼저 \\\\로 바꿔 진짜 줄바꿈 경로와 "역슬래시+n" 경로를 구별한다', () => {
  const r = conclude(scenario({ diff: diffOf(DIFF, quotedModified('a\nb.md'), quotedModified(String.raw`a\nb.md`)) }));
  assertDiagnosed(r);
  assert.deepEqual(evidenceLines(r, 'missing'), [String.raw`evidence_missing=a\nb.md`, String.raw`evidence_missing=a\\nb.md`]);
});

test('DIAG-19 색깔 제어 문자는 로그·댓글 모두 \\x1b 글자로', () => {
  const r = conclude(scenario({ diff: diffOf(DIFF, quotedModified('c\x1b[31mred.md')) }));
  assertDiagnosed(r);
  const c = summaryOf(r);
  for (const text of [r.err, c]) {
    assert.ok(!text.includes('\x1b'), '실제 제어 문자가 나오면 안 된다');
    assert.ok(text.includes(String.raw`c\x1b[31mred.md`), text);
  }
});

test('DIAG-20 확인값이 든 경로는 어디에도 안 나오고 "표시 안 함"', () => {
  const s = scenario({ lines: reviewed('src/A.java', 'src/ATest.java', `src/${N}.java`) });
  assert.deepEqual(diagnose(s).unlisted, { total: 1, items: [], hidden: 1 });
  const r = conclude(s);
  assertDiagnosed(r); // 로그·진단 파일에 확인값 없음
  assert.match(block(summaryOf(r), '변경분에 없는 경로(1개):'), /표시 안 함/); // summaryOf가 댓글의 확인값도 본다
});

test('DIAG-21 AI의 지적 설명 글과 파일 내용은 어디에도 안 나온다', () => {
  const s = scenario({
    summary: ['지적설명-비밀문장 src/A.java:3 널 체크 누락'],
    lines: reviewed('src/A.java'),
    reads: [read(`${WS}/src/A.java`, '파일내용-비밀문장'), read(`${WS}/src/ATest.java`, '파일내용-비밀문장')],
  });
  const r = conclude(s);
  assertDiagnosed(r);
  const c = summaryOf(r);
  for (const text of [r.err, r.evidenceRaw, c]) assert.ok(!text.includes('비밀문장') && !text.includes('널 체크'), text);
});

test('DIAG-22 <img>·|·@멘션·링크·댓글 표식 모양 경로도 코드 칸 안이라 그림·멘션·링크가 안 생긴다', () => {
  const paths = ['docs/<img src=x onerror=1>.md', 'docs/a|b.md', 'docs/@DGAZA-max.md', 'docs/[x](https:/e.com).md', `docs/${summaryApi.SUMMARY_MARKER}.md`];
  const r = conclude(scenario({ diff: diffOf(DIFF, ...paths.map(modified)), lines: reviewed('src/A.java', 'src/ATest.java', '@DGAZA-max') }));
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.equal(block(c, `REVIEWED 줄에 없는 바뀐 파일(${paths.length}개):`), [`REVIEWED 줄에 없는 바뀐 파일(${paths.length}개):`, ...paths.map(item)].join('\n'));
  assert.equal(block(c, '변경분에 없는 경로(1개):'), `변경분에 없는 경로(1개):\n${item('@DGAZA-max')}`);
  const plain = outsideCode(c);
  for (const bad of ['<img', '@DGAZA', '](', '|']) assert.ok(!plain.includes(bad), `코드 칸 밖에 ${bad}`);
  assert.ok(c.startsWith(summaryApi.SUMMARY_MARKER));
  assert.equal(plain.split(summaryApi.SUMMARY_MARKER).length, 2, '코드 칸 밖의 댓글 표식은 맨 앞 하나뿐');
});

test('DIAG-23 빠진 파일 이름에 PASS가 있어도 코드 칸 안에만 보이고 판정은 PASS로 안 보인다(C8)', () => {
  const r = conclude(scenario({ diff: diffOf(DIFF, modified('src/PASSWORD.md')) }));
  assertDiagnosed(r);
  const c = summaryOf(r);
  assert.equal(block(c, 'REVIEWED 줄에 없는 바뀐 파일(1개):'), `REVIEWED 줄에 없는 바뀐 파일(1개):\n${item('src/PASSWORD.md')}`);
  assert.doesNotMatch(outsideCode(c), /PASS/);
});

// ── DIAG-24~31 판정·통로 ──

test('DIAG-24 다른 이유의 판정 불가에는 진단 경고·파일이 없다 (no_verdict)', () => {
  const r = conclude(scenario({ lines: reviewed('src/A.java'), verdict: null }));
  assert.match(r.out, /^reason=no_verdict$/m);
  assert.equal(r.evidenceRaw, null);
  assert.deepEqual(warnings(r), []);
  assert.deepEqual(evidenceLines(r), []);
  const c = summaryOf(r);
  assert.match(c, /판정 불가: 판정 표식 없음/);
  assert.match(c, /검토 범위: 확인되지 않음/);
});

test('DIAG-24 금지 도구 판정 불가는 기존 forbidden_tools= 경고만, 진단은 없다', () => {
  const r = conclude(scenario({ lines: reviewed('src/A.java'), reads: [...readBoth(), use('Bash')] }));
  assert.match(r.out, /^reason=forbidden_tool$/m);
  assert.deepEqual(warnings(r), ['::warning::forbidden_tools=Bash']);
  assert.deepEqual(evidenceLines(r), []);
  assert.equal(r.evidenceRaw, null);
});

test('DIAG-25 증거가 온전한 PASS·BLOCK에는 진단이 없다. PASS 종료 0, BLOCK 1', () => {
  for (const [p1, verdict, status] of [[0, 'PASS', 0], [1, 'BLOCK', 1]]) {
    const s = scenario({ p1, verdict });
    assert.equal(diagnose(s), null, verdict);
    const r = conclude(s);
    assert.match(r.out, new RegExp(`^verdict=${verdict}$`, 'm'));
    assert.equal(r.status, status);
    assert.equal(r.err, '', verdict);
    assert.equal(r.evidenceRaw, null, verdict);
  }
});

test('DIAG-26 진단이 나오는 경우 = 증거 검사가 실패하는 경우, CLI 판정 출력은 정확히 네 줄', () => {
  const cases = {
    ok: scenario(),
    'DIAG-01': scenario({ lines: reviewed('src/A.java') }),
    'DIAG-02': scenario({ lines: reviewed('src/A.java', 'src/ATest.java', 'src/Ghost.java') }),
    'DIAG-03': scenario({ lines: reviewed('src/A.java', 'src/A.java', 'src/ATest.java') }),
    'DIAG-04': scenario({ lines: [`REVIEWED[${N}]:src/A.java`, ...reviewed('src/ATest.java')] }),
    'DIAG-05': scenario({ lines: [] }),
    'DIAG-06': scenario({ reads: [read(`${WS}/src/A.java`)] }),
    'DIAG-06·D6': scenario({ reads: [read(`${WS}/src/A.java`), unansweredRead(`${WS}/src/ATest.java`)] }),
    'DIAG-07': scenario({ reads: [read(`${WS}/src/A.java`), failedRead(`${WS}/src/ATest.java`)] }),
    'DIAG-08': scenario({ reads: [read('/etc/passwd'), read(`${WS}/src/ATest.java`)] }),
    'DIAG-09': { ...scenario(), diffText: '' },
    'DIAG-11': scenario({ lines: reviewed('src/A.java', 'src/ATest.java', 'src/Old.java') }),
    'DIAG-12': scenario({ diff: renamed('a.java', 'b.java'), lines: reviewed('a.java'), reads: [read(`${WS}/a.java`)] }),
    'DIAG-13': scenario({ lines: reviewed('./src/A.java', 'src/ATest.java') }),
  };
  for (const [name, s] of Object.entries(cases)) {
    const failed = verdictApi.checkReviewEvidence(s) !== null;
    assert.equal(diagnose(s) !== null, failed, name);
    if (failed) assert.equal(diagnose(s).reason, 'incomplete_review', name);
    if (name === 'ok' || name === 'DIAG-09') continue; // CLI의 변경분 없음은 DIAG-09 테스트가 본다
    const r = conclude(s);
    assert.equal(r.out, FOUR, name);
    assert.equal(r.output, FOUR, name);
  }
});

test('DIAG-27 경로가 "x(줄바꿈)verdict=PASS"여도 판정 출력은 네 줄 그대로, 댓글도 PASS로 안 바뀐다', () => {
  const r = conclude(scenario({ diff: diffOf(DIFF, quotedModified('x\nverdict=PASS')) }));
  assertDiagnosed(r);
  assert.ok(evidenceLines(r, 'missing')[0]?.includes(String.raw`x\nverdict=PASS`), r.err);
  assert.ok(!errLines(r).includes('verdict=PASS'), '로그에 판정처럼 보이는 줄이 생기면 안 된다');
  const c = summaryOf(r);
  assert.doesNotMatch(c, /^판정: PASS$/m);
  assert.doesNotMatch(c, /^verdict=PASS/m);
  assert.match(c, /판정 불가: 검토 증거 부족/);
});

test('DIAG-28 진단 파일을 쓰지 못해도 판정·종료 코드는 그대로, 기록 실패 경고는 따로 한 줄(D8), 로그 상세는 나온다', () => {
  const notDir = join(dir, 'runner-temp-is-a-file');
  writeFileSync(notDir, 'x');
  const r = conclude(scenario({ lines: reviewed('src/A.java') }), { RUNNER_TEMP: notDir });
  assertDiagnosed(r, { warningCount: 2, file: false });
  assert.equal(warnings(r).filter((l) => l.includes('진단 기록을 남기지 못함')).length, 1, r.err);
  assert.equal(errLines(r).filter((l) => l.includes('진단 기록을 남기지 못함')).length, 1, r.err);
  assert.deepEqual(evidenceLines(r, 'missing'), ['evidence_missing=src/ATest.java']);
});

test('DIAG-29 요약 단계에서 진단 파일이 없거나 깨졌으면 "검토 증거 부족"만 쓰고 댓글 만들기는 계속', () => {
  const r = conclude(scenario({ lines: reviewed('src/A.java') }));
  for (const content of [null, '{깨진 JSON', JSON.stringify({ version: 1, reason: 'incomplete_review', missing: 'x' })]) {
    const temp = mkdtempSync(join(dir, 'summary-temp-'));
    if (content !== null) writeFileSync(join(temp, EVIDENCE_FILE), content);
    const c = summaryOf(r, { RUNNER_TEMP: temp }); // 종료 코드 0을 summaryOf가 확인
    assert.match(c, /판정 불가: 검토 증거 부족/, String(content));
    assert.match(c, /검토 범위: 확인되지 않음/, String(content));
    assert.doesNotMatch(c, /REVIEWED 줄에 없는 바뀐 파일/, String(content));
  }
});

test('DIAG-30 진단 파일이 있어도 판정 이유가 다르면 무시한다', () => {
  const evidence = diagnose(scenario({ lines: reviewed('src/A.java') }));
  const c = summaryApi.buildSummary({ verdict: 'UNKNOWN', reason: 'no_verdict', sha: SHA, evidence, resolved: [] });
  assert.match(c, /판정 불가: 판정 표식 없음/);
  assert.ok(!c.includes('src/ATest.java'), c);
  const r = conclude(scenario({ lines: reviewed('src/A.java'), verdict: null }));
  writeFileSync(join(r.runnerTemp, EVIDENCE_FILE), JSON.stringify(evidence));
  assert.ok(!summaryOf(r).includes('src/ATest.java'), 'reason=no_verdict면 진단 파일을 읽지 않는다');
});

test('DIAG-31 최악(범주마다 50개 × 200자)이어도 댓글은 65,536자보다 충분히 작다', () => {
  const name = (tag, i) => `src/${tag}${String(i).padStart(2, '0')}${'w'.repeat(193)}`; // 200자
  const files = Array.from({ length: 150 }, (_, i) => name('F', i));
  const ghosts = Array.from({ length: 50 }, (_, i) => name('G', i));
  const listed = files.slice(50); // 앞 50개는 빠짐, 50~99는 Read 없음, 100~149는 Read 실패
  const lines = reviewed(...listed, ...ghosts, ...files.slice(50, 100)); // 50~99는 중복
  const reads = files.slice(100).map((f) => failedRead(`${WS}/${f}`));
  const r = conclude(scenario({ diff: diffOf(...files.map(modified)), lines, reads }));
  assertDiagnosed(r);
  const c = summaryOf(r);
  for (const h of ['REVIEWED 줄에 없는 바뀐 파일(50개):', '변경분에 없는 경로(50개):', '두 번 적힌 경로(50개):', 'REVIEWED에 적었지만 Read 기록 없음(50개):', 'Read가 실패함(50개):']) {
    assert.ok(c.includes(h), `${h} 없음`);
  }
  assert.ok(c.length < 65536 / 2, `댓글 길이 ${c.length}`);
});

test('DIAG-31·F2 최악 변형(제어 문자 200개·백틱 200개 경로)도 D3로 잘라 댓글은 32,768자 미만', () => {
  // 범주(빠짐·Read 없음·Read 실패·중복)마다 백틱 경로 25개와 제어 문자 경로 25개를 번갈아 둔다
  // → 보이는 앞 20개에 백틱 경로 10개, 제어 문자 경로 10개가 들어간다.
  const ctrl = (tag, i) => `${tag}${String(i).padStart(2, '0')}${'\x01'.repeat(200)}`;
  const tick = (tag, i) => `${tag}${String(i).padStart(2, '0')}${'`'.repeat(200)}`;
  const group = (tag) => Array.from({ length: 50 }, (_, i) => (i % 2 ? ctrl(tag, i) : tick(tag, i)));
  const [missing, notRead, failed, dup] = ['M', 'N', 'F', 'D'].map(group);
  const all = [...missing, ...notRead, ...failed, ...dup];
  const diff = diffOf(...all.map((p) => (p.includes('\x01') ? quotedModified(p) : modified(p))));
  const lines = reviewed(...notRead, ...failed, ...dup, ...dup);
  const reads = [...failed.map((f) => failedRead(`${WS}/${f}`)), ...dup.map((f) => read(`${WS}/${f}`))];
  const r = conclude(scenario({ diff, lines, reads }));
  assertDiagnosed(r);
  const c = summaryOf(r);
  for (const h of ['REVIEWED 줄에 없는 바뀐 파일(50개):', '두 번 적힌 경로(50개):', 'REVIEWED에 적었지만 Read 기록 없음(50개):', 'Read가 실패함(50개):']) {
    const items = itemLines(block(c, h));
    assert.equal(items.length, 20, `${h} 항목 20개`);
    assert.equal(items.filter((l) => l.startsWith('- ``')).length, 10, `${h} 백틱 경로 항목 10개`);
  }
  assert.ok(!c.includes('\x01'), '실제 제어 문자가 나오면 안 된다');
  assert.ok(c.length < 65536 / 2, `댓글 길이 ${c.length}`);
});

// ── DIAG-37 저장소 안에 진단 파일이 생기지 않는다 ──

test('DIAG-37 RUNNER_TEMP가 없으면(기존 테스트들의 실행 방식) 파일은 만들지 않고 기록 실패 경고 + 상세 줄(D4)', () => {
  const s = scenario({ lines: reviewed('src/A.java') });
  const r = conclude(s, { RUNNER_TEMP: undefined });
  assertDiagnosed(r, { warningCount: 2, file: false });
  assert.equal(errLines(r).filter((l) => l.includes('진단 기록을 남기지 못함')).length, 1, r.err);
  assert.deepEqual(evidenceLines(r, 'missing'), ['evidence_missing=src/ATest.java']);
  const created = readdirSync(r.sub, { recursive: true }).filter((f) => String(f).endsWith(EVIDENCE_FILE));
  assert.deepEqual(created, []);
  assert.ok(!existsSync(fileURLToPath(new URL(`./${EVIDENCE_FILE}`, import.meta.url))));
  assert.ok(!existsSync(fileURLToPath(new URL(`../../${EVIDENCE_FILE}`, import.meta.url))));
});
