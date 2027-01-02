# 데이터 모델

> 스펙 문서예요. 사람이 정한 내용만 담아요. 에이전트는 사람이 정한 결정을 `docs/` 브랜치의 문서 전용 PR로 반영하고, 그 밖에 바꿀 게 있으면 PR의 '스펙 변경 제안'에 적어요 (`docs/workflow.md` 4장).
>
> - 테이블은 그 테이블이 필요한 단계에서 Flyway 마이그레이션으로 만들어요. 한꺼번에 미리 만들지 않아요.
> - 앱 테이블은 `studybot` 스키마에 둬요 (OD-06, 결정 제안서 004). 설정 방법은 첫 마이그레이션을 만드는 단계에서 판단 기록으로 정해요.
> - 표의 컬럼은 출발점이에요. 단계에서 컬럼을 더해야 하면 판단 기록에 남기고, 의미가 바뀌는 변경(제약, 상태 값, 컬럼 삭제)은 스펙 변경 제안으로 올려요.
> - 상태 값과 enum 이름은 `docs/spec/glossary.md`를 따라요.

## 4.3 데이터 모델 (PostgreSQL)

```mermaid
erDiagram
    USERS ||--o{ MEMBERSHIPS: "가입"
    STUDIES ||--o{ MEMBERSHIPS: "멤버"
    STUDIES ||--o{ STUDY_RULES: "규칙 버전"
    STUDIES ||--o{ SEASONS: "기수"
    STUDIES ||--o{ INVITATIONS: "초대"
    STUDIES ||--o| STUDY_CHANNELS: "채널 설정"
    USERS ||--o{ GITHUB_INSTALLATIONS: "설치"
    GITHUB_INSTALLATIONS ||--o{ LINKED_REPOSITORIES: "레포"
    USERS ||--o{ SOLVE_RECORDS: "풀이"
    SOLVE_RECORDS ||--o{ STUDY_DAY_SOLVES: "스터디별 집계"
    STUDIES ||--o{ MEMBER_DAYS: "멤버 일"
    USERS ||--o{ MEMBER_DAYS: "멤버 일"
    STUDIES ||--o{ SELF_REPORTS: "수동 인증"
    SELF_REPORTS |o--o| SOLVE_RECORDS: "풀이 기록"
    MEMBER_DAYS ||--o{ APPEALS: "이의 P2"
    MEMBER_DAYS ||--o{ PENALTY_LEDGER: "원장 P2"
    USERS ||--o{ PUSH_SUBSCRIPTIONS: "푸시 구독"
    STUDIES ||--o{ NOTIFICATIONS: "알림"

    USERS {
        bigint id PK
        bigint github_id UK
        string github_login
        timestamptz deleted_at
    }
    STUDIES {
        bigint id PK
        string mode "GROUP, SOLO"
        bigint owner_id FK
        string timezone
        date last_judged_day
    }
    MEMBER_DAYS {
        bigint id PK
        bigint study_id FK
        bigint user_id FK
        date study_day
        int solved_count
        timestamptz exemption_used_at
        string result "NULL이면 미판정"
        int version
    }
    SOLVE_RECORDS {
        bigint id PK
        bigint user_id FK
        string source "GITHUB, SELF_REPORT, RECOVERY"
        string platform
        string problem_no
        timestamptz received_at
        string commit_sha
        string status
    }
    STUDY_DAY_SOLVES {
        bigint study_id FK
        bigint user_id FK
        date study_day
        string platform
        string problem_no
    }
```

**테이블 상세**

