# 011. 여러 모듈에 걸친 계정 삭제 방식

| 항목 | 내용 |
|---|---|
| 상태 | 확정 |
| 관련 | S15 (만들 것 1·2·3, T30), `docs/spec/architecture.md` 4.2·알려진 충돌 3번, `docs/spec/processes/5.16-account-deletion.md`, `docs/spec/security.md` 9.8, 결정 001 ③, 결정 006 |
| 제안 | 에이전트, S15 PR #39 (후속 PR #40에서 본문 갱신) |
| 날짜 | 제안 2026-11-29 / 결정 2026-11-29 |

<!-- 여기부터 '검증 방법'까지 에이전트가 써요 -->

## 배경

계정 삭제(5.16)는 한 번에 여러 모듈의 데이터를 바꿔요.

| 모듈 | 하는 일 |
|---|---|
| study | 모든 스터디 탈퇴 (`memberships.left_at`). 방장인 스터디가 있으면 거절 (혼자 남은 방장의 예외는 '결정') |
| progress | 그 사용자의 `study_day_solves` 삭제 (풀이 기록을 가리키는 FK). `member_days`(판정 결과)는 남김 |
| verification | 그 사용자의 `self_reports`, `solve_records` 삭제 |
| notification | 그 사용자의 `push_subscriptions` 삭제 (알림 기록은 지표·장애 분석에 쓰여 남김) |
| github | 아직 잇지 못한 가입 전 설치를 이은 뒤, 그 사용자의 `linked_repositories`, `github_installations` 삭제. 커밋 뒤 GitHub API로 설치 삭제 (실패하면 안내) |
| auth | `users` 익명화, 세션 삭제 |

4.2는 4.2 그래프의 화살표 방향으로만 의존하라고 하고, 결정 001 ③은 "`auth`는 `common`에만 의존해요"라고 해요. 4.2는 탈퇴를 auth의 일로 적었지만, auth가 다른 모듈을 부르는 화살표는 없어요 (알려진 충돌 3번). 4.2는 "다른 모듈의 엔티티를 직접 수정하지 않고 공개된 서비스 메서드로만" 접근하라고도 해요.

지켜야 할 것이 셋이에요.

1. **한 트랜잭션.** 일부만 지워지면 개인정보가 남거나(9.8 위반), 탈퇴했는데 판정 대상에 남아요. 거절(방장)도 아무것도 바꾸지 않아야 해요.
2. **순서.** FK가 순서를 정해요: `study_day_solves`·`self_reports` → `solve_records`, `linked_repositories` → `github_installations`. 방장 확인은 스터디 행을 잠근 뒤에 해야 위임과 경합해도 맞아요 (결정 006).
3. **커밋 뒤 외부 호출과 그 결과.** GitHub App 설치 삭제는 DB 커밋 뒤에 하고(커밋이 실패하면 설치만 사라지는 일을 피함), 실패하면 사용자에게 제거 방법을 안내해야 해요. 그래서 그 결과가 `DELETE /api/me` 응답까지 돌아와야 해요.

이 코드베이스에는 이미 화살표를 늘리지 않고 반대 방향으로 부르는 방법이 둘 있어요.

- 같은 트랜잭션 리스너 (결정 010, `RULE_CHANGED`·`DAILY_RESULT`). 통지에 쓰고, 돌려받는 값은 없어요.
- 의존 역전. 부르는 모듈이 인터페이스를 정하고, 화살표를 가진 모듈이 구현해요. 예: progress가 `SelfReportCounts`·`SolveRecordDetails`를 정하고 verification이 `SelfReportCountsProvider`·`SolveRecordDetailsProvider`로 구현해요 (verification → progress 화살표 안에서).

## 선택지

