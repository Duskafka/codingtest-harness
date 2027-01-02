# API와 권한

> 스펙 문서예요. 사람이 정한 내용만 담아요. 에이전트는 사람이 정한 결정을 `docs/` 브랜치의 문서 전용 PR로 반영하고, 그 밖에 바꿀 게 있으면 PR의 '스펙 변경 제안'에 적어요 (`docs/workflow.md` 4장).
>
> - 4.4의 '단계' 열은 P1~P3예요. '미정'은 어느 단계에서 만들지 아직 정하지 않은 것이에요. 어느 작업 단계(S번호)에서 만드는지는 `docs/steps/README.md`에 있어요.
> - 4.5의 로그인 유지 방식은 OD-01로 확정됐어요 (결정 제안서 002). GitHub 로그인 방식은 OD-02로 확정됐어요 (웹훅용 GitHub App의 사용자 인증, 결정 제안서 005).
> - 응답 본문의 모양은 표에 없어요. 엔드포인트를 만드는 단계에서 정하고, PR 판단 기록에 '꼭 봐 주세요'로 남겨요. 프론트가 이 계약을 써요.

## 4.4 API

권한 표기: 공개 / 로그인 / 멤버 / 방장 / 서명 (웹훅) / 관리자 (GitHub ID 허용 목록, 4.5)

| 메서드·경로                                      | 용도                                     | 권한      | 단계 |
|--------------------------------------------------|------------------------------------------|-----------|------|
| `GET /api/me`                                    | 내 정보, 연결된 레포                     | 로그인    | P1   |
| `POST /logout`                                   | 로그아웃                                 | 로그인    | P1   |
| `DELETE /api/me`                                 | 탈퇴                                     | 로그인    | P1   |
| `POST /api/studies`                              | 스터디 만들기 (규칙, 첫 기수 포함)       | 로그인    | P1   |
| `GET /api/studies`                               | 내 스터디 목록 (오늘 내 상태 포함)       | 로그인    | P1   |
| `GET /api/studies/{id}`                          | 스터디 상세 (현재 규칙, 예정된 변경, 기수) | 멤버      | P1   |
| `PATCH /api/studies/{id}`                        | 이름, 방장 위임 (위임하면 전에 만든 초대 링크를 모두 끔, 5.1) | 방장      | P1   |
| `PUT /api/studies/{id}/rules`                    | 규칙 변경 (기준 버전 ID + 규칙 전체. 다음 스터디 일부터, 일부 항목은 다음 기수부터, R2) | 방장      | P1   |
| `POST /api/studies/{id}/invitations`             | 초대 링크 만들기                         | 방장      | P1   |
| `DELETE /api/studies/{id}/invitations`           | 초대 링크 모두 끄기 (5.1)                | 방장      | P1   |
| `DELETE /api/studies/{id}/invitations/{invitationId}` | 초대 하나 철회                      | 방장      | P1   |
| `GET /api/invitations/{token}`                   | 초대 미리보기 (규칙 요약, 예정된 변경)   | 공개      | P1   |
| `POST /api/invitations/{token}/accept`           | 초대 수락                                | 로그인    | P1   |
| `DELETE /api/studies/{id}/members/me`            | 탈퇴                                     | 멤버      | P1   |
| `DELETE /api/studies/{id}/members/{userId}`      | 멤버 내보내기                            | 방장      | P2   |
| `POST /api/studies/{id}/closing`                 | 스터디 닫기 예약 (오늘까지 하고 닫음)    | 방장      | P2   |
| `DELETE /api/studies/{id}/closing`               | 스터디 닫기 예약 취소                    | 방장      | P2   |
| `GET /api/studies/{id}/today`                    | 오늘 현황 (멤버별)                       | 멤버      | P1   |
| `GET /api/studies/{id}/days/{date}`              | 특정 날 상세                             | 멤버      | P1   |
| `GET /api/studies/{id}/days/{date}/self-reports?page=&size=` | 그날의 수동 인증 (최근 풀이에서 빠진 것까지 모두) | 멤버 | P2 |
| `GET /api/github/install-url`                    | App 설치 주소 (1회용 state 포함)         | 로그인    | P1   |
| `GET /github/setup`                              | 설치 후 돌아오는 화면 (연결 상태 안내만) | 로그인    | P1   |
| `GET /api/me/github/repositories`                | 설치된 레포 목록                         | 로그인    | P1   |
| `PUT /api/me/linked-repository`                  | 풀이 레포 선택                           | 로그인    | P1   |
| `GET /api/me/solves?from=&to=&status=&source=`   | 내 풀이 (확인 대기 포함)                 | 로그인    | P1   |
| `PATCH /api/me/solves/{id}`                      | 확인 대기 풀이에 문제 지정               | 본인      | P1   |
| `POST /api/studies/{id}/self-reports`            | 수동 인증                                | 멤버      | P1   |
| `DELETE /api/studies/{id}/self-reports/{rid}`    | 수동 인증 철회 (판정 전)                 | 본인      | P1   |
| `GET /api/studies/{id}/self-reports?status=PENDING_APPROVAL` | 승인 대기 수동 인증 ('승인 필요' 모드) | 방장 | 미정 |
| `POST /api/studies/{id}/self-reports/{rid}/approve` | 수동 인증 승인 ('승인 필요' 모드)    | 방장      | 미정 |
| `POST /api/studies/{id}/self-reports/{rid}/reject` | 수동 인증 거부 ('승인 필요' 모드)     | 방장      | 미정 |
| `POST /api/studies/{id}/exemptions`              | 면제권 사용                              | 멤버      | P1   |
| `DELETE /api/studies/{id}/exemptions/{studyDay}` | 면제권 취소                              | 본인      | P1   |
| `GET /api/studies/{id}/share-card?type=`         | 공유 카드 내용 (`today`, P2부터 `weekly`) | 멤버      | P1   |
| `GET /api/push/vapid-public-key`                 | 웹 푸시 공개키                           | 공개      | P1   |
| `POST /api/me/push-subscriptions`                | 푸시 구독 등록                           | 로그인    | P1   |
| `GET /api/me/push-subscriptions?page=&size=`     | 내 푸시 구독(기기) 목록                  | 로그인    | P1   |
| `DELETE /api/me/push-subscriptions/{id}`         | 구독 해제                                | 본인      | P1   |
| `PUT /api/studies/{id}/channels/discord`         | 디스코드 웹훅 등록·해제                  | 방장      | P1   |
| `GET /api/studies/{id}/channels/discord`         | 디스코드 웹훅 상태 (등록 여부·켜짐·마지막 오류) | 방장      | P1   |
| `POST /api/studies/{id}/channels/discord/test`   | 테스트 게시                              | 방장      | P1   |
| `POST /webhooks/github`                          | GitHub 웹훅 수신                         | 서명      | P1   |
| `POST /admin/webhook-inbox/{id}/reprocess`       | 실패한 수신함 행 다시 처리 (5.17)        | 관리자    | P1   |
| `POST /admin/studies/{id}/days/{date}/rejudge`   | 특정 스터디·날짜 다시 판정 (5.17)        | 관리자    | P1   |
| `POST /admin/solves/reanalysis`                  | 확인 대기 풀이 다시 분석 (5.4, 5.17)     | 관리자    | P1   |
| `GET /admin/notifications?status=&type=&studyId=&userId=&page=&size=` | 알림 발송 상태 조회 (5.17) | 관리자 | P1 |
| `POST /admin/ledger/backfill`                    | P1 기간의 실패를 원장으로 옮기기 (5.11, 5.17) | 관리자 | P2 |
| `POST /admin/notifications/{id}/retry`           | 실패한 알림 다시 보내기 (5.17)           | 관리자    | P2   |
| `GET /admin/metrics?week=`                       | 한 주의 운영 지표와 전환 깔때기 (5.17, 10장) | 관리자 | P2 |
| `POST /api/studies/{id}/appeals`                 | 이의 신청                                | 멤버      | P2   |
| `GET /api/studies/{id}/appeals?status=&page=&size=` | 이의함 목록                           | 멤버 (볼 수 있는 것만) | P2 |
| `GET /api/studies/{id}/appeals/{aid}`            | 이의 상세                                | 멤버 (볼 수 있는 것만) | P2 |
| `GET /api/studies/{id}/appeals/filing-period?studyDay=` | 그날 내 판정의 정정 신청 기한     | 멤버      | P2   |
| `POST /api/studies/{id}/appeals/{aid}/decision`  | 이의 결정                                | 방장      | P2   |
| `GET /api/studies/{id}/ledger?userId=&page=&size=` | 원장 조회                              | 멤버      | P2   |
| `POST /api/studies/{id}/ledger/entries`          | 납부·보증금·환급 기록                    | 방장      | P2   |
| `GET /api/studies/{id}/settlements?period=&page=&size=` | 주간·기수 정산                    | 멤버      | P2   |
| `POST /api/studies/{id}/seasons/next/confirm`    | 다음 기수 이어가기 응답                  | 멤버      | P3   |
| `GET /api/studies/{id}/seasons/summary?seq=`     | 정산이 확정된 기수의 요약                | 멤버      | P3   |
| `GET /api/me/grace-studies?page=&size=`          | 그만해 나갔지만 마지막 날의 유예가 남은 스터디 | 로그인 | P3 |
| `GET /api/studies/{id}/stats?userId=&month=`     | 스트릭·통계                              | 멤버      | P3   |
| `GET /api/me/notification-settings`              | 내 알림 설정 (두 번째 알림, 방해 금지 시간) | 로그인 | P3   |
| `PUT /api/me/notification-settings`              | 내 알림 설정 바꾸기                      | 로그인    | P3   |
| `GET /api/me/discord-link`                       | 내 디스코드 연결 상태                    | 로그인    | P3   |
| `POST /api/me/discord-link/code`                 | 디스코드 연결 코드 받기                  | 로그인    | P3   |
| `DELETE /api/me/discord-link`                    | 디스코드 연결 해제                       | 로그인    | P3   |
| `POST /webhooks/discord`                         | 디스코드 명령 수신                       | 서명      | P3   |
| `POST /webhooks/kakao-share`                     | 카톡 공유 결과 수신 (선택)               | 확인 헤더 | P3   |
| `GET /actuator/health`                           | 헬스체크 (외부 노출은 이것만)            | 공개      | P1   |

