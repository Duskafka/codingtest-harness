# 014. 웹훅 처리 P1 → P2 측정과 워커 방식 (ADR-005)

| 항목 | 내용 |
|---|---|
| 상태 | 제안 |
| 관련 | ADR-005, D21, D5, S18 (만들 것 2·3·7), `docs/spec/architecture.md` 6장 ①, `docs/spec/processes/5.03-push-webhook.md` P2, `docs/experiments/S18-inbox-worker.md` |
| 제안 | 에이전트, S18 PR |
| 날짜 | 2026-12-19 |

<!-- 여기부터 '검증 방법'까지 에이전트가 써요 -->

## 배경

D21은 웹훅 처리를 P1 '수신 기록 후 바로 처리'에서 P2 'inbox + 비동기 워커 + 누락 복구'로 옮기기로 했어요. ADR-005는 P2에서 그 측정 결과를 결정 제안서로 남기라고 해요. S18은 그중 inbox 워커예요. 누락 복구는 S19예요.

제약:
- GitHub는 10초 안에 응답을 받아야 하고, 실패한 전달을 스스로 다시 보내지 않아요 (5.3, architecture 6장 ① [S33][S34]).
- 인정 시각은 받은 시각이에요 (D5). 그래서 워커가 늦게 처리해도 배정은 받은 시각으로 하고, 그 사이 판정된 날은 고쳐요 (R4 '늦게 처리된 풀이', 사람이 정함 2026-12-17·18 PR #100).
- 배포 전이라 운영 데이터가 없어요. 같은 조건의 로컬 부하로만 잴 수 있어요 (S18 '주의할 것').

S18 이 세션에서 사람이 정한 것 (2026-12-18, 선택지 모두 Recommended):
- 백오프는 30초 × 2^(n−1)이에요. 첫 시도 + 재시도 5회 = 6번이고, 6번째 실패면 DEAD예요.
- DEAD 알림은 커밋 뒤 ERROR 로그 1줄과 카운터예요.
- 관리자 재처리는 같은 요청에서 FAILED·DEAD를 처리해요.

이 제안서가 다루는 것은 셋이에요. 측정 결과, 그 결과로 정한 워커 처리량, 그리고 P2를 쓰는 근거예요.

## 선택지

| 선택지 | 장점 | 단점 | 되돌리는 비용 |
|---|---|---|---|
| A. P1 유지 (받은 요청 안에서 처리) | 처리 지연이 가장 짧음 (p95 약 50ms). 코드가 단순함 | 처리기가 일시적으로 실패하면 FAILED로 남고 풀이가 세어지지 않음 (측정: 10% 주입 → 50건 남음). 응답 시간이 처리 시간에 묶임 | 낮음 (S18 되돌리기) |
| B. P2, 워커가 1초마다 한 묶음(10행)만 | 응답이 빠름. 일시 실패를 자동으로 다시 시도함 | 처리량이 초당 10행으로 묶여, 몰리면 줄이 길어짐 (측정: 500건에 처리 지연 p95 52초, 다 처리하는 데 57초) | 낮음 (상수) |
| C. P2, 워커가 1초마다 돌고 묶음이 꽉 차는 동안 다음 묶음을 이어서 처리 | B의 장점에 더해, 처리량이 워커 하나가 낼 수 있는 만큼 (측정: p95 약 4초, 6~7초에 다 처리) | 처리 지연이 P1보다 김 (워커 주기와 줄). 워커가 한 번 도는 시간이 부하에 따라 길어짐 (그동안 같은 서버의 다음 실행은 기다림) | 낮음 |

## 추천과 이유

**C** (구현함). 결정적인 이유는 둘이에요.

1. **실패한 풀이를 잃지 않아요.** P1에서 첫 시도에 실패한 10%는 관리자가 손대기 전까지 세어지지 않았어요. GitHub가 다시 보내지 않기 때문이에요. P2는 그 50건을 모두 자동으로 다시 시도해 500건을 다 셌어요. 6장 ①의 '놓치지 않고 한 번만 처리'에 맞는 쪽이에요.
2. **처리 지연이 판정에 닿지 않아요.** C의 처리 지연(몰렸을 때 p95 약 4초, 백오프 기준 1초로 잰 값. 운영값 30초에서 일시 실패한 행은 30초를 더 기다려요)은 판정 시각(유예가 끝나고 10분 뒤, R9)보다 훨씬 짧아요. 더 늦게 처리돼도 R4 '늦게 처리된 풀이'가 그날을 고쳐요.

B 대신 C인 이유: B는 몰릴 때 줄이 초당 10행씩만 줄어요. 측정을 본 뒤 사람이 C로 정했어요 (2026-12-19 S18 세션 "꽉 차면 다음 묶음").

세부:
- **묶음:** 처리할 차례인 행(RECEIVED, 다음 시도 시각이 지난 FAILED)을 id 순서로 10개까지, 잠그지 않고 골라요.
- **잠금:** 행마다 새 트랜잭션에서 `FOR NO KEY UPDATE SKIP LOCKED`로 잠그고 처리해요. 처리와 결과 상태를 같은 트랜잭션으로 남겨요.
- **이어서 처리하는 조건:** 묶음이 꽉 찼고 그중 하나라도 처리했으면(SKIPPED·UNRECORDED 아님) 바로 다음 묶음을 골라요.
- **워커 수:** 서버마다 스케줄 스레드 하나예요. 서버가 여러 대여도 SKIP LOCKED로 나눠 처리하고, ShedLock은 쓰지 않아요.

A를 고르면 S18을 되돌려요. 그러면 일시 실패는 관리자 재처리(5.17)와 S19의 재전송 요청에 기대야 해요. B를 고르면 상수 하나만 바뀌고, 몰릴 때의 지연을 받아들여요.

## 근거

- **실험:** `docs/experiments/S18-inbox-worker.md`.
  - 조건: push 500건, 동시 8, 멤버 50명, 10%는 첫 시도 실패, 실제 HTTP와 실제 시계, vCPU 4 컨테이너 한 대.
  - P2는 실험에서만 백오프 기준을 1초로 뒀어요. 운영 기본은 30초라, 일시 실패한 행의 처리 지연은 적어도 30초가 돼요. 이 실험처럼 10%가 실패하면 운영값에서는 처리 지연 p95도 30초대가 될 거예요 (재지 않은 추정). 그래도 판정 여유(유예가 끝나고 10분)보다 짧아요.
  - 코드마다 3번 돌렸고, 값은 실행 사이의 범위예요.

| | 응답 p95 | 처리 지연 p95 | 다 처리할 때까지 | 끝난 뒤 실패 | 센 풀이 |
|---|---|---|---|---|---|
| A (P1) | 59~69ms | 47~52ms | 2.4~2.6초 | FAILED 50 | 450 |
| B (1초 10행, 1번) | 27ms | 52,067ms | 57.0초 | 0 | 500 |
| C (꽉 차면 다음 묶음) | 25~28ms | 3,833~4,344ms | 6.0~7.0초 | 0 | 500 |

- **공식 문서:**
  - PostgreSQL 17 행 잠금과 `SKIP LOCKED`: https://www.postgresql.org/docs/17/sql-select.html#SQL-FOR-UPDATE-SHARE, https://www.postgresql.org/docs/17/explicit-locking.html#LOCKING-ROWS
  - Spring Framework 스케줄링: https://docs.spring.io/spring-framework/reference/integration/scheduling.html
  - cron 트리거는 앞 실행이 끝난 시각으로 다음 실행을 정해 겹쳐 돌지 않음 ("overlapping executions won't occur"): https://docs.spring.io/spring-framework/docs/current/javadoc-api/org/springframework/scheduling/support/CronTrigger.html#nextExecution(org.springframework.scheduling.TriggerContext). `@Scheduled(cron)`은 이 트리거로 등록돼요 (이 빌드의 spring-context 7.0.11 `ScheduledAnnotationBeanPostProcessor`가 `new CronTrigger(...)`로 `CronTask`를 만듦, `javap`로 확인)
  - Micrometer 백분위수(`publishPercentiles`): https://docs.micrometer.io/micrometer/reference/concepts/histogram-quantiles.html
- **GitHub가 실패한 전달을 다시 보내지 않음:** architecture 6장 ① [S33][S34].
- **추측:** 실제 스터디의 push 빈도(멤버 수십 명, 하루 몇 번)에서는 줄이 거의 생기지 않을 거예요. 운영 데이터로 확인해야 해요.

## 검증 방법

- **통합 테스트 (`InboxWorkerIntegrationTest`):**
  - 202 뒤 워커가 처리함
  - 워커 둘이 동시에 돌아도 한 번만 처리함
  - 처리 중 재시작해도 결과가 같음
  - 백오프와 6번째 실패에서 DEAD
  - DEAD 알림 1번
  - 묶음보다 많으면 다음 묶음까지 처리함
- **운영 지표 (9.9, 10.2):**
  - `studybot.webhook.inbox.delay`의 p95
  - `studybot.webhook.inbox.failed`·`dead` 카운터
  - `studybot.webhook.inbox.rows{status}` 게이지
- **다시 잴지:** 배포 뒤 한 기수(4주) 동안 처리 지연 p95와 FAILED·DEAD 건수를 보고, 이 실험의 해석이 맞는지 다시 적기를 제안해요. 몰릴 때 p95가 판정 여유(10분)에 다가가면 워커 스레드를 늘릴지 다시 정해요.

<!-- 여기부터 사람이 정해요. 사람이 요청하면 에이전트가 받아 적고, '결정' 절 맨 위에 그렇게 표시해요 (docs/workflow.md 3장). 요청이 없으면 에이전트는 비워 둬요 -->

## 결정

## 검토 메모
