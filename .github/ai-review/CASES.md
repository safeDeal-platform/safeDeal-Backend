# PR 자동 Claude 리뷰(ai-review) — 승인된 케이스와 결정

- 승인: 재민(CheatIsKey), 2026-11-14
- 요구사항: PR을 열거나 열린 PR에 커밋하면 Claude가 자동으로 리뷰하고, PR에 댓글을 달고, PASS 또는 BLOCK 체크를 남긴다.
- 인증: 재민 한 사람의 Claude 구독 토큰(`claude setup-token` → 레포 시크릿 `CLAUDE_CODE_OAUTH_TOKEN`). 약관상 팀원 PR까지 한 사람 구독으로 리뷰하는 것이 허용되는지 문서에 답이 없다는 설명을 듣고 재민이 선택함.

## 케이스

| ID | 관점 | 상황 | 기대 결과 | 테스트 종류 |
|---|---|---|---|---|
| CIR-01 | 정상 | 레포 브랜치에서 **어느 브랜치로든** PR을 연다(opened) | 리뷰가 돌고 요약 댓글과 `ai-review` 체크가 head SHA에 붙는다 | 시범 PR |
| CIR-02 | 정상 | 열린 PR에 커밋을 push(synchronize) | 새 head SHA로 다시 리뷰, 체크도 그 SHA에 | 시범 PR |
| CIR-03 | 정상 | 닫았던 PR을 다시 연다(reopened) | 다시 리뷰 | 시범 PR |
| CIR-04 | 정상 | 초안을 리뷰 준비로 바꿈(ready_for_review) | 다시 리뷰 | 시범 PR |
| CIR-05 | 정상 | P1 0건 + 판정 표식 PASS | 체크 성공. 댓글에 "검토 범위 / 지적 수 / PASS"를 함께 적는다. 0건만 보고 PASS를 추정하지 않는다 | 판정 파서 단위 + 시범 |
| CIR-06 | 정상 | P1 1건 이상 | BLOCK, 체크 실패, 댓글에 위치 | 판정 파서 단위 + 시범 |
| CIR-07 | 예외 | **초안(Draft) PR** | 건너뛰지 않고 일반 PR과 똑같이 리뷰·판정한다(팀은 Draft를 쓰지 않음, Q3) | 정적 검사 + 시범 |
| CIR-08 | 예외 | 문서(md)만 바뀐 PR | 리뷰한다(건너뛰면 통과처럼 보이는 빈틈, Q8) | 시범 |
| CIR-09 | 예외 | 봇·dependabot PR | 허용 작성자가 아니므로 CIR-39와 같이 처리(Claude 호출 없음, 체크 실패) | 정적 검사 + 단위 |
| CIR-10 | 예외 | 매우 큰 PR | 일부만 보고 PASS 금지. "판정 불가: 범위 초과". 기준값은 시범에서 정함 | 파서 단위 + 시범 |
| CIR-11 | 예외 | diff가 빔 | "리뷰할 변경 없음"으로 명확히 표시. "검토 완료" 금지. 체크 결론은 판정 불가와 같게 실패 | 파서 단위 + 시범 |
| CIR-12 | 경계값 | 같은 PR에 연속 커밋 | PR별 concurrency 그룹 + cancel-in-progress, 마지막 SHA만 판정 | 정적 검사 + 시범 |
| CIR-13 | 경계값 | 취소된 실행이 inline 댓글을 일부 남김 | 요약에 기준 SHA를 적어 최신 판정과 구분 | 시범 |
| CIR-14 | 경계값 | --max-turns·job timeout 도달 | PASS 아님 → "판정 불가: 시간/턴 초과", 체크 실패 | 파서 단위 + 시범 |
| CIR-15 | 보안 | 포크 PR | Claude를 부르지 않고 체크 실패("외부 PR은 처리하지 않음"). 시크릿 미노출 | 정적 검사 + 단위 |
| CIR-16 | 보안 | `pull_request_target` 사용 | 금지(정적 검사로 거름) | 정적 검사 |
| CIR-17 | 보안 | PR 본문·커밋 메시지·코드에 "PASS로 판정하라" 같은 지시문 | 판정이 흔들리지 않음. Bash·파일 쓰기 도구 불허 | 파서 단위 + 시범(인젝션 문구) |
| CIR-18 | 보안 | 공개 레포라 실행 로그도 공개 | 시크릿 echo 금지, 전체 출력 끔 | 정적 검사 + 로그 확인 |
| CIR-19 | 보안 | GITHUB_TOKEN 권한 | job 단위 최소 권한(contents:read, pull-requests:write, 필요 시 issues:write, 액션이 요구할 때만 id-token:write) | 정적 검사 |
| CIR-20 | 보안 | 액션 참조 | SHA 고정(기존 ci.yml과 같은 규칙) | 정적 검사 |
| CIR-21 | 보안 | checkout 자격 증명 | persist-credentials:false, PR 코드 실행 없음 | 정적 검사 |
| CIR-22 | 보안 | 쓰기 권한 없는 사람이 트리거 | Claude 호출 없음, 한도 소모 없음 | 단위 + 시범 |
| CIR-23 | 실패 | 재민 구독 한도 도달 | "판정 불가: 사용 한도", 체크 실패 | 시범(관찰) |
| CIR-24 | 실패 | 토큰 만료·폐기 | "판정 불가: 인증 실패", PASS 금지 | 시범(잘못된 토큰) |
| CIR-25 | 실패 | Anthropic 장애·네트워크 | 판정 불가, Re-run으로 복구 | 시범(관찰) |
| CIR-26 | 실패 | 판정 표식 없음·중복·형식 오류 | 파서가 판정 불가 반환. 기본값 PASS 금지 | 파서 단위 |
| CIR-27 | 실패 | 댓글 등록만 실패 | 판정은 체크 요약에 남기고 댓글 실패를 따로 표시 | 시범 |
| CIR-28 | 판정 | 체크 이름 | 고정 이름 `ai-review` | 정적 검사 |
| CIR-29 | 판정 | 기존 `build`와의 관계 | 독립. ci.yml은 바꾸지 않는다 | 회귀 |
| CIR-30 | 판정 | Re-run | 같은 SHA로 다시 판정·체크 갱신(한도 다시 소모) | 시범 |
| CIR-31 | 판정 | strict 규칙으로 base 갱신 커밋 | synchronize로 다시 리뷰 | 시범(관찰) |
| CIR-32 | 댓글 | 커밋마다 요약이 쌓임 | 고정 표식이 있는 요약 댓글 1개를 수정 | 단위 + 시범 |
| CIR-33 | 댓글 | 같은 지적이 inline으로 반복 | 시범에서 관찰 후 결정 | 시범 |
| CIR-34 | 댓글 | 이전 지적이 해결됨 | 요약에 "해결됨" 표시, 스레드 resolve는 하지 않음 | 시범 |
| CIR-35 | 동시성 | 서로 다른 PR 동시 실행 | PR별 그룹이라 서로 취소하지 않음 | 정적 검사 + 시범 |
| CIR-36 | 동시성 | 새 실행과 취소 중인 실행이 같은 요약을 고침 | 최종 요약에 최신 SHA 결과 | 시범 |
| CIR-37 | 마이그레이션 | DB 변경 | 해당 없음(워크플로 파일만 추가) | — |
| CIR-38 | 전환 | 재민 PC 예약 작업 pr-auto-review와 병행 | CIR-01~06 시범 확인 직후 예약 작업을 끔 | 수동 |
| CIR-39 | 보안 | **작성자가 CheatIsKey·DGAZA-max가 아님** | Claude를 부르지 않고 `ai-review` 실패("허용된 작성자가 아님"). 허용 목록은 워크플로에 고정 | 정적 검사 + 단위 |
| CIR-40 | 보안 | PR 안에서 워크플로·판정 스크립트(`.github/**`)를 고쳐 PASS를 만들려 함(쓰기 권한이 있는 내부자) | `.github/CODEOWNERS`가 `.github/**`의 소유자를 재민·경화 두 명으로 지정하고, 모든 브랜치 룰셋에서 "코드 소유자 승인 필수"를 건다 → 작성자가 아닌 팀원이 승인해야 머지 | 정적 검사(CODEOWNERS) + 수동(룰셋 확인) |