- 오류 응답은 `application/problem+json`(RFC 9457) 형식으로 통일해요. Spring의 `ProblemDetail`을 써요.
    - 화면이 갈라 처리해야 하는 오류에는 확장 속성 `code`(대문자 스네이크)를 둬요. `detail` 문장은 바뀔 수 있어도 `code`는 바꾸지 않아요. 구분은 `type` URI가 아니라 `code`로 하고, `type`은 `about:blank` 그대로예요 (사람이 정함, 2026-11-26 S10 PR #26).
    - 지금 있는 값 (`DISCORD_UNAVAILABLE`은 503, `WEEKLY_SETTLEMENT_NOT_FOUND`와 `SEASON_SUMMARY_NOT_FOUND`는 404, `TOO_MANY_REQUESTS`는 429, 나머지는 409):
        - `STUDY_DAY_JUDGED`: 판정된 날에 풀이를 더하려 함. 확인 대기 지정(`PATCH /api/me/solves/{id}`, R6. 유예 안에 받았고 R4의 전날 후보인 전날이 실패로 판정된 경우 포함)과 수동 인증 제출. 화면은 이때만 이의 안내를 보여 줘요
        - `SOLVE_NOT_PENDING`: 확인 대기가 아님 / `PROBLEM_ALREADY_IN_COMMIT`: 같은 커밋에 그 문제가 이미 있음 (확인 대기 지정)
        - `STUDY_LIMIT_REACHED`: 하는 스터디가 이미 20개 (스터디 만들기, 초대 수락) / `INVITATION_LIMIT_REACHED`: 그 스터디에 쓸 수 있는 초대가 이미 10개 (초대 만들기) / `PUSH_SUBSCRIPTION_LIMIT_REACHED`: 알림을 받는 기기가 이미 20대 (웹 푸시 등록). 세는 법은 5.1과 아래 '웹 푸시 구독'
        - `RULE_CHANGE_DAILY_LIMIT`: 그 스터디의 규칙을 오늘(스터디 시간대의 날짜) 이미 30번 바꿈 (규칙 변경, R2)
        - `SELF_REPORT_DAILY_LIMIT`: 하루 6건째 / `SELF_REPORT_APPROVAL_UNSUPPORTED`: '승인 필요' 스터디 / `PROBLEM_ALREADY_COUNTED`: 그날 이미 센 문제 / `PREVIOUS_DAY_NOT_OPEN`: 유예 중 전날에 R4가 보내지 않음(판정 대상 아님, 쉬는 날, 면제권 씀, 목표 채움), 오늘로 내야 함 (수동 인증 제출, R7)
        - `SELF_REPORT_NOT_ACCEPTED`: 인정 상태가 아님(이미 철회함 등) / `SELF_REPORT_DAY_JUDGED`: 판정된 날의 수동 인증 철회 (이의 안내 없음) / `SAME_PROBLEM_PUSHED_IN_GRACE`: 같은 문제의 풀이(수동 인증 아님)를 다음 날 유예 안에 받아 철회하면 그날 센 문제가 줆 (수동 인증 철회, R7)
        - `GOAL_ALREADY_MET`: 목표를 채운 날 / `EXEMPTION_LIMIT_REACHED`: 이번 기수 면제권을 다 씀 (면제권 사용)
        - `SOLO_STUDY_NO_SHARING`: 혼자 쓰기 스터디의 디스코드 등록·테스트 게시·공유 카드 (R15)
        - `DISCORD_NOT_REGISTERED`: 테스트 게시인데 등록하지 않았거나 꺼짐 / `DISCORD_WEBHOOK_GONE`: 디스코드가 404·401·403을 줘서 껐음, 다시 등록해야 함 / `DISCORD_WEBHOOK_REJECTED`: 그 밖의 4xx, 끄지 않고 마지막 오류만 남김 (테스트 게시)
        - 503 `DISCORD_UNAVAILABLE`: 디스코드가 429·5xx를 주거나 연결하지 못함, 잠시 뒤 다시 (테스트 게시)
        - `IDEMPOTENCY_KEY_REUSED`: 같은 `Idempotency-Key`로 이미 다른 내용을 기록함 / `SEASON_NOT_STARTED`: 아직 시작하지 않은 기수 / `PENALTY_TYPE_MISMATCH`: 그 기수의 벌금 방식에 맞지 않는 종류 (원장 기록, 5.11)
        - 404 `WEEKLY_SETTLEMENT_NOT_FOUND`: 주간 정산이 아직 없음 (주간 공유 카드)
        - `SOLO_STUDY_NO_APPEALS`: 혼자 쓰기 스터디 (R15) / `APPEAL_DAY_NOT_JUDGED`: 아직 판정하지 않았거나 판정하지 않는 날의 판정 정정 / `APPEAL_DAY_NOT_FAILED`: 실패가 아닌 날의 판정 정정 / `APPEAL_PERIOD_ENDED`: 신청 기한이 지남 / `APPEAL_ALREADY_OPEN`: 같은 대상에 열린 이의가 있음. 반대할 수동 인증이 인정 상태가 아니면 위 `SELF_REPORT_NOT_ACCEPTED` (이의 신청, R11)
        - `APPEAL_CLOSED`: 이미 끝났거나 신청한 지 7일이 지남 / `APPEAL_DAY_CHANGED`: 결정하는 사이 그날의 풀이나 판정이 바뀜(`version` 충돌), 다시 결정하면 됨 (이의 결정, 5.12)
        - `STUDY_CLOSED`: 닫혔거나 닫히는 날이 끝난 스터디 (닫기 예약·취소, 새 초대, 규칙 변경, 내보내기, 수동 인증 제출, 면제권 사용·취소, 이어가기 응답). 닫힌 스터디의 초대 수락은 이 `code` 없이 410이에요 / `STUDY_CLOSING`: 닫기를 예약한 스터디, 취소하면 다시 할 수 있음 (초대 수락, 새 초대, 규칙 변경, 이어가기 응답) / `REMOVED_FROM_STUDY`: 방장이 내보낸 사람 (초대 수락) / `OWNER_CANNOT_BE_REMOVED`: 방장 자신 (내보내기, R14)
        - `CONTINUATION_NOT_OPEN`: 아직 묻지 않았거나 없는 기수 / `CONTINUATION_CLOSED`: 마지막 날이 끝난 기수 / `OWNER_ALWAYS_CONTINUES`: 방장, 혼자 쓰기 포함 (이어가기 응답, R13)
        - `MEMBER_STOPPING`: 이번 기수까지만 하기로 한 멤버에게 방장을 넘기려 함, 그 멤버가 이어가기로 바꾸면 할 수 있음 (방장 위임, R14)
        - 404 `SEASON_SUMMARY_NOT_FOUND`: 정산이 확정된 기수가 없거나 고른 기수의 정산이 확정되지 않음 (기수 요약)
        - `NOTIFICATION_NOT_FAILED`: `FAILED`가 아닌 알림 / `NOTIFICATION_EXPIRED`: 보낼 수 있는 시각이 지난 알림 (관리자의 실패한 알림 다시 보내기, 5.17)
        - `DISCORD_COMMANDS_DISABLED`: 디스코드 명령을 쓰지 않는 서버(공개키 없음, 9.6) / `DISCORD_ALREADY_LINKED`: 이미 디스코드 계정을 연결함, 바꾸려면 먼저 해제해야 함 (디스코드 연결 코드 받기, 5.15)
        - 429 `TOO_MANY_REQUESTS`: 같은 요청을 짧은 시간에 너무 많이 보냄 (초대 수락, 수동 인증 제출, 이의 신청, 디스코드 연결 코드 받기, 스터디 만들기, 초대 만들기, 웹 푸시 등록, 디스코드 테스트 게시, 설치된 레포 목록 조회, 풀이 레포 선택, 규칙 변경, 스터디 이름 변경과 방장 위임(둘은 같은 주소라 합쳐서 셈), 원장 기록. 제한 값은 security.md 9.7). `Retry-After` 헤더에 다시 보낼 수 있을 때까지 남은 초(올림)가 있어요. 처리에 들어가기 전에 끝난 요청(로그인 안 함 401, CSRF 403, 본문 검증 400)과 429로 거절한 요청은 세지 않아요. 처리에 들어간 요청은 400·403·404·409·410·503으로 끝나도 세요 (예: 이의 신청의 대상이 빠지거나 겹친 400). Nginx가 주소마다 동시 요청 수를 넘겨 답하는 429(infra.md 9.6)에는 `code`와 `Retry-After`가 없어요
    - S11의 값과 응답 모양은 S11 PR #29에서 정했어요 (`code` 이름은 에이전트가 정했고, 사람이 스펙 반영을 정함, 2026-11-26). 디스코드·공유 카드의 값은 S14 PR #37에서 정했어요 (같은 방식, 2026-11-28). 원장의 값은 S20 PR #115에서, 주간 공유 카드의 값은 S21 PR #117에서, 이의의 값은 S22 PR #119에서 정했어요 (같은 방식, 2026-12-22). 닫기와 내보내기의 값은 S23 PR #123에서, 알림 다시 보내기의 값은 S24 PR #130에서, 요청 수 제한의 값은 S25 PR #133에서 정했어요 (같은 방식, 2026-12-23). 이어가기와 기수 요약의 값은 S27 PR #139에서 정했어요 (같은 방식, 2026-12-24). 디스코드 연결의 값은 S30 PR #148에서 정했어요 (같은 방식, 2026-12-25). 개수 한도의 값은 PR #166에서 정했어요 (한도를 두는 것은 사람이 정하고 `code` 이름은 에이전트가 정함, 2026-12-26). 규칙 변경 하루 한도의 값은 PR #214에서 정했어요 (같은 방식, 2027-01-01. 사람이 스펙 반영을 정함 2027-01-02).
- springdoc-openapi로 명세를 자동 생성하고, 이 명세로 프론트의 API 클라이언트를 만들어요 (7장). 사람이 정함, 2026-12-01 S16 PR #44 스펙 변경 제안 2:
    - 명세는 `frontend/openapi.json`으로 커밋해요. `OpenApiIntegrationTest`가 지금 명세와 비교해서 다르면 빌드가 실패해요. API를 바꾼 PR은 이 파일도 갱신해요 (`./gradlew test --tests 'com.duskafka.studybot.OpenApiIntegrationTest' -PupdateOpenApi=true`).
    - 요청·응답 record의 구성 요소는 jspecify `@Nullable`이 없으면 required, `@Nullable`만 있으면 null을 허용하는 선택 항목으로 명세에 적혀요 (`common.openapi`). 응답에서 null이 될 수 있는 값은 `@Nullable`을 붙여야 프론트 타입이 맞아요.
- 목록 API는 전부 페이지네이션해요 (Supabase egress 보호, 9.4).
    - `page`는 0부터 100,000까지이고 넘으면 400이에요. 설치된 레포 목록은 아래의 더 좁은 범위를 따라요 (PR #161 스펙 변경 제안 1, 사람이 스펙 반영을 정함 2026-12-26).
- **날짜:** 받은 날짜를 그대로 조회에 쓰는 값(내 풀이의 `from`·`to`, 이의의 `studyDay`, 지표의 `week`)은 1~9999년만 받고 밖이면 400이에요. 데이터베이스가 저장하지 못하는 날짜가 500이 되지 않게 해요 (PR #161 스펙 변경 제안 1, 사람이 스펙 반영을 정함 2026-12-26).
- **증거 링크의 공백:** 수동 인증과 이의의 `evidenceUrl`은 유니코드 공백(예: U+00A0, U+3000)과 U+001C~U+001F가 들어 있어도 400이에요 (PR #161 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-26).
- **내 스터디 목록 (`GET /api/studies`):** 한 줄마다 요청한 사람의 오늘 멤버 일 `today: {studyDay, status, exemptReason, result, solvedCount, dailyGoal, endsAt}`가 있어요. 값의 뜻은 현황(`/today`)의 같은 이름과 같아요 (`status`·`exemptReason`·`result`·`solvedCount`는 `members[]`, `studyDay`·`dailyGoal`·`endsAt`은 최상위). 화면 2(내 스터디)의 '오늘 내 상태'가 카드마다 `/today`를 부르지 않게 해요 (egress, 9.4). 사람이 정함, 2026-12-01 S16 PR #44 스펙 변경 제안 1. `exemptReason`은 면제일 때 까닭(`REST_DAY`·`TICKET`)이고 아니면 `null`이에요. 화면 2가 면제를 '쉬는 날'과 '면제권 사용'으로 나눠 보여 줘요 (사람이 정함, 2026-12-01 S16 후속 PR #46 스펙 변경 제안 1). 한 줄의 `timezone`은 스터디 시간대이고, 스터디 상세의 `timezone`과 같은 IANA 이름이에요. 화면 2가 마감을 '마감 표기'(product.md 2.6)대로 `24:00`처럼 보일 때 써요 (사람이 정함, 2026-12-12 S16 후속 PR #82 스펙 변경 제안 1).
    - `closingDay` (P2): 닫히는 날이에요. 방장이 닫기를 예약하지 않았으면 `null`이에요 (R14). `today.studyDay`가 이날보다 뒤면 닫힌 스터디예요. 닫힌 스터디도 목록에 있어요 (PR #123 스펙 변경 제안 11, 사람이 스펙 반영을 정함 2026-12-23).
    - `currentStreak` (P3): 요청한 사람의 그 스터디 지금 스트릭(domain-rules 3.1)이에요. 0 이상의 정수이고, 닫힌 스터디에도 있어요. 화면 2(내 스터디)의 카드가 보여 줘요. 다른 멤버의 스트릭은 넣지 않고, 오늘 현황(`/today`)은 그대로예요 (사람이 정함 2026-12-23, PR #136 열린 질문 "화면 2 내 카드에 내 숫자만". 이름은 PR #137 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-23).
- **내 풀이 (`GET /api/me/solves`):** `status`는 선택이고, 풀이 기록 상태(`CONFIRMED`·`PENDING_IDENTIFICATION`·`IGNORED`) 하나로 걸러요. 모르는 값은 400이에요. `from`·`to`·페이지와 함께 쓸 수 있어요. 화면 7번은 확인 대기만 모아 볼 때 `status=PENDING_IDENTIFICATION`을 써요 (사람이 정함, 2026-11-26 S10 PR #26).
    - `source`는 선택이고, 풀이 출처(`GITHUB`·`SELF_REPORT`·`RECOVERY`)로 걸러요. `source=GITHUB&source=RECOVERY`처럼 여러 번 쓰면 그 출처들을 함께 줘요. 없으면 모두 주고, 모르는 값은 400이에요. `status`·`from`·`to`·페이지와 함께 쓸 수 있어요 (PR #133 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-23). 화면 5의 '테스트 커밋 확인'이 `GITHUB`와 `RECOVERY`로 써요 (사람이 정함, 2026-12-23 S25 세션 "함께 보여 주기")
    - 출처가 `SELF_REPORT`인 줄에는 수동 인증 `selfReport: {id, studyId, studyDay, status}`가 있고, 아니면 `null`이에요. 화면 7이 목록에서 수동 인증을 철회할 때(`DELETE /api/studies/{id}/self-reports/{rid}`에 `studyId`와 `id`를 넣어) 써요. `status`는 수동 인증 상태(`ACCEPTED`·`WITHDRAWN` 등, 3.4)예요 (사람이 정함, 2026-12-12 S16 PR #80 스펙 변경 제안 2).
- **설치된 레포 목록 (`GET /api/me/github/repositories`):** 앞의 1,000개까지 보여 줘요. `page`는 0부터예요. `(page + 1) × size`가 1,000을 넘는 페이지는 400이에요. 사람이 정함, 2026-12-08 S16 PR #65 스펙 변경 제안 2.
- **수동 인증 (`/api/studies/{id}/self-reports`, R7, S11):**
    - 제출 본문은 `studyDay`(오늘 또는 유예 중 전날), `platform`, `problemNo`, `evidenceUrl`(선택, 공백 없는 `http`·`https`, 2000자까지), `memo`(선택, 500자까지)예요. 201과 `{id, studyId, studyDay, platform, problemNo, evidenceUrl, memo, status, createdAt}`을 줘요.
    - 기한 밖 날·형식 오류·`http`·`https`가 아닌 링크는 400, 멤버가 아니면 404예요. P3 예외: 이어가기에서 그만한 멤버는 탈퇴한 뒤에도 유예 중인 전날(이전 기수 마지막 날) 수동 인증을 낼 수 있어요 (R14 '이어가기에서 그만한 멤버', 사람이 정함 2026-12-23, PR #136 리뷰 뒤 선택창 "유예 풀이는 셈, 이의는 지금대로"). 응답 모양은 같고, 그 밖의 날이면 404예요. 낼 수 있는 스터디는 아래 `/api/me/grace-studies`가 알려 줘요 (PR #139 스펙 변경 제안 5, 사람이 스펙 반영을 정함 2026-12-24).
    - 철회는 204예요. 남의 것·다른 스터디의 것·없는 것, 지금 그 스터디의 멤버가 아니면 404예요. 위 P3 예외는 철회도 같아요.
    - 승인 API(위 표 '미정' 세 줄)는 '승인 필요' 모드에 필요한 계약으로 열어 둬요 (알려진 충돌 6번). 맡을 단계와, 승인할 때 그날이 이미 판정됐으면 어떻게 할지는 정하지 않았어요. 그때까지 화면은 '승인 필요'를 새로 고르지 못하게 해요 (사람이 정함 2026-12-31, 결정 제안서 025). 규칙 API는 이 값을 그대로 받아요 (결정 제안서 025의 세부).
- **면제권 (`/api/studies/{id}/exemptions`, R8, OD-09, S11):**
    - 사용 본문은 `studyDay`(오늘이어야 함)예요. 사용과 취소 모두 200과 `{studyDay, exemptionUsed, exemptionsPerSeason, exemptionsRemaining}`을 줘요. 같은 날 다시 써도, 쓰지 않은 날을 취소해도 200이에요.
    - 사용: 오늘이 아닌 날·쉬는 날·판정하지 않는 날은 400이에요. 취소: 오늘이 아닌 날만 400이에요. 둘 다 멤버가 아니면 404예요.
    - `exemptionsRemaining`은 그날이 기수 밖이면 `null`이에요 (기수 밖에서는 쓸 수 없으니 취소 응답에서만 생겨요).
- **현황의 면제권·수동 인증 (`/today`, `/days/{date}`, S11):** `members[]`에 두 값이 있어요.
    - `exemptionsRemaining`: 그날이 속한 기수에 지금 남은 면제권이에요. 모든 멤버에게 보여요. 기수 밖이면 `null`이에요.
    - `selfReportRatio`: 그날이 속한 기수에 센 풀이 중 인정된 수동 인증의 비율(0~1)이에요. 방장이 볼 때만 값이 있고 아니면 `null`이에요. 기수 밖이거나 센 풀이가 없어도 `null`이에요.
- **현황 멤버가 지금 멤버인지 (`/today`, `/days/{date}`):** `members[]`의 `active`는 날과 상관없이 지금 이 스터디의 멤버인지예요. `members[]`는 그날 멤버였던 사람이라 그날 나간 사람(R14 나간 날까지 판정)이나 그 뒤에 나간 사람도 남는데, 그 사람은 거짓이에요. 나갔다가 다시 가입했으면 참이에요. 방장 넘기기(화면 9)의 후보는 오늘 현황에서 `active`가 참인 멤버 중 방장 자신을 뺀 사람이에요 (사람이 정함, 2026-12-13 S16 PR #85 스펙 변경 제안 1 "(가) active 필드". 그날 상세는 2026-12-13 PR #86 열린 질문 1 "(나) 늘 지금 멤버인지").
- **현황의 이의에 쓰는 값 (`/today`, `/days/{date}`, S22):** S22 PR #119에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함 2026-12-22, PR #119 스펙 변경 제안 1).
    - `members[]`의 `judgedAt`: 처음 판정한 시각이고 판정 전이면 `null`이에요. 정정해도 그대로예요. 수동 인증에 반대할 수 있는 기한(R11)을 화면이 이 값으로 세요. 내 판정의 정정 기한은 아래 '이의'의 기한 조회를 써요.
    - `recentSolves[]`의 `selfReport`: 수동 인증이면 `{id, evidenceUrl}`이고 아니면 `null`이에요. `id`는 반대할 때 `selfReportId`로 보내요. 증거 링크는 모든 멤버에게 보여요. 메모는 이의 상세에만 있어요 (사람이 정함 2026-12-22 S22 세션 "증거 링크만 멤버에게", R7).
- **현황의 최근 풀이 (`/today`, `/days/{date}`):** `recentSolves[]`는 그날 센 풀이 중 최근에 배정한 50개까지이고, 수신 시각이 늦은 것부터예요. 그래서 풀이가 50개를 넘는 날에는 빠지는 풀이가 있어요. 수동 인증은 아래 조회로 모두 볼 수 있어요 (사람이 스펙 반영을 정함 2026-12-23, S22 후속 PR #121 스펙 변경 제안 2).
- **그날의 수동 인증 (`GET /api/studies/{id}/days/{date}/self-reports`, S22):** 최근 풀이에서 빠진 수동 인증에도 반대할 수 있도록 그날의 수동 인증을 모두 줘요 (조회를 따로 더하는 것은 사람이 정함 2026-12-22 S22 세션 "S23 전에 작은 PR". 모양은 에이전트가 정했고, 사람이 스펙 반영을 정함 2026-12-23, S22 후속 PR #121 스펙 변경 제안 1).
    - 지금 인정된 것만, 늦게 낸 것부터예요. 철회했거나 거부된 것은 없어요.
    - 200과 Spring `PagedModel`이에요. `content[]`의 한 줄은 `recentSolves[]`와 같은 모양이고 `selfReport`가 늘 있어요. 메모는 없어요 (R7). `page`는 0부터(기본 0), `size`는 기본 20·최대 50이고 범위 밖이면 400이에요.
    - 페이지를 넘기는 사이 목록이 바뀌면 한 줄이 겹치거나 빠질 수 있어요. 새로 낸 것이 있으면 겹치고, 앞의 것이 철회되거나 반대가 인정되면 하나를 건너뛰어요. 처음부터 다시 받으면 나와요 (사람이 정함 2026-12-23, PR #122 리뷰 "리뷰를 반영해").
    - 볼 수 있는 날은 `/days/{date}`와 같고, 볼 수 없는 날이면 400이에요. 멤버가 아니면 404예요. 혼자 쓰기 스터디도 200이에요.
- **현황의 정산 표시 (`/today`, `/days/{date}`, S12):** P1 '미인증 횟수 × 금액 표시'(2.3)예요. 모든 멤버에게 멤버마다 보여요 (사람이 정함, 2026-11-27 S12, 알려진 충돌 9번).
    - 최상위 `penaltyType`: 그날 규칙의 벌금 방식(`NONE`·`FINE`·`DEPOSIT_REFUND`)이에요. 한 기수 안에서는 같아요 (R2).
    - 최상위 `fineAmount`: 실패 한 번의 금액(원)이에요. `NONE`이면 `null`이에요.
    - `members[]`의 `failCount`: 그날이 속한 기수에 실패로 판정된 날 수(지금까지)예요. `fineTotal`은 `failCount × fineAmount`예요. 보증금 환급 방식도 같은 계산이고 보증금에서 깎일 금액이에요. 벌금 방식이 `NONE`이거나 그날이 기수 밖이면 둘 다 `null`이에요.
- **스터디 상세 (`GET /api/studies/{id}`):** `firstStudyDay`는 스터디를 만든 시각이 속한 스터디 일이에요. 그날 상세(`/days/{date}`)는 이날 전을 400으로 막아서, 화면은 이날에 전날 링크를 두지 않아요. 기수 시작일과 다를 수 있으니 하한은 기수 시작일이 아니라 이 값이에요 (사람이 정함, 2026-12-12 S16 PR #80 스펙 변경 제안 3).
    - `closingDay` (P2): 닫히는 날이에요. 방장이 닫기를 예약하지 않았으면 `null`이에요. 닫히는 날이 끝나면 아직 판정 전이어도 서버는 닫힌 스터디로 다뤄요 (R14) (PR #123 스펙 변경 제안 11, 사람이 스펙 반영을 정함 2026-12-23).
    - `continuation` (P3): 이어가기 질문(R13)이 열려 있는 동안 방장이 아닌 멤버에게만 있고, 그 밖에는 `null`이에요. `{seasonSeq, lastDay, closesAt, answer}`이고, `answer`는 `CONTINUE`(이어가기)·`STOP`(그만하기)이거나 아직 답하지 않았으면 `null`이에요. `closesAt`은 응답 기한(마지막 날이 끝나는 시각)이에요 (에이전트가 PR #139에서 정했고, 사람이 스펙 반영을 정함 2026-12-24, 스펙 변경 제안 5).
    - `status` (P2): 닫히는 날이 끝나면 아직 판정 전이라 저장된 상태가 `ACTIVE`여도 `CLOSED`예요. 그때부터 서버가 취소·초대·내보내기를 거절하기 때문이에요. 기수의 `status`는 판정 배치가 바꿔서 그때도 잠시 `ACTIVE`일 수 있어요 (5.13) (동작은 에이전트가 PR #124에서 정했고, 사람이 스펙 반영을 정함 2026-12-23 S23 세션 "둘 다 적기").
    - 닫기를 예약한 스터디의 규칙과 기수 (P2): `upcomingRules[]`는 예정된 변경이 있어도 `[]`예요. 예약을 취소하면 다시 나와요. 닫히는 날이 지나면 `rule`과 `season`은 닫히는 날의 값이에요 (동작은 에이전트가 PR #123에서 정했고, 사람이 스펙 반영을 정함 2026-12-23 S23 세션 "둘 다 적기").
- **초대 링크 끄기 (`DELETE …/invitations`, `DELETE …/invitations/{invitationId}`):** 둘 다 204예요. 모두 끄기는 끌 링크가 없어도 성공이에요. 하나 철회는 사람이 만들기로 정했어요 (2026-11-23 S05 세션 "DELETE 엔드포인트 추가") (PR #156 스펙 변경 제안 1, 사람이 스펙 반영을 정함 2026-12-26).
- **멤버 내보내기와 스터디 닫기 (S23):** S23 PR #123에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함 2026-12-23, PR #123 스펙 변경 제안 11). 모두 방장만이에요. 멤버가 아니면 404, 방장이 아닌 멤버는 403이에요. 규칙은 R14예요.
    - 내보내기 `DELETE …/members/{userId}`: 204예요. 지금 멤버가 아닌 사람이면 404, 방장 자신이면 409 `OWNER_CANNOT_BE_REMOVED`, 닫힌 스터디면 409 `STUDY_CLOSED`예요.
    - 닫기 예약 `POST …/closing`: 본문 없이 보내고, 200과 바뀐 스터디 상세예요. 닫히는 날은 서버가 정해요(지금 시각이 속한 스터디 일). 이미 예약했으면 닫히는 날은 그대로예요. 닫혔거나 닫히는 날이 끝났으면 409 `STUDY_CLOSED`예요.
    - 예약 취소 `DELETE …/closing`: 200과 스터디 상세예요. 예약이 없어도 성공이에요. 닫혔거나 닫히는 날이 끝났으면 409 `STUDY_CLOSED`예요.
- **규칙 변경과 규칙 버전 (`PUT /api/studies/{id}/rules`, 스터디 상세, 초대 미리보기):** S05(PR #21)에서 정한 응답 모양 가운데 프론트가 꼭 알아야 하는 규칙 버전 부분이에요. 나머지 응답 모양은 머리말대로 단계 PR의 판단 기록에 있어요.
    - 본문은 그 값을 채울 때 출발한 규칙 버전의 ID(`basedOnRuleId`, 필수)와 규칙 열한 항목 전체(R1 표)예요. 바꿀 항목만 보내지 않아요. 빠지거나 범위 밖이면 400이에요.
    - '공유 카드 벌금 금액 표시'(R1)는 `showFineAmount`(참이면 켬)예요. 규칙을 바꿀 때는 다른 항목처럼 필수예요 (사람이 정함 2026-12-22 S21 세션 "필수로 두고 둘 다 고침"). 스터디를 만들 때(`POST /api/studies`)는 선택이고, 빠지면 끔이에요. 스터디 상세와 초대 미리보기의 규칙에도 있어요. 초대 미리보기에 두는 까닭은 가입하려는 사람이 자기 금액이 단톡방에 나갈 수 있는지 미리 알게 하려는 거예요 (사람이 정함 2026-12-22 S21 세션 "보여 주기", PR #117 스펙 변경 제안 1).
    - `basedOnRuleId`가 마지막 버전(예정된 변경이 있으면 마지막 예정 버전)이 아니면 409예요. 화면이 현재 규칙으로 채워 보내 예정된 변경을 모르고 지우거나, 다른 탭·새 방장이 바꾼 규칙을 덮어쓰는 일을 막아요. 예정 버전은 바꿀 때마다 새 ID가 돼서, 409를 받으면 다시 불러와야 해요.
    - 1기 시작 전에 하루 기준 시각을 앞당겨 1기 첫날이 이미 시작된 것이 되면 409예요 (R2).
    - 그 스터디의 규칙을 오늘 이미 30번 바꿨으면 409 `RULE_CHANGE_DAILY_LIMIT`이에요. 값이 달라지지 않은 저장은 세지도 막지도 않아요 (R2. PR #214 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2027-01-02).
    - 1기 시작 전 변경은 바꾼 항목 모두 1기 시작일부터예요(R2). 1기 시작일 버전을 새 ID의 버전으로 바꿔 응답의 `rule`로 돌려주고 `upcomingRules[]`는 비어요 (사람이 정함, 2026-12-13 S16 PR #85 스펙 변경 제안 3).
    - 권한을 먼저 봐요. 기준 버전 ID가 틀려도 멤버는 403, 멤버가 아니면 404예요.
    - 응답은 스터디 상세예요. 스터디 상세의 `rule`(현재 규칙)과 `upcomingRules[]`(예정된 변경, 적용 시작일 순서, 없거나 닫기를 예약했으면 `[]`)에는 버전 `id`가 있어요.
    - 초대 미리보기의 `upcomingRules[]`에는 적용 시작일과 규칙 요약만 있어요 (버전 ID·알림 시각 없음).
- **웹 푸시 구독 (`/api/push/vapid-public-key`, `/api/me/push-subscriptions`, 5.8, S13):** S13 PR #35에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함, 2026-11-28). 내 구독 목록은 `GET /api/me`의 '알림 구독 상태' 대신이에요 (사람이 정함, 2026-11-28 S13).
    - 공개키: 200과 `{publicKey}`예요. 압축하지 않은 P-256 공개키(65바이트)의 base64url이라 브라우저 `pushManager.subscribe`의 `applicationServerKey`에 그대로 넣어요. 로그인 없이 읽어요.
    - 등록: 본문은 브라우저 `PushSubscription.toJSON()` 그대로 `{endpoint, expirationTime, keys: {p256dh, auth}}`예요(`expirationTime`은 받기만 하고 쓰지 않음). 기기 구분 표시용으로 요청의 `User-Agent`를 512자까지 남겨요. 201과 `{id, createdAt}`을 줘요.
        - 같은 `endpoint`를 다시 등록해도 201이고 같은 `id`예요. 다른 사용자가 등록한 주소면 지금 사용자로 옮기고 키를 바꿔요 (data-model '알림 테이블').
        - 주소가 알려진 푸시 서비스가 아니거나(9.7, T28) 키 형식이 틀리면 400이에요.
        - 알림을 받는 기기는 한 사람당 20대까지이고 넘으면 409 `PUSH_SUBSCRIPTION_LIMIT_REACHED`예요. 내가 등록한 주소를 다시 등록하는 것은 한도와 상관없이 받아요. 다른 사용자가 등록한 주소를 옮겨 오는 것은 새 기기로 세요. 화면은 쓰지 않는 기기를 해제하라고 안내해요 (20대와 거절은 사람이 정함 2026-12-26 "거절하고 안내". 세는 법은 PR #166 판단 기록).
    - 내 구독 목록: 로그인한 사용자의 구독만 ID 순서로 줘요. `GET /api/me/solves`와 같은 페이지 모양(Spring `PagedModel`)이에요. `content[]`에 `{id, createdAt, lastSuccessAt, userAgent}`, `page`에 크기·번호·전체 수가 있어요. `page`는 0부터(기본 0), `size`는 기본 20·최대 50이고 범위 밖이면 400이에요.
        - 구독 주소(`endpoint`)와 키는 내보내지 않아요. 기기를 가리키는 비밀 주소예요 (9.8 최소 노출). 화면이 '이 기기'를 알려면 등록 응답의 `id`를 저장해 써요.
    - 해제: 204예요. 남의 것이나 없는 것은 404예요 (T19).
    - 로그아웃과 이 기기 구독: 로그아웃하면 화면이 `POST /logout` 전에 이 기기의 구독을 지워요. 공용 기기에서 로그아웃한 뒤에도 앞 사용자의 알림이 오지 않게 하려는 거예요 (사람이 정함, 2026-12-14 S16 PR #94 스펙 변경 제안 2. 지우기는 같은 날 "로그아웃 전에 이 기기 구독 지움", 기다리는 시간은 같은 날 리뷰 반영 때 "2초").
        - 서버에 이 기기 구독의 해제(`DELETE /api/me/push-subscriptions/{id}`)를 보내 2초까지만 기다리고, 브라우저 구독을 해제해요.
        - 어느 것이 실패해도 로그아웃은 해요. 서버에서 지우지 못해도 브라우저 구독이 해제되면 푸시 서비스가 404·410을 줘 서버가 다음 발송 때 지워요 (5.8).
    - 로그아웃하지 않은 앞사람 (해제하는 것은 사람이 정함 2026-12-27 보안 점검 4번 묶음 뒤 "여덟가지를 추천대로 해", 아래 방법은 PR #176 판단 기록): 세션이 끝난 뒤 다른 사람이 로그인하면 `POST /logout`을 거치지 않아 앞사람의 구독이 브라우저에 남아요.
        - 화면은 기억해 둔 이 기기의 구독이 지금 사용자의 것이 아니면 브라우저 구독을 해제해요. 남의 구독이라 `DELETE`는 보내지 않고, 서버는 다음 발송 때 지워요. 해제하지 못하면 다음에 열 때 다시 해요.
        - 한계: 화면이 기억하지 못하는 구독(저장소가 막힌 브라우저, 등록의 답을 받지 못한 때)은 누구의 것인지 몰라 그대로 둬요.
- **디스코드 채널 (`/api/studies/{id}/channels/discord`, 5.8·5.9, S14):** S14 PR #37에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함, 2026-11-28).
    - 방장만이에요. 멤버가 아니면 404, 방장이 아닌 멤버는 403이에요. 본문보다 권한을 먼저 봐요 (T19). 등록·해제와 테스트 게시는 혼자 쓰기 스터디면 409 `SOLO_STUDY_NO_SHARING`이에요 (R15).
    - 응답은 200과 상태 `{registered, enabled, lastError}`예요. 웹훅 주소는 다시 내보내지 않아요 (data-model '디스코드 채널 테이블').
        - `registered`: 주소가 저장돼 있는지 / `enabled`: 게시하는지(해제했거나 404·401·403으로 꺼졌으면 거짓) / `lastError`: 마지막 실패의 까닭(예: `HTTP_404`), 없으면 `null`
    - 상태 조회 `GET`: 설정 화면이 처음 열릴 때 쓰는 조회예요. S16에서 만들어요 (사람이 정함, 2026-11-28 "표에 P1으로, S16에서 만듦"). 등록한 적이 없거나 혼자 쓰기 스터디면 200과 `{registered: false, enabled: false, lastError: null}`이에요.
      조회는 409를 주지 않아요. 혼자 쓰기 스터디는 화면이 스터디 모드를 보고 디스코드 칸을 숨겨요 (사람이 정함, 2026-11-28 "빈 상태, 혼자 쓰기도 200").
    - 등록·해제 `PUT`: 본문 `{"webhookUrl": "https://discord.com/api/webhooks/…"}`면 등록, `{"webhookUrl": null}`이면 해제예요.
        - `webhookUrl`이 없거나 문자열·`null`이 아니면 400이에요. 디스코드 공식 웹훅 주소가 아니면 400이에요 (9.7, T27).
        - 등록하면 켜지고 마지막 오류가 지워져요.
    - 테스트 게시 `POST …/test`: 한 번 바로 보내고 결과를 알려 줘요.
        - 꺼져 있으면 409 `DISCORD_NOT_REGISTERED`, 404·401·403이면 끄고 409 `DISCORD_WEBHOOK_GONE`, 그 밖의 4xx는 409 `DISCORD_WEBHOOK_REJECTED`, 429·5xx·연결 실패는 503 `DISCORD_UNAVAILABLE`이에요.
- **공유 카드 (`GET /api/studies/{id}/share-card?type=`, 5.9, S14, S21):** S14 PR #37에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함, 2026-11-28). `weekly`와 `notice`는 S21 PR #117에서 정했어요 (같은 방식, 2026-12-22, PR #117 스펙 변경 제안 1).
    - 멤버만이에요. 멤버가 아니면 404예요. 혼자 쓰기 스터디는 409 `SOLO_STUDY_NO_SHARING`이에요. `type`은 `today`와 `weekly`(P2, 가장 최근 주간 정산)를 받고, 없거나 다르면 400이에요(권한을 먼저 봄). 주간 정산이 아직 없으면 `weekly`는 404 `WEEKLY_SETTLEMENT_NOT_FOUND`예요.
    - 200과 `{type, studyId, studyDay, periodStart, periodEnd, title, summary, notice, url, text, counts: {done, remaining, exempt}, kakaoCallbackToken}`예요.
        - `today`는 `periodStart`·`periodEnd`가 `null`이고, `weekly`는 `studyDay`·`counts`가 `null`이에요. `periodStart`·`periodEnd`는 그 주의 월요일과 일요일이에요.
        - `notice`는 "서비스는 돈을 받거나 보내지 않아요"예요. `weekly`에는 늘 있고, `today`에는 벌금 금액을 넣었을 때만 있어요. 없으면 `null`이에요.
        - `title`·`summary`·`text`는 5.9 '카드 예시'·'벌금 금액을 켰을 때'·'주간 정산 카드'의 문구예요. `text`는 '텍스트 복사'용이고 제목, 요약, `notice`(있을 때), 링크를 한 줄씩 써요.
        - `url`은 오늘 현황 화면(`weekly`는 정산 화면)의 절대 주소예요(운영 도메인, 9.6 `STUDYBOT_PUBLIC_BASE_URL`).
        - `counts`는 판정 대상인 멤버를 상태별로 센 수예요. 지금 탈퇴한 멤버는 빼요 (사람이 정함, 2026-11-28).
        - `kakaoCallbackToken`(P3, S29)은 카카오톡으로 공유할 때 `serverCallbackArgs: { token: … }`으로 함께 보내는 서명한 토큰이에요 (5.9 '공유 결과 웹훅'). 카카오가 웹훅 본문에도 `token`으로 돌려주니, 화면과 서버가 이 이름을 똑같이 써야 해요 (이름은 PR #146 스펙 변경 제안 1, 사람이 스펙 반영을 정함 2026-12-25). 방장이 `today`를 받고 서버에 키(9.6 `KAKAO_PRIMARY_ADMIN_KEY`)가 있을 때만 있어요. 방장이 아닌 멤버, `weekly`, 키가 없는 서버에서는 `null`이에요 (결정 제안서 022, 사람이 정함 2026-12-25).
        - 벌금 금액은 넣지 않아요 (사람이 정함, 2026-11-28). P2에서 규칙 항목 '공유 카드 벌금 금액 표시'(R1)를 켠 스터디만 넣어요 (사람이 정함 2026-12-17, PR #100). 넣는 문구는 5.9예요.

- **탈퇴 (`DELETE /api/me`, 5.16, S15):** S15 PR #39에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함, 2026-11-29, PR #39 스펙 변경 제안 4).
    - 200과 커밋 뒤 한 일의 결과예요: `{"githubApp": {"result": "REMOVED" | "NOT_INSTALLED" | "MANUAL_REMOVAL_NEEDED", "manualRemovalUrl": string | null}}`. GitHub App 설치 삭제가 실패하면 `MANUAL_REMOVAL_NEEDED`와 GitHub 설정의 설치 목록 주소를 줘요. 응답은 세션 쿠키와 `XSRF-TOKEN` 쿠키를 `Max-Age=0`으로 지워요 (로그아웃과 같음).
    - 다른 활성 멤버가 있는 스터디의 방장이면 409 `OWNS_STUDY`와 그 스터디들의 `studyIds`예요. 다른 활성 멤버가 없는 스터디의 방장(혼자 쓰기 포함)은 그 스터디에서도 탈퇴해요 (R14, 사람이 정함 2026-11-29).
- **원장 (`/api/studies/{id}/ledger`, 5.11, S20):** S20 PR #115에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함 2026-12-22, PR #115 스펙 변경 제안 1. S20 세션에서 사람이 고른 것은 따로 적어요).
    - 조회: 멤버만이에요. 멤버가 아니면 404예요. 모든 멤버가 모두의 잔액, 줄, 메모, 기록한 사람을 봐요 (사람이 정함 2026-12-21 "모든 멤버가 모두 봄"). `userId`는 잔액과 줄을 그 사람 것만으로 거르고, 이 스터디의 멤버였던 적이 없는 사람이면 404예요. `page`는 0부터(기본 0), `size`는 기본 20·최대 50이고 범위 밖이면 400이에요.
    - 조회 응답은 200과 `{studyId, currentSeasonId, seasons[], balances[], formerMembers[], entries}`예요. 페이지로 나누는 것은 `entries`뿐이에요.
        - `seasons[]`: `{id, seq, startDay, endDay, status, penaltyType, started}`, 번호 순서예요. `started`가 참인 기수에만 기록할 수 있어요. `currentSeasonId`는 지금 기수이고, 1기 전이면 1기예요.
        - `balances[]`: `{userId, login, avatarUrl, active, deleted, amountOwed, amountRefundable, seasons[]}`. 지금 멤버와, 나갔지만 원장 줄이 있는 사람이에요. `userId`로 거르면 그 사람 하나이고, 나갔고 원장 줄이 없는 사람이어도 나와요. 페이지와 상관없이 모든 줄의 합이에요.
            - `active`는 지금 멤버인지, `deleted`는 계정을 삭제했는지예요. 화면은 `deleted`인 사람을 "탈퇴한 사용자 #42"처럼 사용자 번호로 구별하고, 그 사람의 기록에 메모를 적을 때 개인정보를 적지 말라고 알려요. 막지는 않아요 (사람이 정함 2026-12-22 "번호 붙이기", "화면에 주의 문구").
            - `amountOwed`는 벌금 방식 기수들의 낼 돈, `amountRefundable`은 보증금 방식 기수들의 돌려받을 돈이에요 (R12). 음수도 그대로 줘요. 그 방식으로 시작한 기수가 없으면 `null`이에요.
            - 안의 `seasons[]`는 원장 줄이 있는 기수마다 `{seasonId, charged, reversed, paid, deposited, refunded, balance}`예요. 벌금 방식이 `NONE`인 기수의 `balance`는 `null`이에요.
        - `formerMembers[]`: `{userId, login, deleted}`. 나갔고 원장 줄이 없는 사람이에요. 방장이 뒤늦게 주고받은 돈을 적을 때 골라요. 방장이 볼 때만 채우고 아니면 비어 있어요. 멤버도 `userId`로 거르면 이 사람을 볼 수 있어요 (사람이 정함 2026-12-26, 보안 점검 1번 묶음 뒤 세션).
        - `entries`: Spring `PagedModel`이에요. `content[]`는 최근 것부터 `{id, userId, login, seasonId, seasonSeq, entryType, amount, studyDay, memo, recordedBy, createdAt}`이에요. `studyDay`는 벌금·되돌림이면 판정한 스터디 일이고 방장 기록이면 `null`, `recordedBy`는 기록한 방장의 로그인명이고 서비스가 남긴 줄이면 `null`이에요.
    - 기록: 방장만이에요. 멤버가 아니면 404, 방장이 아닌 멤버는 403이에요. 요청 헤더 `Idempotency-Key`(화면이 만든 UUID)가 없거나 UUID 모양이 아니면 400이에요. 본문은 `{userId, seasonId, entryType, amount, memo}`예요.
        - `entryType`은 `PAYMENT`·`DEPOSIT`·`REFUND`예요. `memo`는 선택이고 200자까지예요.
        - `amount`는 0이 아닌 원 단위 정수이고 ±10,000,000원까지예요. `1000.5`나 `"1000"`도 400이에요. 음수는 잘못 적은 기록의 정정이라 `memo`가 없으면 400이에요 (사람이 정함 2026-12-21 "0은 거절, 음수는 정정으로 받음").
        - 이 스터디에 없는 기수나 멤버였던 적이 없는 사람은 404예요. 나간 사람과 계정을 삭제한 사람의 줄은 기록할 수 있어요.
        - 새로 기록하면 201과 새 줄(위 `content[]` 한 줄과 같은 모양)이에요. 같은 키로 같은 내용을 다시 보내면 줄을 더 넣지 않고 200과 처음 줄을 줘요. 내용이 다르면 409 `IDEMPOTENCY_KEY_REUSED`예요.
        - 시작하지 않은 기수면 409 `SEASON_NOT_STARTED`, 기수의 벌금 방식에 맞지 않는 종류면 409 `PENALTY_TYPE_MISMATCH`예요. 규칙은 5.11 '방장 기록'이에요.
- **정산 (`GET /api/studies/{id}/settlements?period=&page=&size=`, 5.11, S21):** S21 PR #117에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함 2026-12-22, PR #117 스펙 변경 제안 1).
    - 멤버만이에요. 멤버가 아니면 404예요. 원장처럼 모든 멤버가 모두의 금액을 봐요. `period`는 `WEEK`나 `SEASON`이고, 없거나 다르면 400이에요. `page`는 0부터(기본 0), `size`는 기본 20·최대 50이고 범위 밖이면 400이에요.
    - 200과 `{studyId, period, settlements}`예요. `settlements`는 Spring `PagedModel`이고, `content[]`는 최근 것부터 `{periodStart, periodEnd, createdAt, previousPeriodStart, seasonSeq, members[]}`예요. 값의 뜻은 data-model '정산 테이블'과 같아요.
        - `members[]`: `{userId, login, active, deleted, amountOwed, amountRefundable, change}`. 만든 때의 멤버와, 그때 나가 있었지만 원장 줄(기수 정산은 그 기수의 줄)이 있는 사람이에요. 음수도 그대로 줘요.
        - 금액은 저장한 스냅샷 그대로이고, `login`·`active`·`deleted`는 조회하는 때의 값이에요.
        - `change`는 `{owed, refundable, charged, reversed, paid, deposited, refunded}`이고 줄었으면 음수예요. 기수 정산은 `null`이에요.
        - 스냅샷의 기수마다의 합(`seasons[]`)은 응답에 넣지 않아요.
- **이의 (`/api/studies/{id}/appeals`, 5.12, R11, S22):** S22 PR #119에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함 2026-12-22, PR #119 스펙 변경 제안 1·15). 모두 멤버가 아니면 404예요.
    - 신청: 본문은 `{type, studyDay | selfReportId, reason, evidenceUrl}`이고, 201과 새 이의예요.
        - `type`이 `JUDGMENT`면 `studyDay`만, `SELF_REPORT_OBJECTION`이면 `selfReportId`만 보내요. 아니면 400이에요. 판정 정정은 늘 본인 판정이에요.
        - `reason`은 필수이고 1,000자까지, `evidenceUrl`은 선택이고 공백 없는 `http`·`https` 2,000자까지예요.
        - 본인 수동 인증에 대한 반대는 403, 이 스터디에 없는 수동 인증은 404예요. 그 밖의 거절은 409의 `code`(위)예요.
    - 목록: 방장은 모두, 다른 멤버는 자기가 신청했거나 대상인 이의와 방장 본인 건을 봐요 (R11). `status`는 선택이에요. `page`는 0부터(기본 0), `size`는 기본 20·최대 50이에요. 모르는 `status`와 범위 밖 값은 400이에요. Spring `PagedModel`이고, `content[]`는 열린 이의가 먼저, 그 안에서 최근 신청부터예요. 혼자 쓰기 스터디는 409가 아니라 빈 목록이에요.
        - 한 줄: `{id, type, status, studyDay, applicant, target, selfReport, reason, evidenceUrl, ownerRelated, createdAt, decideBy, decidedBy, decidedAt, resultBefore, resultAfter, replaced}`
            - `applicant`·`target`·`decidedBy`는 `{userId, login, avatarUrl, deleted}`예요. `target`은 판정이 바뀔 수 있는 멤버이고, 판정 정정이면 신청자와 같아요. `decidedBy`는 열려 있거나 결정 없이 닫혔으면 `null`이에요.
            - `selfReport`는 반대할 수동 인증 `{id, platform, problemNo, evidenceUrl}`이에요. 판정 정정이거나 대상 멤버가 계정을 삭제했으면 `null`이에요.
            - `reason`은 신청자가 계정을 삭제했으면 `null`이에요. `evidenceUrl`은 그때나 내지 않았으면 `null`이에요.
            - `ownerRelated`는 '방장 본인 건'인지예요. `decideBy`는 결정 기한(신청 + 168시간)이에요. `decidedAt`은 결정하거나 닫힌 시각이고, 열려 있으면 `null`이에요.
            - `resultBefore`·`resultAfter`·`replaced`의 뜻은 data-model '이의 테이블'과 같아요.
    - 상세: `{appeal, selfReportMemo, receivedSolves[]}`예요. `appeal`은 목록의 한 줄과 같아요. 볼 수 없는 이의는 404예요.
        - `selfReportMemo`는 반대할 수동 인증의 메모예요.
        - `receivedSolves[]`는 판정 정정일 때 신청자가 그날과 다음 날에 GitHub으로 보낸 풀이 `{source, identified, platform, problemNo, title, receivedAt}`예요. 받은 순서이고, 많으면 늦게 받은 50개만 줘요. 반대면 비어 있어요. `source`가 `RECOVERY`면 누락 복구로 받은 풀이예요 (5.12). `identified`가 거짓이면 확인 대기이고 `platform`·`problemNo`가 `null`이에요.
    - 기한 조회: `{fileBy}`예요. 그날 내 판정의 정정을 신청할 수 있는 끝 시각(R11 '기한의 기준')이고, 지났어도 그대로 줘요. 실패한 날이 아니거나 혼자 쓰기 스터디면 `null`이에요.
    - 결정: 방장만이에요. 방장이 아닌 멤버는 403이에요. 본문은 `{decision: "ACCEPTED" | "REJECTED"}`이고, 200과 닫힌 이의예요. 이 스터디에 없는 이의는 404예요 (T19).
- **P3에서 사람이 정한 것 (2026-12-23, PR #136 열린 질문):** 응답 모양은 각 단계 PR에서 정해요.
    - 통계 (`GET /api/studies/{id}/stats`, S26): 멤버는 다른 멤버의 통계도 봐요. 멤버끼리 정렬하거나 순위를 매기지 않아요 (product.md 2.4). 멤버가 아니면 다른 조회처럼 404예요 ("멤버 모두, 순위는 없이"). 아래 요청·응답은 S26 PR #137에서 정한 모양이에요 (스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-23)
        - `userId`: 볼 사람이에요. 없으면 요청한 사람이에요. 지금 이 스터디의 멤버가 아니면(나감, 내보내짐, 계정 삭제) 404예요. 원장 조회의 `userId`는 멤버였던 적이 없는 사람만 404라서 서로 달라요.
        - `month`: 달력의 달(`2026-12`)이에요. 없으면 이번 달이에요. 스터디를 만든 달부터 이번 달까지 고를 수 있고, 그 밖이거나 형식이 틀리면 400이에요. 달력은 한 달씩, 플랫폼 분포는 누적이에요 (사람이 정함 2026-12-23 S26 세션 "달력은 한 달, 분포는 누적").
        - 응답: `{studyId, userId, login, avatarUrl, currentStreak, longestStreak, platforms[], calendar}`. 한 사람 것만 줘요. `avatarUrl`은 없으면 `null`이에요. 스트릭 둘은 고른 달과 상관없어요 (domain-rules 3.1).
        - `platforms[]`: `{platform, count}`. 이 스터디에서 센 풀이(R5) 수를 플랫폼마다 모두 세고, 많은 것부터 줘요. 인정된 수동 인증은 들어가고, 확인 대기인 풀이는 빠져요.
        - `calendar`: `{month, firstMonth, today, days[]}`. 날짜는 모두 스터디 일(D7)이에요. `firstMonth`는 고를 수 있는 첫 달, `today`는 오늘이에요.
        - `days[]`: `{studyDay, result, notJudgedReason}`. 그 달 1일부터 말일까지, 이번 달이면 오늘까지예요. `result`는 판정 결과이고, 있으면 `notJudgedReason`은 `null`이에요. 판정하지 않는 날에는 까닭(`BEFORE_JUDGING`·`AFTER_LEAVING`·`OUTSIDE_SEASON`, glossary)이 있어요. 둘 다 `null`이면 아직 판정하지 않은 날이에요.
    - 이어가기 응답 (`POST /api/studies/{id}/seasons/next/confirm`, S27): 질문 뒤부터 이전 기수 마지막 날이 끝날 때까지 몇 번이든 바꿀 수 있고, 그 뒤 응답은 409예요. 방장과 혼자 쓰기 스터디에는 묻지 않아요 (R13, "마지막 날 끝까지 바꿀 수 있음", "방장·혼자 쓰기는 묻지 않음"). 아래 요청·응답과 기수 요약, 유예가 남은 스터디는 S27 PR #139에서 정한 모양이에요 (판단 기록 1·2, 스펙 변경 제안 5, 사람이 스펙 반영을 정함 2026-12-24)
        - 본문은 `{seasonSeq, answer}`이고, 200과 스터디 상세를 줘요. `answer`는 `CONTINUE`·`STOP`이에요. `seasonSeq`는 답하는 기수의 번호예요. 오래 열어 둔 화면이 다음 기수의 질문에 잘못 답하지 않게 해요.
        - 멤버가 아니면 404예요. 그만해서 이미 나간 사람이 기한 뒤에 답해도 404예요. 409의 `code`는 위 목록에 있어요.
    - 기수 요약 (`GET /api/studies/{id}/seasons/summary`, S27): 값의 뜻은 5.13 '기수 요약의 값'이에요. 멤버가 아니면 404예요
        - `seq`: 기수 번호예요. 없으면 정산이 확정된 가장 최근 기수예요. 확정된 그 기수가 없으면 404 `SEASON_SUMMARY_NOT_FOUND`예요.
        - 응답: `{studyId, seq, startDay, endDay, startedMembers, completedMembers, completionPercent, totalSolves, longestStreak, myLongestStreak, settlement, previousSeq, nextSeq}`. `completionPercent`는 `completedMembers ÷ startedMembers`를 반올림한 정수(%)예요. `longestStreak`는 스터디 최고값이고 누구의 것인지는 주지 않아요.
        - `myLongestStreak`: 요청한 사람의 값이에요. 그 기수에 판정받은 날이 없으면 `null`이에요.
        - `settlement`: `{createdAt, members[]}`이고, 정산이 없는 기수면 `null`이에요. `members[]`는 `{userId, login, active, deleted, amountOwed, amountRefundable}`이고, 위 정산의 `period=SEASON`에 있는 그 기수의 `members[]`에서 `change`를 뺀 값과 같아요. 원장의 `balances[]`와 달리 그 기수 하나의 금액이에요.
        - `previousSeq`·`nextSeq`: 요약을 볼 수 있는 앞·뒤 기수의 번호이고, 없으면 `null`이에요.
    - 유예가 남은 스터디 (`GET /api/me/grace-studies`, S27): 이어가기에서 그만해 나갔지만 마지막 날의 유예가 끝나지 않은 스터디예요 (R14). 평소에는 비어 있고, 다시 가입한 스터디는 빼요. 200과 Spring `PagedModel`이고, `content[]`는 `{id, name, timezone, studyDay, graceEndsAt}`예요. `studyDay`는 수동 인증을 낼 수 있는 마지막 날이고, `graceEndsAt` 전까지 낼 수 있어요. `page`는 0부터(기본 0), `size`는 기본 20·최대 50이고 범위 밖이면 400이에요
    - 개인 알림 설정 (`GET`·`PUT /api/me/notification-settings`, S28): 두 번째 알림과 방해 금지 시간이에요 (5.8, "멤버마다 개인 설정", "개인 설정, 끝난 뒤 보냄"). 사람마다 한 벌이고, 경로에 사용자 ID가 없어서 자기 것만 다뤄요 (T19). 아래 요청·응답은 S28 PR #142에서 정한 모양이에요 (판단 기록 1, 스펙 변경 제안 5, 사람이 스펙 반영을 정함 2026-12-24)
        - 모양: `{secondReminderMinutes, quietHours: {start, end}}`. `secondReminderMinutes`는 마감 몇 분 전인지(10~180)이고, `start`·`end`는 `HH:mm`이에요. 꺼져 있으면 그 값이 `null`이에요. 저장한 적이 없으면 둘 다 `null`이에요.
        - 바꾸기: 본문이 같은 모양이고, 전체를 바꿔요. 뺀 항목은 꺼짐이에요. 200과 저장한 값을 줘요.
        - `secondReminderMinutes`가 범위 밖이거나, `start`·`end` 중 하나만 있거나, 둘이 같거나, 시각이 `HH:mm`이 아니면 400이에요. 소수와 빈 문자열은 화면만 막아요. 서버는 원장 금액 말고 다른 정수 값처럼 `30.5`를 30으로, `""`를 꺼짐으로 받아요.
    - 카카오톡 공유 결과 (`POST /webhooks/kakao-share`, S29): 요청 확인에 쓰는 키(infra.md 9.6)가 없어도 앱은 떠요. 그때는 이 웹훅을 받지 않고 방장 공유율은 비어 있어요 ("두되 없으면 기능만 꺼짐"). 아래 응답은 결정 제안서 022예요 (사람이 정함 2026-12-25)
        - 이 순서로 보고 먼저 맞는 것으로 답해요: 서버에 키가 없으면 404, 확인 헤더가 없거나 키가 다르면 401, 본문이 16KB를 넘으면 413, 본문이 JSON 객체가 아니거나 전달 ID(`X-Kakao-Resource-ID`)가 없거나 200자를 넘으면 400, 토큰이 없거나 맞지 않거나 '나와의 채팅'에 보낸 것이면 204, 처음 받은 전달이면 202, 이미 받은 전달이면 200, DB 장애로 저장하지 못하면 503.
        - 키는 본문을 읽기 전에 확인해요. 수신함에 새로 남는 것은 202일 때뿐이에요.
    - 디스코드 `/현황` (5.15, S30): 어느 스터디인지 명령 인자로 골라요. 내 스터디가 하나뿐이면 생략할 수 있어요 ("명령 인자로 고름"). 생략하면 닫힌 스터디는 빼고 세고, 닫히지 않은 것이 하나도 없을 때만 닫힌 스터디를 세요 (세부는 5.15, 사람이 정함 2026-12-25, PR #149 열린 질문 2 "빼고 세기"). 응답은 부른 사람에게만 보여요 (ephemeral, 사람이 정함 2026-12-23, PR #136 CodeRabbit 지적 뒤 선택창 "부른 사람에게만"). `/면제`의 스터디도 똑같이 고르고, `/면제`와 `/연결`의 응답도 부른 사람에게만 보여요 (PR #148 판단 기록 3, 스펙 변경 제안 4, 사람이 스펙 반영을 정함 2026-12-25)
    - 디스코드 명령 수신 (`POST /webhooks/discord`, 5.15, S30): 확인에 쓰는 공개키(infra.md 9.6)가 없어도 앱은 떠요. 그때는 명령만 받지 않아요. 아래 응답은 결정 제안서 023이에요 (사람이 정함 2026-12-25)
        - 이 순서로 보고 먼저 맞는 것으로 답해요: 서버에 공개키가 없으면 404, 본문이 64KB를 넘으면 413, 서명이 없거나 맞지 않거나 타임스탬프가 지금과 5분 넘게 다르면 401, 본문이 JSON 객체가 아니거나 모르는 종류이면 400, PING이면 200과 `{"type": 1}`, 부른 사람이나 명령 이름이 없으면(명령은 interaction ID가 없어도) 400, 스터디 이름의 자동완성이면 200과 목록(type 8), 명령이면 200과 부른 사람에게만 보이는 답(type 4).
        - 명령은 거절과 처리 실패도 200이에요. 다른 응답을 주면 디스코드가 까닭 없이 실패로 보여 줘요. 웹에도 있는 거절은 웹의 `detail`과 같은 문장이에요. `/연결`을 너무 많이 쳤을 때(9.7)도 429가 아니라 이 답으로 알려요 (뒤의 두 문장은 PR #148 판단 기록 8·5, 사람이 스펙 반영을 정함 2026-12-25). 앱에 오기 전에 Nginx가 거절한 것(infra.md 9.6의 동시 요청 수)만 429예요.
    - 디스코드 연결 (`/api/me/discord-link`, 5.15, S30): 경로에 사용자 ID가 없어서 자기 것만 다뤄요 (T19). 디스코드 사용자 ID는 응답에 담지 않아요 (9.8). 아래 요청·응답은 S30 PR #148에서 정한 모양이에요 (판단 기록 1, 스펙 변경 제안 1, 사람이 스펙 반영을 정함 2026-12-25)
        - 상태 `GET`: 200과 `{available, linkedAt}`이에요. `available`은 디스코드 명령을 쓰는 서버인지(공개키가 있는지)이고, `linkedAt`은 연결한 시각이며 연결하지 않았으면 `null`이에요. 공개키가 없는 서버에서도 200이에요.
        - 코드 받기 `POST …/code`: 본문 없이 부르고, 201과 `{code, expiresAt}`을 줘요. 코드의 규칙은 5.15 '계정 연결'이에요. 서버도 원문을 저장하지 않아서 코드는 이 응답에서만 볼 수 있어요. 공개키가 없는 서버면 409 `DISCORD_COMMANDS_DISABLED`, 이미 연결했으면 409 `DISCORD_ALREADY_LINKED`예요.
        - 해제 `DELETE`: 204예요. 연결한 적이 없어도 성공이에요. 아직 쓰지 않은 코드도 지워요. 공개키가 없는 서버에서도 해제할 수 있어요.
- **관리자 도구 (`/admin/**`, 5.17, S15):** 로그인하지 않았으면 401, 허용 목록에 없으면 403이에요. 상태를 바꾸는 요청은 다른 요청처럼 CSRF 토큰이 필요해요 (결정 012). 아래 요청·응답은 S15 PR #39에서 정한 모양이에요 (에이전트가 정했고, 사람이 스펙 반영을 정함 2026-11-29).
    - 다시 처리: `{inboxId, status, attempts, lastError}`. 없는 행 404, 실패한 행이 아니면 409 `INBOX_NOT_FAILED`, 원본을 지웠으면(14일) 409 `INBOX_PAYLOAD_PURGED`.
        - P2 (S18): 대상은 `FAILED`·`DEAD` 행이고, 같은 요청 안에서 처리해요. 응답은 처리한 결과라 `status`에 `DEAD`가 나올 수 있어요. 409 `INBOX_NOT_FAILED`의 뜻은 '`FAILED`·`DEAD`가 아님'이고 이름은 그대로예요 (같은 요청에서 처리는 사람이 정함 2026-12-18 S18 세션 "같은 요청에서 처리". 응답 모양은 PR #101 판단 기록 1, 사람이 스펙 반영을 정함 2026-12-20). 처리 세부는 5.17 P2예요.
    - 다시 판정: `{studyId, studyDay, judged, alreadyJudged, failed}`. 결과가 있는 멤버 일은 건너뛰어요. 없는 스터디 404, 판정 배치가 아직 오지 않은 날 409 `DAY_NOT_JUDGED_YET`, 날짜 형식(yyyy-MM-dd)이 틀리면 400.
    - 다시 분석: 본문 `{"parserVersionBelow": N}`, 응답 `{parserVersion, examined, identified, unchanged, skipped}`. N이 1보다 작거나 지금 파서 버전보다 크거나 없으면 400.
    - 알림 조회: `{counts: {상태: 수}, items: [...], page, size, totalElements}`. 상태별 수는 상태 거르기만 빼고 세요. 내용(payload)과 중복 방지 키는 담지 않아요. 최근 것부터, size는 1~100.
    - 원장 백필 (P2, S20): 본문 없이 부르고, 응답은 200과 `{charged, skipped, failed}`예요. 이번에 옮긴 수, 옮기지 않은 수, 옮기다 오류가 난 수예요. 세부는 5.17 'P2 (S20)'이에요 (PR #115 판단 기록 8, 사람이 스펙 반영을 정함 2026-12-22).
    - 실패한 알림 다시 보내기 (P2, S24): 본문 없이 부르고, 응답은 200과 되돌린 알림이에요. 모양은 알림 조회의 `items[]` 한 줄과 같아요. 없는 알림 404, `FAILED`가 아니면 409 `NOTIFICATION_NOT_FAILED`, 만료 시각이 지났으면 409 `NOTIFICATION_EXPIRED`. 세부는 5.17 'P2 (S24)'예요 (PR #130 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-23).
    - 운영 지표 (P2, S24): `week`는 그 주의 월요일(yyyy-MM-dd)이에요. 없으면 끝난 마지막 주예요. 날짜 형식이 틀리거나, 월요일이 아니거나, 아직 시작하지 않은 주면 400이에요. 진행 중인 주는 지금까지의 값이에요 (주를 고르는 것은 사람이 정함 2026-12-23 S24 세션 "한 주씩 고르기", 모양은 PR #130 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-23).
        - 응답: `{weekStart, weekEnd, complete, metrics[], funnel, unsentAlerts}`. `complete`는 그 주가 끝났는지, `unsentAlerts`는 운영 채널로 보내지 못했거나 아직 보내지 않은 알림 수예요 (9.9).
        - `metrics[]`는 `{key, value, numerator, denominator}`이고, 화면에 나오는 지표가 늘 모두 들어 있어요 (다음 기수 이어가기율은 `SEASON_CONTINUATION`, P3 S27부터). `value`는 비율이면 0~1, 시간이면 ms, 아니면 개수예요. `numerator`는 비율에만 있어요. `denominator`는 비율의 분모이거나, 시간·쿼리 수를 잰 횟수예요. 지표의 뜻은 10.1·10.2예요.
            - `value`가 `null`일 때 `denominator`가 0이면 대상이 없는 것, `denominator`도 `null`이면 그 주의 값을 알 수 없는 것이에요 (10.3). 방장 공유율은 `denominator`가 1 이상이어도 `value`가 `null`일 수 있어요. 카카오톡 공유 결과를 아직 재지 않은 주예요 (10.1, P3 S29).
        - `funnel`은 `{invitationOpensSince, steps[]}`이고, `steps[]`는 `{step, count, base, ratio}`예요. `base`는 견주는 수예요. 보통 앞 단계의 `count`와 같은데 둘은 달라요: 가입의 `base`는 처음 로그인한 때를 가리지 않은 전체 로그인 수이고(로그인의 `count`는 초대 열기를 처음 센 날부터만 셈), 7일 유지의 `base`는 가입한 지 7일이 지난 사람 수예요. 견줄 것이 없으면(초대 열기 단계, 초대 열기를 센 적이 없을 때의 로그인 단계) `base`와 `ratio`가 `null`이에요. `base`가 0이면 `ratio`만 `null`이에요. `invitationOpensSince`는 초대 열기를 처음 센 날(서울)이고, 그 주 끝까지 센 적이 없으면 `null`이에요 (10.1 '전환 깔때기').

## 4.5 로그인과 권한

```mermaid
sequenceDiagram
    autonumber
    participant B as 브라우저
    participant S as 서버 (Spring Security)
    participant G as GitHub
    B ->> S: GET /oauth2/authorization/github
    S -->> B: 302 GitHub 인증 페이지 (state 포함)
    B ->> G: 로그인, 동의
    G -->> B: 302 콜백 주소 (code, state)
    B ->> S: 콜백 요청
    S ->> G: code를 access token으로 교환
    S ->> G: GET /user (id, login, avatar)
    S ->> S: users 저장 또는 갱신 (github_id 기준), 세션 생성 (DB)
    S -->> B: 302 홈 (세션 쿠키 __Host-Http-… + XSRF-TOKEN 쿠키)
```

**만들 것**

- Spring Security OAuth2 Client로 GitHub 로그인 (웹훅용 GitHub App의 사용자 인증, 결정 제안서 005). GitHub의 access token은 신원 확인에만 쓰고 저장하지 않아요.
- Spring Session JDBC로 세션을 DB에 저장 (D22). 세션 쿠키는 HttpOnly, Secure, SameSite=Lax이고 이름은 `__Host-Http-` 접두사로 시작해요 (로컬 개발·브라우저 지원이 안 되면 `__Host-`, 결정 제안서 002)
- 여러 탭의 로그인 상태: 한 탭에서 로그아웃하면 같은 브라우저의 다른 탭도 바로 화면과 받아 둔 데이터를 지워요 (사람이 정함 2026-12-27 보안 점검 4번 묶음 뒤 "여덟가지를 추천대로 해"). 탭으로 돌아올 때마다 `GET /api/me`를 다시 부르고, 사용자가 바뀌었으면 앞사람의 화면과 데이터를 지워요 (PR #176 판단 기록).
- CSRF: 토큰을 쿠키로 내려주고, SPA가 `X-XSRF-TOKEN` 헤더로 돌려보내는 방식
- 권한 검사는 한 곳 (`StudyAccess`)에 모으고 모든 API에 적용
- 관리자 기능 (`/admin/**`)은 Cloudflare Access (무료, 50명까지) 뒤에 두고 앱에서도 역할 확인. 앱은 로그인한 사용자의 GitHub 숫자 ID가 허용 목록(`studybot.admin.github-ids`, 환경 변수 `STUDYBOT_ADMIN_GITHUB_IDS`, 기본 빈 목록 = 관리자 없음)에 있는지 요청마다 봐요 (결정 012, 알려진 충돌 7번)
- 로그인한 요청마다 사용자가 탈퇴했는지 기본키로 확인하고, 탈퇴했으면 그 세션을 무효화한 뒤 로그인하지 않은 요청으로 이어 가요. 계정 삭제와 거의 동시에 일어난 로그인이 남긴 세션을 막아요 (S15 후속 PR #40, 결정 011 '세션')

**주의할 것**

- Spring Security 6부터 CSRF 토큰 처리 방식이 바뀌었어요. SPA는 공식 문서의 'Single-Page Applications' 설정을 그대로 따르세요. 대충 하면 POST가 전부 403이 나요.
- 웹훅 경로 (`/webhooks/**`)는 CSRF와 세션에서 빼고, 서명으로만 인증해요. 카카오톡 공유 결과(P3)는 카카오가 서명을 주지 않아서 헤더의 키로만 인증해요 (9.7, 결정 제안서 022).
- **조회 쿼리도 스터디 ID로 범위를 묶어요.** 권한 검사를 통과해도 쿼리가 `id`만으로 찾으면 다른 스터디 데이터가 섞일 수 있어요 (IDOR).
- 세션 만료는 30일 롤링으로 해요. 길수록 편하지만 탈취 위험이 커지는 트레이드오프예요. 선택지 비교와 결정은 결정 제안서 002에 있어요.

**권한 표**

| 동작                             | 비회원 | 멤버                       | 방장 | 비고              |
|----------------------------------|--------|----------------------------|------|-------------------|
| 스터디·오늘 현황 보기            | –      | ✓                         | ✓   |                   |
| 그날의 수동 인증 보기            | –      | ✓                         | ✓   | 메모는 빼고 보여줌 (4.4) |
| 초대 링크 만들기·모두 끄기, 규칙·채널 변경 | – | –                     | ✓   |                   |
| 수동 인증, 면제권                | –      | 본인                       | 본인 |                   |
| 이의 신청                        | –      | 본인 판정 / 남의 수동 인증 | 같음 |                   |
| 이의 결정                        | –      | –                          | ✓   | 본인 관련 건(방장이 낸 반대 포함, 2026-12-18)도 방장 (그 건은 모든 멤버가 봄, OD-12) |
| 납부·보증금·환급 기록            | –      | –                          | ✓   |                   |
| 멤버 내보내기, 방장 위임         | –      | –                          | ✓   |                   |
| 스터디 닫기 예약·취소 (P2)       | –      | –                          | ✓   |                   |
| 개인 알림 설정 보기·바꾸기 (P3)  | –      | 본인                       | 본인 | 스터디가 없어도 로그인했으면 됨 (4.4) |
| 디스코드 계정 연결·해제 (P3)     | –      | 본인                       | 본인 | 스터디가 없어도 로그인했으면 됨 (4.4) |
