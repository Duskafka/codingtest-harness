# 진행 기록

세션을 끝낼 때 맨 위에 더해요. 양식은 `docs/workflow.md` 7장에 있어요. 최신 기록이 위에 와요.

## 2026-11-29 S15 계정 삭제와 운영 도구 (세션 1/1)
- 한 일: 만들 것 1~6.
    - 결정 제안서 011(auth `AccountDeletionParticipant`, 단계 enum `MEMBERSHIPS → STUDY_DAYS → SOLVES → NOTIFICATIONS → GITHUB`)과 012(GitHub ID 허용 목록)
    - `DELETE /api/me`: 사용자 행 `FOR UPDATE` → 모듈 참여자 → 세션 행 삭제 → 익명화(한 트랜잭션) → 커밋 뒤 `DELETE /app/installations/{id}`. 실패하면 설정 화면 안내, 다시 시도 안 함
    - push 처리는 사용자 행 `FOR KEY SHARE` 확인
    - `github.retention`(payload 14일, 삭제된 설치 30일, ShedLock `github-retention`)
    - 관리자 `/admin/**` 네 개: 수신함 다시 처리, 다시 판정(`JudgingDays#judgedDay`), 확인 대기 다시 분석(`verification.CommitContents` ← github), 알림 조회
    - 마이그레이션 없음
- 상태: 빌드 통과 (테스트 976개, 새 테스트 46개). 구현 전 새 테스트 43개 중 40개 실패(통과 3개는 아무것도 안 해도 참). 조건 빼 보기 21개 중 20개 걸림(17번 대상 쿼리의 버전 조건은 잠그는 쿼리가 다시 봐서 혼자는 안 걸리고, 둘 다 바꾸면 걸림). spec-reviewer '수정 필요' → 필수 1(알림 행은 남기고 지우는 건 스펙 변경 제안으로)·고려 8 반영(가입 전 설치를 이어서 지움, 관리자 조회 INFO 로그, 경합·재분석 한계는 판단 기록)
- 사람이 정한 것 (2026-11-29, 지시 "S15 시작해" 뒤 계획 단계 세션 선택지, 모두 Recommended): 삭제 방식 "auth 참여자 인터페이스", 관리자 판별 "GitHub ID 허용 목록", 혼자 남은 방장 "스펙대로 거절 + 제안", 브랜치 "feat/S15-account-deletion-admin". 결정 제안서의 '결정' 칸은 받아 적기 요청이 없어 비움(PR 열린 질문 1)
- 다음: 사람이 PR 검토(판단 기록 '꼭 봐 주세요': 응답 모양, GitHub 실패 정책, 잠금, 지우는 범위, 막지 않은 경합, 관리자 API, 다시 분석)와 열린 질문 7개 → 병합 → docs PR(9.8 표, 4.1 Nginx `/admin/*`, 알려진 충돌 3·7번, api.md, 5.16, 9.6 환경 변수, 5.4, data-model, 5.17) → S16(OD-10) 또는 S17
- 막힌 것: 없음. 혼자 남은 방장은 계정을 지울 수 없음(열린 질문 2). 운영 관리자 ID는 배포 때 넣어야 함(열린 질문 3)
- 참고:
    - GitHub 설치 삭제의 성공 응답은 문서상 202라 2xx를 모두 성공으로 본다
    - 관리자 테스트는 `AdminUsers`(가짜 GitHub ID 4900001, 테스트 공용 설정)를 쓴다
    - 경합 테스트는 설치 행을 먼저 잠가 실제 삭제를 멈춘다
    - 새 모듈 참여자를 더하려면 단계 enum에 단계를 더해야 앱이 뜬다
    - 첫 빌드는 Maven Central 429로 두 번 실패해 백오프로 다시 돌림
- PR: #39

## 2026-11-28 S14 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #37(병합)의 스펙 변경 제안 1~14와 결정 제안서 010을 문서에 반영
    - 결과 알림: architecture 4.2·알려진 충돌 2번 다룸, pseudocode '판정 배치'·'발송', 5.10
    - 알림·디스코드: 5.8 표(`DISCORD_DISABLED`, `DAILY_RESULT` 채널·만료·대신 보내기 키)와 '디스코드'·'탈퇴한 멤버' 줄, 5.9 카드·주의할 것, R15
    - 계약: data-model '디스코드 채널 테이블'·알림 CHECK, api.md 4.4(채널 GET·PUT·테스트, 공유 카드, `code` 다섯), 9.7 디스코드 주소, 9.6 키·공개 주소, glossary, testing T18, product 2.6 화면 경로
    - 대장·단계: 결정 대장 010, 단계 목록 H-10, S14 만들 것 4·T18, S16 만들 것(GET·화면 경로), backlog 금액 켜기
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-11-28, 지시 "병합했어 docs PR 시작해" 뒤 세션 선택지): 반영 범위 네 묶음 모두(여러 개 고르는 질문, 추천 표시 없음), 설정 조회 "표에 P1으로, S16에서 만듦"(Recommended). 근거는 S14 세션과 PR #37 열린 질문 결정(같은 날). PR 열린 질문 4 (2026-11-28, 지시 "각각의 열린 질문의 선택지를 가져와 장단점을 비교해서 선택할게. 선택하고 문서에 반영하고 merge하자" 뒤 세션 선택지, 모두 Recommended): 만료 "둘 다 24시간"(5.8 표, PR #36 열린 질문 3도 닫힘), 마감 "24시간+ 표기 유지"(5.9), 이스케이프 "스펙에 적음"(5.8·5.9·9.7), 조회 GET "빈 상태, 혼자 쓰기도 200"(api.md·S16). 모두 지금 코드 그대로라 코드 PR 없음. 병합은 지시에 따라 에이전트가 함
- 다음: 이 PR 병합 → 새 세션에서 S15(계정 삭제와 운영 도구, 선행 S07·S12·S13 완료, 알려진 충돌 3·7번 결정 제안서) 또는 S16(결정 게이트 OD-10 열림). '한 세션에 단계 하나'라 이 세션에서는 하지 않음
- 막힌 것: 없음. 운영 배포 전 H-04·H-10. spec-reviewer '수정 필요' → 필수 3(제안에 없는 에이전트 값 셋을 빼고 PR 열린 질문으로, 결정 008 대신 5.10을 근거로)과 고려 반영. 그 열린 질문은 사람이 정해 다시 넣음
- PR: #38 (열린 질문 없음, 2026-11-28 모두 정함)