| 선택지 | 장점 | 단점 | 되돌리는 비용 |
|---|---|---|---|
| A. auth의 참여자 인터페이스: auth 루트에 `AccountDeletionParticipant`(단계, 지우기(사용자 ID와 삭제 전 GitHub ID를 받음), 커밋 뒤 할 일)를 두고 각 모듈이 구현해요. auth의 `AccountDeletionService`가 사용자 행을 잠근 뒤 한 트랜잭션에서 단계 순서대로 부르고, 익명화·세션 삭제를 하고, 커밋 뒤 돌려받은 외부 정리를 돌려 결과를 응답에 담아요 | 화살표를 늘리지 않음 (모듈 → auth는 결정 001 ③으로 이미 허용). 순서가 단계 enum으로 코드에 드러나고, 기동할 때 단계마다 참여자가 하나인지 확인할 수 있음. 거절은 예외 하나로 전부 되돌림. 외부 정리의 결과를 돌려받음 | auth가 '어떤 단계들이 있는지'(모듈 이름 수준)를 알아야 함. 참여자를 빠뜨리면 기동 확인과 T30 테스트로만 잡힘 | 낮음 (코드만) |
| B. 같은 트랜잭션 이벤트: auth가 `AccountDeleting` 이벤트를 발행하고 각 모듈 리스너가 같은 트랜잭션에서 지워요 | 결합이 가장 느슨함. 결정 010과 같은 모양 | 순서가 리스너의 `@Order`에 흩어짐. 리스너가 없어도 조용히 지나감. GitHub API 결과를 돌려받으려면 따로 통로가 필요함(이벤트에 결과 칸을 두거나 별도 빈) | 낮음 |
| C. 새 조율 모듈 `account` + 화살표 다섯 개(account → study, progress, verification, notification, github): 각 모듈이 공개 삭제 메서드를 내고 account가 차례로 불러요 | 가장 명시적이고 흔한 모양 | 4.2 그래프와 `ModuleRules`를 바꾸는 스펙 변경이라 docs PR이 먼저 필요함. 4.2가 auth의 일로 적은 '탈퇴'가 옮겨 감 | 중간 (스펙·규칙 변경) |
| D. auth가 다른 모듈의 테이블을 네이티브 SQL로 지워요 | 코드가 가장 짧음 | 4.2 '다른 모듈의 엔티티를 직접 수정하지 않는다' 위반. 테이블이 바뀌면 auth가 몰래 깨짐 | 낮음 |

## 추천과 이유

**A.** 지켜야 할 세 가지(한 트랜잭션, 순서, 커밋 뒤 결과)를 화살표를 늘리지 않고 모두 코드에 드러나게 지켜요. 이 코드베이스가 이미 쓰는 의존 역전과 같은 방식이에요. 셋이 결정적이에요.

- B는 순서와 외부 정리 결과가 암묵적이 돼요.
- C는 같은 일을 스펙 변경을 거쳐 해요.
- D는 4.2를 어겨요.

세부는 이렇게 해요.

