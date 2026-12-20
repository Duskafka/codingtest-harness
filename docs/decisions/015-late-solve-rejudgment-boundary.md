# 015. 늦게 처리한 풀이의 자동 정정을 어느 모듈이 하나

| 항목 | 내용 |
|---|---|
| 상태 | 확정 |
| 관련 | S18 (만들 것 8, '판단 기록이 필요한 곳'), R4 '늦게 처리된 풀이', R8, R9, `docs/spec/architecture.md` 4.2·6장 ③, 5.5 '잠금 순서', 5.12 '동시 결정', 결정 007, 결정 011, S20 |
| 제안 | 에이전트, S18 PR #101 (같은 PR의 리뷰 반영과 docs PR에서 본문 갱신) |
| 날짜 | 제안 2026-12-19 / 결정 2026-12-20 |

<!-- 여기부터 '검증 방법'까지 에이전트가 써요 -->

## 배경

P2에서는 워커 지연, 재시도, 관리자 재처리 때문에 풀이를 받은 시각보다 늦게 처리할 수 있어요. R4 '늦게 처리된 풀이'(사람이 정함 2026-12-17·18, PR #100)는 이렇게 다루라고 해요.
- 받은 시각으로 배정해요.
- 배정한 날이 받은 시각과 처리한 시각 사이에 판정됐으면 그날을 R9대로 다시 판정해요.

이 일은 두 모듈에 걸쳐 있어요.
- 배정(멤버 일 잠금, `study_day_solves` 넣기, 센 수 다시 세기)은 progress예요.
- 판정 규칙(`JudgmentRule`)과 판정 정정은 judgment예요.
- 화살표는 judgment → progress뿐이에요 (4.2). progress는 judgment를 모르는 쪽이에요.

지켜야 할 것:
1. **배정과 다시 판정이 한 트랜잭션.** 배정만 커밋되고 판정이 그대로면 센 수와 결과가 어긋나요. 다시 판정이 실패하면 배정도 되돌려야 수신함이 FAILED가 되어 다시 시도돼요.
2. **잠금 순서.** 다시 판정할 멤버 일 행은 배정이 이미 잠근 행이에요. 다른 멤버 일 행을 새로 잠그지 않아야 결정 007의 순서가 유지돼요. 정산 확정을 다시 보는 기수 행 `FOR SHARE`는 배정(progress)이 멤버 일 행을 모두 잠근 뒤에 잡아요 (아래 '배정 쪽 판단', 5.5 '잠금 순서').
3. **S20과 이어지기.** S20은 자동 정정의 원장 REVERSAL을 판정 정정과 같은 트랜잭션에서 남겨요 (6장 ③, 5.12 '동시 결정' 선례). 원장을 쓸 수 있는 모듈은 judgment예요 (`judgment --> ledger`, 4.2 P2 화살표). 그래서 결과를 바꾸는 쓰기는 judgment 쪽에서 일어나야 해요.
4. **4.2 규칙.** 반대 방향 통지는 커밋 뒤 이벤트로 해요. 같은 트랜잭션 리스너는 outbox 행을 넣을 때만 허용해요.

## 선택지

| 선택지 | 장점 | 단점 | 되돌리는 비용 |
|---|---|---|---|
| A. 의존 역전: progress 루트에 `LateSolveRejudgment` 인터페이스(인자 `LateSolveDay`)를 두고 judgment가 구현해요. 배정이 같은 트랜잭션에서 동기로 불러요. judgment는 progress의 `MemberDayJudgments`로 결과를 고쳐요 | 화살표를 늘리지 않음 (judgment → progress 안에서). 한 트랜잭션과 잠금 순서를 코드로 지킴. 판정 규칙이 judgment 한 곳에 있음. S20의 REVERSAL을 같은 구현에 더하면 됨. 결정 011(계정 삭제 참여자)과 같은 방식 | progress가 'judgment가 무엇을 하는지'를 인터페이스 이름 수준에서 앎. 4.2 규칙의 예외로 적어야 함 | 낮음 (코드만) |
| B. 같은 트랜잭션 이벤트: progress가 `LateSolveAssigned`를 발행하고 judgment 리스너가 같은 트랜잭션에서 다시 판정해요 | 결합이 가장 느슨함 | 4.2가 같은 트랜잭션 리스너를 outbox 행에만 허용해서 규칙을 바꿔야 함. 리스너가 없으면 조용히 지나감. 순서와 실패 전파가 리스너 설정에 숨음 | 낮음 (스펙 변경 필요) |
| C. progress 안에서 판정: 판정 규칙을 progress로 옮기거나 복사해서 배정이 직접 결과를 고쳐요 | 호출이 가장 단순함 | 판정 규칙이 두 곳에 생기거나 judgment의 책임이 progress로 감. S20에서 progress가 원장을 써야 해서 화살표가 늘어남 (progress → ledger) | 중간 (S20에서 다시 옮겨야 함) |

## 추천과 이유

**A** (구현함). 이 세션에서 사람이 이 방식을 골랐어요 (2026-12-18 S18 세션 "progress 인터페이스를 judgment가 구현"). 결정적인 이유는 둘이에요.
- 지켜야 할 1·2·3을 화살표를 늘리지 않고 모두 코드로 지켜요.
- S20의 REVERSAL을 같은 트랜잭션에 붙일 자리가 judgment 안에 생겨요.

B는 4.2 규칙을 넓히는 스펙 변경이 먼저 필요하고, 실패가 리스너 설정에 숨어요. C는 S20에서 화살표를 늘리거나 다시 옮겨야 해요.

세부 (구현):
- **인터페이스와 구현:** `progress.LateSolveRejudgment#rejudge(LateSolveDay)`예요. `LateSolveDay`는 멤버 일 ID, 스터디, 사용자, 스터디 일, 그날 규칙의 목표, 쉬는 요일이에요. 구현은 `judgment.LateSolveRejudger`(패키지 전용)이고 `MANDATORY` 트랜잭션이에요.
- **다시 판정 순서:**
  1. 이미 잠근 행을 다시 읽어요 (`MemberDayJudgments#lockJudged`).
  2. `JudgmentRule.decide`로 판정해요.
  3. 결과가 바뀌면 `MemberDayJudgments#correct`로 고쳐요. `result = 옛 결과`일 때만 고치고, `result_source = 'LATE_SOLVE'`, `judged_at`은 그대로, `version + 1`이에요.
- **면제권 반환:** 따로 하지 않아요. 남은 면제권은 SUCCESS인 날을 세지 않으니(`countUsedExemptions`) 결과만 고치면 돌아와요 (R8).
- **지표와 알림:** 커밋 뒤 `studybot.judgment.corrected{source=LATE_SOLVE,from,to}`로 세요 (10.1 판정 정정률에서 이의 정정과 출처로 나눠 봄). 알림은 S18에서 보내지 않아요 (사람이 정함, 2026-12-18 S18 세션).
- **배정 쪽 판단:** 전날이 받은 뒤에 판정됐는지는 배정이 멤버 일을 잠글 때 `judged_at > received_at`으로 함께 읽어요. 고칠 날이 정산이 확정된(`CLOSED`) 기수의 날이면 다시 판정하지 않고, 그 스터디에서는 세지 않아요.
  - 기수 상태는 배정 앞에서 읽어서, 멤버 일 잠금을 기다리는 사이 정산이 확정될 수 있어요. 그래서 멤버 일 행을 모두 잠근 뒤 고칠 날의 기수 행을 `FOR SHARE`로 잠그고 다시 봐요 (`study.MemberStudies#lockSettledOn`). 기수 행을 바꾸는 쪽은 스터디 행을 먼저 잡고 멤버 일 행은 잡지 않아 교착하지 않아요 (5.5 '잠금 순서'. PR #101 CodeRabbit 리뷰 반영, 2026-12-19).
  - 그 사이 판정이 없었던 날(가입 당일처럼 판정하지 않는 날)은 정산이 확정된 기수의 날이어도 R4대로 세요. 이 제안서가 다루는 정정이 일어나지 않는 날이에요 (사람이 정함 2026-12-20 "Keep counting it", R4).

## 근거

- **4.2 규칙과 선례:** 결정 011(의존 역전으로 반대 방향 호출), 결정 010(같은 트랜잭션 리스너는 outbox 행에만).
- **S18 단계 문서 '판단 기록이 필요한 곳'**: 결과를 바꾸는 쓰기는 judgment 쪽에서, 같은 트랜잭션 이벤트는 스펙 변경이 필요함.
- **Spring 트랜잭션 전파 `MANDATORY`:** https://docs.spring.io/spring-framework/reference/data-access/transaction/declarative/tx-propagation.html
- **커밋 뒤 지표 (`TransactionSynchronization#afterCommit`):** https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/transaction/support/TransactionSynchronization.html

## 검증 방법

- **`LateSolveCorrectionIntegrationTest` (13개):**
  - 전날 실패만 고침
  - 성공·면제·대상 아님이면 오늘
  - 면제권 반환
  - 쉬는 날 그대로
  - 목표 2 그대로
  - 정정 지표
  - 정산 확정 기수
  - 멤버 일 잠금을 기다리는 사이 정산이 확정되면 고치지 않음 (`seasonSettledWhileWaitingForMemberDayLockIsNotCorrected`, 리뷰 반영)
  - 확정된 기수의 판정하지 않는 날은 셈 (`lateSolveOnUnjudgedDayInSettledSeasonIsCounted`, 2026-12-20 결정)
  - 받은 뒤 탈퇴·가입
- **`LatePushProcessingIntegrationTest`:** 실제 수신 → 판정 → 워커 처리.
- **`AdminInboxReprocessIntegrationTest`:** 관리자 재처리의 정정.
- **`JudgmentConcurrencyIntegrationTest` T8:** 기대값 변경을 사람이 승인함.
- **ArchUnit (`architecture.*`):** 모듈 의존 방향 검사가 통과함.
- **S20:** REVERSAL을 이 구현에 더한 뒤 '잔액 = 원장 합' 불변식 테스트로 확인해요.

<!-- 여기부터 사람이 정해요. 사람이 요청하면 에이전트가 받아 적고, '결정' 절 맨 위에 그렇게 표시해요 (docs/workflow.md 3장). 요청이 없으면 에이전트는 비워 둬요 -->

## 결정

> 사람이 정했고 요청에 따라 에이전트가 받아 적었어요 (2026-12-20). S18 세션 선택지 "progress 인터페이스를 judgment가 구현"(2026-12-18, 지시 "S18 구현 시작해. 추측하지말고 질문해" 뒤)으로 고르셨어요. PR #101을 병합한 뒤 지시 "Start spec docs PR"(2026-12-20) 뒤 세션 선택지 "Record and confirm"으로 받아 적기와 확정, 본문을 지금 코드에 맞추기를 요청하셨어요. 표현을 고칠 부분은 직접 고쳐 주세요.

**A. 의존 역전.** progress가 정한 `LateSolveRejudgment`를 judgment가 구현하고, 배정이 같은 트랜잭션에서 불러요 (추천안 그대로). 본문의 '지켜야 할 것 2'·'배정 쪽 판단'·'검증 방법'은 PR #101 리뷰 반영(기수 행 `FOR SHARE`)과 사람의 결정(2026-12-20 "Keep counting it")에 맞춰 이 결정을 받아 적은 docs PR에서 고쳤어요.

포기한 것: B(같은 트랜잭션 이벤트), C(progress 안에서 판정).

## 검토 메모

(사람이 따로 말하지 않아 비워 둬요.)