## 2026-11-28 S14 디스코드·결과 알림·공유 카드 (세션 1/1)
- 한 일: 만들 것 1~6. 결정 제안서 010(DAILY_RESULT = 같은 트랜잭션 리스너). V12(`study_channels`, notifications 종류·채널 CHECK). study `StudyDayJudged`(`markJudged`가 진행 지점을 올린 트랜잭션에서 발행)·`StudyProfiles`, progress `StudyDayBoards`, judgment는 `markJudged` 예외를 오류로 세고 그 스터디만 멈춤. notification `discord`(공식 주소만 T27, AES-256-GCM·기동 때 재암호화, JDK HttpClient, 429 Retry-After→본문 retry_after, 404·401·403은 리비전이 같을 때 끄고 방장 `DISCORD_DISABLED`, 임베드는 발송 때 DB에서), 채널 `PUT`·테스트 게시, `DISCORD_STATUS`, `result.DailyResultNotifier`·`DailyResultFallback`(꺼진 채널의 결과는 방장 웹 푸시로), 공유 카드(지금 탈퇴한 멤버 뺌), `link.PublicLinks`, `card.Cards`
- 상태: 빌드 통과 (테스트 930개, 이 PR의 새 테스트 98개). 처음 구현 전 새 테스트 82개 중 79개 실패(통과 3개는 아무것도 안 해도 참: 쉬는 날 알림 없음, toString, 엔드포인트가 없어도 404인 T19). 조건 빼 보기 30개 모두 걸림. 처음 구현에서 기존 판정 테스트 2개가 실패해(리스너가 날짜 검사로 판정을 막음) 결과 수를 멤버 일만 읽게 고침. spec-reviewer '수정 필요' → 필수 2(010 'A의 세부'의 judgment 변경, 인계 기록)와 고려(`run()` 테스트) 반영. 열린 질문 결정 반영은 테스트 16개 중 10개 구현 전 실패, 조건 빼 보기 7개 모두 걸림, spec-reviewer 2차 '통과'(고려 중 테스트·주석 반영)
- 사람이 정한 것 (2026-11-28, 지시 "S14를 시작해. 브랜치명은 CLAUDE.md에 명시된 규칙처럼 해" 뒤 계획 단계 세션 선택지, 모두 Recommended): 브랜치 `feat/S14-discord-share`, DAILY_RESULT "같은 트랜잭션 리스너", 혼자 쓰기 "둘 다 거절"(디스코드·공유 카드 409), 벌금 금액 "S14는 늘 뺌", 디스코드 설정 조회 "PUT 응답에만 담고 제안"
- PR 열린 질문 결정 (2026-11-28, 지시 "이 열린질문의 선택지와 선택지의 장단점을 가져오면 내가 선택할게. 선택 후 결정해서 PR에 기록한 후 MERGE할까?" 뒤 세션 선택지, 모두 Recommended): 1 금액 켜기 "P2로 미룸", 2 테스트 게시 제한 "P2 백로그 그대로", 3 "401·403도 404처럼 끄고 방장 알림"(구현), 4 운영 환경 변수 둘 "새 H-10 하나로", 5 그날 탈퇴한 멤버 "카드·현황 게시에서 뺌"(구현, 결과는 그대로), 6 화면 경로 "지금 경로를 규칙으로 확정", 7 꺼진 채널의 결과 알림 "방장 웹 푸시로 대신 보냄"(구현, 키 `DAILY_RESULT:{study}:{day}:owner`), 병합 "반영·기록까지, 병합은 사람"
- 다음: 사람이 PR #37 검토·병합(판단 기록 '꼭 봐 주세요') → docs PR(결정 대장 010, PR 스펙 변경 제안 1~14: 4.2·알려진 충돌 2번, 5.8·5.9·5.10, data-model, api.md, R15, 9.7, 9.6, glossary, backlog 금액 켜기, 화면 경로 규칙, 단계 목록 H-10, testing T18·S14 401·403) → S15 또는 S16(OD-10)
- 막힌 것: 사람 할 일 H-05(실제 디스코드 게시 확인). H-10(암호화 키·공개 주소)은 docs PR에서 목록에 더함
- 참고: S15는 `study_channels`도 스터디를 지울 때 함께 지워야 함(FK). `@IntegrationTest` 밖에서 앱을 띄우는 테스트는 디스코드 키(`DiscordTestKeys`)도 넣어야 뜸. 디스코드 테스트는 `DiscordStub`(WireMock), 결과 알림 테스트는 `DailyJudgmentBatch#judgeStudy`(`run()`은 2025년 날짜로). 이 컨테이너는 Gradle 캐시가 비어 Maven Central 429로 첫 빌드가 여러 번 실패해 백오프로 다시 돌림
- PR: #37

## 2026-11-28 S13 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #35(병합)의 스펙 변경 제안 1~11을 문서에 반영. architecture 4.2(outbox 행을 넣는 통지는 같은 트랜잭션 리스너로 넣을 수 있음)·알려진 충돌 5번 다룸, data-model `notifications.created_at`·'알림 테이블 (S13)'(payload, 잠금 토큰, CHECK, 구독 재등록 이동·`failure_count`), api.md 4.4(`GET /api/me`에서 '알림 구독 상태'를 빼고 `GET /api/me/push-subscriptions` 행, '웹 푸시 구독' 요청·응답), security 9.7 푸시 도메인 규칙, 5.8(상태 그림 SKIPPED·EXPIRED는 SENDING에서, 표 SHARE_PROMPT 혼자 쓰기 없음·RULE_CHANGED 시점과 취소 키, 주의할 것 7줄), pseudocode '마감 전 알림'(탈퇴 제외, SOLO, 더 새 규칙 알림, 기기 여럿, 백오프), R2 한 마디, infra 9.6 VAPID 환경 변수 셋, H-04 메모, glossary 알림 채널
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-11-28, 지시 "두 개 모두 병합했어 다음에 뭘 할까" 뒤 세션 선택지): 순서 "docs PR → S14 (Recommended)", 반영 범위 네 묶음 모두 "4.2 리스너·충돌 5번", "data-model·api.md", "5.8·pseudocode·R2", "9.7·9.6·glossary"(여러 개 고르는 질문, 추천 표시 없음)
- 다음: 이 PR 병합 → 새 세션에서 S14(디스코드·결과 알림·공유 카드, 결정 게이트 없음, 첫 일은 `DAILY_RESULT` 방식 결정 제안서(알려진 충돌 2번, 사람이 정함 2026-11-28)). '한 세션에 단계 하나'라 S14는 이 세션에서 하지 않음
- 막힌 것: 없음
- 참고: 제안 목록 밖이라 넣지 않은 넷(5.8 흐름도·pseudocode의 '201'과 코드의 2xx, pseudocode `limit 100`과 코드 20, RULE_CHANGED 만료 24시간, 구독 주소를 등록 때만 검사)은 PR 열린 질문. 4.2 문구는 S14 결과 알림 방식을 미리 정하지 않게 '넣을 수 있어요'로 씀(PR 판단 기록). spec-reviewer '수정 필요' → 필수 2(24시간 만료, 등록 때만 검사를 스펙에서 빼고 열린 질문으로)와 고려 반영
- PR: #36