| 테이블                                        | 단계 | 주요 컬럼                                                                                                                                                                                                         | 제약·비고                                                                      |
|-----------------------------------------------|------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|--------------------------------------------------------------------------------|
| `users`                                       | P1   | id, github_id, github_login, avatar_url, created_at, deleted_at                                                                                                                                                   | github_id UNIQUE, 탈퇴 전 필수 (CHECK). 탈퇴 시 익명화(`github_login` = '탈퇴한 사용자', `github_id`·`avatar_url` NULL)·deleted_at 채움을 한 문장으로 (5.16) |
| `studies`                                     | P1   | id, name, mode(GROUP/SOLO), owner_id, timezone, status(ACTIVE/CLOSED), closing_day, last_judged_day, last_reminded_day, created_at                                                                                             | 판정 배치(5.10)와 알림 생성(5.8)의 진행 지점. 알림 생성은 `ACTIVE`만 다룸. 판정 배치는 거기에 예약으로 닫혔고 정산 중인 기수가 남은 스터디도 다룸 (P2, 5.10). `CLOSED`는 마지막 활성 멤버가 계정 삭제로 나간 스터디이고(남은 날은 판정하지 않음), `owner_id`는 익명화된 사용자 행을 가리킬 수 있음 (5.16, 사람이 정함 2026-11-29). P2: 방장의 닫기 예약이 끝난 스터디도 `CLOSED` (R14). `closing_day`는 닫히는 날이고, 예약이 없으면 비어 있음. `CLOSED`인데 비어 있으면 계정 삭제로 닫힌 것. 닫히는 날이 끝난 뒤 판정할 때까지는 `status`가 아직 `ACTIVE`지만 닫힌 스터디로 다룸 (결정 제안서 018, V19, PR #123 스펙 변경 제안 10, 사람이 스펙 반영을 정함 2026-12-23). 닫기 예약으로 닫힌 스터디도 정산 중인 기수의 72시간 확정은 계속함 (R13·R14, 사람이 정함 2026-12-17, PR #100) |
| `study_rules`                                 | P1   | id, study_id, effective_from, daily_goal, day_boundary, grace_minutes, rest_days, penalty_type, fine_amount, deposit_amount, exemptions_per_season, reminder_offset_minutes, self_report_mode, season_length_days, show_fine_amount | (study_id, effective_from) UNIQUE. 규칙 버전 (R2). P2: `show_fine_amount`는 '공유 카드 벌금 금액 표시'(R1), 기본 false (항목은 사람이 정함 2026-12-17, PR #100. 열 이름은 S21 V17, PR #117 스펙 변경 제안 2) |
| `study_rule_changes`                          | P1   | id, study_id, changed_by, changed_at, rules(JSONB) | 스터디를 만들 때 첫 행, 규칙(R2)을 저장해 값이 달라질 때마다 한 행. `rules`는 그때 저장한 규칙 전체라 앞 행과 견주면 무엇을 바꿨는지 알 수 있음. 예정된 변경을 취소한 것도 남음. 예정 버전은 지우고 다시 만들어서 `study_rules`에는 다 담지 못함. 규칙 변경의 하루 한도(R2)를 셀 때도 씀(스터디를 만들 때의 첫 행은 빼고 셈). 더하기만 해요(앱 계정에는 UPDATE·DELETE 권한이 없음, V26, infra.md 9.4). 화면과 API에는 보이지 않음. V25를 모르는 앱(전의 버전, 그 버전으로 롤백한 동안)이 만들거나 바꾼 것은 행이 없고, 그다음 행에서 바뀐 것으로 보임 (V25, PR #171 판단 기록 1·2. 저장하는 것은 사람이 정함 2026-12-26 보안 점검 3번 묶음 뒤 "다 고치고 받아들여") |
| `study_owner_changes`                         | P1   | id, study_id, from_user_id, to_user_id, changed_at | 앱에서 방장을 위임(R14)할 때마다 한 행. 더하기만 해요(앱 계정에는 UPDATE·DELETE 권한이 없음, V26, infra.md 9.4). 화면과 API에는 보이지 않음. 백업을 복원하며 SQL이 정한 방장(5.16 '백업')은 행이 없음 (V25, 사람이 정함 2026-12-26 보안 점검 3번 묶음 뒤 "다 고치고 받아들여") |
| `seasons`                                     | P1   | id, study_id, seq, start_day, end_day, status(SCHEDULED/ACTIVE/SETTLING/CLOSED/CANCELLED), settling_started_at                                                                                                                                                | (study_id, seq) UNIQUE. 다음 기수 행은 이번 기수가 시작될 때 예정으로 만듦 (5.13). `settling_started_at`은 정산 중이 된 시각이고 정산 중·종료일 때는 늘 있고 그 밖에는 비어 있음(CHECK). + 72시간이 지나면 종료 (S12, V10). P2: `CANCELLED`는 닫기를 예약해 시작하지 않는 기수이고, 예약을 취소하면 `SCHEDULED`로 돌아감. 진행 중인 기수의 `end_day`는 닫히는 날로 바뀜 (R13, V19, 사람이 정함 2026-12-23 S23 세션 "끝 날짜 고침 + 취소 상태") |
| `memberships`                                 | P1   | id, study_id, user_id, role(OWNER/MEMBER), joined_at, judged_from, left_at, last_day, removed                                                                                                                                        | `(study_id, user_id) WHERE left_at IS NULL` 부분 UNIQUE → 탈퇴 후 재가입 가능. P2: 방장이 내보낸 멤버는 `removed`가 참이고 재가입 불가 (R14, 사람이 정함 2026-12-17, PR #100). 참이면 `left_at`이 있어야 함(CHECK). 스스로 탈퇴했거나 계정을 삭제했으면 거짓 (결정 제안서 018, V19, PR #123 스펙 변경 제안 10, 사람이 스펙 반영을 정함 2026-12-23). P3: `last_day`는 이어가기에서 그만한 멤버의 마지막 날(R14). 있으면 `left_at`은 그날이 끝나는 시각이고, 응답할 때 미리 남겨서 지금보다 뒤일 수 있음. 그때까지는 아직 멤버라서 **'지금 멤버'는 `left_at IS NULL OR (last_day IS NOT NULL AND left_at > 지금)`**. `last_day`는 `left_at`이 있고, 내보낸 행이 아니고, 역할이 `MEMBER`일 때만 넣을 수 있음(CHECK). 부분 UNIQUE는 `left_at`이 빈 행만 봐서, 그만하기로 한 멤버가 또 가입하는 것은 초대 수락이 스터디 행을 잠근 뒤 막음 (결정 제안서 020, V21, PR #139 스펙 변경 제안 6, 사람이 스펙 반영을 정함 2026-12-24) |
| `invitations`                                 | P1   | id, study_id, token_hash, expires_at, max_uses, used_count, revoked_at, created_by                                                                                                                                | token_hash UNIQUE. 토큰 원문은 저장하지 않음                                   |
| `github_installations`                        | P1   | installation_id, user_id, account_id, account_login, account_type, installed_by_owner, status(ACTIVE/SUSPENDED/DELETED), repositories_revision, created_at, updated_at, deleted_at                               | installation_id UNIQUE. user_id는 서명된 웹훅의 설치자로 연결 (5.2). 아래 'GitHub 연결 테이블' |
| `linked_repositories`                         | P1   | id, user_id, installation_id, repo_id, full_name, default_branch, path_prefix, status(ACTIVE/SUSPENDED/INACTIVE), created_at, updated_at                                                                         | `repo_id WHERE status='ACTIVE'` 부분 UNIQUE. 이름이 아니라 repo_id로 추적. 아래 'GitHub 연결 테이블' |
| `webhook_inbox`                               | P1   | id, source(GITHUB/DISCORD/KAKAO), delivery_id, event_type, payload(JSONB), received_at, status, attempts, next_attempt_at, last_error, processed_at                                                               | **(source, delivery_id) UNIQUE**. payload는 14일 뒤 비움 (NULL 허용, 행은 남음, S15). 무시한 push와 하루 한도를 넘긴 push는 처리를 마치면서 비움 (R16, 5.3). P3: `KAKAO` 행의 payload는 받은 원본이 아니라 스터디 ID와 날짜뿐 (S29, 결정 제안서 022, 사람이 정함 2026-12-25). `DISCORD` 행은 상태를 바꾸는 명령(`/면제`, `/연결`)만 있고, 요청 안에서 처리해서 처음부터 `PROCESSED`이며 payload는 명령 이름뿐 (S30, 5.15, 결정 제안서 023, 사람이 정함 2026-12-25) |
| `solve_records`                               | P1   | id, user_id, source, platform, problem_no, title, received_at, commit_sha, repo_id, inbox_id, raw_path, parser_version, status(CONFIRMED/PENDING_IDENTIFICATION/IGNORED)                                          | `(user_id, commit_sha, platform, problem_no)` UNIQUE, `(user_id, commit_sha, raw_path)` UNIQUE (둘 다 commit_sha 있을 때). 아래 '풀이 기록 테이블' |
| `study_day_solves`                            | P1   | id, study_id, user_id, study_day, solve_record_id, platform, problem_no                                                                                                                                           | **(study_id, user_id, study_day, platform, problem_no) UNIQUE** → R5. 아래 '멤버 일 테이블' |
| `member_days`                                 | P1   | id, study_id, user_id, study_day, season_id, solved_count, exemption_used_at, result, result_source, judged_at, rule_id, version                                                                                  | **(study_id, user_id, study_day) UNIQUE**. 잠금 대상이자 판정 결과 (5.5, 5.10). 아래 '멤버 일 테이블' |
| `self_reports`                                | P1   | id, study_id, user_id, study_day, platform, problem_no, evidence_url, memo, status, solve_record_id, decided_by, decided_at, created_at                                                                           | 하루 5건 제한 (R7). 아래 '수동 인증 테이블'                                     |
| `notifications`                               | P1   | id, type, channel, study_id, user_id, study_day, dedupe_key, payload(JSONB), status, attempts, next_attempt_at, locked_until, held_until, sent_at, expires_at, last_error, created_at                                         | **dedupe_key UNIQUE** → 같은 알림 중복 생성 방지 (5.8). 아래 '알림 테이블'      |
| `push_subscriptions`                          | P1   | id, user_id, endpoint, p256dh, auth, user_agent, created_at, last_success_at, failure_count                                                                                                                       | endpoint UNIQUE. 아래 '알림 테이블'                                            |
| `study_channels`                              | P1   | study_id, discord_webhook_url_enc, discord_enabled, discord_last_error, discord_revision, updated_at                                                                                                             | 웹훅 URL은 앱 수준에서 암호화해 저장 (9.6). 아래 '디스코드 채널 테이블'           |
| `spring_session`, `spring_session_attributes` | P1   | Spring Session JDBC 기본 스키마                                                                                                                                                                                   | D22                                                                            |
| `shedlock`                                    | P1   | name, lock_until, locked_at, locked_by                                                                                                                                                                            | 스케줄러 중복 실행 방지                                                        |
| `webhook_redeliveries`                        | P2   | id, delivery_guid, event_type, github_delivery_id, original_delivered_at, status(PENDING/REQUESTED/RECEIVED/GAVE_UP), request_count, first_requested_at, last_requested_at, last_error, received_inbox_id, created_at, updated_at | **delivery_guid UNIQUE**. 누락 복구(5.14)가 재전송을 요청할 전달 하나가 한 행. 아래 '웹훅 누락 복구 테이블' |
| `webhook_recovery_checkpoint`                 | P2   | id, checked_until, updated_at                                                                                                                                                                                     | 한 행만 (`id = 1` CHECK). 누락 복구가 전달 목록을 어디까지 봤는지. 아래 '웹훅 누락 복구 테이블' |
| `appeals`                                     | P2   | id, study_id, type(JUDGMENT/SELF_REPORT_OBJECTION), self_report_id, member_day_id, requested_by, target_user_id, reason, evidence_url, status, owner_related, result_before, result_after, replaced, created_at, decided_by, decided_at | 대상별 OPEN 이의는 1개 (부분 UNIQUE). 아래 '이의 테이블' |
| `penalty_ledger`                              | P2   | id, study_id, season_id, user_id, entry_type(CHARGE/REVERSAL/PAYMENT/DEPOSIT/REFUND), amount, member_day_id, appeal_id, memo, created_by, created_at, idempotency_key                                             | **idempotency_key UNIQUE**. 추가만 가능 (UPDATE·DELETE 권한도 회수, 계정 삭제가 지우는 `memo` 열만 예외). 아래 '원장 테이블' |
| `settlements`                                 | P2   | id, study_id, period_type(WEEK/SEASON), period_start, period_end, snapshot(JSONB), created_at                                                                                                                     | **(study_id, period_type, period_start) UNIQUE** → 같은 기간의 정산은 하나. 아래 '정산 테이블' |
| `ops_alerts`                                  | P2   | id, kind, dedupe_key, message, status(PENDING/SENDING/SENT/FAILED), attempts, next_attempt_at, locked_until, sent_at, last_error, created_at | **dedupe_key UNIQUE** → 같은 일의 알림 중복 생성 방지 (9.9. 발송은 드물게 두 번 갈 수 있음). 아래 '운영 테이블' |
| `ops_daily_stats`                             | P2   | day, metric, bucket, count, total, max_value | (metric, day, bucket) 기본키. 앱이 잰 값의 하루 합계 (10.2). 아래 '운영 테이블' |
| `invitation_opens`                            | P2   | invitation_id, day, opens | (invitation_id, day) 기본키. 초대 링크를 연 횟수, 사람별 기록 없음 (10.1). 아래 '운영 테이블' |
| `season_answers`                              | P3   | season_id, membership_id, answer(CONTINUE/STOP), answered_at | (season_id, membership_id) 기본키. 이어가기 질문(R13)에 답한 마지막 값. 행이 없으면 아직 답하지 않은 것이고, 답하지 않은 멤버는 이어감. 닫기 예약을 취소할 때 이 값으로 그만한 탈퇴를 되살림. 사용자 ID가 없어 계정을 삭제해도 익명으로 남음 (5.16) (결정 제안서 020, V21, PR #139 스펙 변경 제안 6, 사람이 스펙 반영을 정함 2026-12-24) |
| `notification_settings`                       | P3   | user_id, second_reminder_minutes, quiet_start, quiet_end, updated_at | user_id 기본키. 사람마다 한 행이고 그 사람의 모든 스터디에 씀. 행이 없으면 둘 다 꺼짐. 계정을 삭제하면 지움 (5.16). 아래 '알림 테이블' (결정 제안서 021, V22, PR #142 스펙 변경 제안 4, 사람이 스펙 반영을 정함 2026-12-24) |
| `kakao_share_days`                            | P3   | study_id, study_day | (study_id, study_day) 기본키. 방장이 오늘 공유 카드를 카카오톡으로 공유한 날. 몇 번 공유해도 한 행이고, 방장 공유율(10.1)의 분자로 셈. 사람이 없어서 계정을 삭제해도 그대로 남음. 지우지 않음 (결정 제안서 022, V23, 사람이 정함 2026-12-25) |
| `discord_links`                               | P3   | user_id, discord_user_id, linked_at | user_id 기본키, discord_user_id UNIQUE. 디스코드 명령을 친 사람이 우리 사용자 누구인지 찾음. 한 사용자는 디스코드 계정 하나에, 한 디스코드 계정은 한 사용자에게만 이어지고, 바꾸려면 먼저 해제해야 함. 연결을 해제하거나 계정을 삭제하면 지움 (5.15, 5.16) (V24, PR #148 판단 기록 2, 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-25) |
| `discord_link_codes`                          | P3   | user_id, code_hash, expires_at | user_id 기본키, code_hash UNIQUE. 디스코드 연결 코드(5.15). 사람마다 하나이고 새로 받으면 덮어씀. 원문은 저장하지 않고 SHA-256 해시(32바이트)만 둠. 연결하면 지움. 안 쓴 코드는 새로 받을 때 덮어쓰거나, 해제나 계정 삭제 때 지움 (V24, PR #148 판단 기록 5, 스펙 변경 제안 2, 사람이 스펙 반영을 정함 2026-12-25) |

**GitHub 연결 테이블 (S07)**

- `github_installations`
    - `user_id`는 `account_type = 'User'`이고 `installed_by_owner`(created 웹훅의 `account.id == sender.id`)일 때만 채워요. 설치자(sender)의 GitHub ID는 남기지 않아요 (9.8 최소 수집).
    - `account_id`·`account_login`·`account_type`·`installed_by_owner`는 created 웹훅이 채워요. created보다 먼저 온 deleted·suspend·unsuspend로 남긴 행에서는 created가 올 때까지 NULL이에요. 네 값은 모두 있거나 모두 NULL이고(CHECK), 사용자에게 이은 행에는 늘 있어요(CHECK). 삭제된 설치에는 늦게 온 created도 채우지 않아요.
    - `repositories_revision`은 `installation_repositories` removed마다 1씩 올라요. GitHub에서 레포 목록을 읽은 뒤 연결을 저장할 때, 그사이 빠진 레포가 없는지 이 값으로 확인해요.
    - `deleted_at`은 `DELETED`가 된 시각이에요. `DELETED`일 때만, 그리고 늘 있어요(CHECK). `updated_at`은 삭제 뒤에 온 웹훅이 바꿀 수 있어서 30일 기준으로 쓰지 않아요.
    - 삭제 뒤 30일(`deleted_at` 기준)이 지나면 계정 값 네 개와 `user_id`를 비워요. 행은 지우지 않아요(남는 값은 설치 ID·상태·시각 같은 개인정보가 아닌 값). 그래서 연결 행의 FK는 그대로예요 (9.8, 정리 작업은 S15).
- `linked_repositories`
    - `(user_id) WHERE status IN ('ACTIVE', 'SUSPENDED')` 부분 UNIQUE: 사용자당 연결 1개 (5.2 '주의할 것'). 정지된 연결도 되살아날 수 있어 함께 세요.
    - `SUSPENDED`는 설치가 정지된 동안의 상태예요. unsuspend면 `ACTIVE`로 돌아가요. 레포 부분 UNIQUE(`status='ACTIVE'`)에는 들어가지 않아서, 그동안 같은 레포가 다른 연결로 `ACTIVE`가 됐으면 되살리지 않고 `INACTIVE`로 둬요.
    - `INACTIVE`는 레포가 설치에서 빠짐·설치 삭제·다른 레포로 바꿈일 때예요. 되살리지 않아요. 연결을 바꾸거나 끊을 때는 행을 지우지 않고 상태만 바꿔요 (탈퇴 때 지우는 것은 5.16).
    - `path_prefix`는 확인 대기로 볼 범위예요 (5.4). 비어 있으면 레포 전체가 범위예요. 경로 조각(폴더) 단위로 비교해요(`algorithm`은 `algorithm/…`과 맞고 `algorithms/…`와는 맞지 않음). P1에는 접두사를 정하는 설정이 없어서 모든 연결이 비어 있어요 (S08).

**풀이 기록 테이블 (S08)**

- `solve_records`
    - `parser_version`은 기록을 만든 파서 버전이에요. 파서를 고친 뒤 확인 대기를 다시 분석할 대상을 고를 때 써요 (5.4 '만들 것'). 다시 분석을 마친 행은 식별하지 못해도 지금 버전으로 올려요(같은 버전으로 다시 분석하지 않게, S15).
    - `(user_id, commit_sha, raw_path)` UNIQUE는 같은 push를 다시 받았을 때 확인 대기가 늘지 않게 해요. 확인 대기는 플랫폼·번호가 NULL이라 `(user_id, commit_sha, platform, problem_no)` UNIQUE로는 막지 못해요(NULL끼리는 같지 않음). 상태에 기대지 않는 키라서, 확인 대기 행에 나중에 문제를 채워 `CONFIRMED`가 되더라도(S10) 같은 push로 확인 대기가 다시 생기지 않아요. 같은 파서 버전 안에서는 한 파일이 한 문제로만 식별되니 문제를 식별한 기록끼리는 부딪히지 않아요.
    - 위 경로 UNIQUE의 부작용: 파서 버전이 바뀐 뒤 같은 커밋이 다시 처리되면(같은 커밋이 다른 전달 ID로 다시 옴) 새 파서가 기존 기록과 같은 경로에서 식별한 문제는 넣지 않고 넘어가요(배정도 하지 않음). 기존 기록이 확인 대기였든 다른 문제로 식별한 기록이었든 같아요. 같은 이유로 한 커밋에 확인 대기가 둘 생길 수 있어요(새 파서가 고른 첫 후보 파일이 다를 때). 아직 재현한 테스트는 없어요. 확인 대기를 새 파서로 다시 분석하는 일은 5.4의 관리자 명령으로 해요.
    - CHECK
        - `source`, `status`, `platform` 값은 정한 목록만이에요(`platform`은 `BOJ`·`PROGRAMMERS`·`LEETCODE`). 플랫폼을 더하려면 마이그레이션이 필요해요.
        - 플랫폼과 번호는 함께 있거나 함께 비어 있어요. 번호는 0으로 시작하지 않는 숫자예요(`ProblemRef` 정규형). 수동 인증(S11)으로 남기는 기록도 이 형식을 따라야 해요.
        - `CONFIRMED`는 문제(플랫폼·번호)가 있고, `PENDING_IDENTIFICATION`은 없어요. 그래서 확인 대기 행에 문제를 채우려면 상태도 함께 바꿔야 해요 (S10).
        - `source = 'GITHUB'`면 `commit_sha`·`repo_id`·`inbox_id`·`raw_path`·`parser_version`이 있어요.

**멤버 일 테이블 (S09)**

- `member_days`
    - `solved_count`는 그날의 `study_day_solves` 행 수예요. 배정할 때 더하지 않고 다시 세요 (부록 D `recordSolve`, S09 만들 것 4).
    - `season_id`는 그날을 담은 기수 행이에요. 기수 밖인 날(1기 시작 전 등)은 비어 있고(FK, NULL 허용), 그날은 판정하지 않아요 (R9, OD-07). 그날을 담은 기수 행이 생기기 전에 만든 행(5.13 '알려진 한계')은 비어 있을 수 있어요. 판정하는 행은 판정할 때 그날의 기수 행으로 채워요 (S12).
    - R9로 판정하지 않는 날(1기 시작 전 같은 기수 밖인 날 등)에도 풀이가 오면 그날 행에 기록해요. 결과는 남기지 않아요.
    - `result`·`result_source`·`judged_at`·`rule_id`는 판정(S12)이 채워요. `rule_id`는 판정에 쓴 규칙 버전이에요(FK, NULL 허용). 1기 시작 전 규칙 변경은 첫 버전을 지우고 다시 만들어서, 판정하지 않는 날의 행에는 채우지 않아요.
    - `judged_at`은 처음 판정한 시각이에요. 늦게 처리된 풀이의 자동 정정(R4, `LATE_SOLVE`)이나 이의(R11, `APPEAL`)로 결과를 고쳐도 그대로예요 (자동 정정은 사람이 정함 2026-12-18 S18 세션 "LATE_SOLVE, judged_at 그대로", PR #101 스펙 변경 제안 6). 이의 신청 기한도 이 값으로 세요. 반대가 인정돼 실패로 바뀐 날의 판정 정정만 그 결정 시각부터 세요 (R11). R4는 이 값과 받은 시각으로 '그 사이 판정이 있었는지'를 가려요.
    - CHECK
        - `result`는 glossary `JudgmentResult` 값(`SUCCESS`, `FAIL`, `EXEMPT_REST`, `EXEMPT_TICKET`)이거나 비어 있어요(미판정).
        - `solved_count >= 0`
        - `result_source`는 CHECK가 없어요. 판정 배치는 `BATCH`를 남겨요 (S12). 관리자 다시 판정도 같은 판정 규칙을 써서 `BATCH`예요 (S15, 사람이 정함 2026-11-29). 늦게 처리된 풀이의 자동 정정(R4)은 `LATE_SOLVE`예요 (S18, 사람이 정함 2026-12-18). 이의의 정정은 `APPEAL`이에요 (S22, pseudocode '이의 결정').
- `study_day_solves`
    - `solve_record_id`는 그날에 센 풀이 기록이에요(FK).
    - 플랫폼·번호는 풀이 기록의 값을 그대로 옮겨요. 플랫폼 CHECK는 두지 않아요(풀이 기록 쪽에 있음).

**알림 테이블 (S13, S14, S21, S22, S28)**

- `notifications`
    - outbox예요. 생성(스케줄러·규칙 변경)과 발송(발송기)을 나눠요 (5.8). `dedupe_key` UNIQUE라 같은 알림을 두 번 만들지 않아요. 키 형식은 5.8 '알림 종류' 표예요.
    - `payload`는 웹 푸시로 보낼 JSON 그대로 `{type, title, body, url}`이에요. `title`은 스터디 이름, `url`은 누르면 열 화면 경로예요. 사람 이름·로그인명 같은 개인정보는 넣지 않아요 (5.8 '주의할 것', 9.8).
    - 디스코드 행(`channel = 'DISCORD'`)의 `payload`도 같은 모양의 요약(이름 없음)이에요. 디스코드로 보내는 임베드(멤버 이름 포함)는 발송기가 보낼 때 DB에서 만들어요. 그래서 디스코드 행의 `payload`는 실제로 보낸 내용과 같지 않아요 (S14). 꺼진 채널의 결과 알림과 주간 정산을 방장 웹 푸시로 대신 보낼 때는 이 `payload`를 그대로 써요.
    - `created_at`은 만든 시각이에요. 지표(알림 전환율)와 장애 분석에 써요.
    - 만든 지(`created_at`) 90일이 지난 행은 정리 작업이 지워요 (ShedLock, S15 후속, 사람이 정함 2026-11-29, 9.8).
    - 받는 사람이 탈퇴해도 행은 바로 지우지 않고 90일 규칙을 따라요. `user_id`는 익명화된 사용자 행을 가리켜요. 보내지 않은 알림은 발송 직전 다시 확인에서 건너뛰어요 (S15, 사람이 정함 2026-11-29, 9.8).
    - `locked_until`은 발송기가 행을 가져갈 때 정한 잠금 만료 시각(마이크로초로 자름)이에요. 이 값이 발송기 한 번의 소유 표시라, 결과(SENT·FAILED·SKIPPED·EXPIRED·재시도, P3부터 방해 금지로 미루기)는 상태가 `SENDING`이고 이 값이 가져갈 때와 같을 때만 남겨요. 잠금이 만료돼 다른 발송기가 다시 가져갔으면 남기지 않아요. 예외로, 새 규칙 알림을 넣을 때는 아직 `PENDING`인 옛 규칙 알림을 발송기를 거치지 않고 `SKIPPED`로 바꾸고 `last_error`를 비워요 (5.8 'RULE_CHANGED'. PR #214 스펙 변경 제안 5, 사람이 스펙 반영을 정함 2027-01-02).
    - `RULE_CHANGED`·`DISCORD_DISABLED`·`APPEAL`은 특정 날의 알림이 아니라 `study_day`가 비어 있어요. `WEEKLY_SETTLEMENT`에는 그 주의 월요일이 들어가요 (S21). `SEASON_CONTINUE`와 `SEASON_SUMMARY`에는 그 기수의 마지막 날이 들어가요 (S27).
    - `held_until`(P3, V22)은 방해 금지 시간에 걸려 미룬 알림에서 그 시간이 끝나는 시각이에요. 미룬 적이 없으면 비어 있어요. 미룰 때 `next_attempt_at`도 같은 시각으로 바꿔서, 발송기가 행을 고르는 조건은 그대로예요 (S28, 결정 제안서 021).
        - 받는 사람이 설정을 저장하면 `PENDING`이고 `held_until`이 아직 오지 않은 행만 `next_attempt_at`을 지금으로 당기고 `held_until`을 비워요. 그러면 발송기가 새 설정으로 다시 봐요. 재시도를 기다리거나 보낼 시각이 따로 있는 행은 건드리지 않아요.
        - 보낸 뒤에도 남아요.
    - CHECK
        - `type`은 S13의 `REMINDER`·`SHARE_PROMPT`·`RULE_CHANGED`와 S14의 `DISCORD_STATUS`·`DAILY_RESULT`·`DISCORD_DISABLED`, S21의 `WEEKLY_SETTLEMENT`, S22의 `APPEAL`, S27의 `SEASON_CONTINUE`·`SEASON_SUMMARY`예요 (V11, V12, V16, V18, V21). 다른 종류는 그 종류를 만드는 단계가 새 마이그레이션으로 더해요.
        - `channel`은 `WEB_PUSH`·`DISCORD`예요 (V12). 다른 채널도 그 단계가 더해요.
        - `status`는 glossary `Notification`의 여섯 가지예요.
        - `locked_until`은 `SENDING`일 때만, 그리고 늘 있어요. `sent_at`은 `SENT`일 때만, 그리고 늘 있어요.
        - 웹 푸시는 사람에게 보내니 `user_id`가 있어요. 디스코드는 스터디 채널로 보내니 `user_id`가 비어 있어요.
        - `attempts >= 0`
- `push_subscriptions`
    - 기기(브라우저)마다 한 행이에요. `endpoint`는 푸시 서비스가 기기마다 주는 비밀 주소라 API 응답에 내보내지 않아요 (api.md 4.4 '웹 푸시 구독'). `p256dh`·`auth`는 브라우저가 준 base64url 문자열 그대로예요.
    - 같은 `endpoint`를 다시 등록하면 새 행을 만들지 않아요. 지금 로그인한 사용자로 옮기고 키·`user_agent`를 바꾸고 `failure_count`를 0으로 돌려요. 같은 브라우저로 계정을 바꿔 로그인한 경우예요.
    - `failure_count`는 마지막 성공 뒤 이어진 실패 수예요. 받으면 `last_success_at`을 채우고 0으로 돌려요. 404·410을 받으면 그 행을 지워요 (5.8, T17).
    - CHECK: `endpoint`는 1~2048자, `user_agent`는 512자까지, `failure_count >= 0`
- `notification_settings` (P3, S28, V22)
    - `second_reminder_minutes`는 두 번째 알림을 마감 몇 분 전에 보낼지예요. 비어 있으면 꺼짐이에요.
    - `quiet_start`·`quiet_end`는 방해 금지 시간의 시작과 끝이에요. 둘 다 비어 있으면 꺼짐이에요. 시간대는 저장하지 않고, 알림마다 그 스터디의 시간대로 세요 (5.8).
    - CHECK: `second_reminder_minutes`는 10~180이에요. `quiet_start`와 `quiet_end`는 둘 다 있거나 둘 다 비어 있고, 서로 달라요.

**디스코드 채널 테이블 (S14)**

- `study_channels`
    - 스터디마다 한 행이에요. 처음 등록할 때 만들어요. 정한 것은 디스코드 채널 웹훅 하나예요 (5.9, S14).
    - `discord_webhook_url_enc`는 앱 수준에서 암호화한 웹훅 주소예요 (9.6 '디스코드 웹훅 URL 암호화 키').
        - 형식은 `v1:{키 ID}:{base64url(nonce | 암호문 | 태그)}`예요. AES-256-GCM, 무작위 12바이트 nonce, 스터디 ID를 AAD로 묶어요. 다른 스터디 행으로 옮긴 암호문은 풀리지 않아요.
        - 키 ID는 키 SHA-256의 앞 4바이트(16진수 8자리)예요. 어느 키로 암호화했는지 알 수 있어 키 교체 뒤 다시 암호화할 행을 고를 수 있어요.
        - 암호화하는 평문은 공식 웹훅 주소를 정규화한 `https://discord.com/api/webhooks/{id}/{token}`이에요. 평문 주소는 어디에도 남기지 않고, API 응답에도 내보내지 않아요 (api.md 4.4 '디스코드 채널').
        - 해제하면 비워요.
    - `discord_enabled`는 게시하는지예요. 해제했거나 디스코드가 404·401·403을 줘 껐으면 거짓이에요 (5.8 '디스코드').
    - `discord_last_error`는 마지막 실패의 까닭(예: `HTTP_404`)이에요. 응답 본문은 남기지 않아요. 다시 등록하면 지워요.
    - `discord_revision`은 등록·해제할 때마다 1씩 올라요. 404·401·403을 받아 끌 때 리비전이 그대로일 때만 꺼서, 그사이 방장이 다시 등록한 새 웹훅을 늦게 온 실패가 끄지 않아요. `DISCORD_DISABLED` 알림 키에도 써요 (5.8 표).
    - CHECK: 켜져 있으면 암호문이 있어요. 암호문은 1~1024자, 마지막 오류는 100자까지, `discord_revision >= 0`

**수동 인증 테이블 (S11)**

- `self_reports`
    - 한 행이 스터디 하나의 스터디 일 하루에 낸 수동 인증 하나예요. 그 스터디의 그날에만 세요 (R7).
    - `solve_record_id`는 이 수동 인증으로 만든 풀이 기록(출처 `SELF_REPORT`)이에요. ER대로 비어 있을 수 있어요(FK, NULL 허용, UNIQUE). '바로 인정'은 늘 채워요. '승인 필요' 모드는 승인할 때 만들 수 있게 열어 둬요.
    - `decided_by`·`decided_at`은 상태를 바꾼 사람과 시각이에요. 본인 철회면 본인이에요. 상태와 묶는 CHECK는 두지 않아요. 방장 승인(`PENDING_APPROVAL` → `ACCEPTED`)도 남길 수 있게 하려는 거예요.
    - 하루 5건(R7)은 (`study_id`, `user_id`, `study_day`)의 행 수로 세요. 철회한 것도 세요.
    - CHECK
        - `status`는 `ACCEPTED`·`PENDING_APPROVAL`·`WITHDRAWN`·`REJECTED`(glossary `SelfReport`)
        - `platform`·`problem_no`는 `solve_records`와 같은 목록·정규형
        - `evidence_url`은 `http`·`https`로 시작하고 공백이 없음 (security.md 9.7)
        - `memo`는 500자까지
        - `decided_by`와 `decided_at`은 함께 있거나 함께 비어 있음

**웹훅 누락 복구 테이블 (S19)**

재전송은 원래와 같은 전달 GUID(`X-GitHub-Delivery`)로 오고 재전송임을 알리는 헤더가 없어요 [S62][S63]. 그래서 누락 복구 작업(5.14)이 요청한 전달을 GUID마다 남기고, inbox 워커가 처리할 때 GUID로 찾아 원래 전달 시각으로 인정해요 (R3). 개인정보는 없어요(GUID, 이벤트 이름, 시각, GitHub 전달 ID만). 사람이 정함 2026-12-20 S19 세션 "새 테이블 둘", PR #103 스펙 변경 제안 1 (V14).

- `webhook_redeliveries`
    - 복구 작업이 본 실패 전달 하나(GUID 하나)가 한 행이에요.
    - `status` (glossary `RedeliveryStatus`)
        - `PENDING`: 재전송을 요청할 차례예요. 아직 요청하지 않았거나, 요청이나 다시 온 전달이 실패해 다시 요청할 차례예요.
        - `REQUESTED`: 재전송을 요청했어요. 복구 작업은 요청 수를 올리고 이 상태로 먼저 커밋한 뒤 GitHub에 요청하고, 요청이 실패하면 `PENDING`(3번째면 `GAVE_UP`)으로 돌려요. 그래서 보통은 GitHub가 받아들인(202) 뒤 다시 오기를 기다리는 상태예요. 커밋한 뒤 요청하기 전에 서버가 죽으면 받아들여지지 않은 채 남고, 원래 전달이 3일을 넘기고 마지막 요청에서 1시간이 지나면 `GAVE_UP`이 돼요 (겹친 실행이 같은 전달을 두 번 요청하지 않게, S19 수용 기준 7, PR #103 판단 5).
        - `RECEIVED`: 다시 온 전달을 inbox 워커가 처리했어요. 또는 복구 작업이 그 GUID의 inbox 행이 처리를 마친 것(`PROCESSED`·`IGNORED`)을 봤어요. inbox 행이 `DEAD`면 관리자가 다시 처리할 때 바뀌어요.
        - `GAVE_UP`: 3번 요청해도 메우지 못했거나 원래 전달이 3일을 넘겨 더 요청하지 않아요.
    - `github_delivery_id`는 재전송 요청(`POST /app/hook/deliveries/{id}/attempts`)에 쓰는 GitHub의 전달 ID(숫자)예요. GUID와 달라요.
    - `original_delivered_at`은 전달 목록에 남은 원래 전달 시각이에요. 복구 작업이 요청한 뒤에 받은 재전송 풀이의 인정 시각이에요 (R3).
    - `first_requested_at`은 처음 요청한 시각이에요. 워커는 이 시각과 같거나 그 뒤에 받은 inbox 행만 재전송으로 봐요 (5.14 처리 순서 1).
    - `received_inbox_id`는 `RECEIVED`로 바꾼 inbox 행이에요(FK).
    - CHECK
        - `delivery_guid`·`event_type`은 빈 문자열이 아니에요.
        - `status`는 위 네 가지예요.
        - `request_count`는 0~3이에요 (GUID당 3번까지, 사람이 정함 2026-12-20 S19 세션 "GUID당 3번까지").
        - 요청한 적이 있으면(`request_count > 0`) `first_requested_at`·`last_requested_at`이 둘 다 있고, 없으면 둘 다 비어 있어요. `REQUESTED`는 요청한 뒤라 `request_count > 0`이에요.
        - `received_inbox_id`는 `RECEIVED`일 때만, 그리고 늘 있어요.
- `webhook_recovery_checkpoint`
    - 복구 작업이 전달 목록을 어디까지 봤는지예요. 한 행만 있어요 (`id = 1` CHECK).
    - 다음 실행은 `checked_until` 5분 앞부터 봐요 (늦게 목록에 오른 전달을 놓치지 않게. 같은 GUID는 기록 한 행으로 다루고 요청 수·상태를 조건부로 바꿔서, 겹쳐 봐도 요청이 늘지 않아요. 다시 요청은 위 GUID당 3번 규칙대로예요). 행이 없으면(처음) 재전송할 수 있는 최대 범위인 3일 앞부터 봐요 (사람이 정함 2026-12-20 S19 세션 "처음 3일, 이후 5분 겹침").

**이의 테이블 (S22)**

- `appeals` (V18, 결정 제안서 017, PR #119 스펙 변경 제안 7)
    - `member_day_id`는 두 종류 모두 채워요. 수동 인증도 그날에 센 것이라 멤버 일이 늘 있어요. 스터디 일은 이 행에서 읽어요.
    - `self_report_id`는 반대의 대상이에요. 대상 멤버가 계정을 삭제하면 수동 인증이 지워져서 비워요 (5.16).
    - `target_user_id`는 판정이 바뀔 수 있는 멤버예요. 판정 정정이면 신청자, 반대면 그 수동 인증을 낸 멤버예요.
    - `owner_related`는 '방장 본인 건'인지예요. 열려 있는 동안은 비워 두고 지금 방장으로 계산하고, 닫을 때 그때의 방장으로 정해요 (R11).
    - `result_before`·`result_after`는 인정한 이의가 그날 판정에 한 일이에요. 같으면 판정은 그대로예요. 기각했거나, 판정 전에 인정했거나, 결정 전에 본인이 철회했으면 비어 있어요. 반대로 실패가 된 날의 정정 신청 기한(R11)은 `result_after`가 `FAIL`이고 `result_before`가 `FAIL`이 아닌 반대의 `decided_at`으로 세요 (PR #119 판단 기록 15).
    - `replaced`는 뺀 수동 인증 대신 같은 문제의 GitHub 풀이를 셌는지예요 (R7).
    - `reason`·`evidence_url`은 신청자의 자유 글이라 신청자가 계정을 삭제하면 지워요 (9.8).
    - 부분 UNIQUE: 열린(`OPEN`) 판정 정정은 `member_day_id`마다, 열린 반대는 `self_report_id`마다 하나예요.
    - CHECK
        - `type`과 `status`는 glossary `Appeal`의 값이에요. `result_before`·`result_after`는 glossary `JudgmentResult` 값이에요.
        - 판정 정정은 신청자와 대상이 같고, 반대는 달라요.
        - 판정 정정은 `self_report_id`가 비어 있고, 열린 반대에는 늘 있어요.
        - 열린 이의에는 `reason`이 있어요. `reason`은 1~1,000자, `evidence_url`은 `http`·`https`로 시작하고 2,000자까지예요.
        - `decided_at`과 `owner_related`는 닫힌 이의에만, 그리고 늘 있어요. `decided_by`는 `ACCEPTED`·`REJECTED`에만, 그리고 늘 있어요.
        - `result_before`와 `result_after`는 함께 있거나 함께 비어 있어요. 값이 있거나 `replaced`가 참인 것은 `ACCEPTED`뿐이에요.

**원장 테이블 (S20)**

- `penalty_ledger`
    - 잔액은 저장하지 않아요. 조회할 때 줄의 합으로 계산해요 (R12, 결정 제안서 016). `idempotency_key`의 모양은 5.11 표예요.
    - `member_day_id`는 벌금·되돌림이 나온 멤버 일이에요(FK). 방장 기록은 비어 있어요.
    - 벌금 방식이 '없음'이 아니면 0원 규칙의 실패에도 0원 CHARGE를 남겨요. 실패마다 CHARGE가 하나예요 (PR #115 판단 기록 11, 계획 승인 2026-12-22).
    - `created_by`는 방장 기록을 적은 사람이에요(FK). 판정·자동 정정·백필처럼 서비스가 남긴 줄은 비어 있어요.
    - `appeal_id`는 이의 정정(S22)이 채워요(FK). 이의 하나가 만드는 줄은 많아야 하나예요.
    - `memo`는 방장이 쓴 자유 글이에요. `user_id`의 계정을 삭제하면 지워요. 음수 정정은 메모가 있어야 해서 비우는 대신 `계정 삭제로 지운 메모`로 바꿔요 (5.16).
    - CHECK
        - `entry_type`은 위 다섯 가지예요. `idempotency_key`는 빈 문자열이 아니에요.
        - `CHARGE`·`REVERSAL`은 `member_day_id`가 있고 금액이 음수가 아니에요.
        - `PAYMENT`·`DEPOSIT`·`REFUND`는 `created_by`가 있고 `member_day_id`가 비어 있고 금액이 0이 아니에요. 음수면 `memo`가 있어요.

**정산 테이블 (S21)**

- `settlements`
    - 만든 시점의 원장을 계산해 고정한 값이에요. 한번 넣은 행은 고치지 않고, 이후의 정정·납부는 다음 정산에 나와요 (5.11).
    - `period_start`·`period_end`는 첫 스터디 일과 마지막 스터디 일(포함)이에요. `WEEK`은 월요일과 일요일, `SEASON`은 기수의 시작일과 끝 날짜예요.
    - `snapshot`의 모양 (사람이 정함 2026-12-22 S21 세션 "기수별 합까지 저장", PR #117 스펙 변경 제안 2):

      ```
      {version, previousPeriodStart, seasonSeq,
       members: [{userId, amountOwed, amountRefundable,
                  change: {owed, refundable, charged, reversed, paid, deposited, refunded},
                  seasons: [{seasonId, seq, penaltyType, charged, reversed, paid, deposited, refunded, balance}]}]}
      ```

        - `version`은 모양의 번호이고 지금은 1이에요. 저장한 행은 고치지 않으니, 모양을 바꾸면 번호를 올리고 옛 모양도 읽을 수 있어야 해요.
        - `previousPeriodStart`는 변동을 셀 때 견준 앞 주간 정산의 시작일이에요. 첫 주간 정산과 기수 정산은 `null`이에요. `seasonSeq`는 기수 정산의 기수 번호이고, 주간 정산은 `null`이에요.
        - `amountOwed`·`amountRefundable`은 원장 조회의 `balances[]`(api.md 4.4 '원장')와 같은 계산이에요. 기수 정산은 그 기수만 세요.
        - `change`는 앞 주간 정산 뒤의 변동이에요. 첫 주간 정산은 처음부터의 합이고, 기수 정산은 `null`이에요. 안의 `owed`·`refundable`은 잔액이 `null`이면 `null`이에요.
        - `seasons[]`는 원장 줄이 있는 기수마다의 합이에요. 나중에 금액이 어디서 왔는지 확인할 때 써요.
        - 이름은 넣지 않아요. 보여 줄 때 `users`에서 찾아서, 계정을 삭제하면 지난 정산에서도 익명이 돼요 (5.16, 9.8).
    - CHECK: `period_type`은 위 두 가지, `period_end >= period_start`

**운영 테이블 (S24)**

세 테이블 모두 개인정보가 없고 사용자 ID 열도 두지 않아요 (V20, 결정 제안서 019, PR #130 스펙 변경 제안 3, 사람이 스펙 반영을 정함 2026-12-23).

- `ops_alerts`
    - 운영 채널로 보낼 알림이에요. 알림마다의 기준과 문구는 9.9예요. 사용자 알림(`notifications`)과 섞지 않아요. 발송 성공률 같은 지표에 들어가지 않게 하려는 거예요.
    - `status`: `PENDING`(보낼 차례, 다시 보낼 것 포함), `SENDING`(발송기가 가져감), `SENT`(보냄), `FAILED`(웹훅을 쓸 수 없거나 디스코드가 거절해 그만둠)
    - 만든 지(`created_at`) 90일이 지난 행은 정리 작업이 지워요.
    - CHECK
        - `kind`는 `INBOX_DEAD`, `RECOVERY_GAVE_UP`, `JUDGMENT_FAILED`, `JUDGMENT_DELAYED`, `NOTIFICATION_FAILURES`, `IDENTIFICATION_FAILURES`예요.
        - `status`는 위 네 가지이고, `attempts`는 0 이상이에요.
        - `message`는 1~200자예요. 여러 알림을 디스코드 메시지 하나로 묶어도 본문 한도를 넘지 않게 해요.
        - `locked_until`은 `SENDING`일 때만, `sent_at`은 `SENT`일 때만, 그리고 늘 있어요.
- `ops_daily_stats`
    - 앱이 직접 잰 값의 하루(서울 날짜) 합계예요. 앱 메모리의 지표는 배포하면 사라져서 주 단위로 볼 수 없어요.
    - 앱이 메모리에 모았다가 1분마다, 그리고 꺼질 때 더해요. DB에 쓰지 못하면 모은 값을 두었다가 다음에 다시 더해요. 서버가 갑자기 죽으면 마지막으로 더한 뒤의 값이 빠져요. 보통은 마지막 1분쯤이고, DB에 쓰지 못하던 중이었으면 더 길어요.
    - `metric`은 코드의 이름이고 CHECK가 없어요. `bucket`은 시간을 잰 지표에서 그 값이 들어가는 구간의 위 끝(ms)이고, 그 밖의 지표는 0이에요. p95를 이 구간으로 어림해요.
    - CHECK: `bucket >= 0`, `count > 0`, `total >= 0`, `max_value >= 0`
- `invitation_opens`
    - (초대, 서울 날짜)마다 로그인하지 않은 사람이 초대 미리보기를 연 횟수예요 (사람이 정함 2026-12-23 S24 세션 "링크·날짜별, 로그인 전만"). 횟수를 남기지 못해도 미리보기는 그대로 보여 줘요.
    - `invitation_id`는 초대예요(FK). CHECK: `opens > 0`

**인덱스 (먼저 만들 것)**

- `member_days (study_id, study_day)`: 오늘 현황, 판정 배치
- `self_reports (study_id, user_id, study_day)`: 하루 5건 세기 (S11)
- `study_day_solves (study_id, study_day)`: 현황 상세
- `solve_records (user_id, received_at)`: 내 풀이
- `webhook_inbox (status, next_attempt_at)`, `notifications (status, next_attempt_at)`: 워커 조회
- `penalty_ledger (study_id, user_id)`: 정산
- `penalty_ledger (member_day_id) WHERE member_day_id IS NOT NULL`: 판정 정정이 그날의 CHARGE를 찾고, 백필이 이미 옮긴 날을 거름 (S20)
- `appeals (study_id, id)`: 이의함 / `appeals (created_at) WHERE status = 'OPEN'`: 자동 기각 / `appeals (requested_by)`, `appeals (target_user_id)`, `appeals (self_report_id) WHERE self_report_id IS NOT NULL`: 계정 삭제 (S22)
- `memberships (user_id)`: 내 스터디 목록
- `ops_alerts (next_attempt_at) WHERE status IN ('PENDING', 'SENDING')`: 운영 알림 발송 (S24)

**마이그레이션 원칙**

- Flyway로만 스키마를 바꾸고, JPA는 `ddl-auto=validate`로 둬요.
- 이미 적용된 마이그레이션 파일은 고치지 않아요. 바꿀 게 있으면 새 버전을 추가해요.
- 데이터를 채우는 작업 (백필)은 다시 돌려도 결과가 같게 만들어요. 예: P2에서 P1 기간의 실패를 원장 CHARGE로 옮길 때 idempotency_key를 써요 (5.11).