- **단계와 순서:** `AccountDeletionPhase`는 `MEMBERSHIPS`(study) → `APPEALS`(appeal, S22) → `STUDY_DAYS`(progress) → `SOLVES`(verification) → `NOTIFICATIONS`(notification) → `LEDGER`(ledger, S20) → `GITHUB`(github)예요. `APPEALS`가 `SOLVES`보다 먼저인 까닭은 이의가 수동 인증을 가리켜서예요(FK, 결정 017). 두 단계는 뒤에 더했어요 (S20은 결정 016, S22는 PR #119 스펙 변경 제안 8, 사람이 스펙 반영을 정함 2026-12-22). 기동할 때 단계마다 참여자가 정확히 하나인지 확인해요 (`GithubEventHandlers.requireAllEvents`와 같은 방식).
- **잠금:** 서비스는 처음에 사용자 행을 네이티브 `FOR UPDATE`로 잠가요. Hibernate의 `PESSIMISTIC_WRITE`는 PostgreSQL에서 `FOR NO KEY UPDATE`라서 `FOR KEY SHARE`와 부딪히지 않아요.
    - 이 사용자의 데이터를 새로 남기는 쓰기는 먼저 같은 사용자 행을 `FOR KEY SHARE`(+ `deleted_at IS NULL`)로 확인해요 (`UserDirectory#holdActive`·`requireActive`). 삭제와 겹치면 삭제가 끝난 뒤 멈추거나(push 무시, 설치 잇지 않음, 위임 400, 주간 정산은 아래, 나머지 401), 먼저 커밋돼 삭제가 함께 지워요.
    - 대상 경로: push 처리, 설치 연결(created 웹훅·로그인 뒤 잇기), 방장 위임(새 방장), 초대 수락, 수동 인증, 푸시 구독 등록, 레포 연결, 스터디 만들기 (S15 후속 PR #40에서 넓힘, CodeRabbit PR #39 리뷰 3·5, PR #39 열린 질문 6), 주간 정산(방장, S21), 이의 신청·결정·자동 기각(신청자와 대상 멤버, 결정이면 방장도, S22, 결정 017).
    - 주간 정산: 방장에게 보내는 알림 행의 FK가 방장의 사용자 행을 잡아요. 그래서 정산을 만들 때 방장의 사용자 행을 스터디 행보다 먼저 잡아요 (`SettlementWeeks#lockDue`). 그사이 방장이 바뀌었으면 이번에는 만들지 않고 다음 실행이 만들어요. 방장의 계정 삭제가 먼저 끝나 스터디가 닫혔으면(`CLOSED`) 만들지 않아요 (S21 PR #117 스펙 변경 제안 8, 사람이 스펙 반영을 정함 2026-12-22).
    - 앞선 쓰기로 방장이 된 경우: 위임이 삭제보다 먼저 커밋되면 새 방장은 옛 방장(멤버로 남음)이 있는 스터디의 방장이 돼요. 그 뒤 도는 계정 삭제는 study 단계의 방장 확인에서 409로 거절돼 전체가 되돌아가고, 앞서 커밋된 위임은 남아요. 먼저 커밋된 스터디 만들기는 만든 사람 혼자인 스터디라, '결정'의 혼자 남은 방장 예외대로 그 스터디에서도 탈퇴하고(스터디는 `CLOSED`) 삭제돼요 (CodeRabbit PR #40 리뷰, 예외는 S15 후속 코드 PR에서 구현).
    - 순서 원칙: 위 대상 경로는 사용자 행을 다른 행(스터디·설치·멤버 일)보다 먼저 잡아요. 계정 삭제와 순서가 같아 교착하지 않아요. 위임처럼 거절할 때는 권한 확인 뒤에 거절해요(T19).
    - 알려진 예외: 면제권 사용(멤버십 `FOR UPDATE` → 멤버 일 INSERT의 FK가 사용자 행)은 아직 이 순서를 따르지 않아, 같은 사람이 면제권을 쓰는 순간 자기 계정을 지우면 교착할 수 있어요 (PR #40 '그 밖에 발견한 것').
    - 설치 created가 삭제와 겹치면 그 설치는 사용자에게 잇지 않은 채 계정 값과 함께 남아요(GitHub 쪽 설치도 남음). 가입하지 않은 사람의 설치와 같은 상태로 본 해석이고, 9.8 설치 줄에 반영했어요 (PR #40 스펙 변경 제안 3).
- **study 참여자:** 활성 멤버십을 스터디 ID 오름차순으로 돌아요. 스터디 행을 잠그고(결정 006) 멤버십 행을 잠근 뒤 방장인지 봐요. 방장이면 409를 던져 전부 되돌려요. 혼자 남은 방장의 예외는 '결정'에 있어요.
- **세션:** 그 사용자의 세션 행(`SPRING_SESSION.PRINCIPAL_NAME`)은 삭제 트랜잭션 안에서 지워요. 다만 로그인이 삭제와 거의 동시에 일어나면, 삭제가 지운 뒤에 로그인 요청이 예전 사용자 ID로 세션을 저장할 수 있어요(CodeRabbit PR #39 리뷰 1). 그래서 로그인한 요청마다 사용자가 탈퇴했는지 기본키로 확인하고, 탈퇴했으면 그 세션을 무효화한 뒤 로그인하지 않은 요청으로 이어 가요 (`DeletedUserSessionFilter`, PR #40).
- **커밋 뒤 할 일:** `Optional<AccountDeletionFollowUp>`으로 돌려받아요. 서비스가 트랜잭션 밖에서 돌리고 결과를 응답에 담아요. 지금은 GitHub App 설치 삭제 하나예요.

## 근거

- `docs/spec/architecture.md` 4.2 규칙, 결정 001 ③ (모든 모듈은 `auth`의 공개 API를 쓸 수 있음)
- 이미 있는 의존 역전: `progress.SelfReportCounts` ← `verification.SelfReportCountsProvider`, `progress.SolveRecordDetails` ← `verification.SolveRecordDetailsProvider`
- FK: V5 (`linked_repositories.installation_id`), V8 (`study_day_solves.solve_record_id`), V9 (`self_reports.solve_record_id`). `users`를 가리키는 FK는 모두 `ON DELETE CASCADE`가 없지만, 사용자 행은 지우지 않고 익명화하니 걸리지 않아요
- 잠금: [PostgreSQL 17 행 잠금 충돌 표](https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS) (`FOR UPDATE`는 `FOR KEY SHARE`와 충돌하고 `FOR NO KEY UPDATE`는 충돌하지 않음). Hibernate 7.4의 PostgreSQL 쓰기 잠금이 `for no key update`인 것은 결정 006 근거
- GitHub App 설치 삭제: [Delete an installation for the authenticated app](https://docs.github.com/en/rest/apps/apps#delete-an-installation-for-the-authenticated-app) (`DELETE /app/installations/{installation_id}`, JWT 필요, 응답 202·404)
- Spring `@Order`·`Ordered`로 정렬한 빈 목록 대신 enum 단계를 쓴 이유: 순서가 한 파일에 모이고, 빠진 단계를 기동 때 잡을 수 있어요

## 검증 방법

- T30 통합 테스트: 모든 모듈의 개인정보 행이 지워지거나 익명화되고 `member_days`가 그대로임. 가입 전 설치도 지움
- 다른 활성 멤버가 있는 스터디의 방장이면 409이고 어느 테이블도 바뀌지 않음 (한 트랜잭션). 혼자 남은 방장은 탈퇴하고 그 스터디는 `CLOSED`, 남은 날은 판정하지 않음 ('결정'의 예외, S15 후속 코드 PR)
- GitHub API 실패(5xx)여도 삭제는 커밋되고 응답이 제거 방법을 안내함 (커밋 뒤 할 일)
- 삭제 트랜잭션이 사용자 행을 잠근 동안 온 push·초대 수락·수동 인증·푸시 구독·스터디 만들기는 아무것도 남기지 않음. 설치 created는 탈퇴한 사용자에게 잇지 않음(설치 행은 계정 값과 함께 남음). 위임과 겹쳐도 교착하지 않음 (경합 테스트, PR #40)
- 탈퇴한 사용자의 남은 세션은 401이고 지워짐 (PR #40)
- 참여자 단계가 빠지거나 겹치면 기동이 실패함 (단위 테스트)
- ArchUnit `ModuleRules`를 바꾸지 않고 통과

<!-- 여기부터 사람이 정해요. 사람이 요청하면 에이전트가 받아 적고, '결정' 절 맨 위에 그렇게 표시해요 (docs/workflow.md 3장). 요청이 없으면 에이전트는 비워 둬요 -->

## 결정

> 사람이 정했고 요청에 따라 에이전트가 받아 적었어요 (2026-11-29). S15 계획 단계 세션 선택지 "auth 참여자 인터페이스 (Recommended)"(지시 "S15 시작해" 뒤)로 고르셨고, 지시 "병합했어 다음 진행해" 뒤 세션 선택지 "받아 적고 확정 (Recommended)"으로 받아 적기를 요청하셨어요. 표현을 고칠 부분은 직접 고쳐 주세요.

**A. auth의 참여자 인터페이스.** 세부는 '추천과 이유'에 적은 대로이고, 예외 하나를 더해요. 다만 '잠금'의 알려진 예외(면제권 교착)는 결정이 아니라 남은 문제예요. 설치 created 해석(삭제와 겹친 새 설치는 가입하지 않은 사람의 설치로 남음)은 에이전트의 해석에서 시작했고, 사람이 승인한 계획(2026-11-29, PR #40 스펙 변경 제안 3을 docs PR로 반영)으로 9.8 설치 줄과 5.16에 들어갔어요.

- **혼자 남은 방장:** 다른 활성 멤버가 없는 스터디의 방장(혼자 쓰기 포함)은 위임할 사람이 없으니, study 참여자가 409 대신 그 스터디에서도 탈퇴시켜요. 다른 활성 멤버가 있는 스터디의 방장이면 그대로 409예요 (사람이 정함 2026-11-29 "다른 멤버 없으면 탈퇴 허용", 지시 "병합했어 다음 진행해" 뒤 세션 선택지. R14·5.16. 구현은 S15 후속 코드 PR).
- '추천과 이유'의 '잠금'·'세션' 중 PR #40에서 넓힌 서술은 사람이 고른 "요청마다 탈퇴 확인"·"다섯 경로 모두"(설치 연결, 위임, 초대 수락, 수동 인증, 푸시 구독 등록. 2026-11-29, 지시 "병합했어. 다음엔 뭘 해야할까" 뒤 세션 선택지)를 구현한 결과예요. 대상 경로 중 레포 연결·스터디 만들기는 사람이 승인한 계획(같은 날)으로 더했어요.

포기한 것: B(같은 트랜잭션 이벤트), C(새 조율 모듈 + 화살표), D(auth의 네이티브 SQL).

## 검토 메모