## 2026-11-27 S13 알림 기반과 웹 푸시 (세션 1/1)
- 한 일: 만들 것 1~7. 1(결정 제안서 009)은 docs PR #34. V11(`notifications`, `push_subscriptions`, S13 종류·채널만). `RuleVersionCalendar#reminderAt`(그날 규칙). study `ReminderDays`(지금 시각의 스터디 일, 진행 지점·알림 시각)·`StudyRulesChanged`(예정 규칙이 달라지거나 취소될 때 같은 트랜잭션에서 발행). progress `ReminderTargets`(현황과 같은 '남음' 계산 + 탈퇴한 멤버 제외, 발송 직전 재확인). 규칙 변경은 예정 구간 내용이 같으면 알리지 않고, 예정 변경을 취소하면 알림(`:cancelled` 키). 내 구독 목록 `GET /api/me/push-subscriptions`. notification `outbox`(dedupe_key, payload `{type,title,body,url}`), `reminder`(1분·ShedLock, 스터디마다 트랜잭션, SOLO는 공유 유도 없음 R15), `rule.RuleChangeNotifier`(같은 트랜잭션 리스너), `dispatch`(5초·SKIP LOCKED, 20개·잠금 2분, 잠금 만료 시각이 토큰, 백오프 30초×2^(n−1)·최대 30분, Retry-After), `webpush`(zerodep으로 VAPID·aes128gcm만, JDK HttpClient로 보냄, VAPID 키 기동 검사, 허용 도메인), 구독 API 4개(공개키·등록·목록·해제), 지표, 스케줄러 스레드 4개
- 상태: 빌드 통과 (테스트 832개). 구현 전 새 테스트 53개 중 47개 실패(통과 6개는 아무것도 안 해도 참). 조건 빼 보기 28개 모두 해당 테스트 실패(같은 트랜잭션은 커밋 전에 보이는지 테스트를 더해 가름, 혼자 쓰기 테스트는 구현 뒤 더해 조건 빼 보기로 실패 확인). zerodep이 Java 25에서 만든 요청을 테스트가 JDK로 복호화·VAPID 서명 검증해 통과. spec-reviewer 1차·2차 '통과'(필수 없음) → 1차 고려 10건: 테스트 10개 더함(구현 전 6개 실패), 조건 빼 보기 9개 중 8개 걸림(마이크로초 자르기는 PostgreSQL JDBC가 같은 방식으로 맞춰 안 걸림, 방어로 남김), 나머지는 PR 판단 기록. 열린 질문 결정 반영: 테스트 5개 구현 전 모두 실패, 조건 빼 보기 4개 모두 걸림. 3차 검토 '통과' → 테스트 2개(두 버전 취소 키, 더 새 규칙 알림이 있으면 옛것 SKIPPED), 조건 빼 보기 2개 모두 걸림
- 사람이 정한 것 (2026-11-27, 지시 "S13(알림 기반과 웹 푸시)을 시작", 세션 선택지, 모두 Recommended): OD-11 흐름 "Proposal first, decide in-session", OD-11 "A. zerodep 2.1.5", RULE_CHANGED "Listener in the same transaction", spec-reviewer 뒤 그날 탈퇴한 멤버 "보내지 않음"(알림 시각·발송 직전에 탈퇴 상태면 빼거나 SKIPPED, 판정은 그대로). PR 열린 질문 (2026-11-28): 지시 "예정된 규칙 변경을 취소만 할 때도 알리자", '알림 구독 상태' "S13에서 목록 API로", S14 결과 알림 방식 "S14 결정 제안서에서 정함"(뒤 둘은 지시 "…선택지와 장단점을 가져오면 선택할게" 뒤 세션 선택지, 모두 Recommended)
- 다음: (#34 병합됨, 2026-11-28. master를 이 브랜치에 병합하고 이 파일 충돌을 풀었다, 두 기록 모두 남김) 이 PR 검토(판단 기록 '꼭 봐 주세요': 구독 API·payload·RULE_CHANGED 방식·허용 도메인·VAPID 키·V11) → 병합(progress 충돌은 두 기록 모두 남김) → 받아들인 스펙 변경 제안을 docs PR로(4.2 같은 트랜잭션 리스너, data-model, api.md, 9.7 도메인, 5.8·pseudocode(탈퇴 제외 포함), infra 9.6 VAPID 형식·subject, glossary 채널, RULE_CHANGED는 내용이 바뀔 때·취소할 때와 취소 키, api.md '알림 구독 상태'를 목록 API로) → S14
- 막힌 것: 없음. 실제 기기 수신 확인은 H-04(운영 VAPID 키, `WEBPUSH_VAPID_SUBJECT` 포함)와 S16 뒤
- 참고: S14는 V11 CHECK와 `NotificationType`·`NotificationChannel`에 디스코드·결과 알림을 새 마이그레이션으로 더하고, `NotificationOutbox`에 디스코드용 넣기, `NotificationSender`(채널 DISCORD)를 구현하면 발송기가 그대로 보낸다(받는 사람 없는 알림은 멤버 재확인을 건너뜀). 결과 알림의 방식(알려진 충돌 2번)은 S14 결정 제안서에서 정한다(사람이 정함 2026-11-28). S15는 `notifications`·`push_subscriptions`를 사용자보다 먼저 지워야 한다(FK). 발송기 테스트는 `NotificationRows#expireLeftovers`로 다른 테스트의 발송 대기 행을 치운다. `@IntegrationTest` 밖에서 앱을 띄우는 테스트는 VAPID 테스트 키를 넣어야 뜬다(`WebPushTestKeys`)
- PR: #35

## 2026-11-27 OD-11 웹 푸시 라이브러리 결정 제안서 009 (docs PR, S13 세션 안)
- 한 일: 결정 제안서 009(후보 A zerodep-web-push-java 2.1.5, B Tink apps-webpush 1.15.0, C nl.martijndwars web-push 5.1.2, D JDK 직접 구현. 보관된 dev.blanke, Kotlin interaso는 표에서 뺌). Maven Central POM·배포 시각, GitHub 저장소 페이지, zerodep jar의 `javap`로 확인. 사람이 A를 골라 '결정'에 받아 적고 결정 대장(OD-11 확정, 제안서 목록 009, ADR-008 행), architecture 기술 스택 '웹 푸시' 행, 5.8 '만들 것', S13 결정 게이트 칸에 반영
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎). 같은 세션 시작 때 master 빌드 통과 (테스트 761개, 첫 시도는 Maven Central 429)
- 사람이 정한 것 (2026-11-27, 지시 "S13(알림 기반과 웹 푸시)을 시작", 세션 선택지, 모두 Recommended): OD-11 흐름 "Proposal first, decide in-session (Recommended)", OD-11 "A. zerodep 2.1.5 (Recommended)"(VAPID 헤더 값과 암호문만 받고 요청은 JDK `HttpClient`로 보냄), RULE_CHANGED 방식 "Listener in the same transaction (Recommended)"(알려진 충돌 5번, S13 PR 판단 기록·스펙 변경 제안으로)
- 다음: 이 PR 병합. 같은 세션에서 S13 구현(`feat/S13-notification-webpush`)을 이어 함. 결정은 이 PR이 병합돼야 효력이 생기니(workflow 4장) S13 PR은 이 PR 뒤에 병합
- 막힌 것: 없음
- 참고: zerodep이 Java 25에서 실제로 도는지는 아직 확인 못 함. 받은 jar를 빌드 밖에서 실행하는 실험은 세션 권한 설정(자동 모드)이 막아서, S13 테스트(Gradle 의존성, JDK로 복호화·JWT 서명 검증)가 처음 확인함. Maven Central에 curl을 자주 보내면 Gradle도 429를 받으니 피하기
- PR: #34

## 2026-11-27 S12 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #32(병합)의 결정과 받아들인 스펙 변경 제안을 문서에 반영. 쿼리 수(S12 수용 기준, 5.10 '주의할 것', architecture 6장 ⑤: 조회는 스터디·날짜마다 한 번, 멤버마다는 잠금·저장), 정산 72시간(R13, 3.4 기수 상태, 5.13 흐름도·주의할 것, data-model `seasons.settling_started_at`), 5.13 알려진 한계(기수 하나보다 긴 장애 뒤 배치 전 구간), data-model 멤버 일(`result_source` = `BATCH`, 비어 있던 `season_id`를 판정이 채움), api.md 4.4 '현황의 정산 표시'(`penaltyType`·`fineAmount`·`failCount`·`fineTotal`), 알려진 충돌 9번 다룸·11번 ModuleRules 반영
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것: S12 세션(2026-11-27, 지시 "S12 시작해") "조회만 일정, 멤버별 잠금", "실제 판정 시각 + 72시간", "모든 멤버에게 멤버마다". PR #32 열린 질문 1(지시 "PR의 열린 질문 장단점을 비교해서 제시해 선택할게") "A. 지금대로 둠". 2026-11-27 지시 "병합했고 다음엔 뭘 하면 돼?" 뒤 세션 선택지: 순서 "docs PR → S13"(Recommended), 반영 범위 네 개 모두 "쿼리 수·알려진 한계", "정산 72시간", "result_source·season_id", "현황 응답 필드·충돌 9·11"(여러 개 고르는 질문, 추천 표시 없음), CI 캐시 "S17에서 다룸"(Recommended). spec-reviewer '통과'(필수 없음), 고려 4건 반영(알려진 한계 문구를 코드에 맞게 좁힘, R13에 예외 참조, 쿼리 수 문구 세 곳 맞춤, data-model 문구 다듬음)
- 다음: 이 PR 병합 → 새 세션에서 S13(알림 기반과 웹 푸시, 결정 게이트 OD-11: 에이전트가 웹 푸시 라이브러리 결정 제안서를 먼저 씀, 1~5번은 진행 가능). '한 세션에 단계 하나'라 S13은 이 세션에서 하지 않음
- 막힌 것: 없음
- 참고: 결정 제안서 008은 '제안'이라 결정 대장 목록·ADR-006 행은 고치지 않았다(사람이 정할 때 반영). CI가 Maven Central 429로 실패하면 실패한 잡만 다시 돌린다(캐시 개선은 S17)
- PR: #33

