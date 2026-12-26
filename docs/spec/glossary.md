# 용어와 코드 이름

> 스펙 문서예요. 사람이 정한 내용만 담아요. 에이전트는 사람이 정한 결정을 `docs/` 브랜치의 문서 전용 PR로 반영하고, 그 밖에 바꿀 게 있으면 PR의 '스펙 변경 제안'에 적어요 (`docs/workflow.md` 4장).
>
> 뜻은 `domain-rules.md` 3.1이 기준이에요. 이 표는 코드에서 같은 개념을 같은 이름으로 부르기 위한 권장 이름이에요. 처음 쓰는 단계에서 다르게 해야 할 이유가 있으면 판단 기록에 남기고 '꼭 봐 주세요'로 표시해요.

## 개념

| 용어 | 코드 이름 (권장) | 메모 |
|---|---|---|
| 스터디 | `Study` | 모드: `GROUP`, `SOLO` |
| 스터디 상태 | `StudyStatus` | `ACTIVE`, `CLOSED`. 닫히는 까닭은 둘: 마지막 활성 멤버가 계정 삭제로 나감(남은 날을 판정하지 않음, 5.16, 사람이 정함 2026-11-29), P2 방장의 닫기 예약(닫히는 날까지 판정하고, 정산 중인 기수의 72시간 확정은 계속함, R13·R14, 사람이 정함 2026-12-17, PR #100). |
| 닫히는 날 | `closingDay` | 방장이 닫기를 누른 시각이 속한 스터디 일 (P2, R14. 이름은 PR #123 스펙 변경 제안 11, 사람이 스펙 반영을 정함 2026-12-23) |
| 스터디 규칙 | `StudyRule` | 버전마다 한 행. `effectiveFrom` (R2) |
| 기수 | `Season` | 상태: `SCHEDULED`, `ACTIVE`, `SETTLING`, `CLOSED`, `CANCELLED`(P2: 스터디를 닫아 시작하지 않는 기수, PR #123 스펙 변경 제안 12, 사람이 스펙 반영을 정함 2026-12-23) (3.4) |
| 멤버십 | `Membership` | 역할: `OWNER`, `MEMBER`. `judgedFrom`, `leftAt`, `removed`(P2: 방장이 내보냄, R14, PR #123 스펙 변경 제안 10, 사람이 스펙 반영을 정함 2026-12-23), `lastDay`(P3: 이어가기에서 그만한 멤버의 마지막 날, R14, 결정 020) |
| 이어가기 응답 | `ContinuationAnswer` | `CONTINUE`(이어가기), `STOP`(그만하기). 답하지 않았으면 행이 없고 이어가요 (R13, P3, 결정 020) |
| 초대 | `Invitation` | 토큰 원문은 저장하지 않고 `tokenHash`만 |
| 스터디 시간대 | `zoneId` (`ZoneId`) | 기본 `Asia/Seoul` |
| 하루 기준 시각 | `dayBoundary` (`LocalTime`) | 기본 00:00, 범위 00:00~06:00 |
| 유예 | `graceMinutes` | 기본 30 |
| 알림 오프셋 | `reminderOffsetMinutes` | 기본 120 |
| 하루 목표 | `dailyGoal` | 기본 1 |
| 스터디 일 | `studyDay` (`LocalDate`) | `[D 기준 시각, D+1 기준 시각)` |
| 시간 계산 | `StudyCalendar`, `RuleVersionCalendar` | `common.time`. 모든 시간 계산을 여기서. 규칙 버전에 걸친 계산(스터디 일, 유예 구간, 판정 시각)은 `RuleVersionCalendar` |
| 멤버 일 | `MemberDay` | 멤버 × 스터디 일. 진행 상황과 판정 결과 |
| 판정 결과 | `JudgmentResult` | `SUCCESS`, `FAIL`, `EXEMPT_REST`(쉬는 날), `EXEMPT_TICKET`(면제권). 미판정은 `null`. 기수 밖인 날은 판정하지 않아 결과가 없어요 (R9, OD-07) |
| 현황 상태 | `MemberDayStatus` | `DONE`(완료), `REMAINING`(남음), `EXEMPT`(면제), `NOT_JUDGED`(그날 판정 대상 아님). 판정 전에도 지금 센 수로 정하고, 판정 결과(`JudgmentResult`)와는 따로예요 (S10) |
| 스트릭 | `streak` | 뜻은 3.1 (P3, 사람이 정함 2026-12-23, PR #136 열린 질문 "실패만 끊기"). 지금 스트릭(`currentStreak`)과 가장 긴 스트릭(`longestStreak`)이 있어요 (이름은 PR #137 스펙 변경 제안 4, 사람이 스펙 반영을 정함 2026-12-23) |
| 판정하지 않는 까닭 | `NotJudgedReason` | 통계의 달력에서 판정하지 않는 날의 까닭: `BEFORE_JUDGING`(가입 전, 기수 안에서 가입한 날), `AFTER_LEAVING`(나간 뒤 다시 가입하기 전), `OUTSIDE_SEASON`(멤버였지만 기수 밖. 1기를 시작하기 전에 가입한 날도 여기예요) (S26, P3. PR #137 스펙 변경 제안 4, 사람이 스펙 반영을 정함 2026-12-23) |
| 면제 이유 | `ExemptReason` | `REST_DAY`(쉬는 날), `TICKET`(면제권). 현황 상태가 `EXEMPT`일 때만 있어요 (S10) |
| 풀이 기록 | `SolveRecord` | 출처: `GITHUB`, `SELF_REPORT`, `RECOVERY`. 상태: `CONFIRMED`, `PENDING_IDENTIFICATION`(확인 대기), `IGNORED` |
| 스터디별 집계 | `StudyDaySolve` | R5 유니크 제약을 거는 곳 |
| 문제 식별자 | `ProblemRef` | (플랫폼, 문제 번호). 키는 항상 둘 다 |
| 플랫폼 | `Platform` | 예: `BOJ`, `PROGRAMMERS`, `LEETCODE`. 실제 값은 S03에서 정함 |
| 수동 인증 | `SelfReport` | 상태: `ACCEPTED`, `PENDING_APPROVAL`, `WITHDRAWN`, `REJECTED` (3.4) |
| 면제권 | 별도 엔티티 없음 | `MemberDay.exemptionUsedAt`으로 기록 (4.3) |
| 이의 | `Appeal` | 종류: `JUDGMENT`, `SELF_REPORT_OBJECTION`. 상태: `OPEN`, `ACCEPTED`, `REJECTED`, `EXPIRED` (P2) |
| 원장 기록 | `LedgerEntry` | 종류: `CHARGE`, `REVERSAL`, `PAYMENT`, `DEPOSIT`, `REFUND` (P2) |
| 정산 | `Settlement` | 기간: `WEEK`, `SEASON` (P2) |
| 웹훅 수신함 | `WebhookInbox` | 출처: `GITHUB`, `DISCORD`, `KAKAO`. 상태: `RECEIVED`, `PROCESSED`, `IGNORED`, `FAILED`, `DEAD` |
| 웹훅 재전송 기록 상태 | `RedeliveryStatus` | 누락 복구(5.14)의 `webhook_redeliveries` 상태: `PENDING`(요청할 차례), `REQUESTED`(요청함), `RECEIVED`(처리를 마침), `GAVE_UP`(그만둠). `RECEIVED`는 `WebhookInbox`의 `RECEIVED`(처리 대기)와 뜻이 달라요 (S19, P2) |
| GitHub 설치 | `GithubInstallation` | `installationId`. 상태: `ACTIVE`, `SUSPENDED`, `DELETED`. 코드 표기는 S04·S06의 `Github*`에 맞춰요 |
| 연결 레포 | `LinkedRepository` | 이름이 아니라 `repoId`로 추적. 상태: `ACTIVE`, `SUSPENDED`(설치 정지 동안), `INACTIVE` |
| 알림 | `Notification` | 종류와 `dedupeKey`는 5.8 표. 상태: `PENDING`, `SENDING`, `SENT`, `FAILED`, `SKIPPED`, `EXPIRED` |
| 알림 채널 | `NotificationChannel` | `WEB_PUSH` (S13), `DISCORD` (S14, 스터디 디스코드 채널. 받는 사람 없음) |
| 푸시 구독 | `PushSubscription` | `endpoint` UNIQUE |
| 개인 알림 설정 | `NotificationSettings` | 사람마다 한 벌. 아래 둘을 담아요. 행이 없으면 둘 다 꺼짐이에요 (P3, S28, 결정 021. 이름은 PR #142 스펙 변경 제안 9, 사람이 스펙 반영을 정함 2026-12-24) |
| 두 번째 알림 | `secondReminderMinutes` | 마감 몇 분 전에 한 번 더 알릴지. 꺼져 있으면 비어 있어요. 알림 종류는 `REMINDER` 그대로이고 키 끝에 `:second`가 붙어요 (5.8, P3) |
| 방해 금지 시간 | `quietHours` (`QuietHours`) | 시작은 넣고 끝은 빼요. 알림이 속한 스터디의 시간대로 세요 (5.8, P3) |
| 공유한 날 | `SharedDay` | 방장이 오늘 공유 카드를 카카오톡으로 공유한 스터디와 스터디 일. 웹훅을 받은 날이 아니라 카드가 보여 준 날이에요. `kakao_share_days`에 한 행씩 남아요 (5.9, 10.1, P3, S29, 결정 022. 이 줄과 다음 줄의 이름은 PR #146 스펙 변경 제안 3, 사람이 스펙 반영을 정함 2026-12-25) |
| 공유 카드의 토큰 | `kakaoCallbackToken` (`KakaoShareTokens`) | 방장의 오늘 공유 카드에 담는 서명한 값. 카카오의 웹훅으로 돌아오면 어느 스터디의 어느 날인지 확인해요 (4.4, 5.9, P3, S29) |
| 디스코드 연결 | `DiscordLinkService` (`discord_links`) | 우리 사용자와 디스코드 계정을 이은 것. 디스코드 명령을 친 사람이 누구인지 이것으로 찾아요. 한 사람에 하나예요. 방장이 스터디에 등록하는 디스코드 채널(웹훅)과는 달라요 (5.15, 5.16, P3, S30. 이 줄과 다음 줄의 이름은 PR #148 스펙 변경 제안 11, 사람이 스펙 반영을 정함 2026-12-25) |
| 연결 코드 | `LinkCodes` (`discord_link_codes`) | 웹에서 받아 디스코드의 `/연결`에 넣는 1회용 코드. 10분 안에 한 번만 쓸 수 있고, 서버에는 해시만 남아요 (5.15, P3, S30) |

## 단계 표시

| 표시 | 뜻 |
|---|---|
| P0 | 코드 없이 사람이 하는 검증 단계 (모집, 인터뷰, 샘플 수집). 문서에 'P0에서 확인'이 남아 있으면 사람 할 일이에요 |
| P1 | 첫 운영 루프 |
| P2 | 신뢰성과 정산 |
| P3 | 유지 기능 |
| P4 | 운영과 개선 |
| S01~ | 작업 단계 (`docs/steps/`). P와 S는 다른 축이에요. S 하나는 P 하나에 속해요 |

## 번호 체계

| 표기 | 뜻 | 위치 |
|---|---|---|
| R1~R16 | 도메인 규칙 | `domain-rules.md` 3.2 |
| Q1~Q12 | 도메인의 열린 질문 | `domain-rules.md` 3.6 |
| T1~T30 | 꼭 있어야 할 테스트 | `testing.md` 8.2 |
| D1~D24 | 확정 결정 | `docs/decisions/README.md` |
| OD-01~ | 열린 결정 | `docs/decisions/README.md` |
| H-00~ | 사람 할 일 | `docs/steps/README.md` |
| [S4]~[S64] | 출처 | `references.md` |
