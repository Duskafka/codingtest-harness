# S20. 원장

> `backlog-p2-p3.md` P2 '원장과 정산' 행의 원장 부분을 펼친 단계예요 (초안 작업, `docs/workflow.md` 4장).

| 항목 | 내용 |
|---|---|
| 단계 | P2 |
| 선행 | S12, S15, S16, S18 (자동 정정의 REVERSAL) |
| 결정 게이트 | 없음 |
| 사람 할 일 | 없음 (원장 테이블의 UPDATE·DELETE 회수를 서버 DB 역할에서 할지는 아래 '판단 기록') |
| T번호 | T23, T19, T9 (원장 부분), T30 (원장 부분) |

## 목표

벌금·보증금 기록이 언제나 맞고, 왜 그 금액인지 설명할 수 있게 한다. 원장은 추가만 하고, 잔액은 언제나 원장의 합이다 (5.11, R10, R12, architecture 6장 ③).

## 읽을 문서

- `docs/spec/processes/5.11-ledger-settlement.md` 전체
- `docs/spec/domain-rules.md`: R4 ('늦게 처리된 풀이'의 자동 정정), R10, R12, R14 (탈퇴해도 원장 보존), R15 (혼자 쓰기 벌금 기본값)
- `docs/spec/data-model.md`: 4.3 `penalty_ledger`·`study_rules`·`member_days` 행, '인덱스 (먼저 만들 것)', '마이그레이션 원칙'의 백필
- `docs/spec/pseudocode.md`: '판정 배치' (`insert ledger(CHARGE, …)`)
- `docs/spec/processes/5.10-daily-judgment.md` 전체
- `docs/spec/processes/5.16-account-deletion.md`: '남기는 것', 판정과 원장 익명 보존
- `docs/spec/api.md`: 4.4의 원장 두 줄과 '현황의 정산 표시', 오류 응답 규칙, 4.5 권한 표 '납부·보증금·환급 기록'
- `docs/spec/architecture.md`: 4.2 모듈 구조(`judgment --> ledger`), 6장 ③
- `docs/spec/infra.md`: 9.4 'DB 역할 분리'
- `docs/ops/runbooks/restore.md` '복원', `deploy/db/schema.sql`, `src/test/java/com/duskafka/studybot/DeployDbRolesIntegrationTest.java` (원장 권한 회수와 복구)
- `docs/spec/security.md`: 9.8 '판정, 원장' 줄
- `docs/spec/product.md`: 2.6 화면 11 정산
- `docs/spec/frontend.md`
- `docs/spec/testing.md`: T9, T23, T30, 8.1 '원장 잔액'
- `docs/decisions/README.md`: D6, ADR-007 줄

## 만들 것