## 2026-11-27 S12 판정 배치와 기수 자동 연장 (세션 1/1)
- 한 일: 만들 것 1~8. V10(`shedlock`, `seasons.settling_started_at` + 상태 CHECK), ShedLock 7.11.0(`common.scheduling`, DB 시각), judgment `DailyJudgmentBatch`(스터디마다 기수 준비 → 판정 시각이 지난 날을 오래된 순서로 → 멤버마다 트랜잭션 → 오류 없을 때만 진행 지점), `JudgmentSchedule`(5분, `@SchedulerLock` 30분/1분), `JudgmentRule`, study `StudySeasons`(스터디 행 잠금, 다음 기수 행 되풀이 생성·진행·72시간 뒤 종료)·`JudgingDays`(날·대상·진행 지점·정산 중), progress `MemberDayJudgments`(행 만들기·잠그기·`result IS NULL`일 때 저장, `BATCH`), 규칙 변경 때 다음 기수 행 끝 날짜 다시 세기, 현황 `penaltyType`·`fineAmount`·`members[].failCount`·`fineTotal`, `ModuleRules` judgment → study, 결정 제안서 008(기록용)
- 상태: 빌드 통과 (테스트 761개). 구현 전 새 테스트 31개 중 30개 실패(통과 1개는 껍데기가 늘 FAIL을 돌려준 `otherwiseFail`). 조건 빼 보기 18개 모두 해당 테스트 실패. spec-reviewer '수정 필요' → 필수 1(5.10·architecture 6장 ⑤도 스펙 변경 제안에)과 고려 4건 반영(테스트 1개 더함, 008 지표 설명, 재기동 직후 구간은 열린 질문)
- 사람이 정한 것 (2026-11-27, 지시 "S12 시작해", 세션 선택지, 모두 Recommended): 브랜치 "feat/S12-daily-judgment", 쿼리 수 "조회만 일정, 멤버별 잠금"(수용 기준 문구는 스펙 변경 제안), 정산 확정 "실제 판정 시각 + 72시간", 정산 표시 "모든 멤버에게 멤버마다". PR 열린 질문 1 (2026-11-27, 지시 "PR의 열린 질문 장단점을 비교해서 제시해 선택할게", 세션 선택지 Recommended): 기수 하나보다 긴 장애 뒤 배치가 기수 행을 채우기 전 구간은 "A. 지금대로 둠"(코드 변경 없음, 5.13 알려진 한계로 적자는 스펙 변경 제안 7)
- 다음: PR 검토(판단 기록 '꼭 봐 주세요': 현황 응답 모양, `result_source` 값, ShedLock 시간) → 병합 → 받아들인 스펙 변경 제안을 docs PR로(쿼리 수 문구 세 곳, data-model `settling_started_at`·`result_source`, R13·5.13·3.4 정산 72시간, api.md 현황 필드, 알려진 충돌 9·11번, 5.13 알려진 한계 한 줄) → S13 또는 S14
- 막힌 것: 없음
- 참고: 판정 테스트는 `DailyJudgmentBatch#judgeStudy`로 스터디 하나씩 돌린다. 모든 스터디를 도는 `run()`·ShedLock 진입점은 공유 DB에 쌓인 2026년 스터디를 피하려고 2025년 날짜로 본다(멤버십 가입 시각도 그해로). 테스트 설정은 `studybot.judgment.cron: "-"`. S13 알림 생성도 `common.scheduling`과 `@SchedulerLock`을 쓰면 된다. S14 결과 알림은 판정이 남긴 `result`·`judged_at`과 `last_judged_day`로 DB에서 다시 맞출 수 있다(judgment는 notification을 부르지 않음). 정산 중은 `last_judged_day`가 끝 날짜에 닿을 때, 종료는 `settling_started_at + 72h` 뒤 첫 배치. Maven Central 429가 잦으니 의존성을 더하면 일찍 받아 두기
- PR: #32

## 2026-11-26 S11 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #29(병합)의 결정과 받아들인 스펙 변경 제안을 문서에 반영. R7(그 스터디의 고른 날만, 유예 중 전날은 R4 전날 후보일 때만, '승인 필요'는 승인 API 전까지 409, 하루 5건에 철회 포함, 철회 때 같은 날 다른 풀이로 바꿔 끼움·다음 날 유예 안 같은 문제 풀이가 있으면 철회 불가), 5.6(만들 것·주의할 것, 수동 인증 비율은 그날이 속한 기수·방장만), api.md 4.4(승인 API 세 줄 '미정', 수동 인증·면제권 요청·응답, 현황 `exemptionsRemaining`·`selfReportRatio`, 오류 `code` 목록), architecture 알려진 충돌 6번, data-model '수동 인증 테이블' 메모·인덱스, S11 만들 것 2·4
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것: S11 세션(2026-11-26)의 결정 "그 스터디의 고른 날만", "409로 거절", "이번 기수", "R4 전날 조건 적용", "다른 풀이로 바꿔 끼움", "철회도 셈", "모두에게", "그런 push가 있으면 철회를 막음". 2026-11-26 지시 "이제 다음은 뭘 해?" 뒤 세션 선택지: 순서 "스펙 docs PR → S12", 반영 범위 "api.md 요청·응답·오류 code", "data-model self_reports 메모", "'승인 필요' 승인 API 제안", "지난 날 상세의 기수 해석", CodeRabbit 지적 "작은 fix PR로 5곳 모두"
- 다음: 이 PR과 테스트 fix PR 병합 → 새 세션에서 S12(판정 배치와 기수 자동 연장, 선행 S11 완료, OD-07 확정, 결정 제안서 008: 판정 시점과 따라잡기). '한 세션에 단계 하나'라 S12는 이 세션에서 하지 않음
- 막힌 것: 없음
- 참고: 승인 API를 맡을 단계와 승인할 때 그날이 이미 판정됐으면 어떻게 할지는 열린 질문(PR 본문)
- PR: #30. 테스트 fix PR(CodeRabbit PR #29 지적, `awaitQuietly` → `awaitRelease`)은 따로 연다. spec-reviewer '수정 필요' → 필수 1(철회 막는 조건에 '수동 인증 아님' 빠짐)과 고려 반영