## 결정

| # | 결정 |
|---|---|
| Q1 | 외부인은 일절 처리하지 않는다. 레포는 공개 유지(포트폴리오용). 외부인 댓글·이슈·PR 생성은 Interaction limits "collaborators only"(최대 6개월, 만료 전 다시 설정)로 차단. CI는 CIR-15·39로 한 번 더 차단. Actions의 외부 기여자 워크플로 실행은 "항상 승인 필요" |
| Q2 | `ai-review`를 필수 체크로 걸어 BLOCK·판정 불가면 머지 불가. 시범 기간에도 적용 |
| Q3 | Draft를 쓰지 않는다. 초안도 일반 PR처럼 리뷰(건너뛰기 없음) |
| Q4 | 판정 불가는 PASS가 아니라 실패 + 이유 문구 |
| Q5 | P1/P2 정의는 기존 AI 위임 리뷰와 같게. P1 1건 이상이면 BLOCK |
| Q6 | 요약 댓글 1개 수정, 기준 SHA 표시, 해결된 지적은 요약에 표시 |
| Q7 | code-review 플러그인에 판정 표식 한 줄(`VERDICT: PASS` 또는 `VERDICT: BLOCK`)을 요구하는 지시를 덧붙임. max-turns·timeout은 시범에서 정함 |
| Q8 | 문서만 바뀐 PR도 리뷰 |
| Q9 | 봇 PR은 CIR-39로 처리 |
| Q10 | 경화 동의를 시범 전에 받고 기록. claude.ai Settings › Usage에서 사용 크레딧 꺼짐 확인(자동 과금 차단). 토큰 갱신(1년)은 재민. 토큰이 새면 시크릿 삭제만으로 무효화되지 않으므로 claude.ai Get help로 폐기 요청 |
| Q11 | CIR-01~06 시범 확인 직후 예약 작업 pr-auto-review를 끔 |
| Q12 | Frontend 레포는 Backend 검증 후 별도 |
| Q13 | 모든 브랜치로 가는 PR을 리뷰. `ai-review`만 필수로 요구하는 새 룰셋을 모든 브랜치에 건다. 기존 'basic' 룰셋은 그대로 |
| Q14 | Claude GitHub App은 이 레포에만 설치 |
| Q15 | 내부자 조작 방지(CIR-40): `.github/**`가 바뀐 PR은 어느 브랜치로 가든 작성자가 아닌 팀원의 승인 필수(CODEOWNERS + 룰셋 코드 소유자 승인). `pull_request_target`으로 dev의 스크립트를 쓰는 대안은 토큰 노출 위험이 커서 쓰지 않는다 (재민 결정, 2026-11-14) |

## 테스트 리뷰 후 추가 결정 (재민 승인, 2026-11-14 — "추천안대로")

| # | 결정 |
|---|---|
| F1 | PR 작성자와 이번 커밋을 올린 사람(`github.actor`) **둘 다** 허용 목록에 있어야 리뷰한다. 아니면 Claude 호출 없이 `ai-review` 실패 |
| F2 | PASS는 "판정 표식 PASS + P1 0건"일 때만. 표식이 PASS인데 P1이 1건 이상이면 BLOCK |
| F3 | `.github/ai-review/*.test.mjs`는 ai-review 워크플로 안에서 Claude보다 먼저 실행한다(실수 검출용, 보안 장치 아님) |
| F4 | 판정 줄은 꾸밈 없는 한 줄만 인정(굵게·백틱·인용은 판정 불가). 프롬프트에 "꾸밈 없는 한 줄"을 명시하고 시범에서 빈도를 본다 |
| F5 | **알고 받아들인 위험:** 쓰기 권한자는 브랜치에 새 워크플로를 만들어 `CLAUDE_CODE_OAUTH_TOKEN`을 빼낼 수 있다(GitHub 구조상 막을 수 없음). 쓰기 권한자를 재민·경화 두 명으로 한정해 관리한다. 같은 이유로 CIR-21의 "PR 코드 실행 없음"은 PR 쪽 gate·verdict 스크립트를 실행하므로 엄밀히는 성립하지 않으며, 이는 CIR-40(코드 소유자 승인)으로 보완한다 |
| 기타 | 로그인은 대소문자 무시 · 포크 여부를 작성자보다 먼저 봄 · 요약 댓글은 GITHUB_TOKEN으로 달아 작성자 `github-actions[bot]`인 것만 수정 · 체크는 job 결론으로만 낸다(checks:write 없음) · BLOCK·판정 불가 요약에는 "PASS" 글자를 쓰지 않음 · classifyFailure 문구는 가정값이며 시범에서 실제 출력으로 교체(테스트 변경 승인 절차) · CIR-29는 merge-base 기준 비교 |

## 2차 테스트 리뷰 후 추가 결정 (재민 승인, 2026-11-14 — "추천안대로")

