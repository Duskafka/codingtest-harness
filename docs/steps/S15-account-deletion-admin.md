# S15. 계정 삭제와 운영 도구

| 항목 | 내용 |
|---|---|
| 단계 | P1 |
| 선행 | S07, S12, S13 |
| 결정 게이트 | 없음 |
| 사람 할 일 | 없음 (`/admin/**`를 Cloudflare Access로 막는 건 S17 이후 사람이 적용) |
| T번호 | T30, T19 |

## 목표

개인정보는 지우고 다른 멤버의 정산 기록은 지킨다. 운영 중 문제가 생겼을 때 손으로 고칠 수 있는 최소한의 관리자 도구를 만든다.

## 읽을 문서

- `docs/spec/processes/5.16-account-deletion.md` 전체
- `docs/spec/processes/5.17-admin-tools.md` 전체
- `docs/spec/domain-rules.md`: R14, R16
- `docs/spec/security.md`: 9.8 개인정보 표
- `docs/spec/data-model.md`: 4.3 테이블 상세의 `users`·`github_installations`·`linked_repositories` 행과 'GitHub 연결 테이블 (S07)'
- `docs/spec/api.md`: 4.4의 `DELETE /api/me`, 4.5 '만들 것'의 관리자 항목
- `docs/spec/architecture.md`: '알려진 충돌과 빈 곳' 3번, 7번
- `docs/decisions/006-study-membership-serialization.md`: 계정 삭제도 멤버십을 바꾸니 같은 스터디 행 잠금을 잡는다 (선택지 A의 단점 칸)

## 만들 것

1. **계정 삭제:** `DELETE /api/me`. 다른 활성 멤버가 있는 스터디의 방장이면 거절하고 위임하라고 안내한다. 다른 활성 멤버가 없는 스터디(혼자 쓰기 포함)의 방장은 그 스터디에서도 탈퇴한다 (R14, 사람이 정함 2026-11-29). 거절하지 않으면 모든 스터디 탈퇴 → 푸시 구독·연결 레포·GitHub App 설치 행·풀이 기록 삭제 → `users` 익명화(이름 '탈퇴한 사용자', `github_id` 삭제. 같은 문장에서 `deleted_at`도 채운다, data-model 4.3 `users` CHECK) → 판정과 원장은 익명으로 보존.
2. **여러 모듈에 걸친 삭제:** auth가 다른 모듈의 데이터를 지우는 방식을 의존 규칙에 맞게 정한다 (결정 제안서, 알려진 충돌 3번).
3. **GitHub App 설치:** 탈퇴하면 API(`DELETE /app/installations/{installation_id}`, App JWT)로 설치를 지운다. 실패하면 제거 방법을 안내한다. 설치 행을 지우기 전에 `installation_id`를 읽어 둔다. 지운 뒤 오는 `installation` deleted 웹훅은 처음 보는 설치로 처리된다(계정 값 없는 행이 남음, S07).
4. **웹훅 원본 14일 삭제:** `webhook_inbox.payload`를 14일 뒤 지우는 정리 작업 (R16, ShedLock).
5. **관리자 도구 (P1 부분):** `/admin/**`. 관리자 판별 방식을 정하고 앱에서 역할을 확인한다 (결정 제안서, 알려진 충돌 7번).
    - 수신함 행 다시 처리 (`FAILED`)
    - 특정 스터디·날짜 다시 판정 (결과가 있는 행은 건너뜀)
    - 확인 대기 풀이 다시 분석 (파서를 고친 뒤)
    - 알림 발송 상태 조회
6. **삭제된 GitHub App 설치 30일 정리:** `github_installations`에서 `deleted_at`이 30일 지난 행의 계정 값(`account_id`·`account_login`·`account_type`·`installed_by_owner`)과 `user_id`를 비우는 정리 작업. 행과 연결 행은 지우지 않는다 (security.md 9.8, data-model 4.3, ShedLock).

## 만들지 않을 것

- `DEAD` 상태와 재시도 워커 (P2)
- 운영 지표 화면 (P2)
- 멤버 내보내기 (P2)

## 수용 기준

- [x] T30: 계정을 삭제하면 개인정보(GitHub ID, 로그인명, 프로필 사진, 푸시 구독, 연결 레포, GitHub App 설치 행, 풀이 기록)가 지워지거나 익명화되고, 판정 결과는 남는다
- [ ] 다른 활성 멤버가 있는 스터디의 방장이면 계정 삭제는 거절되고, 다른 활성 멤버가 없는 스터디의 방장은 그 스터디에서 탈퇴하고 삭제된다 (사람이 정함 2026-11-29, S15 후속 코드 PR에서 구현)
- [x] 탈퇴한 사용자가 있던 스터디의 다른 멤버 현황과 판정은 그대로다
- [x] 같은 GitHub 계정으로 다시 가입하면 새 사용자로 시작한다
- [x] 14일이 지난 payload만 지워지고, 행 자체와 다른 컬럼은 남는다
- [x] 계정을 삭제하면 GitHub App 설치를 API로 지우고, API가 실패하면 제거 방법을 안내한다
- [x] 삭제된 지 30일이 지난 GitHub App 설치 행만 계정 값과 `user_id`가 지워지고, 행과 연결 행은 남는다
- [x] 일반 사용자가 `/admin/**`를 호출하면 403이다
- [x] 다시 판정은 결과가 이미 있는 멤버 일을 바꾸지 않는다
- [x] 다시 분석은 지정한 파서 버전보다 오래된 확인 대기 풀이만 다룬다

## 주의할 것

- 무엇을 지우고 무엇을 남기는지 개인정보처리방침(9.8)과 맞아야 한다. 다르면 PR의 '스펙 변경 제안'에 적는다.
- 판정과 원장을 통째로 지우면 다른 멤버의 정산이 맞지 않는다 (5.16).

## 판단 기록이 필요한 곳

- **결정 제안서:** 여러 모듈에 걸친 삭제 방식 (위 2번), 관리자 판별 방식 (위 5번)
- GitHub App 설치 삭제 API가 실패할 때: 같은 요청 안에서 다시 시도할지, 탈퇴를 그대로 끝내고 안내할지 (위 3번)