## 2026-11-26 S11 수동 인증과 면제권 (세션 1/1)
- 한 일: 만들 것 1~6. V9 `self_reports`. 수동 인증 `POST·DELETE /api/studies/{id}/self-reports`(verification `SelfReportService`, 풀이 기록 SELF_REPORT → progress 포트 `SelfReportCounting`가 그 스터디의 고른 날 멤버 일을 잠그고 센다, 하루 5건은 잠근 뒤 셈, 철회하면 WITHDRAWN·풀이 기록 IGNORED). 면제권 `POST /exemptions`·`DELETE /exemptions/{studyDay}`(progress `ExemptionService`, 오늘만, 멤버십 행 → 멤버 일 행 잠금, 기수 기간에서 SUCCESS가 아닌 사용을 셈). 현황 `members[]`에 `exemptionsRemaining`, 방장에게만 `selfReportRatio`(조회 포트 `SelfReportCounts`). study `StudyAccess#lockMember`, `MemberStudies#rulesOf`(`MemberStudyRules`), `MemberStudy#seasonOn`, `StudyDayContext`에 기수 기간·기수당 면제권
- 상태: 처음 PR을 연 때 빌드 통과 (테스트 716개). 구현 전 새 테스트 61개 중 58개 실패(통과 3개는 엔드포인트가 없어도 404인 T19). 조건 빼 보기 21개 모두 해당 테스트 실패(처음에 1개가 빠져 '마지막 면제권을 쓴 날 다시 써도 200' 테스트를 더함). spec-reviewer '수정 필요' → 필수 1(V9의 상태·결정 시각 CHECK가 승인 흐름을 막음, CHECK 뺌)과 고려 6건 반영(`solve_record_id` NULL 허용, 철회의 판정된 날 409는 `SELF_REPORT_DAY_JUDGED`, 나머지는 PR 본문)
- 사람이 정한 것 (2026-11-26, 지시 "S11 시작해 OD-9부터 결정해야해. 선택지와 장단점을 제시하면 선택할게", 세션 선택지, 모두 Recommended): OD-09 "당일만"(docs PR #28), 브랜치 "docs PR 먼저 + feat/S11", 수동 인증 범위 "그 스터디의 고른 날만", '승인 필요' 모드 "409로 거절", 수동 인증 비율 "이번 기수"
- PR 열린 질문 결정 (2026-11-26, 지시 "열린 질문 선택지와 장단점 알려줘 선택할게", 세션 선택지, 모두 Recommended): 유예 중 전날 수동 인증 "R4 전날 조건 적용"(잠근 전날 행으로 `AssignmentPlan.decide`, 아니면 409 `PREVIOUS_DAY_NOT_OPEN`), 철회 "다른 풀이로 바꿔 끼움"(그 스터디 일에 받은 같은 문제의 CONFIRMED·수동 인증 아님·이 스터디에서 아직 세지 않은 풀이로 집계 행을 바꿈, 조회는 `SolveRecordDetails#countableSolveIds`), 하루 5건 "철회도 셈", 남은 면제권 "모두에게"(뒤 둘은 지금대로). 결정 테스트 48개 중 5개 실패 확인 뒤 구현. 새 조건 빼 보기 9개 모두 걸림. spec-reviewer 2차 '통과'(고려 6건 반영: 바꿔 끼움 조건의 사람·에이전트 구분, 다음 날 유예 push 빈 곳을 열린 질문 5로, 받은 시각 순서·IGNORED 테스트, 409 문구, 이미 센 풀이 조회에 user_id). 빌드 통과 (테스트 725개)
- 열린 질문 5 결정 (2026-11-26, 지시 "열린 질문 5번도 선택지와 장단점", 세션 선택지 Recommended): "그런 push가 있으면 철회를 막음". 같은 날 push로 바꿔 끼울 수 없고 같은 문제 push(수동 인증 아님)를 다음 날 유예 안 `[startOf(D+1), graceEndOf(D))`에 받았으면 철회 409 `SAME_PROBLEM_PUSHED_IN_GRACE`. 테스트 53개 중 2개 실패 확인 뒤 구현, 조건 빼 보기 6개 모두 걸림(1개는 처음에 1ns 변형이라 DB 정밀도에 묻혀 안 걸려 1초로 다시 확인, 그 경계 테스트를 00:00으로). spec-reviewer 3차 '수정 필요' → 필수 1(409 문구에 에이전트가 덧붙인 '한 번만 세요'가 목표 1에서 틀림) 반영, 고려 반영(문구 '하루가 바뀐 뒤', 막지 않는 기록 테스트). 빌드 통과 (테스트 729개)
- 다음: PR 검토 → 병합(#28과 S11 단계 문서가 겹치면 master 병합) → 받아들인 스펙 변경 제안을 docs PR로(R7·5.6 범위, 승인 모드 409와 승인 API 제안, 비율 범위, api.md 요청·응답·`code`·남은 면제권 모두에게, data-model `self_reports` 메모·하루 5건 철회 포함, R7 유예 중 전날 R4 조건, R7·5.6 철회 때 바꿔 끼움·다음 날 유예 push면 철회 막음) → S12(판정 배치) 또는 S13
- 막힌 것: 없음
- 참고: S12는 면제권을 쓴 날 목표를 채우면 SUCCESS로 판정하면 된다. 남은 개수 계산이 `result IS DISTINCT FROM 'SUCCESS'`라 판정 결과만 바꾸면 면제권이 돌아온다. 잠금 순서는 이렇다: 면제권은 멤버십 → 멤버 일, 수동 인증 철회는 수동 인증 → 풀이 기록 → 멤버 일, 제출은 멤버 일 하나만. 판정은 멤버 일만 잠그니 순환이 없다. S13의 알림 대상 제외는 `exemption_used_at`으로 본다. 처음 열린 질문 넷은 모두 정함(위). #28 병합 뒤 master를 이 브랜치에 병합하고 progress·S11 단계 문서 충돌을 풀었다(두 기록 모두 남김, #28이 더한 OD-09 수용 기준 줄 체크). 세션 재시작 뒤 dockerd가 오래된 pid로 안 뜨면 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`
- PR: #29

## 2026-11-26 OD-09 결정 반영 (docs PR, 단계 진행 아님)
- 한 일: 사람이 정한 OD-09(면제권 미리 쓰기 = 당일만)를 결정 대장(확정), R8, domain-rules 머리의 '알려진 빈 곳' 줄, pseudocode '면제권 사용'(`day == cal.studyDayOf(now)`), 5.7 확인 단계, S11 단계 문서(결정 게이트, 만들 것 5, 수용 기준 한 줄, 주의할 것, 판단 기록 줄)에 반영
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것 (2026-11-26, 지시 "S11 시작해 OD-9부터 결정해야해. 선택지와 장단점을 제시하면 선택할게", 세션 선택지, 모두 Recommended): OD-09 "당일만", 브랜치 "docs PR 먼저 + feat/S11". 같은 세션에서 S11 구현 쪽 선택(수동 인증 범위 "그 스터디의 고른 날만", 승인 모드 "409로 거절", 수동 인증 비율 "이번 기수")도 정함. 이 셋은 S11 PR의 스펙 변경 제안으로 올림
- 다음: 이 PR 병합. 같은 세션에서 S11 구현(`feat/S11-self-report-exemption`)을 이어 함
- 막힌 것: 없음
- 참고: 에이전트가 쓴 문장(PR 본문에 표시): S11 '판단 기록이 필요한 곳'의 '면제권의 검증 조건 (OD-09: 당일만)'(원래 줄 '면제권 미리 쓰기 (OD-09 결과에 따라 검증 조건)'을 결정에 맞춤). spec-reviewer '통과', 고려 3건 반영(경계 경합 설명 문장은 빼고 S11 PR에 적음, 오래된 S05 기록 한 줄로)
- PR: #28

## 2026-11-26 S10 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #26(병합)의 스펙 변경 제안 다섯 개를 문서에 반영. R6(늦은 지정의 '그날' = 원래 수신 시각으로 R4를 적용해 배정할 날, 유예 안 전날 실패면 이의, 한 스터디라도 그러면 아무 데도 반영 안 함, '판정됐다' = 그 멤버의 그날 판정 결과), api.md 4.4(표 `?from=&to=&status=`, '내 풀이' 항목, 오류 `code` 규칙과 지금 값 세 개, "Spring Boot 3" → "Spring"), glossary(`MemberDayStatus`, `ExemptReason`), S10 만들 것 3·4
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎)
- 사람이 정한 것: 2026-11-25 S10 세션 선택지 "전부 409, 아무것도 안 바꿈", "FAIL이면 409". 2026-11-26 지시 "열린 질문을 결정해보자 선택지와 각각의 장단점을 가져와 내가 선택할게" 뒤 선택지 "status 필터 추가", "code 속성 추가", "멤버 일 결과 그대로". 2026-11-26 지시 "26 병합했어" 뒤 선택 제안 질문에 "glossary에 상태 이름 추가", "api.md 'Spring Boot 3' 문구 정정" (모두 Recommended)
- 다음: 이 PR 병합 → S11(수동 인증과 면제권, 결정 게이트 OD-09 확인부터)
- 막힌 것: 없음
- 참고: 에이전트가 덧붙인 문장(PR 본문에 표시): R6의 '결과가 없는 날은 그날에 기록'(가입한 날까지는 S09 PR #24 "지금대로 그날에 기록", 기수 밖은 2026-11-26 "멤버 일 결과 그대로"의 설명), api.md의 '`type`은 `about:blank` 그대로'와 '모르는 값은 400'. 빈 `status=`(거르지 않음)와 대소문자 구분, 규칙 변경 409 두 가지의 `code`는 스펙에 넣지 않았다(PR 열린 질문). spec-reviewer 필수 1(R6에 'R4의 전날 후보' 조건) 반영
- PR: #27

## 2026-11-25 S10 오늘 현황·내 풀이·확인 대기 지정 (세션 1/1)
- 한 일: 만들 것 1~5. `GET /api/studies/{id}/today`·`/days/{date}`(progress: 그날 멤버였던 사람의 DONE/REMAINING/EXEMPT/NOT_JUDGED, 판정 결과, 최근 배정 50개를 수신 시각 순서로, 출처 = 수동 표시 자리), `GET /api/me/solves`(확인 대기 포함, from·to 오프셋 있는 ISO 8601, 크기 50까지), `PATCH /api/me/solves/{id}`(verification: 내 확인 대기 잠금 → 문제 채움 → `StudyDayAssignment#assignIdentified`). study `StudyDays`·`StudyDayContext`, auth `UserDirectory#profilesOf`, progress 조회 포트 `SolveRecordDetails`(verification 구현), `RuleVersionCalendar#graceEndOf`. 테이블 변경 없음
- 상태: 빌드 통과 (테스트 651개). 구현 전 새 테스트 52개 중 49개 실패(통과 3개는 엔드포인트가 없어도 404인 T19, 조건 빼 보기로 확인). 조건 빼 보기 16개 모두 해당 테스트 실패(2개는 처음에 빠져 테스트를 더함). `/today`는 멤버 3명·30명 모두 9문장. 측정(18만 행): p50 11.5ms·p95 19.4ms, 주요 쿼리는 인덱스 사용. spec-reviewer '수정 필요'(코드 위반 없음, 필수 1: 아래 R6 해석) → 사람에게 물어 반영, 고려 11건 중 6건 코드·설명 반영, 나머지는 PR 판단 기록·열린 질문
- 사람이 정한 것 (2026-11-25, 지시 "S10 시작해", 세션 선택지, 모두 Recommended): 브랜치 "feat/S10-today-status", 일부 스터디만 판정된 날 "전부 409, 아무것도 안 바꿈", 최근 풀이 "조회 포트". spec-reviewer 뒤: 유예 안 확인 대기의 전날이 이미 FAIL "FAIL이면 409"(받은 시각에는 전날로 갔을 풀이, R6. 전날이 성공·면제면 받은 날로)
- PR 열린 질문 결정 (2026-11-26, 지시 "열린 질문을 결정해보자 선택지와 각각의 장단점을 가져와 내가 선택할게", 세션 선택지, 모두 Recommended): 상태 필터 "status 필터 추가", 409 구분 "code 속성 추가", '판정됐다' 기준 "멤버 일 결과 그대로", 가입 전 풀이 "지금대로 둠". 앞의 둘은 구현(`GET /api/me/solves?status=`, 409 `code`: STUDY_DAY_JUDGED·SOLVE_NOT_PENDING·PROBLEM_ALREADY_IN_COMMIT, `ConflictException(code, detail)`). CodeRabbit 2건도 반영: 동시 지정의 UNIQUE 위반 → 409(`pg_stat_activity`로 결정적 재현), 현황 조회 REPEATABLE_READ. 새 테스트 8개 실패 확인 뒤 구현, 조건 빼 보기 3개 모두 걸림, 빌드 통과(654개)
- 다음: PR 검토 → 병합 → 받아들인 스펙 변경 제안을 docs PR로(R6 늦은 지정의 '그날'·'판정됐다' 기준, api.md `status` 파라미터와 오류 `code` 규칙, glossary `MemberDayStatus`·`ExemptReason`) → S11(수동 인증과 면제권, OD-09)
- 막힌 것: 없음
- 참고: S11·S12에 넘길 것 — 확인 대기 지정은 풀이 기록 행 → 멤버 일 행들(007 전역 순서) 순서로 잠근다. 풀이 기록과 멤버 일을 함께 잠그는 흐름(수동 인증 철회 등)은 같은 순서를 따라야 교착이 없다. 409의 '판정됐다'는 그 사용자 멤버 일의 `result`로 본다(가입 전·기수 밖 날은 결과가 없어 409 없이 기록, 판정에 영향 없음, 사람이 정함 2026-11-26). S12가 `last_judged_day`를 만들어도 이 기준은 그대로다. 현황 `status`는 지금 센 수로 정하고 판정 결과는 `result`로 따로 준다(S12가 금액 표시를 더할 자리). 화면이 갈라야 하는 오류에는 problem+json `code`를 둔다(`ConflictException(code, detail)`, 대문자 스네이크). S11·S12의 새 409도 화면이 가를 필요가 있으면 이 방식을 쓴다. 웹훅 테스트의 배정 대역은 익명 클래스가 됐다. 새 테스트는 `TestApi`(로그인·CSRF 요청 도우미)와 `StudyDayRows`(githubSolve·pendingSolve·markJudged)를 쓴다
- PR: #26

## 2026-11-25 S09 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 한 일: PR #24(병합)의 스펙 변경 제안 1~3과 결정을 문서에 반영. 5.5(흐름도: 판정 대상·쉬는 날을 잠그기 전에, 잠금 순서 (스터디 일, 스터디 ID), 한 트랜잭션의 풀이는 같은 인정 시각, 배정할 때의 멤버십만), 부록 D(`planStudyDay`·`assignStudyDay`·`recordSolve`), data-model '멤버 일 테이블 (S09)' 메모(CHECK, NULL 허용 FK, 판정하지 않는 날의 행), R4·R14(배정할 때의 멤버십, 탈퇴 뒤 다시 가입하기 전까지는 세지 않음, 같은 날 다시 가입하면 다시 셈, 전날 판정 대상도 배정할 때의 가입일), Q2(유예 안 같은 문제도 함께 정함), 결정 대장(제안서 007, ADR-006 행), S09 만들 것 1·2·읽을 문서, S10 주의할 것·읽을 문서(R14), S12 읽을 문서(007, R14)·주의할 것(같은 날 재가입)·판단 기록(새 제안서). PR 열린 질문 두 개도 반영: 3.4 멤버 일 진입 문구('첫 풀이' → '풀이 배정'), '판정 대상'을 R9 뜻으로 맞춤(R4 세 번째 조건, S09 만들 것 3)
- 상태: 빌드 확인 안 함 (문서만 바꿈, CI가 돎). spec-reviewer 1차 '수정 필요'(필수 2: Q2 서술 조건 빠짐, 같은 날 재가입이 새 R14 문장과 부딪힘) → Q2 고치고 재가입·탈퇴 기준·S12 제안서를 사람에게 물어 반영. 2차 '수정 필요'(필수 1: 재가입한 멤버의 다음 날 유예 안 풀이를 R4·R9는 탈퇴한 날로, 코드는 다음 날로) → 사람에게 물어 반영, 고려 4건 반영
- 사람이 정한 것 (2026-11-25, 지시 "내가 정해야 할 것의 선택지와 그 선택지의 장단점을 비교해서 제시하면 내가 선택할게", 세션 선택지, 모두 Recommended): 스펙 변경 제안 "1 잠금 순서 (5.5, 부록 D)", "2 V8 제약 메모 (data-model)", "3 탈퇴 문구 (R4·R14)", 007 "A 행 잠금 + 전역 순서", 유예 안 같은 문제 "지금대로, Q2와 함께 정함", 가입 전 인정 시각 "지금대로 그날에 기록". 앞선 선택 "활성 멤버십만". docs PR 검토 뒤: 같은 날 재가입 "다시 가입하면 다시 셈", 탈퇴 기준 "배정할 때의 멤버십", S12 제안서 "새 제안서 008로". 2차 검토 뒤: 재가입한 멤버의 유예 "코드대로 D+1". PR 열린 질문: 지시 "1. 조건 문구를 바꾼다면 어떻게 바꿔야해" → "'풀이 배정'으로", 지시 "2.이건 일치시켜"(선택지 없는 지시. 맞추는 방향 R9 뜻은 에이전트가 제안하고 사람이 계획 승인으로 확인)
- 다음: 이 PR 병합 → S10 또는 S11 (선행 S09 완료)
- 막힌 것: 없음
- 참고: 가입 전 인정 시각을 물을 때 에이전트가 붙인 설명 "판정에 영향 없다"는 같은 스터디에 다시 가입한 사람에게는 틀렸다(옛 멤버십으로 판정하는 날일 수 있음). 사람에게 알리고 '배정할 때의 멤버십'을 따로 물어 정함. S10·S12·Q2에 더한 줄은 결정을 다음 단계에 전하는 문장이다 (PR 본문에 표시). 결정 제안서 007의 '판정 대상(쉬는 날·면제권 아님)'(14행)과 '(가입·기수·쉬는 날)'(51행)은 확정된 기록이라 고치지 않음
- PR: #25

## 2026-11-25 S09 스터디 일 배정과 멤버 일 (세션 1/1)
- 한 일: 만들 것 1~6. V8(`member_days`, `study_day_solves`), study 공개 API `MemberStudies`·`MemberStudy`(활성 멤버십, 버전 달력, 버전별 목표, 기수 기간, R9 판정 대상), progress `AssignmentPlan`(R4 계획·결정), `StudyDayAssigner`(S08 배정 연결 지점의 실제 구현, `PendingStudyDayAssignment` 삭제). 잠글 행(후보 전날 + 오늘)을 모든 스터디에 걸쳐 (스터디 일, 스터디 ID) 순서로 `INSERT ON CONFLICT` → `SELECT FOR UPDATE`(네이티브) 뒤 결정, `study_day_solves` 넣으면 센 수를 다시 셈. 결정 제안서 007(기록용, 부록 D 순서의 교착 시나리오)
- 상태: 빌드 통과 (테스트 592개). 구현 전 새 테스트 38개 모두 실패 확인. 조건 빼 보기 10개 모두 해당 테스트 실패(FOR UPDATE를 빼면 '전날 행이 이미 있을 때' T7만 잡혀 그 테스트를 더함). spec-reviewer '수정 필요'(코드 지적 없음, 필수 3건은 PR 본문·인계 기록) → 반영
- 사람이 정한 것 (2026-11-25, 세션 선택지, 모두 Recommended): 브랜치 "feat/S09-study-day-assignment", 탈퇴 "활성 멤버십만"(탈퇴한 뒤 들어온 풀이는 탈퇴한 날을 포함해 어느 날에도 세지 않음)
- PR 열린 질문 결정 (2026-11-25, 지시 "내가 정해야 할 것의 선택지와 그 선택지의 장단점을 비교해서 제시하면 내가 선택할게", 세션 선택지, 모두 Recommended): 유예 안 같은 문제 "지금대로, Q2와 함께 정함", 결정 제안서 007 "A 행 잠금 + 전역 순서"(007 '결정'에 받아 적음, 상태 확정), S10 확인 대기의 가입 전 인정 시각 "지금대로 그날에 기록", 스펙 변경 제안 "1 잠금 순서 (5.5, 부록 D)", "2 V8 제약 메모 (data-model)", "3 탈퇴 문구 (R4·R14)" 모두 반영
- 다음: PR 검토 → 병합 → docs PR: 스펙 변경 제안 1~3과 결정 대장(제안서 목록에 007, ADR-006 행) 반영 → S10 또는 S11
- 막힌 것: 없음
- 참고: S10·S11·S12는 멤버 일을 `progress.persistence.MemberDayRepository`(네이티브 `insertIfAbsent`·`lock`·`recountSolved`)로 다룬다. 판정(S12)은 한 트랜잭션에 행 하나만 잠그거나 날짜 오름차순으로(007). 판정하지 않는 날(가입한 날, 1기 전)에도 행이 있을 수 있고 `season_id`가 NULL일 수 있다. S12가 `rule_id`·`result_source`·`judged_at`을 채운다. S15는 `study_day_solves.solve_record_id` FK 때문에 풀이 기록보다 먼저 지워야 한다. 열린 질문: 유예 안 같은 문제(덜 세거나 이틀을 채움, Q2와 이어짐), S10 확인 대기 지정의 가입 전 인정 시각. 첫 빌드는 Maven Central 429로 두 번 실패, 다시 돌려 통과
- PR: #24

## 2026-11-25 PR #21 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #21 제안 1~6 반영(api.md 4.4 규칙 변경 메모·`basedOnRuleId`, R2 1기 시작 전 변경, R4·R9·5.10·5.5 유예는 D+1 규칙, 5.8 REMINDER 시점, S09·S12·S13·S16, 버전 달력 `RuleVersionCalendar`). 사람이 정함(2026-11-25): "프론트 계약: api.md와 S16", "R2 1기 시작 전 변경", "R9 문구 명확화", "S09·S12 버전 달력", 알림 시각 "그날(D)의 규칙". 남은 열린 질문: PR #21 3·4·5, PR #20 6·7. PR: #23

## 2026-11-24 다음 기수 행을 만드는 시점 반영 (docs PR, 단계 진행 아님)
- 요약: 다음 기수 행은 이번 기수가 시작될 때 S12 판정 배치가 만들고(늘 한 기수 앞섬) 시작일에 ACTIVE로 바꿈. R13·3.4·5.13·5.10·pseudocode `startSeasons`·S12에 반영. PR 열린 질문 결정(2026-11-25): judgment → study 화살표(알려진 충돌 11번), 스터디 행 잠금 + 결정 제안서 006 확정. PR: #22

## 2026-11-24 S05 남은 일: 규칙 변경 API와 T11 (세션 2)
- 요약: `PUT /api/studies/{id}/rules`(`basedOnRuleId` 409), `common.time.RuleVersionCalendar`(버전에 걸친 스터디 일, `isInGrace`·`judgeAt`), 상세 `upcomingRules`. 사람이 정함: "S05에서 스터디 일까지", "모두 1기 시작일부터", "현재 규칙 + 예정된 변경", "규칙 전체를 받음", "예정 변경도 보여 줌", "거절 (409)", "기준 버전 ID를 받음", "바꾼 뒤의 유예". 빌드 통과(553개). PR: #21

## 2026-11-24 OD-07·OD-08 결정 반영 (docs PR, 단계 진행 아님)
- 요약: OD-07·OD-08을 결정 대장(확정), 스펙(R2·R9·R13, glossary `JudgmentResult`, 5.13, api `PUT /rules`, testing T11, product), 단계 문서(S05·S09·S12)에 반영. 사람이 정함: 다음 기수 "마지막 날 다음 날 바로", 기수 밖 날 "판정 대상에서 뺀", 규칙 변경 "일부는 다음 기수부터", 길이가 달라지는 하루 "새 기수 첫날". 세부 질문 8개는 PR 열린 질문. PR: #20

## 2026-11-24 S08 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #18 제안 1~3 반영(data-model `solve_records` `parser_version`·경로 UNIQUE와 부작용·CHECK, 빈 `path_prefix`, 5.4 '확인 대기', pseudocode `processPush`, 5.3 'push 처리 순서'). 사람이 정함: 제안 1~3 모두 반영. 5.3 항목 번호는 코드 주석이 가리켜 밀지 않음. PR: #19

## 2026-11-24 S08 push 처리와 풀이 기록 (세션 1/1)
- 요약: V7 `solve_records`, `PushEventHandler`(삭제·연결 없음·기본 브랜치 아님 → IGNORED), `GithubSolveRecorder`(문제마다 CONFIRMED, 식별 못 한 커밋은 확인 대기 하나, 인정 시각 = 수신함 `received_at`), 배정 연결 지점 `StudyDayAssignment`. 사람이 정함: 빈 `path_prefix` "레포 전체", 확인 대기 "커밋마다 하나", 기본 브랜치 "레포마다", 경로 접두사 설정 "지금은 만들지 않음". 빌드 통과(500개). PR: #18

## 2026-11-24 S07 후속: 설치 삭제 시각 deleted_at (V6, 같은 세션)
- 요약: V6(`github_installations.deleted_at` + V5 시절 DELETED 행 백필 + 상태 CHECK). 사람이 정함: '삭제된 지 30일' 기준 "deleted_at 컬럼", "새 후속 PR로 V6". 교훈: 작업 전·마이그레이션을 고치기 전에 `git fetch origin master`로 병합 여부를 본다(병합된 V5를 고친 커밋을 push했던 일). 빌드 통과(463개). PR: #16, 재발 방지 chore PR #17

## 2026-11-23 S07 GitHub App 연결 (세션 1/1)
- 요약: V5(`github_installations`, `linked_repositories`), 설치 웹훅 처리기, 가입 때 연결(커밋 뒤 `@Async`), App JWT·설치 토큰 캐시, `GET /api/github/install-url`·`GET /github/setup`(302)·레포 목록(1개면 자동 연결)·`PUT /api/me/linked-repository`. 리뷰 반영으로 웹훅 행 잠금, `repositories_revision`, 잠근 뒤 확인은 네이티브 쿼리(open-in-view). 사람이 정함: 키는 파일 경로로만, 계정 값 NULL 허용, 설치 중 + 삭제 뒤 30일. 빌드 통과(460개). PR: #14, docs PR #15

## 2026-11-23 S06 후속 결정 반영 (docs PR, 단계 진행 아님)
- 요약: PR #12에서 사람이 정한 것(네 이벤트 모두 처리기 필수, ping 200, `last_error`는 예외 종류, payload 14일 뒤 비움, 5MB 초과 413 + 경고 로그)을 S08·pseudocode·data-model·5.3에 반영. PR #12 '그 밖에 발견한 것'(OSIV, 수신함 엔티티 위치, 헤더 제어 문자 → 500)은 정하지 않음. PR: #13

## 2026-11-23 S06 웹훅 수신 기반 (세션 1/1)
- 요약: V4 `webhook_inbox`, `POST /webhooks/github`(본문 5MB까지, 서명, 수신함 INSERT ON CONFLICT 별도 트랜잭션 → 새 트랜잭션에서 처리기 + 상태, 실패면 FAILED), 시크릿 교체(현재·옛), 처리기 인터페이스 `github.webhook.GithubEventHandler`, `PingEventHandler`. 사람이 정함: ping "수신함에 넣고 200", 본문 한도 "5MB 유지 + 경고 로그", `last_error` "예외 종류만". `spring.jpa.open-in-view`가 켜져 있음. 빌드 통과(376개). PR: #12

## 2026-11-23 S05 스터디·규칙·기수·초대·멤버십 (세션 1)
- 요약: V3(studies, study_rules, seasons, memberships, invitations), 만들기·목록·상세·이름 변경·위임, 초대 만들기·철회·미리보기·수락, 탈퇴, `StudyAccess`(비멤버 404, 비방장 403). 정원 동시성은 스터디 행 잠금 + 조건부 UPDATE(결정 제안서 006). 사람이 정함: 시작일 "다음 날~30일 뒤", 초대 철회 "DELETE 엔드포인트 추가". 테스트는 `study/StudyTestSupport` 상속. Hibernate 7.4의 PostgreSQL 쓰기 잠금은 `FOR NO KEY UPDATE`. 빌드 통과(322개). PR: #11

## 2026-11-22 S04 스펙 변경 제안 반영 (docs PR, 단계 진행 아님)
- 요약: PR #9 제안 두 건 반영(architecture 4.1 Nginx 경로에 `/logout`·`/github/setup`·`/actuator/health`, data-model `users` github_id CHECK·deleted_at). 훅은 `docs/S[0-9]*` 브랜치를 단계 브랜치로 봐서 스펙 수정을 막으니 문서 전용 PR 브랜치는 `docs/S`로 시작하지 않게 한다. PR: #10

## 2026-11-22 S04 로그인과 세션 구현 (세션 1, 이어서)
- 요약: GitHub App 사용자 인증 로그인, DB 세션(`studybot.SPRING_SESSION`), `__Host-Http-SESSION` 쿠키 빈과 30일 롤링 필터, `csrf.spa()`, `/webhooks/**` 별도 체인, `GET /api/me`, `POST /logout`, 토큰 미저장. 공유 테스트 컨텍스트에서 `csrf()` 후처리기를 쓰지 말고 쿠키로 토큰을 받을 것. dockerd가 죽어 있으면 `CLAUDE_CODE_REMOTE=true bash scripts/cloud-session-setup.sh`. 빌드 통과(238개). PR: #9

## 2026-11-22 S04 로그인과 세션: OD-02 결정 제안서와 결정 반영 (세션 1)
- 요약: 결정 제안서 005(GitHub 로그인 방식), 사람이 B(GitHub App 사용자 인증)를 고름. 결정 대장·스펙·단계 문서에 반영, H-03은 H-02에 합침. 시작할 때 `git fetch origin master`부터 하기. PR: #8

## 2026-11-22 OD-01·OD-05·OD-06 결정 반영 (docs PR, 단계 진행 아님)
- 요약: 결정 대장(OD-05·06 확정, 제안서 003·004, D22)과 스펙(architecture '세션'·'Lombok', infra 9.4 `studybot`, data-model, api 4.5, security)·단계 문서(S04·S06·S17)에 반영. 문서만 바꿈. PR: #7

## 2026-11-22 하네스 변경: 사람이 정한 결정의 문서 반영을 에이전트에게 (단계 진행 아님)
- 요약: 사람 요청으로 결정 반영을 에이전트가 `docs/` 브랜치의 문서 전용 PR로 하게 규칙을 바꿈(workflow 2~5·9장, 문서 머리 안내, 루트 README). 훅·CLAUDE.md 등은 사람이 적용(`d529511`). 단계 브랜치(`feat/…`, `docs/S<번호>-…`)에서는 스펙·결정 대장을 못 고침. PR: #6

## 2026-11-22 OD-05·OD-06 결정 제안서 (S04·S05·S06 게이트 준비, 단계 진행 아님)
- 요약: 결정 제안서 003(Lombok, 사람이 정함: 허용 목록 + `@Builder`)과 004(스키마 `studybot`). Lombok 애너테이션은 SOURCE 보존이라 ArchUnit으로 못 봄. 빌드 통과(189개). PR: #5

## 2026-11-22 OD-01 결정 제안서 (S04 게이트 준비, 단계 진행 아님)
- 요약: 결정 제안서 002(로그인 유지). 사람이 정함: DB 세션, 30일 롤링만(추천과 다름), SameSite=Lax + `__Host-Http-`. 앱(Android·iOS)은 P1 이후 계획, 로그아웃·탈퇴는 즉시 무효화. PR: #4

## 2026-11-22 S03 문제 식별 파서 (세션 1/1)
- 요약: `verification.ProblemParser`(파서 버전 1), `ProblemRef`, `Platform`(BOJ·PROGRAMMERS·LEETCODE), 커밋 샘플 18개(모두 '추측', H-01). 백준허브 일괄 업로드는 결과 없음(사람이 정함). 빌드 통과(189개). PR: #3

## 2026-11-22 S02 시간 계산 (세션 1/1)
- 요약: `common.time`의 `StudyTimeRule`·`StudyCalendar`(`studyDayOf`, `boundaryOf`, `isInGrace`, `reminderAt`, `judgeAt`, `isRestDay`), 서머타임 경계 테스트. 다른 모듈은 그날의 규칙으로 `StudyTimeRule`을 만들어 쓴다. 빌드 통과(113개). PR: #2

## 2026-11-21 S01 공통 기반 리뷰 반영 (세션 2)
- 요약: PR #1 CodeRabbit 4건 반영(반환값 검증 실패 500, 객체 오류 `field` null, 요청 이름 그대로, `docker info` 시간 제한), H-00 완료 확인, 결정 001 확정 기록. 빌드 통과(64개). PR: #1

## 2026-11-21 S01 공통 기반 (세션 1/1)
- 요약: 모듈 패키지·ArchUnit, `Clock` 주입·`now()` 금지, `@IntegrationTest`·`MutableClock`, problem+json, Actuator health만, springdoc 기본 꺼짐, 세션 준비 스크립트, 결정 제안서 001. 빌드 통과(61개). PR: #1

## 2026-11-21 하네스 문서 추가 (사람)
- 요약: CLAUDE.md, docs/(spec, steps, decisions, workflow), .claude/(훅, spec-reviewer), PR 템플릿

## 2026-11-21 S00 첫 커밋 (에이전트, master 직접)
- 요약: Gradle 9.9.2 wrapper, Spring Boot 4.1.3·Java 25, Testcontainers(`postgres:17`) contextLoads, CI(`build` 잡), 최소 README. JDK 25·dockerd 명령은 첫 세션 보고(H-09)