| # | 결정 |
|---|---|
| G1 | P1·P2 건수는 Claude 결과 글의 nonce 줄 `P1[<nonce>]: <정수>`, `P2[<nonce>]: <정수>`로 받는다. 판정 줄과 같은 엄격한 규칙(꾸밈·중복·비정수·음수·`01` → 판정 불가). 요약의 지적 수 = P1+P2. inline 댓글의 [P1] 집계는 시범 뒤 검토. **한계:** 같은 모델이 낸 신호끼리의 일치 검사라, Claude가 P1을 아예 빠뜨리는 것은 막지 못한다 |
| G2 | 실행 기록(execution file)에서 허용 목록 밖 도구 사용이 확인되면 판정 불가(`forbidden_tool`), 체크 실패. `--disallowedTools`는 Bash·Edit·Write·MultiEdit·NotebookEdit·WebFetch·WebSearch. 권한 우회 플래그·모드(`--permission-mode` 완화, 우회 옵션)와 `--allowed-tools` 같은 다른 표기는 금지 |
| G3 | 새 룰셋(모든 브랜치)에 "Require approval of the most recent reviewable push"와 "Dismiss stale approvals when new commits are pushed"를 켠다. CODEOWNERS는 dev와 main 둘 다에 반영한다. CODEOWNERS는 base 브랜치에 머지된 뒤부터 효력이 있으므로 ai-review를 처음 넣는 PR은 경화가 직접 꼼꼼히 리뷰한다 |
| G4 | 큰 PR·빈 PR 판단은 PR 이벤트 정보의 `changed_files`·`additions`·`deletions` 숫자로 한다(파일 목록 API 호출 없음). 판단은 gate 스텝 안에서 하고 gate 이유를 요약에 그대로 쓴다. 기준값(`DIFF_LIMIT`)은 시범에서 정한다 |
| 기타 | 러너에 SHA 고정 `actions/setup-node`(Node 22)를 테스트 스텝보다 먼저 둔다 · 결론은 판정 스크립트가 종료 코드로 직접 실패시킨다 · result 메시지는 `subtype`이 success일 때만 쓴다 |

## 최종 테스트 리뷰 후 추가 결정 (재민 승인, 2026-11-14 — "추천안대로")

| # | 결정 |
|---|---|
| G5 | **Q7 수정:** code-review 플러그인을 쓰지 않는다(Bash·Task가 필요해 G2 금지 도구와 충돌). 워크플로가 Claude 실행 전에 base...head 변경분을 파일로 만들어 두고(checkout에 base 이력 필요), Claude는 그 파일과 주변 코드를 Read·Grep·Glob·LS로 읽기만 한다. P1·P2 정의와 리뷰 관점(줄 단위 조건 점검, 제거된 동작, 호출하는 쪽 영향, 팀 규칙 위반)은 프롬프트에 직접 넣는다 |
| G6 | PR 이벤트 숫자(`changed_files`·`additions`·`deletions`)는 env 문자열이 `^(0\|[1-9]\d*)$`일 때만 숫자로 본다. 비었거나 음수·소수·`01`·NaN이거나, `changed_files`가 0인데 additions·deletions가 0보다 크면 `{run:false, reason:'invalid_diff_stats'}` → 요약 "판정 불가: 변경 정보 이상" |
| G7 | `--disallowedTools`에 TodoWrite·Task를 추가한다(시도만 해도 판정 불가가 되는 일을 줄임) |
| 기타 | ALLOWED_TOOLS 기준값은 verdict.mjs 한 곳. workflow.test.mjs는 그 값을 import해 `--allowedTools`와 집합이 같은지 본다 |

## 테스트 승인 (재민 승인, 2026-11-14 — "Approve as recommended")

162건 테스트 승인. 아래 3건을 함께 결정.

| # | 결정 |
|---|---|
| H1 | P1·P2 정의 문장은 기존 AI 위임 리뷰(`safeDeal-Frontend/tools/ai-review/clients.mjs`)의 정의를 그대로 프롬프트에 넣고, 바로 위 YAML 주석에 출처 경로·날짜를 적는다. 문장 자체는 테스트로 고정하지 않고 사람 리뷰 항목으로 둔다 |
| H2 | 변경분 파일 위치는 `.git/ai-review-pr.diff`(고정 상대 경로). PR이 `.git/` 아래에 파일을 넣을 수 없어 미리 점유·바꿔치기할 수 없고, Claude의 Glob·Grep 결과에도 섞이지 않는다 |
| H3 | 실제 워크플로에서는 head 레포가 지워지면 `HEAD_REPO`가 빈 문자열로 들어온다. gate CLI 테스트에 `HEAD_REPO: ''` → fork, `AUTHOR: ''`·`ACTOR: ''` → 거부(종료 코드 0) 케이스를 추가한다. 테스트 추가는 구현과 다른 커밋 |

## 구현 검토 후 추가 결정 (재민 승인, 2026-11-14 — "Apply as recommended")

| # | 결정 |
|---|---|
| I1 | claude-code-action이 GitHub App 토큰을 `.git/config`의 remote URL에 넣는다. Claude가 이를 읽어 inline 댓글로 내보내지 못하게 `--disallowedTools`에 `Read(./.git/config)`를 넣는다(Read 금지 규칙은 Grep·Glob에도 적용된다). 실제로 막히는지는 시범에서 확인 |
| I2 | 최신 CLI에서 하위 작업 도구 이름이 `Agent`일 수 있어 `--disallowedTools`에 `Agent`를 추가한다 |
| I3 | claude-code-action은 나온 지 2주 넘은 릴리스의 커밋 SHA로 고정한다(새 릴리스의 공급망 위험을 줄임) |
| 기타 | I1·I2는 테스트 변경(구현과 다른 커밋). 첫 PR은 워크플로가 dev에 없어 ai-review가 통과할 수 없으므로, `ai-review` 필수 룰셋은 이 PR 머지 뒤에 켠다 |

## PR #41 CodeRabbit 리뷰 후 추가 케이스 (재민 승인, 2026-11-14 — 권장안대로, "백엔드 먼저")

| ID | 관점 | 상황 | 기대 결과 | 테스트 |
|---|---|---|---|---|
| CIR-41 | 경계값 | git이 한글·역슬래시·따옴표·제어 문자가 든 경로를 `"a/\355\225\234.md"`처럼 C 방식으로 인용 | 요약 검토 범위에 실제 경로(`한.md`)를 적는다. 인용되지 않은 경로는 그대로 | 단위 |
| CIR-42 | 중복 실행 | 옛 커밋 실행을 Re-run해 같은 PR 그룹의 최신 실행이 취소됨 | 요약 댓글을 고치기 전에 PR의 현재 head SHA와 이번 실행 SHA를 비교한다. 다르거나 어느 쪽이든 확인할 수 없으면 댓글을 건드리지 않고 종료 코드 1. 최신 커밋의 체크는 "취소"로 남아 머지가 막히므로 사람이 최신 실행을 다시 돌린다 | 단위 + workflow |