1. **원장 엔티티와 저장소:** `penalty_ledger`를 새 마이그레이션으로 만든다. 저장소에는 추가와 조회만 있고 수정·삭제 메서드가 없다. `idempotency_key` UNIQUE, 인덱스 `(study_id, user_id)` (data-model 4.3).
2. **판정의 CHARGE:** 판정 배치가 FAIL을 남길 때, 그날 규칙의 벌금 방식이 `NONE`이 아니면 같은 트랜잭션에서 CHARGE(그날 규칙의 금액, `JUDGE:{memberDayId}`)를 추가한다 (pseudocode '판정 배치', R10). 관리자 다시 판정(5.17)도 같은 규칙이다.
3. **P1 기간 백필:** 결과가 FAIL이고 판정 규칙의 벌금 방식이 `NONE`이 아닌데 원장에 없는 멤버 일을 CHARGE로 옮긴다. 키가 같아 다시 돌려도 안전하다 (5.11, data-model 마이그레이션 원칙). 판정의 CHARGE처럼 judgment가 맡는다 (architecture 4.2, 사람이 정함 2026-12-17, PR #100).
4. **방장 기록 API:** `POST /api/studies/{id}/ledger/entries`로 PAYMENT·DEPOSIT·REFUND를 기록한다. 요청 헤더 `Idempotency-Key`(화면이 만든 UUID)를 키로 쓴다 (5.11 표, R10).
5. **원장 조회:** `GET /api/studies/{id}/ledger?userId=`. 목록은 페이지네이션한다 (4.4, 9.4).
6. **잔액:** ledger는 `ledger --> study`로 원장 API의 멤버·방장 확인(`StudyAccess`)과 벌금 방식을 읽는다 (architecture 4.2, 사람이 정함 2026-12-17, PR #100). ArchUnit `ModuleRules` 허용 목록은 4.2에 사람이 더한 이 화살표만큼만 넓힌다. 벌금 방식은 낼 돈 = CHARGE − REVERSAL − PAYMENT, 보증금 방식은 돌려받을 돈 = DEPOSIT − (CHARGE − REVERSAL) − REFUND. 초과 납부(음수)도 그대로 보여 준다 (R12, 5.11 주의할 것).
7. **화면 11 정산 (원장 부분):** 멤버별 잔액과 원장 줄, 방장의 납부·보증금·환급 기록, "서비스는 돈을 받거나 보내지 않아요" 안내 (2.6, D6). `frontend/openapi.json` 갱신.
8. **결정 제안서:** 원장 모델 (ADR-007). 추가만 하는 원장, 반대 기록, `idempotency_key`, 잔액 계산 위치.
9. **원장 권한 회수:** 앱 역할에서 원장 테이블의 UPDATE·DELETE를 회수한다 (infra 9.4). 방법은 아래 '판단 기록'이다. 복구 런북(`docs/ops/runbooks/restore.md`)에 복원 뒤 원장 권한을 다시 회수하는 단계와 그 확인을 더한다. 복원은 `--no-privileges`라 `deploy/db/schema.sql`의 기본 권한(UPDATE·DELETE 포함)이 다시 붙고, 회수 마이그레이션은 Flyway 이력에 있어 다시 돌지 않기 때문이다.
10. **자동 정정의 REVERSAL:** 늦게 처리된 풀이의 자동 정정(R4, S18·S19)으로 FAIL이 SUCCESS가 되면, 그날 CHARGE를 되돌리는 REVERSAL을 추가한다 (R10 판정 정정, 사람이 정함 2026-12-17, PR #100). CHARGE가 없으면(벌금 방식 `NONE` 등) 되돌릴 것이 없고, 금액은 그 CHARGE와 같다 (R10 '반대 기록', pseudocode '이의 결정' `chargedAmount`). 판정 정정과 같은 트랜잭션에서 남기는 것으로 읽어요 (architecture 6장 ③, 5.12 '동시 결정' 선례. 어느 모듈이 쓰는지는 S18 '판단 기록'과 함께). 면제였던 날(면제권)이 성공이 되면 되돌릴 CHARGE가 없고, 정산이 확정된 기수의 날은 정정하지 않으니 REVERSAL도 없다 (R4, 사람이 정함 2026-12-18, PR #100).

## 만들지 않을 것

- 주간·기수 정산 스냅샷, 주간 정산 카드, 공유 카드·디스코드의 벌금 금액 (S21)
- 이의 정정의 REVERSAL·CHARGE (S22)
- 몰수된 금액의 처리 (Q9, 열린 질문)

## 수용 기준

- [x] T23: 원장 백필을 두 번 실행해도 중복 기록이 없다
- [x] T9 (원장 부분): 판정 배치를 두 번 실행해도 CHARGE는 멤버 일마다 하나다
- [x] 벌금 방식이 `NONE`인 날의 FAIL에는 CHARGE가 없다. 금액은 그날 규칙의 금액이다 (규칙을 바꾼 기수 경계 포함, R2)
- [x] '잔액 = 원장 합' 불변식: 임의의 기록 순서(CHARGE·PAYMENT·DEPOSIT·REFUND, 백필 포함)에서 R12 잔액이 원장 줄의 합과 같다
- [x] 같은 `Idempotency-Key`로 두 번(동시 포함) 기록해도 줄은 하나다
- [x] 방장이 아닌 멤버의 기록은 403, 멤버가 아니면 404다. 금액이 정수가 아니면 400이다 (0·음수는 아래 '판단 기록')
- [x] T19: 다른 스터디의 원장 조회·기록은 404다 (스터디 ID로 범위를 묶은 쿼리)
- [x] T30 (원장 부분): 계정을 삭제해도 그 사용자의 원장 줄은 남고, 다른 멤버의 잔액은 그대로다
- [x] 늦게 처리된 풀이의 자동 정정으로 FAIL이 SUCCESS가 된 날에 CHARGE가 있으면 같은 금액의 REVERSAL이 하나 생기고, 다시 돌려도 늘지 않는다. 정산이 확정된 기수의 날에는 원장 줄이 생기지 않는다
- [x] 앱 코드에 원장 줄을 고치거나 지우는 경로가 없다 (예외: 계정 삭제가 지우는 메모, R10)
- [x] 앱 역할로 원장 줄을 UPDATE·DELETE하면 DB가 거절한다 (예외: 메모 열의 UPDATE, infra 9.4. 회수를 마이그레이션으로 할 때. 서버 역할 설정으로 하면 확인 방법을 PR에 적음)
- [x] 복구 런북에 복원 뒤 원장 권한 회수 단계와 확인이 있다
- [x] 화면 11의 핵심 흐름(잔액 보기, 납부 기록, 같은 요청 다시 보내기)을 실제로 눌러 본 기록이 PR에 있다

## 주의할 것

- 금액은 원 단위 정수예요 (5.11).
- 원장은 추가만 해요. 잘못 기록한 줄은 고치지 않고 반대 기록으로 바로잡아요 (R10).
- 회수를 마이그레이션으로 하면 S17 `DeployDbRolesIntegrationTest.appRoleCanReadAndWriteEveryTable`(앱 역할은 모든 테이블에 UPDATE·DELETE)이 실패해요. 기대값은 스스로 바꾸지 않고 PR에서 요청해요 (`docs/workflow.md` 9장). 사람이 승인하기 전에는 그 길로 구현하지 않아요(빌드가 깨짐, 6장). 승인되면 같은 PR에서 그 테스트를 고치고 무엇을 바꿨는지 PR에 적어요.
- 탈퇴한 멤버의 원장은 보존해요 (R14). 계정 삭제(5.16)는 원장 줄과 금액을 남기고, 그 사람 줄의 메모를 지우고 사용자 행을 익명화해요 (사람이 정함 2026-12-22 "메모 칸만 지우기").
- 혼자 쓰기 스터디는 벌금 방식 기본값이 '없음'이에요 (R15). 방장이 바꾼 경우의 기록 API를 막을지는 아래 '판단 기록'.

## 판단 기록이 필요한 곳

- **결정 제안서:** 원장 모델 (ADR-007, 위 8번)
- 원장 테이블의 UPDATE·DELETE 권한 회수(infra 9.4): 마이그레이션에서 할지(앱 역할 이름을 알아야 함), 서버 DB 역할 설정(사람 할 일)로 할지. 어느 쪽이든 복원 뒤에는 다시 회수해야 해요(위 만들 것 9). 마이그레이션이면 위 '주의할 것'의 테스트 기대값 변경을 PR에서 요청해요
- 백필을 무엇으로 돌릴지 (관리자 명령 / 앱 시작 시 한 번 / 배포 절차)
- 자동 정정 REVERSAL의 `idempotency_key` 모양 (이의 정정은 pseudocode '이의 결정'의 `APPEAL:{id}`)
- 원장 조회·기록 API의 응답 모양 ('꼭 봐 주세요', `docs/workflow.md` 3장)
- 화면 11의 경로 (product.md 2.6에 없음. 이 PR에서 정하고 사람이 확인, 사람이 정함 2026-12-17, PR #100)
- 멤버가 남의 원장을 볼 수 있는지 (`?userId=`의 권한, 4.4는 '멤버')
- 금액이 0이나 음수인 기록을 받을지 (5.11은 '원 단위 정수'만 정함). 거절한다면 오류 `code` ('꼭 봐 주세요')
- 혼자 쓰기 스터디의 원장: R15는 벌금 방식 기본값만 '없음'으로 정했어요. 방장이 벌금 방식을 바꾸면 판정의 CHARGE는 R10대로 생겨요(위 만들 것 2). 방장 기록 API(납부·보증금·환급)를 혼자 쓰기 스터디에도 열어 둘지 (위 '주의할 것')