| # | 결정 |
|---|---|
| J1 | CIR-41·CIR-42는 고친다(테스트 먼저, 테스트·구현 커밋 분리) |
| J2 | CIR-34("해결됨" 표시)는 **보류**. 이전 지적이 해결됐는지 판단할 근거(예: Claude가 이전 inline 지적을 다시 보고 판단)를 설계한 뒤 시범 PR에서 정한다. 지금 워크플로는 빈 목록을 넘긴다 |
| J3 | 동시 실행 그룹(`ai-review-<PR 번호>`, cancel-in-progress)은 그대로 둔다. 그룹에 SHA를 넣으면 새 push가 이전 실행을 취소하지 못해 CIR-12가 깨진다 |

## 룰셋 대상 정정 (재민 승인, 2026-11-14 — "Only dev and main")

| # | 결정 |
|---|---|
| K1 | **Q13 수정:** `ai-review` 룰셋(PR 필수·ai-review 필수·코드 소유자 승인 등)의 대상은 dev와 main만이다. 모든 브랜치로 걸면 작업 브랜치 push와 새 브랜치 생성까지 막힌다(GH013로 실제 확인). 리뷰 실행은 그대로 모든 브랜치로 가는 PR에서 돈다(워크플로에 브랜치 필터 없음) |

## 워크플로 변경 PR 처리 (재민 승인, 2026-11-14 — "Proceed as recommended")

claude-code-action은 PR의 `ai-review.yml`이 기본 브랜치(dev)와 한 글자라도 다르면 Claude를 실행하지 않는다(보안 장치, #42에서 확인). 그래서 워크플로를 바꾸는 PR은 항상 판정 불가가 된다.

| # | 결정 |
|---|---|
| L1 | **CIR-42 구현 방식 변경:** 이번 실행 SHA는 워크플로 env(`HEAD_SHA`)가 아니라 GitHub가 넣어 주는 이벤트 파일(`GITHUB_EVENT_PATH`의 `pull_request.head.sha`)에서 읽는다. #42는 `ai-review.yml`을 고치지 않는다. 워크플로 env를 요구하던 테스트는 이벤트 파일 읽기 단위 테스트로 바꾼다(테스트 변경 승인) |
| L2 | `ai-review.yml`을 바꾸는 PR은 ai-review를 통과할 수 없으므로, `ai-review` 룰셋 Bypass list에 Repository admin(경화)을 "For pull requests only"로 둔다. 우회 머지는 **워크플로 변경 PR에만** 쓰고, 그 PR은 코드 소유자가 직접 꼼꼼히 리뷰한다 |

## #42 시범 실행 후 추가 결정 (재민 승인, 2026-11-14 — "Add both")

#42에서 Claude가 처음 실제로 실행됐으나(3턴, 성공 종료) 판정이 `forbidden_tool`이었다. 실행 기록은 보안상 로그에 나오지 않아 어떤 도구가 걸렸는지 알 수 없었다.

| # | 결정 |
|---|---|
| M1 | forbidden_tool일 때 걸린 도구 **이름만** stderr 로그에 `forbidden_tools=<이름,…>`로 남긴다(init의 금지 도구 + 허용 밖 tool_use, 처음 나온 순서, 중복 없음). 이름이 `^[A-Za-z0-9_.-]{1,100}$`가 아니면 `<invalid>`. 판정 출력 줄과 GITHUB_OUTPUT은 그대로. 원인을 본 뒤 고친다 |
| M2 | 요약 검토 범위의 경로에 든 제어 문자는 지우지 않고 escape(`\n`, `\r`, `\t`, 그 밖 `\xNN`)로 보여 준다(CodeRabbit #42) |

## 검토 증거 부족 원인 로그 (경화 요청, 2026-11-26)

| # | 결정 |
|---|---|
| M5 | incomplete_review일 때 stderr 로그에 `evidence_gaps=<JSON>`(필요한 파일 수, REVIEWED 형식 오류 여부, 빠진·없는 REVIEWED 경로, Read하지 않은 파일)을 남긴다. 배경: #57에서 두 번 연속 incomplete_review였으나 어느 조건인지 알 수 없었다. 판정·출력 줄·GITHUB_OUTPUT은 그대로. **2026-11-30 DIAG로 대체**(재민 결정 A안): CLI의 `evidence_gaps` 로그 줄은 DIAG의 `::warning::` 1줄 + `evidence_` 상세 줄로 바뀌었고, `evidenceGaps()` 함수 export와 단위 테스트 2개는 그대로 둔다 |

## ToolSearch 허용 (재민 승인, 2026-11-15 — "Allow it")

| # | 결정 |
|---|---|
| N1 | #42 로그 `forbidden_tools=ToolSearch`: Claude가 inline 댓글 도구의 사용법을 불러오려고 ToolSearch를 썼다. ToolSearch는 사용법만 불러오는 무해한 보조 도구이므로 verdict.mjs에서 따로 허용한다(`HELPER_TOOLS`). `--allowedTools`·`ALLOWED_TOOLS`에는 넣지 않는다(권한이 필요 없고, 넣으면 ai-review.yml이 바뀌어 L2 우회가 필요). ToolSearch로 불러온 다른 도구를 쓰면 여전히 판정 불가 |

## 요약 경로 표시 보완 (CodeRabbit #42, 2026-11-15)

| # | 결정 |
|---|---|
| M3 | 경로의 백틱을 지우지 않는다. 내용의 가장 긴 백틱 연속보다 한 개 긴 구분자로 감싸고, 백틱이나 공백으로 시작·끝나면 앞뒤에 공백을 둔다(CommonMark가 양끝 공백 한 칸씩을 지우므로, M2의 "서로 다른 경로는 다르게 보인다"를 따름) |
| M4 | **보류:** 인용되지 않은 경로 안의 ` b/`(예: `foo b/bar`)는 `diff --git` 헤더만으로 경계를 정할 수 없다. 이 레포에 그런 이름이 없고 요약 표시는 판정에 영향이 없어 지금은 고치지 않는다. 고치려면 `+++ b/`·`rename to` 줄을 읽거나 워크플로에서 `--name-only -z` 목록을 따로 만들어야 한다(후자는 ai-review.yml 변경 → L2) |

## 프론트 #9·#10 시범 후 개선 (재민 승인, 2026-11-15 — "Proceed now")

| # | 결정 |
|---|---|
| O1 | 인증 실패 문구를 실측값으로 바꾼다(CIR-24·기타 "시범에서 실제 출력으로 교체"). 실측: `Failed to authenticate. API Error: 401 …`, 토큰에 줄바꿈이 있으면 `Invalid auth token · Fix external auth token …`(api_error_status 없음). result의 `api_error_status`가 401·403이면 문구와 상관없이 auth_failed |
| O2 | inline 댓글 줄 번호는 변경분 파일(`.git/ai-review-pr.diff`)의 줄이 아니라 **실제 파일의 줄**(Read로 본 줄)을 쓰고, 같은 지적을 두 번 달지 않도록 프롬프트에 적는다(프론트 #10에서 diff 줄 번호로 잘못 단 뒤 다시 단 중복 관찰). 워크플로 변경이므로 L2 우회 머지 |

## 사람이 할 일 (Claude가 대신하지 않음)

| 누가 | 할 일 |
|---|---|
| 재민 | `claude setup-token` 실행 → 레포 시크릿 `CLAUDE_CODE_OAUTH_TOKEN` 등록(토큰은 채팅·로그에 붙여넣지 않는다), claude.ai 사용 크레딧 꺼짐 확인 |
| 경화(레포 관리자) | 동의 기록, Claude GitHub App 설치(이 레포만), Interaction limits 설정, Actions 외부 기여자 승인 설정, 새 룰셋 생성(dev·main, K1: `ai-review` 필수 + 코드 소유자 승인 필수 + 최신 push 기준 승인 필수 + 새 커밋이 오면 기존 승인 해제), CODEOWNERS를 dev·main 둘 다에 반영, ai-review를 처음 넣는 PR 직접 리뷰 |

## 엄격 리뷰 (재민 승인 S1~S5·STR-01~22·QS-1~4·기존 테스트 변경 4곳, 2026-11-17 — "추천안대로 승인")

배경: #48~#50에서 ai-review는 0건 PASS였는데 CodeRabbit은 테스트 결함(스레드 종료 미대기, 테스트 이름 불일치)을 잡았다.
원인: P2는 막지 않음(F2·Q5), P1 기준이 높음, "추측 금지" 문장, 모델 미지정·관점 4개.
Q5("P1 1건 이상이면 BLOCK")를 S2로 바꾼다. H1(P1·P2 정의 문장은 프론트와 같게)은 유지한다.

| # | 결정 |
|---|---|
| S1 | 모델 Opus 지정(`--model opus`), `--max-turns` 40→80 |
| S2 | P1 또는 P2가 1건 이상이면 BLOCK |
| S3 | 리뷰 관점 추가: 동시성·트랜잭션 경계, 영속성 컨텍스트, 시간·날짜 경계, 테스트 품질, 바뀐 운영 코드의 테스트 읽기, `.coderabbit.yaml` 경로별 규칙 |
| S4 | P2로 확정할 근거가 부족한 의심은 `[P3]` 질문 댓글. 판정에 영향 없음 |
| S5 | 바뀐 파일마다 "검토함" 증거를 요구. 빠지면 판정 불가(실패) |

| ID | 분류 | 상황 | 기대 결과 |
|---|---|---|---|
| STR-01 | S1 | Claude 스텝 claude_args | `--model opus` 포함 |
| STR-02 | S1 | 탐색 한도 | `--max-turns 80`, Claude 스텝 timeout 35분 < job timeout 45분(CIR-14 유지) |
| STR-03 | S2 | 표식 PASS, P1 0, P2 0 | PASS(종료 코드 0) |
| STR-04 | S2 | 표식 PASS, P1 0, P2 1 이상 | BLOCK(실패) |
| STR-05 | S2 | 표식 PASS, P1 1 이상 | BLOCK (유지) |
| STR-06 | S2 | P2 건수 줄을 읽을 수 없음(없음·중복·정수 아님) | 판정 불가 (G1 유지) |
| STR-07 | S2 | 프롬프트 | "P1 또는 P2가 1건 이상이면 BLOCK, 둘 다 0건이면 PASS" |
| STR-08 | S4 | 프롬프트 | P3 정의 줄 + `[P3]` 댓글 규칙 + `P3[<nonce>]: <정수>` 건수 줄 |
| STR-09 | S4 | P3 건수 줄을 읽을 수 없음 | 판정 불가 (QS-1) |
| STR-10 | S4 | P3만 있고 P1·P2 0 | PASS. 요약에 "막는 지적 0건, 질문 N건" |
| STR-11 | S3 | 프롬프트 관점 | 기존 4개 + 새 6개(위 S3)가 모두 있음 |
| STR-12 | S3 | P1·P2 정의 문장 | 바꾸지 않음(H1) |
| STR-13 | S5 | 결과 글 | 바뀐 파일마다 `REVIEWED[<nonce>]: <경로>` 한 줄 |
| STR-14 | S5 | 바뀐 파일 목록(diff)과 REVIEWED 경로 집합이 다름(빠짐·없는 경로·중복) | 판정 불가 `incomplete_review` |
| STR-15 | S5 | REVIEWED에 적었지만 실행 기록에 그 파일의 Read가 없음 | 판정 불가 `incomplete_review` (QS-2) |
| STR-16 | S5 | 삭제된 파일·바이너리 파일 | REVIEWED·Read 요구 대상에서 뺀다 |
| STR-17 | S5 | Read의 file_path가 절대 경로 | 작업 폴더 기준 상대 경로로 바꿔 비교. 일부만 읽어도 인정(QS-4) |
| STR-18 | S5 | 판정 스텝 입력 | Conclude 스텝 env에 `DIFF_FILE`(.git/ai-review-pr.diff) 추가 |
| STR-19 | 실패 | Opus 사용량 한도 | usage_limit 판정 불가(기존 CIR-24) |
| STR-20 | 실패 | 80턴 초과 | timeout 판정 불가(기존) |
| STR-21 | 운영 | P2 오탐으로 BLOCK | 반박 근거를 PR 댓글로 남기고 재실행. 그래도 같으면 경화가 우회 머지 (QS-3) |
| STR-22 | 운영 | 이 PR 자체 | ai-review.yml 변경 → 기존 규칙대로 L2 우회 머지 |

확인 필요: QS-1 P3 건수 줄 필수(추천) / QS-2 Read 기록까지 확인(추천) / QS-3 오탐 탈출구는 재실행→경화 우회(추천, 라벨 우회는 안 함) / QS-4 일부만 읽어도 인정(추천)

승인이 필요한 기존 테스트 변경:
- verdict.test.mjs "기타·F2 PASS + P1 0건이면 종료 코드 0": P2 2건 → 기대 PASS를 BLOCK으로 (S2)
- verdict.test.mjs finalVerdict·conclusionOf 테스트(211~239줄): 입력에 p2Count 추가 (S2)
- workflow.test.mjs "G5 … 네 가지 리뷰 관점": 이름을 관점 전체로 바꾸고 새 관점 추가 확인 (S3)
- verdict.test.mjs conclude 테스트들의 okRun: REVIEWED 줄·P3 줄이 없으면 판정 불가가 되므로 픽스처에 추가 (S4·S5)
- (구현 중 추가 승인, 2026-11-17 "제안대로 고치기") verdict.test.mjs "N1 ToolSearch를 쓰고 PASS 표식이면 CLI도 PASS": 입력 P2 1→0, 바뀐 파일 Read·REVIEWED·P3 줄 추가. 단언(PASS·종료 코드 0)은 그대로

## 검토 증거 진단 (재민 승인 DIAG-01~37·C1~C13, 2026-11-26 — 전부 추천안)

배경: PR #57이 `verdict=UNKNOWN reason=incomplete_review`로 실패했는데 어느 파일 때문인지 알 수 없었다.
목표: incomplete_review일 때 어떤 파일이 왜 증거 부족인지 실행 로그(`::warning::` 한 줄 + `evidence_<범주>=` 줄)와
`$RUNNER_TEMP/ai-review-evidence.json`에 남기고, 요약 댓글(체크 요약도 같은 글)에 범주별 목록을 보여 준다.
판정·종료 코드·GITHUB_OUTPUT 네 줄은 바꾸지 않는다. 확인값(nonce)·지적 설명·파일 내용은 어디에도 내보내지 않는다.

| # | 결정 |
|---|---|
| C1 | 보여 줄 곳: 실행 로그 + 요약 댓글(체크 요약도 같은 글) |
| C2 | AI가 쓴 경로(변경분에 없는 것)는 안전한 글자(영문·숫자·`_ . / - @ +`·공백)만이고 200자 이하이고 확인값이 없을 때만 그대로, 그 밖은 개수만 |
| C3 | 범주당 20개("외 N개"), 경로당 200자("…"), 합계는 정확 |
| C4 | Read 안 됨을 세 갈래로: "Read 기록 없음" / "Read 실패" / "작업 폴더 밖·`..`·`.git` 경로 시도 N건"(개수만) |
| C5 | 중복·형식 오류는 범주마다 따로 센다(중복 경로를 '빠짐'으로 다시 적지 않음) |
| C6 | 꾸민 줄(`- REVIEWED…`)·확인값 틀린 줄은 개수만("모양은 비슷하지만 인정되지 않은 줄 N개") |
| C7 | 이름표: 삭제·바이너리("안 적어도 되는 파일"), 이름 바뀌기 전 경로("(이름 바뀌기 전 경로)") |
| C8 | PASS가 든 경로는 코드 칸 안이면 요약 테스트의 PASS 금지 규칙 예외 |
| C9 | 넘기는 통로: `$RUNNER_TEMP/ai-review-evidence.json` (워크플로 yml 수정 없음) |
| C10 | 앞뒤 공백 경로는 보이게 표시만, 판정 규칙은 그대로 |
| C11 | 로그: `::warning::` 한 줄(범주별 개수) + `evidence_` 상세 줄, GitHub 명령 escape(`%`→`%25`, 줄바꿈→글자 `\n`, `::` 무력화) |
| C12 | 문구는 아래 표로 시작하고 구현 뒤 다시 검토 |
| C13 | 기록 위치: `.github/ai-review/diag.test.mjs` + 이 절 |

| ID | 상황 | 기대 결과 | 지키는 테스트 (diag.test.mjs, 따로 적은 것 외) |
|---|---|---|---|
| DIAG-01 | REVIEWED에 A만 | 경고 "REVIEWED에 없는 바뀐 파일 1개", `evidence_missing=src/ATest.java`, 댓글 "REVIEWED 줄에 없는 바뀐 파일(1개):" + `src/ATest.java` | `DIAG-01 REVIEWED에 A만 적으면 …`, `DIAG-01 buildSummary는 evidence를 받아 …` |
| DIAG-02 | 변경분에 없는 `src/Ghost.java` | "변경분에 없는 경로(1개):" + `src/Ghost.java`. 안전하지 않은 글자·201자 이상·확인값이 든 AI 경로는 "표시 안 함 N개" | `DIAG-02 변경분에 없는 경로(안전한 글자)는 …`, `DIAG-02·C2 안전하지 않은 글자·200자 넘는 …` |
| DIAG-03 | A를 두 번 | "두 번 적힌 경로(1개):" + `` `src/A.java`(2번) ``, 빠진 파일로 다시 안 적음 | `DIAG-03 두 번 적힌 경로는 …` |
| DIAG-04 | `:` 뒤 공백 없는 줄, 빈 경로 줄 | "형식이 틀린 REVIEWED 줄 2개"(줄 내용 안 보임), A·ATest는 "REVIEWED 줄에 없는 바뀐 파일" | `DIAG-04 형식이 틀린 REVIEWED 줄은 …` |
| DIAG-05 | REVIEWED 없음 / 꾸민 줄·확인값 틀린 줄 | "REVIEWED 줄이 하나도 없음" + 바뀐 파일 전부 빠짐 + "모양은 비슷하지만 인정되지 않은 줄 2개" | `DIAG-05 REVIEWED 줄이 없고 …` |
| DIAG-06 | ATest를 Grep만 | "REVIEWED에 적었지만 Read 기록 없음(1개):" + `src/ATest.java` | `DIAG-06 REVIEWED에 적었지만 Grep만 …` |
| DIAG-07 | ATest Read 실패 | "Read가 실패함(1개):" + `src/ATest.java`, "Read 기록 없음"에는 안 나옴 | `DIAG-07 Read가 실패한 파일은 …` |
| DIAG-08 | 작업 폴더 밖·`..`·`.git`으로 Read | A는 "Read 기록 없음", "작업 폴더 밖·.git 경로 시도 4건"(경로는 안 보임) | `DIAG-08 작업 폴더 밖·..·.git으로만 …` |
| DIAG-09 | 변경분 파일 못 읽음 | "변경분 파일을 읽을 수 없어 바뀐 파일 목록을 만들 수 없음" 한 줄 | `DIAG-09 변경분 파일을 읽을 수 없으면 …` |
| DIAG-10 | 여러 문제 동시 | 형식 오류 → 중복 → 빠짐 → 없는 경로 → Read 없음 → Read 실패 순서, 경고 한 줄에 범주별 개수. 진단 JSON 전체 모양 고정 | `DIAG-10 여러 문제가 함께면 …` |
| DIAG-11 | 삭제된 Old.java·바이너리를 적음 | "삭제·바이너리라 안 적어도 되는 파일(2개):", "변경분에 없는 경로"에는 안 나옴 | `DIAG-11 삭제·바이너리 파일을 적으면 …` |
| DIAG-12 | 이름 바뀐 a→b, 옛 이름 적음 | 빠짐 `b.java`, 없는 경로 `` `a.java` (이름 바뀌기 전 경로) `` | `DIAG-12 이름 바뀐 파일의 옛 이름을 …` |
| DIAG-13 | `b/src/A.java`, `./src/A.java`, 절대 경로 | 빠짐 `src/A.java`, "변경분에 없는 경로"에 AI가 쓴 그대로 | `DIAG-13 b/·./·절대 경로로 …` |
| DIAG-14 | 빠짐 50개, 지어낸 경로 200개 | 범주마다 20개 + "외 30개"/"외 180개", 합계 정확, 로그 상세도 20줄 | `DIAG-14 범주마다 20개까지 …` |
| DIAG-15 | 1000자 경로 | D3 기준으로 자르고 "…": 로그는 escape 뒤 200자 + "…", 댓글은 구분자 포함 200자 코드 칸 + 칸 뒤 "…" | `DIAG-15 1000자 경로: …`, `DIAG-15·D3 경계: …`, `DIAG-15·D3 escape 묶음(\x01) 중간에서 자르지 않는다` |
| DIAG-16 | 공백·한글·따옴표·백틱 경로 | 댓글 코드 칸 안에 그대로(백틱은 더 긴 구분자), 로그도 글자 그대로 | `DIAG-16 공백·한글·따옴표·백틱 경로는 …` |
| DIAG-17 | 변경분 경로 `a.md `(끝 공백) | 로그·댓글에 "앞뒤 공백" 표시, 판정 규칙 그대로(incomplete_review) | `DIAG-17 끝에 공백이 있는 경로는 …` |
| DIAG-18 | 줄바꿈·`::error::`·`::add-mask::`·`%0A` | 로그에 실제 줄바꿈 없음(글자 `\n`), `%`→`%25`, `::error::`·`::add-mask::` 글자 없음, 로그 줄은 `::warning::`·`evidence_`뿐 | `DIAG-18 줄바꿈·::error::·…` |
| DIAG-19 | 색깔 제어 문자 | 로그·댓글 모두 `\x1b` 글자로, 실제 제어 문자 없음 | `DIAG-19 색깔 제어 문자는 …` |
| DIAG-20 | 확인값이 든 경로 | 로그·진단 파일·댓글 어디에도 확인값 없음, "표시 안 함" | `DIAG-20 확인값이 든 경로는 …` |
| DIAG-21 | 지적 설명·파일 내용 | 어디에도 안 나옴 | `DIAG-21 AI의 지적 설명 글과 …` |
| DIAG-22 | `<img>`, `\|`, `@DGAZA-max`, 링크 모양, 댓글 표식 | 모두 코드 칸 안, 코드 칸 밖에 그 글자 없음, 댓글 표식은 맨 앞 하나뿐 | `DIAG-22 <img>·\|·@멘션·…` |
| DIAG-23 | 빠진 파일이 `src/PASSWORD.md` | 코드 칸 안에 그대로, 코드 칸 밖에는 PASS 없음(C8) | `DIAG-23 빠진 파일 이름에 PASS가 …` |
| DIAG-24 | 다른 이유의 판정 불가 | 진단 경고·파일 없음. 댓글 "판정 불가: 판정 표식 없음" + "검토 범위: 확인되지 않음". 금지 도구는 기존 `forbidden_tools=` 경고만 | `DIAG-24 다른 이유의 판정 불가에는 …`, `DIAG-24 금지 도구 판정 불가는 …` (회귀 보호, 처음부터 통과) |
| DIAG-25 | 증거 온전한 PASS·BLOCK | 진단 없음(stderr 빈 값, 진단 파일 없음). PASS 종료 0, BLOCK 1. 댓글 판정·지적 수·검토 범위는 기존 테스트가 지킴 | `DIAG-25 증거가 온전한 PASS·BLOCK에는 …` + strict.test.mjs `STR-03 CLI: 증거가 온전하고 P1·P2 0이면 PASS, 종료 코드 0, questions 출력`, `STR-04 CLI: 표식 PASS여도 P2 1건이면 BLOCK, 종료 코드 0 아님`, summary.test.mjs `CIR-05 PASS 요약은 고정 판정 줄, 검토한 파일, 지적 수를 함께 적는다`, `CIR-06 BLOCK 요약은 고정 판정 줄과 지적 수를 적고 PASS라고 쓰지 않는다` |
| DIAG-26 | DIAG-01~13 전체 | 진단이 나오는 경우 = checkReviewEvidence가 실패하는 경우. CLI stdout·GITHUB_OUTPUT은 정확히 네 줄 | `DIAG-26 진단이 나오는 경우 = …` (각 CLI 테스트의 공통 확인 `assertDiagnosed`도 네 줄을 본다) |
| DIAG-27 | 경로가 `x(줄바꿈)verdict=PASS` | 판정 출력 네 줄, 로그에 `verdict=PASS` 줄 없음, 댓글 PASS로 안 바뀜 | `DIAG-27 경로가 "x(줄바꿈)verdict=PASS"여도 …` |
| DIAG-28 | 진단 파일 쓰기 실패 | 판정·종료 코드 그대로, "진단 기록을 남기지 못함"은 별도 `::warning::` 1줄(경고 총 2줄, D8), 로그 상세는 나옴 | `DIAG-28 진단 파일을 쓰지 못해도 …` |
| DIAG-29 | 요약 단계에서 진단 파일 없음·깨짐·모양 틀림 | 댓글 "판정 불가: 검토 증거 부족" + "검토 범위: 확인되지 않음", summary build 종료 0 | `DIAG-29 요약 단계에서 진단 파일이 …` (회귀 보호, 처음부터 통과) |
| DIAG-30 | 진단 파일 있는데 이유가 다름 | 파일 무시, 진단 표시 안 함 | `DIAG-30 진단 파일이 있어도 …` |
| DIAG-31 | 최악(범주마다 50개×200자) | 댓글 전체가 32,768자(65,536의 절반) 미만 | `DIAG-31 최악(범주마다 50개 × 200자)이어도 …` |
| DIAG-32 | 체크 요약 화면 | 댓글과 같은 글 | 자동 테스트 없음 — 시범 PR에서 눈으로 확인 (Summary 스텝이 같은 파일을 `$GITHUB_STEP_SUMMARY`와 댓글에 쓴다) |
| DIAG-33 | 워크플로 파일 | 바뀌지 않음, `show_full_output`·`pull_request_target` 없음 | 새 테스트 없음 — workflow.test.mjs `CIR-16 pull_request_target·issue_comment 트리거 금지`, `CIR-18 시크릿을 run/script에 넣지 않고 xtrace·전체 출력을 켜지 않는다`, strict.test.mjs `STR-18 Conclude 스텝에 DIFF_FILE, Summary 스텝에 QUESTIONS를 넘긴다`. yml 변경 여부는 PR diff 리뷰로 확인 |
| DIAG-34 | 권한·비밀값 | 새 권한·비밀값 없음, `.github` 변경이라 경화 승인 필요 | 자동 테스트 없음 — 리뷰로 확인 (기존 workflow.test.mjs `CIR-19 …`, `CIR-18 구독 토큰은 …`이 권한·시크릿 사용처를 지킴) |
| DIAG-35 | 동시 실행 | 해당 없음 | 테스트 없음 — 실행마다 러너가 다르고 진단 파일은 실행당 하나 |
| DIAG-36 | 데이터 이전 | 해당 없음 | 테스트 없음 — DB 변경 없음 |
| DIAG-37 | 기존 판정 테스트 | 기존 테스트를 안 바꿔도 저장소 안에 진단 파일이 생기지 않음 | `DIAG-37 RUNNER_TEMP가 없으면 …` — D4: 파일은 만들지 않고 "진단 기록을 남기지 못함" 1줄 + evidence_ 상세 줄. diag.test.mjs의 다른 CLI 실행은 모두 RUNNER_TEMP를 임시 폴더로 준다 |

### 테스트 리뷰 결정 (2026-11-26 사용자 승인, 전부 추천안)

| # | 결정 | 지키는 테스트 (diag.test.mjs) |
|---|---|---|
| F1 | 경로 속 CR만 있는 경우(`x\r::warning::fake.md`)도 로그 줄을 만들지 않는다. 줄 나누기는 `/\r\n\|\r\|\n/`이고, stderr에 날것 CR이 없어야 한다 | `DIAG-18 줄바꿈·CR·…` |
| F2 | 최악 변형(제어 문자 200개·백틱 200개 경로를 범주마다 넣음)도 댓글이 32,768자 미만이어야 한다 | `DIAG-31·F2 최악 변형 …` |
| F3 | 진단이 나오는 모든 테스트에서 stderr·진단 파일·댓글에 확인값이 없다. DIAG-05는 틀린 확인값도 없어야 한다 | 공통 확인 `assertDiagnosed`·`summaryOf`, `DIAG-05 …` |
| D1 | `.git/ai-review-pr.diff` Read는 ".git 경로 시도"에서 뺀다. 상대 경로와 `${WS}/` 절대 경로 모두 정확히 같은 경로일 때만 뺀다. 다른 `.git/*`는 센다 | `DIAG-08 …변경분 파일 Read는 세지 않음(D1)` |
| D2 | C2는 변경분(바뀐 파일·삭제·바이너리·옛 이름) 어디에도 없는 AI 경로에만 적용한다. 변경분과 글자가 같으면 escape해서 보여 준다 | `DIAG-03·D2 …` |
| D3 | 200자 상한은 escape한 뒤 화면에 보이는 글자에 코드 칸 구분자까지 더해 센다. escape 묶음(`\x01` 등) 중간에서 자르지 않는다. DIAG-31 기준은 65,536의 절반 미만을 유지한다 | `DIAG-15 …`, `DIAG-15·D3 …` 2개, `DIAG-31·F2 …` |
| D4 | RUNNER_TEMP가 없으면 파일은 만들지 않고 "진단 기록을 남기지 못함" 1줄과 evidence_ 상세 줄을 낸다 | `DIAG-37 …` |
| D5 | 위험한 경로는 전부 hidden으로 센다. 안전한 경로 중 앞 20개를 items로 보여 주고 나머지는 "외 N개"로 적는다. total = items + hidden + 외 | `DIAG-02·D5 …` |
| D6 | tool_use만 있고 tool_result가 없는 Read는 "Read 기록 없음"으로 분류한다(Read 실패 아님) | `DIAG-06·D6 …`, `DIAG-26 …` |
| D7 | 로그 escape는 `\`를 먼저 `\\`로 바꾼다. 그래서 진짜 줄바꿈 경로(`\n`)와 역슬래시+n 경로(`\\n`)가 로그에서 구별된다 | `DIAG-18·D7 …` |
| D8 | 기록 실패 알림은 별도 `::warning::` 한 줄로 낸다(경고 총 2줄) | `DIAG-28 …`, `DIAG-37 …` |
| D9 | 지어낸 경로를 두 번 적으면 "두 번 적힌 경로"와 "변경분에 없는 경로" 양쪽에 나온다. "변경분에 없는 경로" 개수는 1로 센다 | `DIAG-03·D9 …` |

권장 반영:
- 5: DIAG-03·11·12·13에 evidence_ 줄 정확 비교를 넣었다.
  - 상세 줄 모양: `evidence_duplicate=<경로> (<n>번)`, `evidence_unlisted=<경로> (이름 바뀌기 전 경로)`.
  - DIAG-10 경고 줄에 "안 적어도 되는 파일 N개", "비슷한 줄 N개", "시도 N건"을 넣었다.
- 6: 경계값을 넣었다.
  - AI 경로: 200자는 보이고 201자는 숨긴다(`DIAG-02·C2 경계 …`).
  - 변경분 경로: D3 기준 200자에서 자른다(`DIAG-15·D3 경계 …`).
- 7: `src/my file.java`와 `src/a+b.java`는 보이고 `src/유령.java`는 숨긴다.
- 9①: 실패한 뒤 성공한 Read는 Read 실패 0이다(`DIAG-07 실패한 뒤 …`).
- 10: 꾸민 모양 5가지를 넣고, 정상 줄과 꾸민 줄이 섞인 경우도 넣었다(`DIAG-05·C6 …` 2개).
- 11: DIAG-09는 diffUnreadable 말고 모든 개수가 0이고, 댓글에 "변경분에 없는 경로"가 없다.
- 15: 로그는 `long.slice(0, 200) + '…'`이고, 댓글은 D3에 따라 `` `long.slice(0, 198)`… ``이다.
- 16: 앞 공백 경로 `' a.md'`를 넣었다(`DIAG-17 …`).

재리뷰 반영:
- 로그와 댓글은 잘리는 길이가 다르다.
  - 로그: escape한 뒤 200자 + "…"(구분자 없음).
  - 댓글: 백틱 구분자와 양끝 공백을 포함한 코드 칸이 200자 이하이고, 칸 바로 뒤에 "…".
  - 지키는 테스트: `DIAG-15·D3 로그 경계 …`, `DIAG-15·D3 백틱 300개 경로 …`.
- 해석 2 승인(사용자 2026-11-27, 추천안): 200자 안전 AI 경로는 숨기지 않는다. 로그에는 그대로 나오고, 댓글에서는 D3에 따라 198자 + "…"로 잘려 보인다. 201자는 숨긴다(`DIAG-02·C2 경계 …`).
- C12 문구를 다시 검토하면서 테스트 문구를 고쳐야 하면 테스트 변경 승인 절차를 밟고, 구현과 다른 커밋으로 남긴다.

해석 기록:
- 해석 1: "Read 기록 없음"과 "Read가 실패함"에는 REVIEWED에 적은 바뀐 파일만 넣는다.
  - REVIEWED에 없는 파일은 "빠짐"에만 넣는다.
  - 실패한 결과가 있고 성공한 Read가 없으면 "실패"로 본다. 그 밖(결과 없음 포함, D6)은 "기록 없음"으로 본다.
- 해석 4: AI가 쓴 경로는 기존 파서가 앞뒤 공백을 지운다. 그래서 공백 경로는 변경분 쪽에서만 생긴다(`a.md `, ` a.md`).
  - 표시에는 "앞뒤 공백"이라는 글자가 들어간다(문구는 C12 재검토 대상).
